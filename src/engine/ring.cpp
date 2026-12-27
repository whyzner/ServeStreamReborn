#include "ring.h"

#include <algorithm>
#include <cstring>

namespace ss {

void Ring::reset(int rate)
{
    std::lock_guard<std::mutex> lock(mutex_);
    rate_ = rate;
    size_ = rate / 2;
    pcm_.assign(size_ * 2, 0);
    start_ = count_ = remains_ = 0;
    fade_ = std::max(rate / 125, 1); /* 8 ms */
    gain_ = 0;
}

size_t Ring::write(const float *pcm, size_t frames, int64_t end_at, int rate, unsigned run)
{
    std::lock_guard<std::mutex> lock(mutex_);
    if (rate != rate_ || run != run_) {
        return frames;
    }
    const size_t n = std::min(frames, size_ - count_);
    for (size_t done = 0; done < n;) {
        const size_t to = (start_ + count_) % size_, part = std::min(n - done, size_ - to);
        memcpy(&pcm_[to * 2], pcm + done * 2, part * 2 * sizeof(float));
        done += part;
        count_ += part;
    }
    if (n) {
        end_at_ = end_at - (int64_t) (frames - n) * 1000000 / rate_;
    }
    return n;
}

size_t Ring::read(float *out, size_t frames)
{
    std::lock_guard<std::mutex> lock(mutex_);
    size_t done = 0;
    if (size_ && !hold_ && gain_ == fade_ && count_ > frames + fade_) {
        while (done < frames) { /* the usual case */
            const size_t part = std::min(frames - done, size_ - start_);
            memcpy(out + done * 2, &pcm_[start_ * 2], part * 2 * sizeof(float));
            start_ = (start_ + part) % size_;
            count_ -= part;
            done += part;
        }
        remains_ -= std::min(remains_, done);
        return done;
    }
    for (; done < frames; done++) {
        /* what is left must last for the way down */
        const bool down = hold_ || count_ <= (size_t) gain_ || (gain_ == 0 && count_ < (size_t) fade_ * 2);
        if (down && gain_ == 0) {
            break;
        }
        gain_ = down ? gain_ - 1 : std::min(gain_ + 1, fade_);
        if (count_ == 0) {
            gain_ = 0;
            break;
        }
        const float g = (float) gain_ / fade_;
        out[done * 2] = pcm_[start_ * 2] * g;
        out[done * 2 + 1] = pcm_[start_ * 2 + 1] * g;
        start_ = (start_ + 1) % size_;
        count_--;
        remains_ -= remains_ > 0;
    }
    memset(out + done * 2, 0, (frames - done) * 2 * sizeof(float));
    return done;
}

void Ring::cut()
{
    std::lock_guard<std::mutex> lock(mutex_);
    shorten();
}

void Ring::next(unsigned run)
{
    std::lock_guard<std::mutex> lock(mutex_);
    shorten();
    run_ = run;
}

void Ring::silenced()
{
    std::lock_guard<std::mutex> lock(mutex_);
    if (remains_) {
        start_ = (start_ + remains_) % size_;
        count_ -= remains_;
        remains_ = 0;
    }
    gain_ = 0;
}

void Ring::shorten()
{
    const size_t left = std::min(count_, (size_t) gain_);
    if (rate_ && left < count_) {
        end_at_ -= (int64_t) (count_ - left) * 1000000 / rate_;
    }
    count_ = remains_ = left;
}

void Ring::hold(bool on)
{
    std::lock_guard<std::mutex> lock(mutex_);
    hold_ = on;
}

size_t Ring::frames() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return count_;
}

size_t Ring::room() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return size_ - count_;
}

int Ring::rate() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return rate_;
}

bool Ring::silent() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return gain_ == 0;
}

int64_t Ring::at() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return rate_ ? end_at_ - (int64_t) count_ * 1000000 / rate_ : 0;
}

} // namespace ss
