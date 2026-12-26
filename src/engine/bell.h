#pragma once
/* Wakes one thread that waits for any of several things; a ring that nobody waited for is not lost. */
#include <chrono>
#include <condition_variable>
#include <mutex>

namespace ss {

class Bell {
public:
    void ring()
    {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            rung_ = true;
        }
        rings_.notify_one();
    }

    /* Until it rings, but no longer than this. */
    void wait(int ms)
    {
        std::unique_lock<std::mutex> lock(mutex_);
        rings_.wait_for(lock, std::chrono::milliseconds(ms), [this] { return rung_; });
        rung_ = false;
    }

private:
    std::mutex mutex_;
    std::condition_variable rings_;
    bool rung_ = false;
};

} // namespace ss
