#pragma once
/*
 * One station being listened to: receives it on a thread of its own, opens it
 * again whenever the connection breaks off, and keeps what came until it is
 * played, or longer.
 *
 * What is received and what is played are apart from each other. The packets
 * wait here as they came from the station, not as decoded sound, and the place
 * that is played may be anywhere among them: that is the time shift.
 *
 *     oldest ........ played ................ newest   (the shelf)
 *                       |<------ ahead ------>|
 *     |<-- most -->|<------- shift ------->|<- usual ->| the broadcast itself
 */
#include "bell.h"
#include "connection.h"
#include "retry.h"
#include "shelf.h"

#include <atomic>
#include <condition_variable>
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
    bool follows = true; /* false: something is missing before it */
    unsigned turn = 0;   /* counts the jumps to another place */

    Item() = default;
    Item(const Item &) = delete;
    Item &operator=(const Item &) = delete;
    ~Item() { av_packet_free(&packet); }
};

class Session {
public:
    enum Link {
        Connecting,
        Connected,
        Waiting, /* for the next try */
        Resting, /* paused for long: all that may be kept is there, and nothing more is received */
        Over,    /* the end of a file */
        Failed
    };

    struct State {
        Link link = Connecting;
        Trouble trouble = Trouble::None; /* why the last try failed */
        int tries = 0;                   /* since it last worked */
        bool begun = false;              /* something came already */
        bool live = true;
        bool certificate_failed = false;
        int64_t length = 0;              /* of a file */
        int64_t ahead = 0;               /* received and not played yet */
        int64_t behind = 0;              /* how far the next packet to play is behind the broadcast itself, */
        int64_t usual = 0;               /* and how far that is for one who hears it as it comes */
        bool at_live = false;            /* he does: when more came just now, `usual` follows with the next packet that is played */
        int64_t most = 0;                /* how far back one could go now, counted from there */
        int64_t missed = 0;              /* what was lost in breaks, as far as it is known */
        int breaks = 0;
        std::shared_ptr<const Format> format;
    };

    /*
     * Starts receiving. The bell rings whenever something changes.
     * found: where the address leads, if that is known already; a token in it may run out, so it is good for the first time only.
     * window: how much of a broadcast is kept for a time shift, 0 for none, and in how many bytes at most.
     */
    static std::shared_ptr<Session> start(const std::string &address, const std::string &found, std::shared_ptr<Bell> bell,
            int64_t window_us, int64_t window_bytes);

    /* Ends it. Returns at once; the thread goes when the network lets it. */
    void stop();

    /* The next packet to play; false when there is none now. unheard: how much of what was taken before is still on its way. */
    bool take(Item &item, int64_t unheard_us);

    /*
     * After a silence: a moment of sound from before the break, with something
     * missing behind it, would only be a blip. Drops it when it is that short.
     */
    void drop_remains(int64_t shorter_than_us);
    State state() const;

    /* Changes with every jump to another place: what was taken before it is not wanted any more. */
    unsigned turn() const { return turn_; }

    /* The network came back or the PC woke up: do not wait, and do not trust the old connection. */
    void hurry(bool reopen);

    /* A file: go on from there. */
    void seek(int64_t to_us);

    /* A broadcast without a time shift: leave out all but the newest (as much as is left ahead). */
    void skip_to_live(int64_t leave_ahead_us);

    /* A broadcast that is kept: go on this far behind it, or as far as there is something. 0: back to live. */
    void shift_to(int64_t shift_us);

    /* It was paused, or ran dry: from now on he may be behind. */
    void fell_behind();
    void set_window(int64_t window_us, int64_t window_bytes);

    /* How many threads are still at work, of all sessions; waits for them to end, but not for long. */
    static bool all_gone(int wait_ms);

    ~Session();

private:
    Session(const std::string &address, const std::string &found, std::shared_ptr<Bell> bell)
        : address_(address), found_(found), bell_(std::move(bell)) {}
    void run();
    void receive(Connection &connection, class Timeline &line);
    bool wait(std::unique_lock<std::mutex> &lock, int64_t ms);

    /* with the lock held: */
    int64_t ahead() const;
    int64_t behind(int64_t now) const;
    bool has_room() const;
    void tidy();

    const std::string address_, found_;
    const std::shared_ptr<Bell> bell_;
    std::atomic<bool> stop_{ false };    /* the whole session */
    std::atomic<bool> reopen_{ false };  /* only this connection */
    std::atomic<bool> give_up_{ false }; /* either: what a connection watches */

    mutable std::mutex mutex_;
    std::condition_variable changed_;
    Shelf shelf_;
    size_t played_ = 0;        /* the entry that is played next; those before it are kept for a time shift */
    int64_t window_ = 0, window_bytes_ = 0;
    int64_t taken_ = 0;        /* where the next packet to play belongs */
    int64_t edge_ = 0;         /* where the broadcast was, */
    int64_t edge_at_ = 0;      /* and when that was; it goes on with the clock */
    int64_t usual_ = 0;        /* how far behind that a listener is who hears it as it comes */
    int64_t settled_at_ = -1;  /* until then that is being found out; -1: nothing was played yet */
    bool at_live_ = true;      /* he hears it as it comes: never paused and never went back, or came back to live */
    State state_;
    Retry retry_;
    bool hurry_ = false;
    int64_t seek_to_ = -1;
    unsigned seeks_ = 0;       /* in a file: what was on its way when he went elsewhere is not wanted any more */
    std::atomic<unsigned> turn_{ 0 };
};

} // namespace ss
