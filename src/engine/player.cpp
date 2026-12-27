#include "player.h"

#include "base.h"
#include "decoder.h"

#include <algorithm>
#include <cmath>

namespace ss {

/* How much has to be there before the sound begins, and before it goes on after it ran out: more each time. */
static const int64_t FIRST = 1000000;
static const int64_t SHORT = 300000; /* after a jump: it is there already, or comes from a disk */
static const int64_t AGAIN = 2 * 1000000LL;
static const int64_t AGAIN_MOST = 8 * 1000000LL;
static const int64_t CALM = 5 * 60 * 1000000LL;

/* A broadcast that is paused stays connected this long: going on is immediate then. */
static const int64_t PAUSE_CONNECTED = 30 * 1000000LL;

const char *name_of(Phase p)
{
    static const char *const names[] = { "stopped", "connecting", "buffering", "reconnecting", "playing", "paused", "ended", "failed" };
    return names[(int) p];
}

Player::Player(std::unique_ptr<Output> output) : output_(std::move(output))
{
    feeder_ = std::thread([this] { feed(); });
    output_->start(this);
}

Player::~Player()
{
    on_change(nullptr);
    stop();
    output_.reset();
    quit_ = true;
    bell_->ring();
    feeder_.join();
    /* the thread of a session ends by itself (Session::all_gone); one that waits for the name of a server cannot be hurried */
}

void Player::play(const std::string &address, const std::string &found)
{
    std::shared_ptr<Session> old;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        old = session_;
        session_ = Session::start(address, found, bell_, window_, window_bytes_);
        address_ = address;
        paused_ = resumed_ = sounding_ = heard_any_ = false;
        title_.clear();
        heard_us_ = 0;
        ring_.next(++run_);
    }
    if (old) {
        old->stop();
    }
    output_->wake();
    bell_->ring();
    publish();
}

void Player::stop()
{
    std::shared_ptr<Session> old;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        old = std::move(session_);
        session_ = nullptr;
        paused_ = resumed_ = sounding_ = heard_any_ = false;
        title_.clear();
        ring_.next(++run_);
    }
    if (old) {
        old->stop();
    }
    bell_->ring();
    publish();
}

void Player::pause()
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!session_ || paused_) {
            return;
        }
        paused_ = true;
        paused_at_ = now_us();
        ahead_at_pause_ = session_->state().ahead;
        session_->fell_behind();
    }
    if (!output_->stops_at_once()) {
        ring_.hold(true);
    }
    bell_->ring();
    publish();
}

void Player::resume()
{
    std::string again;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!paused_) {
            /* after the end, or after it failed: once more */
            const Phase p = session_ ? look().phase : Phase::Stopped;
            if ((p == Phase::Ended || p == Phase::Failed) && !address_.empty()) {
                again = address_;
            }
        } else if (session_) {
            paused_ = false;
            resumed_ = true;
            if (window_ > 0) {
                ring_.hold(false); /* goes on where it was; without a time shift feed() looks for what is on the air */
            }
        } else {
            again = address_; /* the pause was long, and the station is no longer connected */
        }
    }
    if (!again.empty()) {
        play(again);
        return;
    }
    output_->wake();
    bell_->ring();
    publish();
}

void Player::seek(int64_t to_us)
{
    jump([=](Session &s) { s.seek(to_us); });
}

void Player::set_time_shift(int64_t window, int64_t window_bytes)
{
    std::shared_ptr<Session> s;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        window_ = window;
        window_bytes_ = window_bytes;
        s = session_;
    }
    if (s) {
        s->set_window(window, window_bytes);
    }
}

void Player::shift_to(int64_t shift_us)
{
    jump([=](Session &s) { s.shift_to(shift_us); });
}

/* To another place in what is playing. What was decoded before is not heard any more. */
void Player::jump(const std::function<void(Session &)> &go)
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        if (!session_) {
            return;
        }
        const unsigned was = session_->turn();
        go(*session_);
        if (session_->turn() == was) {
            return; /* there is no other place */
        }
        ring_.next(++run_);
    }
    output_->wake();
    bell_->ring();
}

void Player::set_volume(float volume)
{
    volume_ = std::min(std::max(volume, 0.f), 1.f);
}

void Player::hurry(bool reopen)
{
    std::shared_ptr<Session> s;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        s = session_;
    }
    if (s) {
        s->hurry(reopen);
    }
}

void Player::on_change(std::function<void()> tell)
{
    std::lock_guard<std::mutex> lock(mutex_);
    tell_ = std::move(tell);
}

Status Player::look() const
{
    Status s;
    s.device = device_;
    if (!session_) {
        s.phase = paused_ ? Phase::Paused : Phase::Stopped;
        s.title = title_;
        return s;
    }
    const Session::State from = session_->state();
    s.trouble = from.trouble;
    s.tries = from.tries;
    s.live = from.live;
    s.certificate_failed = from.certificate_failed;
    s.length = from.length;
    const int64_t decoded = ring_.rate() ? (int64_t) ring_.frames() * 1000000 / ring_.rate() : 0;
    s.ahead = from.ahead + decoded;
    s.missed = from.missed;
    s.breaks = from.breaks;
    s.shifts = window_ > 0 && from.live;
    s.shift = s.shifts && !from.at_live ? std::max<int64_t>(from.behind + decoded - from.usual, 0) : 0;
    s.most = s.shifts ? std::max(from.most, s.shift) : 0;
    s.receiving = from.link == Session::Connecting || from.link == Session::Connected || from.link == Session::Waiting;
    s.title = title_;
    if (from.format) {
        s.codec = from.format->codec;
        s.kbps = from.format->kbps;
    }
    s.position = from.length > 0 ? std::min(std::max<int64_t>(ring_.at() - delay_us_, 0), from.length) : heard_us_.load();
    s.level = level_;
    if (paused_) {
        s.phase = Phase::Paused;
    } else if (sounding_) {
        s.phase = Phase::Playing;
    } else if (from.link == Session::Failed) {
        s.phase = Phase::Failed;
    } else if (from.link == Session::Over) {
        s.phase = from.trouble == Trouble::None ? Phase::Ended : Phase::Failed;
    } else if (!heard_any_) {
        s.phase = Phase::Connecting;
    } else {
        s.phase = from.link == Session::Connected ? Phase::Buffering : Phase::Reconnecting;
    }
    return s;
}

Status Player::status() const
{
    std::lock_guard<std::mutex> lock(mutex_);
    return look();
}

void Player::publish()
{
    std::function<void()> tell;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        const Status s = look();
        if (s.phase == told_.phase && s.trouble == told_.trouble && s.tries == told_.tries && s.live == told_.live && s.device == told_.device
                && s.title == told_.title && s.codec == told_.codec && s.kbps == told_.kbps && s.length == told_.length) {
            return;
        }
        if (s.phase != told_.phase || s.device != told_.device) {
            log("%s%s%s%s", name_of(s.phase), s.trouble == Trouble::None ? "" : ": ", s.trouble == Trouble::None ? "" : name_of(s.trouble),
                s.device ? "" : " (no sound device)");
        }
        told_ = s;
        tell = tell_;
    }
    if (tell) {
        tell();
    }
}

/* ---- called by the output ---- */

void Player::opened(int rate)
{
    if (rate != ring_.rate()) {
        ring_.reset(rate);
    }
    {
        std::lock_guard<std::mutex> lock(mutex_);
        rate_ = rate;
        device_ = true;
    }
    bell_->ring();
}

void Player::lost()
{
    {
        std::lock_guard<std::mutex> lock(mutex_);
        device_ = false;
    }
    bell_->ring();
}

bool Player::wanted()
{
    std::lock_guard<std::mutex> lock(mutex_);
    if (!ring_.silent()) {
        return true;
    }
    if (!session_ || paused_) {
        return false;
    }
    const Phase p = look().phase;
    return p != Phase::Failed && p != Phase::Ended;
}

void Player::pull(float *pcm, size_t frames, int64_t delay_us)
{
    const size_t n = ring_.read(pcm, frames);
    const int rate = ring_.rate();
    if (n < frames && steady_) {
        late_ += (int) (frames - n);
    }
    delay_us_ = delay_us;
    if (rate) {
        heard_us_ += (int64_t) n * 1000000 / rate;
    }

    /* the ear hears ratios: half the way of the slider is an eighth of the amplitude */
    const float v = volume_, target = v * v * v;
    if (gain_ != 1 || target != 1) {
        const float step = rate ? 50.f / rate : 1; /* from silence to full in 20 ms */
        for (size_t i = 0; i < frames; i++) {
            gain_ += std::min(std::max(target - gain_, -step), step);
            pcm[i * 2] *= gain_;
            pcm[i * 2 + 1] *= gain_;
        }
    }
    float peak = 0;
    for (size_t i = 0; i < n * 2; i += 7) {
        peak = std::max(peak, std::fabs(pcm[i]));
    }
    level_ = std::max(peak, level_.load() * 0.9f);
    if (ring_.room() >= (size_t) rate / 10) {
        bell_->ring();
    }
}

void Player::silenced()
{
    ring_.silenced();
}

size_t Player::ready()
{
    return ring_.frames();
}

/* ---- from packets to sound ---- */

static void ramp(float *pcm, size_t frames, bool up)
{
    for (size_t i = 0; i < frames; i++) {
        const float g = (up ? i + 0.5f : frames - i - 0.5f) / frames;
        pcm[i * 2] *= g;
        pcm[i * 2 + 1] *= g;
    }
}

void Player::feed()
{
    Decoder decoder;
    std::vector<float> pcm;    /* decoded, and from "done" on not handed over yet */
    std::vector<float> tail;   /* the last few frames wait: where something is missing they fade out */
    size_t done = 0;
    int64_t pcm_end = 0;
    std::shared_ptr<Session> mine;
    bool dry = true, begin = true, finished = false;
    int64_t need = FIRST, dry_at = 0;
    unsigned turn = 0, run = 0;
    int bad = 0, made_for = 0; /* the rate of what is decoded */

    auto start_over = [&] {
        ring_.cut();
        pcm.clear();
        tail.clear();
        done = 0;
        begin = dry = true;
        finished = false;
        steady_ = false;
    };

    while (!quit_) {
        bool paused, resumed, fresh = false;
        int rate;
        unsigned place = 0;
        int64_t paused_for = 0, leave = 0, window = 0;
        {
            std::lock_guard<std::mutex> lock(mutex_);
            if (session_ != mine) {
                mine = session_;
                fresh = true;
            }
            place = mine ? mine->turn() : 0;
            run = run_;
            paused = paused_;
            resumed = resumed_;
            resumed_ = false;
            rate = rate_;
            if (paused) {
                paused_for = now_us() - paused_at_;
            }
            leave = ahead_at_pause_;
            window = window_;
        }
        if (fresh) {
            start_over();
            ring_.hold(false);
            decoder.close();
            need = FIRST;
            dry_at = 0;
            turn = place;
            bad = 0;
        }
        if (mine && place != turn) { /* another place in a file, or in the time shift */
            turn = place;
            start_over();
            decoder.skip();
            need = SHORT;
        }
        if (resumed && mine) {
            if (window <= 0 && mine->state().live) { /* on with what is on the air now */
                start_over();
                need = FIRST;
                decoder.skip();
                mine->skip_to_live(leave);
            }
            ring_.hold(false);
        }
        if (rate != made_for) { /* another device */
            made_for = rate;
            pcm.clear();
            tail.clear();
            done = 0;
            begin = true;
            steady_ = false; /* it began with an empty ring */
            decoder.skip();
        }
        publish();
        if (!mine || !rate) {
            bell_->wait(100);
            continue;
        }
        if (paused) {
            steady_ = false;
            if (window <= 0 && paused_for > PAUSE_CONNECTED && mine->state().live) {
                log("paused for long: lets the station go");
                mine->stop();
                std::lock_guard<std::mutex> lock(mutex_);
                if (session_ == mine && paused_) {
                    session_.reset();
                }
                continue;
            }
            bell_->wait(100);
            continue;
        }

        /* hand over what is decoded */
        const size_t total = pcm.size() / 2;
        if (done < total) {
            done += ring_.write(&pcm[done * 2], total - done, pcm_end, rate, run);
            const int late = late_.exchange(0);
            if (steady_ && late) {
                log("held up: %d ms of silence in the middle of the sound", late * 1000 / rate);
            }
            if (done < total) {
                steady_ = true; /* the ring is full: from now on there must always be something in it */
            }
            if (done < total) {
                bell_->wait(50); /* full: rings when some of it was played */
            }
            continue;
        }
        pcm.clear();
        done = 0;

        /* enough to begin, or to go on? */
        if (dry) {
            const Session::State s = mine->state();
            if (s.ahead < need && s.link != Session::Over && s.link != Session::Failed) {
                bell_->wait(50);
                continue;
            }
            mine->drop_remains(FIRST);
        }
        Item item;
        if (!mine->take(item, (int64_t) (ring_.frames() + tail.size() / 2) * 1000000 / rate)) {
            const Session::State s = mine->state();
            if (s.link == Session::Over && !finished) {
                finished = true;
                pcm.swap(tail);
                tail.clear();
                decoder.finish(rate, pcm);
                pcm_end += (int64_t) (pcm.size() / 2) * 1000000 / rate;
                continue;
            }
            if (ring_.frames() == 0 || (ring_.silent() && !dry)) {
                bool ran_out = false;
                {
                    std::lock_guard<std::mutex> lock(mutex_);
                    ran_out = sounding_;
                    sounding_ = false;
                }
                if (ran_out && s.link != Session::Over && s.link != Session::Failed) {
                    const int64_t now = now_us();
                    need = dry_at && now - dry_at < CALM ? std::min(std::max(need * 2, AGAIN), AGAIN_MOST) : AGAIN;
                    dry_at = now;
                    mine->fell_behind();
                    log("ran out of sound; goes on with %.0f s", need / 1e6);
                }
                dry = true;
                steady_ = false;
            }
            bell_->wait(20);
            continue;
        }
        const bool after_silence = dry;
        if (dry) {
            dry = false;
            std::lock_guard<std::mutex> lock(mutex_);
            if (session_ == mine) {
                sounding_ = heard_any_ = true;
            }
        }
        if (item.title) {
            std::lock_guard<std::mutex> lock(mutex_);
            if (session_ == mine && title_ != *item.title) {
                title_ = *item.title;
            }
        }
        if (item.turn != turn) {
            continue; /* it jumped in this very moment: that comes first */
        }
        if (!item.follows) {
            if (!after_silence) { /* else it would be a click from long ago */
                ramp(tail.data(), tail.size() / 2, false);
                pcm.swap(tail);
            }
            tail.clear();
            begin = true;
            decoder.skip();
        }
        finished = false;

        const size_t fade = std::max(rate / 125, 1);
        const bool faded = !pcm.empty();
        pcm.insert(pcm.end(), tail.begin(), tail.end());
        tail.clear();
        const size_t joint = pcm.size();
        if (decoder.put(item.format, item.packet, rate, pcm)) {
            bad = 0;
        } else if (++bad == 200) {
            log("cannot make sound of what comes");
        }
        if (begin && pcm.size() > joint) {
            ramp(&pcm[joint], std::min((pcm.size() - joint) / 2, fade), true);
            begin = false;
        }
        if (pcm.size() == joint) {
            if (!faded) {
                tail.swap(pcm); /* no sound came of it: what waits waits on */
            }
        } else if (pcm.size() / 2 > fade) {
            tail.assign(pcm.end() - fade * 2, pcm.end());
            pcm.resize(pcm.size() - fade * 2);
        }
        pcm_end = item.at + item.length - (int64_t) (tail.size() / 2) * 1000000 / rate;
    }
}

} // namespace ss
