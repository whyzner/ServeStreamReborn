/*
 * The sound card, through WASAPI in shared mode: the way sound goes since
 * Windows Vista, with nothing in between.
 */
#include "output.h"

#include "base.h"

#include <windows.h>

#include <audioclient.h>
#include <avrt.h>
#include <mmdeviceapi.h>
#include <mmreg.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstring>
#include <thread>
#include <vector>

namespace ss {

static const REFERENCE_TIME BUFFER = 1500000;    /* 150 ms, in units of 100 ns */
static const DWORD LET_GO = 3000;                /* ms without anything to play until the device is let go */
static const DWORD STUCK = 2000;                 /* ms in which the device takes nothing: it is gone without saying so */

template <class T> static void drop(T *&p)
{
    if (p) {
        p->Release();
        p = nullptr;
    }
}

/* KSDATAFORMAT_SUBTYPE_IEEE_FLOAT and _PCM, without the headers and libraries they come from */
static const GUID SUB_FLOAT = { 0x00000003, 0x0000, 0x0010, { 0x80, 0x00, 0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71 } };
static const GUID SUB_PCM = { 0x00000001, 0x0000, 0x0010, { 0x80, 0x00, 0x00, 0xAA, 0x00, 0x38, 0x9B, 0x71 } };

class WasapiOutput : public Output, private IMMNotificationClient {
public:
    WasapiOutput() : wake_(CreateEventW(nullptr, FALSE, FALSE, nullptr)), ready_(CreateEventW(nullptr, FALSE, FALSE, nullptr)) {}

    ~WasapiOutput() override
    {
        quit_ = true;
        SetEvent(wake_);
        if (thread_.joinable()) {
            thread_.join();
        }
        CloseHandle(wake_);
        CloseHandle(ready_);
    }

    void start(Source *source) override
    {
        source_ = source;
        thread_ = std::thread([this] { run(); });
    }

    void wake() override { SetEvent(wake_); }

private:
    /* ---- told by Windows, on a thread of its own ---- */
    HRESULT STDMETHODCALLTYPE OnDefaultDeviceChanged(EDataFlow flow, ERole role, LPCWSTR) override
    {
        if (flow == eRender && role == eMultimedia) {
            changed_ = true;
            SetEvent(wake_);
        }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnDeviceStateChanged(LPCWSTR, DWORD) override
    {
        SetEvent(wake_); /* the one we wait for may be there now */
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnDeviceAdded(LPCWSTR) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE OnDeviceRemoved(LPCWSTR) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE OnPropertyValueChanged(LPCWSTR, const PROPERTYKEY) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id, void **out) override
    {
        if (id == __uuidof(IUnknown) || id == __uuidof(IMMNotificationClient)) {
            *out = static_cast<IMMNotificationClient *>(this);
            return S_OK;
        }
        *out = nullptr;
        return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return 1; } /* lives as long as it is registered */
    ULONG STDMETHODCALLTYPE Release() override { return 1; }

    void run()
    {
        const HRESULT com = CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        DWORD task = 0;
        const HANDLE priority = AvSetMmThreadCharacteristicsW(L"Audio", &task); /* in front of what else the PC does */
        CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL, __uuidof(IMMDeviceEnumerator), (void **) &devices_);
        if (devices_) {
            devices_->RegisterEndpointNotificationCallback(this);
        } else {
            log("no sound system");
        }

        HRESULT told = S_OK;
        while (!quit_) {
            if (!source_->wanted()) {
                WaitForSingleObject(wake_, INFINITE);
                continue;
            }
            const HRESULT h = open();
            if (SUCCEEDED(h)) {
                told = S_OK;
                play();
            } else {
                if (h != told) {
                    log("no sound device (0x%08lx)", (unsigned long) h);
                    told = h;
                }
                close();
                source_->lost();
                go_without();
            }
            close();
        }

        if (devices_) {
            devices_->UnregisterEndpointNotificationCallback(this);
        }
        drop(devices_);
        if (priority) {
            AvRevertMmThreadCharacteristics(priority);
        }
        if (SUCCEEDED(com)) {
            CoUninitialize();
        }
    }

    HRESULT open()
    {
        IMMDevice *device = nullptr;
        WAVEFORMATEX *format = nullptr;
        changed_ = false;
        HRESULT h = devices_ ? devices_->GetDefaultAudioEndpoint(eRender, eMultimedia, &device) : E_NOTFOUND;
        if (SUCCEEDED(h)) {
            h = device->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void **) &client_);
        }
        if (SUCCEEDED(h)) {
            h = client_->GetMixFormat(&format);
        }
        if (SUCCEEDED(h)) {
            h = understand(format) ? client_->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_EVENTCALLBACK, BUFFER, 0, format, nullptr)
                                   : AUDCLNT_E_UNSUPPORTED_FORMAT;
        }
        if (SUCCEEDED(h)) {
            h = client_->GetBufferSize(&size_);
        }
        if (SUCCEEDED(h)) {
            h = client_->SetEventHandle(ready_);
        }
        if (SUCCEEDED(h)) {
            h = client_->GetService(__uuidof(IAudioRenderClient), (void **) &render_);
        }
        CoTaskMemFree(format);
        drop(device);
        if (SUCCEEDED(h)) {
            REFERENCE_TIME latency = 0;
            client_->GetStreamLatency(&latency);
            latency_ = latency / 10;
            log("sound device: %d Hz, %d channel(s), %s%d, %u frames", rate_, channels_, kind_ == Float ? "float " : "", bytes_ * 8, size_);
        }
        return h;
    }

    void close()
    {
        if (client_) {
            client_->Stop();
        }
        drop(render_);
        drop(client_);
    }

    bool understand(const WAVEFORMATEX *f)
    {
        rate_ = (int) f->nSamplesPerSec;
        channels_ = f->nChannels;
        bytes_ = f->nBlockAlign / std::max<int>(f->nChannels, 1);
        GUID sub = f->wFormatTag == WAVE_FORMAT_IEEE_FLOAT ? SUB_FLOAT : SUB_PCM;
        if (f->wFormatTag == WAVE_FORMAT_EXTENSIBLE && f->cbSize >= 22) {
            sub = reinterpret_cast<const WAVEFORMATEXTENSIBLE *>(f)->SubFormat;
        } else if (f->wFormatTag != WAVE_FORMAT_IEEE_FLOAT && f->wFormatTag != WAVE_FORMAT_PCM) {
            return false;
        }
        if (IsEqualGUID(sub, SUB_FLOAT) && bytes_ == 4) {
            kind_ = Float;
        } else if (IsEqualGUID(sub, SUB_PCM) && bytes_ >= 2 && bytes_ <= 4) {
            kind_ = Whole;
        } else {
            return false;
        }
        return rate_ >= 8000 && rate_ <= 768000 && channels_ >= 1 && channels_ <= 32;
    }

    /* Left and right are the first two of any number of channels. */
    void fill(BYTE *to, UINT32 frames)
    {
        const float *from = pcm_.data();
        for (UINT32 i = 0; i < frames; i++, from += 2) {
            for (int c = 0; c < channels_; c++, to += bytes_) {
                const float v = channels_ == 1 ? (from[0] + from[1]) / 2 : c < 2 ? from[c] : 0;
                if (kind_ == Float) {
                    memcpy(to, &v, 4);
                } else {
                    const double most = (double) (1LL << (bytes_ * 8 - 1));
                    const int32_t n = (int32_t) std::lrint(std::min(std::max(v * most, -most), most - 1));
                    memcpy(to, &n, bytes_); /* little end first: the low bytes are the value */
                }
            }
        }
    }

    /* Frames for all the room there is. False when the device is gone. */
    bool feed(UINT32 *given)
    {
        UINT32 waiting = 0;
        *given = 0;
        HRESULT h = client_->GetCurrentPadding(&waiting);
        if (FAILED(h)) {
            return gone(h);
        }
        if (!waiting && sounded_) { /* this thread, or the whole PC, was held up for longer than the buffer lasts */
            const DWORD now = GetTickCount();
            if (++dry_ == 1 || now - told_dry_ > 10000) {
                log("the sound device ran dry (%u since it was opened)", dry_);
                told_dry_ = now;
            }
        }
        const UINT32 room = size_ - std::min(waiting, size_);
        if (!room) {
            return true;
        }
        BYTE *to = nullptr;
        h = render_->GetBuffer(room, &to);
        if (FAILED(h)) {
            return gone(h);
        }
        pcm_.resize(room * 2);
        sounded_ = source_->ready() > 0;
        source_->pull(pcm_.data(), room, latency_ + (int64_t) waiting * 1000000 / rate_);
        fill(to, room);
        h = render_->ReleaseBuffer(room, 0);
        *given = room;
        return SUCCEEDED(h) || gone(h);
    }

    bool gone(HRESULT h)
    {
        log("the sound device is gone (0x%08lx)", (unsigned long) h);
        return false;
    }

    void play()
    {
        UINT32 given = 0;
        sounded_ = false;
        dry_ = 0;
        source_->opened(rate_);
        if (!feed(&given)) {
            return;
        }
        const HRESULT h = client_->Start();
        if (FAILED(h)) {
            gone(h);
            return;
        }
        DWORD wanted = GetTickCount(), moved = wanted;
        const HANDLE any[] = { ready_, wake_ };
        while (!quit_) {
            /* the time is for a device that forgets to call, as some in virtual machines do */
            WaitForMultipleObjects(2, any, FALSE, 40);
            if (changed_) {
                log("another sound device was chosen");
                return;
            }
            if (!feed(&given)) {
                return;
            }
            const DWORD now = GetTickCount();
            if (given) {
                moved = now;
            } else if (now - moved > STUCK) {
                log("the sound device does not move");
                return;
            }
            if (now - wanted > 500 && source_->wanted()) {
                wanted = now;
            } else if (now - wanted > LET_GO) {
                return;
            }
        }
    }

    /* Without a device the broadcast goes on, so that it is the present one when a device comes. */
    void go_without()
    {
        const int rate = 48000;
        source_->opened(rate);
        source_->lost();
        const ULONGLONG begun = GetTickCount64();
        ULONGLONG given = 0;
        while (!quit_ && source_->wanted()) {
            const DWORD w = WaitForSingleObject(wake_, 20);
            const ULONGLONG passed = GetTickCount64() - begun, due = passed * rate / 1000;
            pcm_.resize((size_t) (due - given) * 2);
            if (due > given) {
                source_->pull(pcm_.data(), (size_t) (due - given), 0);
            }
            given = due;
            if (w == WAIT_OBJECT_0 || passed > 2000) {
                return; /* look again */
            }
        }
    }

    Source *source_ = nullptr;
    std::thread thread_;
    std::atomic<bool> quit_{ false }, changed_{ false };
    const HANDLE wake_, ready_;
    IMMDeviceEnumerator *devices_ = nullptr;
    IAudioClient *client_ = nullptr;
    IAudioRenderClient *render_ = nullptr;
    UINT32 size_ = 0;
    int64_t latency_ = 0;
    int rate_ = 0, channels_ = 0, bytes_ = 0;
    bool sounded_ = false;            /* what it was given last was sound */
    unsigned dry_ = 0;                /* how often it had nothing left in the middle of the sound */
    DWORD told_dry_ = 0;
    enum { Float, Whole } kind_ = Float;
    std::vector<float> pcm_;
};

std::unique_ptr<Output> make_wasapi_output()
{
    return std::unique_ptr<Output>(new WasapiOutput());
}

} // namespace ss
