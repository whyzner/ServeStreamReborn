#pragma once
/*
 * One station being listened to: receives it on a thread of its own, opens it
 * again whenever the connection breaks off, and keeps what came until it is
 * played.
 *
 * What is received and what is played are apart from each other: the packets
 * wait here as they came from the station, not as decoded sound. That is what
 * a time shift needs, which only has to keep them longer (see keep_).
 */
#include "bell.h"
#include "connection.h"
#include "retry.h"

#include <atomic>
#include <condition_variable>
#include <deque>
#include <memory>
#include <mutex>
#include <string>

namespace ss {

/* A packet on its way from the station to the decoder. */
struct Item {
    AVPacket *packet = nullptr;
    std::shared_ptr<const Format> format;
    std::shared_ptr<const std::string> title; /* what was on when it came */
    int64_t at = 0;
    int64_t length = 0;
    bool follows = true;  /* false: something is missing before it */
    unsigned turn = 0;    /* counts the jumps to another place in a file */

    Item() = default;
    Item(Item &&o) noexcept { *this = std::move(o); }
    Item &operator=(Item &&o) noexcept
    {
        if (this != &o) {
            av_packet_free(&packet);
            packet = o.packet;
            o.packet = nullptr;
            format = std::move(o.format);
            title = std::move(o.title);
            at = o.at;
            length = o.length;
            follows = o.follows;
            turn = o.turn;
        }
        return *this;
    }
    ~Item() { av_packet_free(&packet); }
};

class Session {
public:
    enum Link { Connecting, Connected, Waiting /* for the next try */, Over /* the end of a file */, Failed };

    struct State {
        Link link = Connecting;
        Trouble trouble = Trouble::None; /* why the last try failed */
        int tries = 0;                   /* since it last worked */
        bool begun = false;              /* something came already */
        bool live = true;
        bool certificate_failed = false;
        int64_t length = 0;
        int64_t ahead = 0;               /* received and not played yet */
        int64_t missed = 0;              /* what was lost in breaks, as far as it is known */
        int breaks = 0;
        std::shared_ptr<const Format> format;
    };

    /* Starts receiving. The bell rings whenever something changes. */
    static std::shared_ptr<Session> start(const std::string &address, std::shared_ptr<Bell> bell);

    /* Ends it. Returns at once; the thread goes when the network lets it. */
    void stop();

    /* The next packet to play; false when there is none now. */
    bool take(Item &item);

    /*
     * After a silence: a moment of sound from before the break, with something
     * missing behind it, would only be a blip. Drops it when it is that short.
     */
    void drop_remains(int64_t shorter_than_us);
    State state() const;

    /* The network came back or the PC woke up: do not wait, and do not trust the old connection. */
    void hurry(bool reopen);

    /* A file: go on from there. A broadcast: leave out all but the newest (as much as is left ahead). */
    void seek(int64_t to_us);
    void skip_to_live(int64_t leave_ahead_us);

    /* How many threads are still at work, of all sessions; waits for them to end, but not for long. */
    static bool all_gone(int wait_ms);

    ~Session();

private:
    Session(const std::string &address, std::shared_ptr<Bell> bell) : address_(address), bell_(std::move(bell)) {}
    void run();
    void receive(Connection &connection, class Timeline &line);
    bool wait(std::unique_lock<std::mutex> &lock, int64_t ms);
    int64_t ahead() const; /* with the lock held */

    const std::string address_;
    const std::shared_ptr<Bell> bell_;
    std::atomic<bool> stop_{ false };   /* the whole session */
    std::atomic<bool> reopen_{ false }; /* only this connection */
    std::atomic<bool> give_up_{ false }; /* either: what a connection watches */

    mutable std::mutex mutex_;
    std::condition_variable changed_;
    std::deque<Item> items_;
    size_t played_ = 0;    /* items at the front that were played already */
    int64_t keep_ = 0;     /* how long those are kept, for a time shift */
    int64_t bytes_ = 0;
    State state_;
    Retry retry_;
    bool hurry_ = false;
    int64_t seek_to_ = -1;
    unsigned turn_ = 0;
};

} // namespace ss
