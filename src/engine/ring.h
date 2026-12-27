#pragma once
/*
 * Decoded sound on its way to the sound card: stereo, half a second of it.
 *
 * Whatever happens on the writing side, the reading side never clicks: sound
 * that starts, stops or runs out does so with a short fade.
 */
#include <cstddef>
#include <cstdint>
#include <mutex>
#include <vector>

namespace ss {

class Ring {
public:
    /* Empty, for this many frames a second. */
    void reset(int rate);

    /*
     * As many frames as there is room for. end_at: where the last frame that was
     * offered belongs in the stream. Sound made for another rate is dropped (the
     * device changed while it was decoded), and so is that of another run.
     */
    size_t write(const float *pcm, size_t frames, int64_t end_at, int rate, unsigned run);

    /* Always gives this many frames, silence where there are none. Returns how many were sound. */
    size_t read(float *pcm, size_t frames);

    /* Drops what is there, but for the few frames it fades out with. */
    void cut();

    /* The sound comes from elsewhere from now on: cuts, and takes only what belongs to this run. */
    void next(unsigned run);

    /* The device fell silent by itself, in the middle of the sound: nothing is left to fade out. */
    void silenced();

    /* Fades out and keeps the rest, until it is let go. */
    void hold(bool on);

    size_t frames() const;
    size_t room() const;
    int rate() const;
    bool silent() const;   /* faded out: nothing can be heard */
    int64_t at() const;    /* where in the stream the next frame that is read belongs */

private:
    void shorten(); /* with the lock held */

    mutable std::mutex mutex_;
    std::vector<float> pcm_;
    int rate_ = 0;
    size_t size_ = 0, start_ = 0, count_ = 0;
    size_t remains_ = 0; /* of these: from before the last cut */
    unsigned run_ = 0;
    int fade_ = 1;       /* frames from silence to full sound */
    int gain_ = 0;       /* of fade_ */
    bool hold_ = false;
    int64_t end_at_ = 0;
};

} // namespace ss
