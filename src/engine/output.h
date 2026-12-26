#pragma once
/* Where the sound goes: the sound card of Windows, or a file for the tests. */
#include <cstddef>
#include <cstdint>
#include <memory>

namespace ss {

/* What an output plays. Its thread calls these. */
class Source {
public:
    virtual ~Source() = default;

    /* A device is there and takes this many frames a second; it may be another one than before. */
    virtual void opened(int rate) = 0;
    /* There is none, or it was taken away. */
    virtual void lost() = 0;
    /* Whether there is something to play, or will be soon. Otherwise the device is let go. */
    virtual bool wanted() = 0;
    /* The next frames, two floats each. delay: how long it takes until the first of them is heard. */
    virtual void pull(float *pcm, size_t frames, int64_t delay_us) = 0;
};

class Output {
public:
    virtual ~Output() = default; /* stops, and waits for its thread */
    virtual void start(Source *source) = 0;
    virtual void wake() = 0;     /* there is something to play */
};

#ifdef _WIN32
std::unique_ptr<Output> make_wasapi_output();
#endif

} // namespace ss
