#pragma once
/*
 * The player: one station at a time, from its address to the sound card.
 *
 *   Session (receives)  ->  Decoder  ->  Ring  ->  Output (the sound card)
 *        packets          this thread     sound        its own thread
 *
 * Every function returns at once, whatever the network does. Changes are told
 * through on_change(), from any thread.
 */
#include "bell.h"
#include "output.h"
#include "ring.h"
#include "session.h"

#include <atomic>
#include <functional>
#include <memory>
#include <mutex>
#include <string>
#include <thread>

namespace ss {

enum class Phase {
    Stopped,
    Connecting,   /* nothing was heard yet */
    Buffering,    /* it ran out of sound, and collects some */
    Reconnecting, /* the connection is gone, and so is what was left to play */
    Playing,
    Paused,
    Ended,        /* a file that was played to its end */
    Failed
};

const char *name_of(Phase p);

struct Status {
    Phase phase = Phase::Stopped;
    Trouble trouble = Trouble::None; /* why it failed, or why the last try did */
    int tries = 0;
    bool live = true;
    bool device = true;              /* false: there is nothing that makes sound */
    bool certificate_failed = false; /* the server could not prove who it is */
    std::string title;
    std::string codec;
    int kbps = 0;
    int64_t position = 0;            /* in microseconds: in a file, or how long a broadcast was heard */
    int64_t length = 0;
    int64_t ahead = 0;               /* received and not heard yet */
    int64_t missed = 0;
    int breaks = 0;
    float level = 0;                 /* how loud it is now, 0 to 1 */
};

class Player : private Source {
public:
    explicit Player(std::unique_ptr<Output> output);
    ~Player() override;

    void play(const std::string &address);
    void stop();
    void pause();
    void resume();
    void seek(int64_t to_us);       /* in a file */
    void set_volume(float volume);  /* 0 to 1, as the slider shows it */

    /*
     * The network came back, or the PC woke up: do not wait for the next try.
     * reopen: the old connection cannot be alive any more, however it looks.
     */
    void hurry(bool reopen);

    Status status() const;
    void on_change(std::function<void()> tell);

private:
    void opened(int rate) override;
    void lost() override;
    bool wanted() override;
    void pull(float *pcm, size_t frames, int64_t delay_us) override;

    void feed();
    void publish();
    Status look() const; /* with the lock held */

    const std::shared_ptr<Bell> bell_ = std::make_shared<Bell>();
    Ring ring_;
    std::unique_ptr<Output> output_;
    std::thread feeder_;
    std::atomic<bool> quit_{ false };

    mutable std::mutex mutex_;
    std::string address_;
    std::shared_ptr<Session> session_;
    bool paused_ = false;
    bool resumed_ = false;
    int64_t paused_at_ = 0;
    int64_t ahead_at_pause_ = 0;
    bool sounding_ = false;  /* sound is on its way to the device */
    bool heard_any_ = false; /* of this session */
    int rate_ = 0;           /* of the device; 0: there was none yet */
    bool device_ = true;
    std::string title_;
    std::function<void()> tell_;
    Status told_;

    std::atomic<float> volume_{ 1 };
    float gain_ = 1;                  /* of the output's thread: follows the volume without steps */
    std::atomic<float> level_{ 0 };
    std::atomic<int64_t> heard_us_{ 0 };
    std::atomic<int64_t> delay_us_{ 0 };
};

} // namespace ss
