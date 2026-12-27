#include "timeline.h"

#include <algorithm>

extern "C" {
#include <libavutil/crc.h>
}

namespace ss {

static const int64_t OVERLAP = 600 * 1000000LL; /* how far back an HLS list may start after a break */
static const int64_t CATCH_UP = 20 * 1000000LL; /* how long skipping what is there already may take */

/* From b to a in microseconds, across the wrap of MPEG timestamps (33 bits, every 26.5 hours). */
static int64_t since(const AVStream *in, int64_t a, int64_t b)
{
    int64_t d = a - b;
    if (in->pts_wrap_bits > 0 && in->pts_wrap_bits < 62) {
        const int64_t wrap = 1LL << in->pts_wrap_bits;
        d %= wrap;
        if (d > wrap / 2) {
            d -= wrap;
        } else if (d < -wrap / 2) {
            d += wrap;
        }
    }
    return av_rescale_q(d, in->time_base, AV_TIME_BASE_Q);
}

void Timeline::connected(bool hls, int64_t now)
{
    hls_ = hls;
    started_ = false;
    echo_ = 0;
    joining_ = packets_ > 0;
    joining_since_ = now;
    came_before_ = came_;
    came_ = 0;
    new_ = false;
}

void Timeline::jump(int64_t at)
{
    next_ = at;
    offset_ = AV_NOPTS_VALUE;
    source_end_ = AV_NOPTS_VALUE;
    joining_ = false;
    started_ = false;
    packets_ = 0;
}

/*
 * Looks for a packet that comes after a break among the last ones: known, or
 * the next one after them. Unsure when there are several like it, as in
 * silence.
 */
Timeline::Place Timeline::place(uint32_t sum)
{
    int64_t found = -1;
    if (echo_ > 0) {
        if (echo_ == packets_) {
            return Next;
        }
        if (heard_[echo_ % HEARD] == sum) {
            echo_++;
            return Known;
        }
    }
    for (int64_t i = std::max<int64_t>(packets_ - HEARD, 0); i < packets_; i++) {
        if (heard_[i % HEARD] == sum) {
            if (found >= 0) {
                return Unsure;
            }
            found = i;
        }
    }
    if (found < 0) {
        return New;
    }
    echo_ = found + 1;
    return Known;
}

bool Timeline::doubts(const AVPacket *p) const
{
    if (!joining_ || hls_ || (echo_ > 0 && echo_ == packets_)) {
        return false;
    }
    const uint32_t sum = av_crc(av_crc_get_table(AV_CRC_32_IEEE), 0, p->data, (size_t) p->size);
    for (int64_t i = std::max<int64_t>(packets_ - HEARD, 0); i < packets_; i++) {
        if (heard_[i % HEARD] == sum) {
            return false;
        }
    }
    return true;
}

/*
 * The first packets after a break: false for one that is there already.
 *
 * Both an HLS list, which is opened some segments back, and a radio server
 * begin with something from before the break. It comes at once, not in real
 * time, and is recognized by the packets themselves. Where they do not tell,
 * the timestamps of HLS do, which belong to the broadcast and not to the
 * connection, and they say how much is missing. They come second because
 * FFmpeg may give the first packets of a connection the time of the next
 * segment. For other streams broke_off() finds out what is missing.
 */
bool Timeline::join(const AVStream *in, int64_t ts, int64_t duration, uint32_t sum, bool same_start, int64_t now, int64_t *missing)
{
    const bool catching_up = now - joining_since_ < CATCH_UP;
    const Place p = place(sum);
    int64_t ahead = -1;

    if (p == Known) {
        return false;
    }
    if (p == Next) {
        ahead = 0;
    } else if (hls_ && !same_start && ts != AV_NOPTS_VALUE && source_end_ != AV_NOPTS_VALUE && !av_cmp_q(in->time_base, source_base_)) {
        ahead = since(in, ts, source_end_);
        if (ahead < 0 && ahead >= -av_rescale_q(duration, in->time_base, AV_TIME_BASE_Q) / 2) {
            ahead = 0;
        } else if (ahead < 0 && ahead > -OVERLAP && catching_up) {
            return false;
        } else if (ahead > now - heard_at_ + OVERLAP) {
            ahead = -1; /* the broadcast counts from somewhere else now */
        }
    } else if (p == Unsure && catching_up) {
        return false;
    }
    if (ahead < 0) {
        settling_ = true;
        lead_before_ = lead_;
    }
    lead_ = INT64_MIN;
    joining_ = false;
    *missing = ahead < 0 ? -1 : ahead;
    return true;
}

/*
 * A radio server sends a few seconds at once and then keeps pace, so we are
 * ahead of the clock by the same amount all the time. By how much less that is
 * after a break, that much is missing.
 */
int64_t Timeline::broke_off()
{
    int64_t missing = 0;
    if (settling_ && lead_ != INT64_MIN && lead_before_ != INT64_MIN && lead_ < lead_before_) {
        missing = lead_before_ - lead_;
    }
    settling_ = false;
    return missing;
}

Timeline::Spot Timeline::put(const AVPacket *p, const AVStream *in, int64_t now)
{
    static const AVCRC *const table = av_crc_get_table(AV_CRC_32_IEEE);
    Spot spot = { false, true, 0, 0, 0 };
    int64_t ts = p->dts != AV_NOPTS_VALUE ? p->dts : p->pts;
    const int64_t duration = std::max<int64_t>(p->duration, 0);
    bool same_start = false;

    came_++;
    if (!started_) {
        /* a server that counts from the start of each connection says nothing about the broadcast */
        same_start = ts == first_ts_ && now - first_at_ > 30 * 1000000LL;
        first_ts_ = ts;
        first_at_ = now;
        started_ = true;
        offset_ = AV_NOPTS_VALUE;
    }
    const uint32_t sum = av_crc(table, 0, p->data, (size_t) p->size);
    if (joining_) {
        if (!join(in, ts, duration, sum, same_start, now, &spot.missing)) {
            return spot;
        }
        spot.follows = spot.missing == 0;
    }
    heard_[packets_++ % HEARD] = sum;
    new_ = true;

    if (offset_ != AV_NOPTS_VALUE && hls_ && ts != AV_NOPTS_VALUE && source_end_ != AV_NOPTS_VALUE) {
        /* segments that could not be loaded, or that had left the list before they were */
        const int64_t jumped = since(in, ts, source_end_);
        if (jumped > 1000000 && jumped <= now - heard_at_ + 15 * 1000000LL) {
            spot.missing = jumped;
            spot.follows = false;
            offset_ = AV_NOPTS_VALUE;
        }
    }

    source_end_ = ts != AV_NOPTS_VALUE ? ts + duration : AV_NOPTS_VALUE;
    source_base_ = in->time_base;
    spot.length = av_rescale_q(duration, in->time_base, AV_TIME_BASE_Q);
    spot.at = next_;
    if (ts != AV_NOPTS_VALUE) {
        ts = av_rescale_q(ts, in->time_base, AV_TIME_BASE_Q);
        if (offset_ == AV_NOPTS_VALUE) {
            offset_ = next_ - ts;
        }
        spot.at = ts + offset_;
        if (spot.at < next_ - 1000000 || spot.at > next_ + 10 * 1000000LL) {
            offset_ = next_ - ts; /* the stream jumped, the sound did not */
            spot.at = next_;
        }
    }
    next_ = spot.at + spot.length;
    heard_at_ = now;
    lead_ = std::max(lead_, next_ - (now - begun_at_));
    spot.take = true;
    return spot;
}

} // namespace ss
