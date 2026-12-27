#include "session.h"

#include "base.h"
#include "timeline.h"

#include <algorithm>
#include <cstring>
#include <thread>
#include <vector>

namespace ss {

/* How much is received ahead of what is played, before the station has to wait. */
static const int64_t AHEAD_LIVE = 180 * 1000000LL;
static const int64_t AHEAD_FILE = 30 * 1000000LL;
static const int64_t AHEAD_BYTES = 24 * 1024 * 1024;

/* HLS comes in pieces: it takes some of them until it shows how far behind the broadcast one usually is. */
static const int64_t SETTLE = 30 * 1000000LL;

/* Later, by how much the station has to turn out to be further on, to be more than an odd packet. */
static const int64_t LEAP = 1000000;

/* A station that has to wait for a listener who paused is let go after this long. */
static const int REST = 60;

static std::mutex g_mutex;
static std::condition_variable &g_gone = *new std::condition_variable; /* never destroyed, as in connection.cpp */
static int g_running;

std::shared_ptr<Session> Session::start(const std::string &address, const std::string &found, std::shared_ptr<Bell> bell,
        int64_t window, int64_t window_bytes)
{
    std::shared_ptr<Session> s(new Session(address, found, std::move(bell)));
    s->window_ = window;
    s->window_bytes_ = window_bytes;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        g_running++;
    }
    std::thread([s] {
        s->run();
        std::lock_guard<std::mutex> lock(g_mutex);
        g_running--;
        g_gone.notify_all();
    }).detach();
    return s;
}

bool Session::all_gone(int wait_ms)
{
    std::unique_lock<std::mutex> lock(g_mutex);
    return g_gone.wait_for(lock, std::chrono::milliseconds(wait_ms), [] { return g_running == 0; });
}

Session::~Session() = default;

void Session::stop()
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        stop_ = true;
        give_up_ = true;
        shelf_.clear();
        played_ = 0;
    }
    changed_.notify_all();
}

int64_t Session::ahead() const
{
    if (played_ >= shelf_.count()) {
        return 0;
    }
    const int64_t t = shelf_.back().at + shelf_.back().length - shelf_[played_].at;
    return t > 0 ? t : (int64_t) (shelf_.count() - played_) * 20000; /* a stream that does not say how long its packets last */
}

/* How far the place that is played is behind the broadcast itself. */
int64_t Session::behind(int64_t now) const
{
    return edge_ + (now - edge_at_) - (played_ < shelf_.count() ? shelf_[played_].at : taken_);
}

bool Session::has_room() const
{
    if (!state_.live) {
        return ahead() < AHEAD_FILE && shelf_.bytes() < AHEAD_BYTES;
    }
    if (window_ <= 0) {
        return ahead() < AHEAD_LIVE && shelf_.bytes() < AHEAD_BYTES;
    }
    return ahead() < window_ + usual_ && (shelf_.bytes() < window_bytes_ || played_ > 0);
}

/* Lets go what was played, as far as it is not kept. */
void Session::tidy()
{
    const bool keep = window_ > 0 && state_.live;
    while (played_ > 0 && (!keep || shelf_.back().at - shelf_[0].at > window_ + usual_ || shelf_.bytes() > window_bytes_)) {
        shelf_.pop_front();
        played_--;
    }
}

Session::State Session::state() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    State s = state_;
    s.ahead = ahead();
    if (window_ > 0 && s.live && settled_at_ >= 0 && !shelf_.empty()) {
        const int64_t now = now_us();
        s.behind = behind(now);
        s.usual = usual_;
        s.at_live = at_live_ || now < settled_at_;
        s.most = std::max<int64_t>(edge_ + (now - edge_at_) - usual_ - shelf_[0].at, 0);
    }
    return s;
}

bool Session::take(Item &item, int64_t unheard)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (played_ >= shelf_.count()) {
            return false;
        }
        const Shelf::Entry &next = shelf_[played_];
        if (!item.packet && !(item.packet = av_packet_alloc())) {
            return false;
        }
        av_packet_unref(item.packet);
        if (av_new_packet(item.packet, (int) next.size) < 0) {
            return false;
        }
        memcpy(item.packet->data, next.data, next.size);
        item.format = next.format;
        item.title = next.title;
        item.at = next.at;
        item.length = next.length;
        item.follows = next.follows;
        item.turn = turn_;
        taken_ = next.at + next.length;
        played_++;
        if (window_ > 0) {
            const int64_t now = now_us();
            if (settled_at_ < 0) {
                settled_at_ = now + SETTLE;
            }
            const int64_t is = behind(now) + unheard;
            if (now < settled_at_ || (at_live_ && is > usual_ + LEAP)) {
                /*
                 * (Later: another server of the station answers, and its list goes further than
                 * those before. He who hears it live did not move, and still hears it live.)
                 */
                usual_ = std::max(usual_, is);
            }
        }
        tidy();
    }
    changed_.notify_all(); /* there is room again */
    return true;
}

void Session::drop_remains(int64_t shorter_than)
{
    std::lock_guard<std::mutex> lock(mutex_);
    size_t to = played_;
    for (size_t i = played_ + 1; i < shelf_.count() && shelf_[i].at - shelf_[played_].at < shorter_than; i++) {
        if (!shelf_[i].follows) {
            to = i;
        }
    }
    played_ = to;
    tidy();
}

void Session::hurry(bool reopen)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        hurry_ = true;
        if (reopen && state_.link == Connected && state_.live) {
            reopen_ = true;
            give_up_ = true;
        }
    }
    changed_.notify_all();
}

void Session::seek(int64_t to_us)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (state_.live) {
            return;
        }
        seek_to_ = to_us < 0 ? 0 : to_us;
        shelf_.clear();
        played_ = 0;
        seeks_++;
        turn_++;
        if (state_.link == Over) {
            state_.link = Connected;
        }
    }
    changed_.notify_all();
}

void Session::skip_to_live(int64_t leave)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        const size_t was = played_;
        while (played_ < shelf_.count() && ahead() > leave) {
            played_++;
        }
        if (played_ != was && played_ < shelf_.count()) {
            shelf_[played_].follows = false;
        }
        tidy();
    }
    changed_.notify_all();
}

void Session::shift_to(int64_t shift)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (window_ <= 0 || !state_.live || shelf_.empty()) {
            return;
        }
        const int64_t now = now_us();
        const int64_t to = edge_ + (now - edge_at_) - usual_ - std::max<int64_t>(shift, 0);
        played_ = shelf_.find(to);
        if (shift <= 0) {
            /* what is there may end earlier, after a break: then the last second of it */
            while (played_ > 0 && ahead() < 1000000) {
                played_--;
            }
        } else {
            settled_at_ = std::min(settled_at_, now);
        }
        /* (not when the connection is away and what is there ends long before that) */
        at_live_ = shift <= 0 && behind(now) <= usual_ + LEAP;
        turn_++;
    }
    changed_.notify_all();
}

void Session::fell_behind()
{
    std::lock_guard<std::mutex> lock(mutex_);
    if (settled_at_ >= 0) {
        settled_at_ = std::min(settled_at_, now_us());
        at_live_ = false;
    }
}

void Session::set_window(int64_t window, int64_t window_bytes)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        window_ = window;
        window_bytes_ = window_bytes;
        tidy();
    }
    changed_.notify_all();
}

/* False when there is no point in waiting on: the session ends, or somebody is in a hurry. */
bool Session::wait(std::unique_lock<std::mutex> &lock, int64_t ms)
{
    return !changed_.wait_for(lock, std::chrono::milliseconds(ms), [this] { return stop_ || hurry_; });
}

/* Everything of one connection, until it breaks off. */
void Session::receive(Connection &connection, Timeline &line)
{
    /*
     * A connection that breaks off does so in the middle of a packet, and what
     * came of it looks like a whole one. So each waits until the next has come;
     * the last one of a broadcast is dropped, the next connection brings it again.
     */
    AVPacket *packet = av_packet_alloc(), *waiting = av_packet_alloc();
    const std::shared_ptr<const Format> format = connection.format();
    std::shared_ptr<const std::string> title;
    unsigned seeks = 0;
    const int64_t since = now_us(), before = line.end();
    int r = 0;
    bool live;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        live = state_.live;
        seeks = seeks_;
    }

    std::vector<AVPacket *> doubtful; /* see Timeline::doubts() */

    auto deliver = [&](AVPacket *p) {
        const Timeline::Spot spot = line.put(p, connection.stream(), now_us());
        if (!spot.take) {
            av_packet_unref(p);
            return;
        }
        bool new_title = false;
        const std::string t = connection.title(&new_title);
        if (new_title || !title) {
            title = std::make_shared<const std::string>(t);
        }
        Shelf::Entry entry;
        entry.format = format;
        entry.title = title;
        entry.at = spot.at;
        entry.length = (int32_t) std::min<int64_t>(spot.length, 60 * 1000000);
        entry.follows = spot.follows;
        if (!spot.follows) {
            log("something is missing here: %s%.2f s", spot.missing < 0 ? "not known how much, " : "", spot.missing < 0 ? 0.0 : spot.missing / 1e6);
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (stop_ || seeks != seeks_) {
                av_packet_unref(p);
                return; /* somebody went elsewhere in the meantime */
            }
            const int64_t now = now_us();
            state_.begun = true;
            state_.missed += spot.missing > 0 ? spot.missing : 0;
            edge_ = line.edge(now);
            edge_at_ = now;
            shelf_.push(p->data, (size_t) p->size, std::move(entry));
            tidy();
        }
        av_packet_unref(p);
        bell_->ring();
    };

    while (packet && waiting) {
        int64_t to = -1;
        {
            std::unique_lock<std::mutex> lock(mutex_);
            /* enough is here: let the station wait, or the file */
            const auto go_on = [&] { return give_up_ || seek_to_ >= 0 || (r >= 0 && has_room()); };
            if (live && window_ > 0) {
                if (!changed_.wait_for(lock, std::chrono::seconds(REST), go_on)) {
                    state_.link = Resting;
                    break;
                }
            } else {
                changed_.wait(lock, go_on);
            }
            if (give_up_) {
                break;
            }
            if (seek_to_ >= 0) {
                to = seek_to_;
                seek_to_ = -1;
                seeks = seeks_;
            }
        }
        if (to >= 0) {
            r = connection.seek(to);
            log("goes to %.1f s: %s", to / 1e6, r < 0 ? "failed" : "done");
            line.jump(to);
            av_packet_unref(waiting);
        }
        if (r >= 0) {
            r = connection.read(packet);
        }
        if (r < 0 && live) {
            break;
        }
        std::swap(packet, waiting);
        if (r < 0 && !packet->size) {
            /* the end of a file: it can still be asked to go back */
            {
                std::lock_guard<std::mutex> lock(mutex_);
                if (seek_to_ < 0 && !give_up_) {
                    state_.link = Over;
                    state_.trouble = r == AVERROR_EOF ? Trouble::None : Trouble::BrokeOff;
                }
            }
            bell_->ring();
            continue;
        }

        if (!packet->size) {
            continue; /* the first one */
        }
        if (line.doubts(packet) && doubtful.size() < 8) {
            doubtful.push_back(av_packet_alloc());
            av_packet_move_ref(doubtful.back(), packet);
            continue;
        }
        if (line.doubts(packet)) {
            /* so many are no junk, but the first one may be, and nobody misses it beside a gap */
            for (size_t i = 1; i < doubtful.size(); i++) {
                deliver(doubtful[i]);
            }
        }
        for (AVPacket *&p : doubtful) {
            av_packet_free(&p);
        }
        doubtful.clear();
        deliver(packet);
    }
    av_packet_free(&packet);
    av_packet_free(&waiting);
    for (AVPacket *&p : doubtful) {
        av_packet_free(&p);
    }

    const int64_t missing = line.broke_off(), took = now_us() - since, got = line.end() - before;
    char why[128] = "closed";
    if (r < 0) {
        av_strerror(r, why, sizeof why);
    }
    log("connection over after %.1f s with %.1f s of sound: %s", took / 1e6, got / 1e6, why);

    std::lock_guard<std::mutex> lock(mutex_);
    state_.missed += missing;
    if (live && r == AVERROR_EOF && !give_up_ && !connection.is_hls() && !connection.is_radio()
            && (got > took + 60 * 1000000LL || line.same_again())) {
        /* it came faster than anyone can listen, or the same came twice: a file without its length, and this was its end */
        state_.link = Over;
        state_.trouble = Trouble::None;
        state_.live = false;
        log("that was a file");
    }
}

void Session::run()
{
    Timeline line(now_us());
    bool first = true;
    int refused = 0; /* tries that failed in a way that waiting does not cure */

    while (!stop_) {
        int64_t began = now_us();
        {
            std::lock_guard<std::mutex> lock(mutex_);
            state_.link = Connecting;
            reopen_ = false;
            give_up_ = stop_.load();
        }
        bell_->ring();
        log("%s %s", first ? "opens" : "opens again", address_.c_str());
        Trouble trouble;
        {
            Connection connection(give_up_);
            trouble = connection.open(first && !found_.empty() ? found_ : address_, line.begun() ? line.away(now_us()) : -1);
            if (stop_) {
                break;
            }
            if (trouble == Trouble::None) {
                refused = 0;
                line.connected(connection.is_hls(), now_us());
                {
                    std::lock_guard<std::mutex> lock(mutex_);
                    state_.link = Connected;
                    state_.trouble = Trouble::None;
                    state_.tries = 0;
                    state_.length = connection.length_us();
                    state_.live = state_.length <= 0;
                    state_.format = connection.format();
                    state_.certificate_failed = connection.certificate_failed();
                }
                bell_->ring();
                began = now_us();
                receive(connection, line);
                trouble = Trouble::BrokeOff;
                std::lock_guard<std::mutex> lock(mutex_);
                if (state_.link == Over || stop_) {
                    break;
                }
                retry_.held((now_us() - began) / 1000);
                state_.breaks += state_.link != Resting;
            }
        }
        first = false;

        std::unique_lock<std::mutex> lock(mutex_);
        if (state_.link == Resting) {
            log("all that is kept is there, and nobody listens: lets the station go");
            lock.unlock();
            bell_->ring();
            lock.lock();
            changed_.wait(lock, [this] { return stop_ || has_room(); });
            retry_.hurry();
        }
        if (reopen_) {
            retry_.hurry();
        }
        if (trouble != Trouble::BrokeOff && !may_pass(trouble) && !state_.begun && ++refused >= 2) {
            state_.link = Failed; /* it says no, and never said anything else */
            state_.trouble = trouble;
            break;
        }
        const int64_t ms = retry_.next();
        state_.trouble = trouble;
        state_.tries = retry_.tries();
        if (ms < 0) {
            state_.link = Failed;
            break;
        }
        if (ms > 0) {
            state_.link = Waiting;
            lock.unlock();
            bell_->ring();
            lock.lock();
            const int64_t from = now_us();
            if (!wait(lock, ms) && hurry_) {
                retry_.hurry();
            }
            retry_.spent((now_us() - from) / 1000);
        }
        hurry_ = false;
        retry_.spent(trouble == Trouble::BrokeOff ? 0 : (now_us() - began) / 1000);
    }
    log("done with %s", address_.c_str());
    bell_->ring();
}

} // namespace ss
