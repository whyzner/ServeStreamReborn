#pragma once
/*
 * When to open a broadcast again after its connection broke off. At first at
 * once and then every second: some seconds of sound are left to play, and an
 * HLS list still holds what was sent a moment ago. Later less often, and after
 * an hour not at all, as in the recorder of the Android app.
 */
#include <algorithm>
#include <cstdint>

namespace ss {

class Retry {
public:
    static const int64_t GIVE_UP = 60 * 60 * 1000LL;
    /* A connection that held this long was a good one: the next break starts from the beginning. */
    static const int64_t GOOD = 30 * 1000LL;

    /* How many milliseconds to wait before the next try, or -1 to give up. */
    int64_t next()
    {
        if (spent_ >= GIVE_UP) {
            return -1;
        }
        if (tries_++ == 0) {
            return 0;
        }
        return spent_ < 30 * 1000 ? 1000 : spent_ < 60 * 1000 ? 3000 : spent_ < 5 * 60 * 1000 ? 10000 : 30000;
    }

    /* How long the wait and the try took. One try takes no longer than a minute; the rest is the PC having slept. */
    void spent(int64_t ms) { spent_ += std::min<int64_t>(ms, 60 * 1000); }

    /* How long a connection held until it broke off. */
    void held(int64_t ms)
    {
        if (ms >= GOOD) {
            *this = Retry();
        }
    }

    /* The network came back, or the PC woke up: as after the first break. */
    void hurry() { *this = Retry(); }

    int tries() const { return tries_; }

private:
    int tries_ = 0;
    int64_t spent_ = 0;
};

} // namespace ss
