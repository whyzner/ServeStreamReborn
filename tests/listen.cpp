/*
 * Writes down what the sound card of Windows is given to play, for the tests:
 *
 *   listen.exe <seconds> <out.f32>
 *
 * Stereo floats, as many a second as the card takes (it says so). Where nobody plays anything there are
 * zeros, so that a place in the file is a moment in time.
 */
#include <windows.h>

#include <audioclient.h>
#include <mmdeviceapi.h>

#include <algorithm>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <vector>

static void must(HRESULT h, const char *what)
{
    if (FAILED(h)) {
        printf("cannot listen: %s 0x%08lx\n", what, (unsigned long) h);
        exit(1);
    }
}

int main(int argc, char **argv)
{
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

    /* one that plays silence: without anybody who plays, there is nothing to listen to either, and time stands still */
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
    must(play->Initialize(AUDCLNT_SHAREMODE_SHARED, 0, 10000000, 0, is, nullptr), "to play silence");
    must(play->GetBufferSize(&size), "its buffer");
    must(play->GetService(__uuidof(IAudioRenderClient), (void **) &quiet), "its service");
    must(card->Activate(__uuidof(IAudioClient), CLSCTX_ALL, nullptr, (void **) &take), "a second client");
    must(take->Initialize(AUDCLNT_SHAREMODE_SHARED, AUDCLNT_STREAMFLAGS_LOOPBACK, 20000000, 0, is, nullptr), "to listen");
    must(take->GetService(__uuidof(IAudioCaptureClient), (void **) &heard), "what is heard");
    must(play->Start(), "silence");
    must(take->Start(), "listening");

    const int rate = (int) is->nSamplesPerSec, channels = is->nChannels;
    const size_t wanted = (size_t) (seconds * rate);
    size_t got = 0;
    unsigned holes = 0;
    std::vector<float> two;
    const ULONGLONG begun = GetTickCount64();
    while (got < wanted && GetTickCount64() - begun < seconds * 1000 + 5000) {
        UINT32 waiting = 0, n = 0;
        BYTE *b = nullptr;
        if (SUCCEEDED(play->GetCurrentPadding(&waiting)) && size > waiting && SUCCEEDED(quiet->GetBuffer(size - waiting, &b))) {
            quiet->ReleaseBuffer(size - waiting, AUDCLNT_BUFFERFLAGS_SILENT);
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
