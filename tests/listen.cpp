/*
 * Writes down what the sound card of Windows is given to play, for the tests:
 *
 *   listen.exe <seconds> <out.f32>
 *
 * Stereo floats, as many a second as the card takes (it says so). It plays a tone itself, which is too high
 * and too quiet to hear (0.43 of the rate, 0.0004), so that a place in the file is a moment in time also when
 * nobody else plays anything; and where the tone is missing, too, the PC gave nobody's sound to the card.
 *
 *   listen.exe device          switches the sound card off, as in the sound settings, and says which one it was
 *   listen.exe device <which>  and on again
 *   listen.exe rate            sets the sound card to 44100 a second, and says which one it is
 *   listen.exe rate <which>    and back to 48000
 */
#include <windows.h>

#include <audioclient.h>
#include <mmdeviceapi.h>
#include <mmreg.h>
#include <propidl.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

static void must(HRESULT h, const char *what)
{
    if (FAILED(h)) {
        printf("cannot listen: %s 0x%08lx\n", what, (unsigned long) h);
        exit(1);
    }
}

/* What the sound settings of Windows use for that. It is written down nowhere, but the same since Windows 7. */
struct SoundSettings : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE mix_format(PCWSTR, WAVEFORMATEX **) = 0;
    virtual HRESULT STDMETHODCALLTYPE device_format(PCWSTR, INT, WAVEFORMATEX **) = 0;
    virtual HRESULT STDMETHODCALLTYPE reset_format(PCWSTR) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_format(PCWSTR, WAVEFORMATEX *device, WAVEFORMATEX *mix) = 0;
    virtual HRESULT STDMETHODCALLTYPE period(PCWSTR, INT, INT64 *, INT64 *) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_period(PCWSTR, INT64 *) = 0;
    virtual HRESULT STDMETHODCALLTYPE share_mode(PCWSTR, void *) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_share_mode(PCWSTR, void *) = 0;
    virtual HRESULT STDMETHODCALLTYPE property(PCWSTR, const PROPERTYKEY &, PROPVARIANT *) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_property(PCWSTR, const PROPERTYKEY &, PROPVARIANT *) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_default(PCWSTR, ERole) = 0;
    virtual HRESULT STDMETHODCALLTYPE set_visible(PCWSTR, INT) = 0;
};

static int settings(const char *what, const char *known)
{
    static const GUID CLASS = { 0x870af99c, 0x171d, 0x4f9e, { 0xaf, 0x0d, 0xe6, 0x3d, 0xf4, 0x0c, 0x2b, 0xc9 } };
    static const GUID IT = { 0xf8679f50, 0x850a, 0x41cf, { 0x9c, 0x72, 0x43, 0x0f, 0x29, 0x02, 0x90, 0xc8 } };
    SoundSettings *change = nullptr;
    must(CoCreateInstance(CLASS, nullptr, CLSCTX_ALL, IT, (void **) &change), "the sound settings");
    std::wstring id(known, known + strlen(known));
    if (id.empty()) {
        IMMDeviceEnumerator *all = nullptr;
        IMMDevice *card = nullptr;
        LPWSTR is = nullptr;
        must(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL, __uuidof(IMMDeviceEnumerator), (void **) &all), "the sound system");
        must(all->GetDefaultAudioEndpoint(eRender, eMultimedia, &card), "the sound card");
        must(card->GetId(&is), "its name");
        id = is;
    }
    if (!strcmp(what, "device")) {
        must(change->set_visible(id.c_str(), *known ? 1 : 0), "to switch it");
    } else {
        WAVEFORMATEXTENSIBLE card = {}, mix = {};
        for (WAVEFORMATEXTENSIBLE *w : { &card, &mix }) {
            const WORD bits = w == &mix ? 32 : 16;
            w->Format = { WAVE_FORMAT_EXTENSIBLE, 2, *known ? 48000u : 44100u, 0, (WORD) (bits / 4), bits, 22 };
            w->Format.nAvgBytesPerSec = w->Format.nSamplesPerSec * w->Format.nBlockAlign;
            w->Samples.wValidBitsPerSample = bits;
            w->dwChannelMask = SPEAKER_FRONT_LEFT | SPEAKER_FRONT_RIGHT;
            w->SubFormat = { w == &mix ? 3u : 1u, 0, 0x10, { 0x80, 0, 0, 0xaa, 0, 0x38, 0x9b, 0x71 } };
        }
        must(change->set_format(id.c_str(), &card.Format, &mix.Format), "to set its rate");
    }
    printf("%s %s %ls\n", what, *known ? "back" : "changed", id.c_str());
    return 0;
}

int main(int argc, char **argv)
{
    if (argc > 1 && (!strcmp(argv[1], "device") || !strcmp(argv[1], "rate"))) {
        must(CoInitializeEx(nullptr, COINIT_MULTITHREADED), "COM");
        return settings(argv[1], argc > 2 ? argv[2] : "");
    }
    if (argc < 3) {
        return 1;
    }
    const double seconds = atof(argv[1]);
    FILE *f = fopen(argv[2], "wb");
    IMMDeviceEnumerator *all = nullptr;
    IMMDevice *card = nullptr;
    must(CoInitializeEx(nullptr, COINIT_MULTITHREADED), "COM");
    must(CoCreateInstance(__uuidof(MMDeviceEnumerator), nullptr, CLSCTX_ALL, __uuidof(IMMDeviceEnumerator), (void **) &all), "the sound system");
    must(all->GetDefaultAudioEndpoint(eRender, eMultimedia, &card), "the sound card");

    /* one that plays a tone: without anybody who plays, there is nothing to listen to either, and time stands still */
    IAudioClient *play = nullptr, *take = nullptr;
    IAudioRenderClient *quiet = nullptr;
    IAudioCaptureClient *heard = nullptr;
    WAVEFORMATEX *is = nullptr;
    UINT32 size = 0;
    must(card->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void **) &play), "a client");
    must(play->GetMixFormat(&is), "the format");
    if (is->wBitsPerSample != 32) {
        printf("cannot listen: %d bits\n", is->wBitsPerSample);
        return 1;
    }
    must(play->Initialize(AUDCLNT_SHAREMODE_SHARED, 0, 10000000, 0, is, nullptr), "to play a tone");
    must(play->GetBufferSize(&size), "its buffer");
    must(play->GetService(__uuidof(IAudioRenderClient), (void **) &quiet), "its service");
    must(card->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void **) &take), "a second client");
    must(take->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, 20000000, 0, is, nullptr), "to listen");
    must(take->GetService(__uuidof(IAudioCaptureClient), (void **) &heard), "what is heard");
    must(play->Start(), "the tone");
    must(take->Start(), "listening");

    const int rate = (int) is->nSamplesPerSec, channels = is->nChannels;
    const size_t wanted = (size_t) (seconds * rate);
    size_t got = 0;
    unsigned holes = 0;
    std::vector<float> two;
    unsigned long long tone = 0;
    const ULONGLONG begun = GetTickCount64();
    while (got < wanted && GetTickCount64() - begun < seconds * 1000 + 5000) {
        UINT32 waiting = 0, n = 0;
        BYTE *b = nullptr;
        if (SUCCEEDED(play->GetCurrentPadding(&waiting)) && size > waiting && SUCCEEDED(quiet->GetBuffer(size - waiting, &b))) {
            float *to = (float *) b;
            for (UINT32 i = 0; i < size - waiting; i++, tone++) {
                const float v = (float) (0.0004 * std::sin(2 * 3.14159265358979323846 * std::fmod(0.43 * (double) tone, 1)));
                for (int c = 0; c < channels; c++) {
                    *to++ = v;
                }
            }
            quiet->ReleaseBuffer(size - waiting, 0);
        }
        DWORD flags = 0;
        while (heard->GetBuffer(&b, &n, &flags, nullptr, nullptr) == S_OK) {
            two.assign((size_t) n * 2, 0);
            if (!(flags & AUDCLNT_BUFFERFLAGS_SILENT)) {
                for (UINT32 i = 0; i < n; i++) {
                    memcpy(&two[i * 2], b + (size_t) i * channels * 4, channels > 1 ? 8 : 4);
                }
            }
            holes += got && (flags & AUDCLNT_BUFFERFLAGS_DATA_DISCONTINUITY);
            fwrite(two.data(), 8, n, f);
            got += n;
            heard->ReleaseBuffer(n);
        }
        Sleep(10);
    }
    fclose(f);
    printf("heard %.2f s, %d Hz, %d channels, %u holes in what it got\n", (double) got / rate, rate, channels, holes);
    return 0;
}
