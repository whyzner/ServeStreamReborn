#include "session.h"

#include "base.h"
#include "timeline.h"

#include <thread>
#include <vector>

namespace ss {

/* How much is received ahead of what is played, before the station has to wait. */
static const int64_t AHEAD_LIVE = 180 * 1000000LL;
static const int64_t AHEAD_FILE = 30 * 1000000LL;
static const int64_t AHEAD_BYTES = 24 * 1024 * 1024;

static std::mutex g_mutex;
static std::condition_variable g_gone;
static int g_running;

std::shared_ptr<Session> Session::start(const std::string &address, std::shared_ptr<Bell> bell)
{
    std::shared_ptr<Session> s(new Session(address, std::move(bell)));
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
        items_.clear();
        played_ = 0;
        bytes_ = 0;
    }
    changed_.notify_all();
}

int64_t Session::ahead() const
{
    if (played_ >= items_.size()) {
        return 0;
    }
    const int64_t t = items_.back().at + items_.back().length - items_[played_].at;
    return t > 0 ? t : (int64_t) (items_.size() - played_) * 20000; /* a stream that does not say how long its packets last */
}

Session::State Session::state() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    State s = state_;
    s.ahead = ahead();
    return s;
}

bool Session::take(Item &item)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (played_ >= items_.size()) {
            return false;
        }
        Item &next = items_[played_];
        if (keep_ > 0) {
            item = Item();
            item.packet = av_packet_clone(next.packet);
            item.format = next.format;
            item.title = next.title;
            item.at = next.at;
            item.length = next.length;
            item.follows = next.follows;
            item.turn = next.turn;
            played_++;
            while (played_ > 1 && item.at - items_.front().at > keep_) {
                bytes_ -= items_.front().packet->size;
                items_.pop_front();
                played_--;
            }
        } else {
            bytes_ -= next.packet->size;
            item = std::move(next);
            items_.pop_front();
        }
    }
    changed_.notify_all(); /* there is room again */
    return true;
}

void Session::drop_remains(int64_t shorter_than)
{
    std::lock_guard<std::mutex> lock(mutex_);
    size_t to = played_;
    for (size_t i = played_ + 1; i < items_.size() && items_[i].at - items_[played_].at < shorter_than; i++) {
        if (!items_[i].follows) {
            to = i;
        }
    }
    while (played_ < to) {
        if (keep_ > 0) {
            played_++;
        } else {
            bytes_ -= items_.front().packet->size;
            items_.pop_front();
            to--;
        }
    }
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
        items_.clear();
        played_ = 0;
        bytes_ = 0;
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
        while (played_ < items_.size() && ahead() > leave) {
            if (keep_ > 0) {
                played_++;
            } else {
                bytes_ -= items_.front().packet->size;
                items_.pop_front();
            }
        }
        if (played_ < items_.size()) {
            items_[played_].follows = false;
        }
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
    unsigned turn = 0;
    const int64_t since = now_us(), before = line.end();
    int r = 0;
    bool live;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        live = state_.live;
        turn = turn_;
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
        Item item;
        item.packet = av_packet_alloc();
        if (!item.packet) {
            return;
        }
        av_packet_move_ref(item.packet, p);
        item.format = format;
        item.title = title;
        item.at = spot.at;
        item.length = spot.length;
        item.follows = spot.follows;
        item.turn = turn;
        if (!spot.follows) {
            log("something is missing here: %s%.2f s", spot.missing < 0 ? "not known how much, " : "", spot.missing < 0 ? 0.0 : spot.missing / 1e6);
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (stop_ || turn != turn_) {
                return; /* somebody went elsewhere in the meantime */
            }
            state_.begun = true;
            state_.missed += spot.missing > 0 ? spot.missing : 0;
            bytes_ += item.packet->size;
            items_.push_back(std::move(item));
        }
        bell_->ring();
    };

    while (packet && waiting) {
        int64_t to = -1;
        {
            std::unique_lock<std::mutex> lock(mutex_);
            /* enough is here: let the station wait, or the file */
            changed_.wait(lock, [&] {
                return give_up_ || seek_to_ >= 0 || (r >= 0 && ahead() < (live ? AHEAD_LIVE : AHEAD_FILE) && bytes_ < AHEAD_BYTES);
            });
            if (give_up_) {
                break;
            }
            if (seek_to_ >= 0) {
                to = seek_to_;
                seek_to_ = -1;
                turn = turn_;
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
            for (AVPacket *&p : doubtful) { /* so many are no junk */
                deliver(p);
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
            trouble = connection.open(address_, line.begun() ? line.away(now_us()) : -1);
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
                state_.breaks++;
            }
        }
        first = false;

        std::unique_lock<std::mutex> lock(mutex_);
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
