#pragma once
/* For a sound card that somebody else feeds: he asks for the sound when he needs it. On Android that is a thread of Java. */
#include "output.h"

namespace ss {

class PullOutput : public Output {
public:
    void start(Source *source) override { source_ = source; }
    void wake() override {}
    bool stops_at_once() const override { return true; }

    /* How many frames a second he takes. To be said before the first of them, and again when it changes. */
    void opened(int rate) { source_->opened(rate); }

    /* The next frames. False when there is nothing to play and nothing to wait for: paused, or at the end. */
    bool pull(float *pcm, size_t frames, int64_t delay_us)
    {
        source_->pull(pcm, frames, delay_us);
        return source_->wanted();
    }

    /* He threw away what he had not played yet. */
    void silenced() { source_->silenced(); }

    /*
     * How many frames are there. One who takes them faster than they are heard, because he has
     * nothing yet, should look before he pulls: else he gets silence while they are being made.
     */
    size_t ready() { return source_->ready(); }

private:
    Source *source_ = nullptr;
};

} // namespace ss
