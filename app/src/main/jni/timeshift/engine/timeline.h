#pragma once
/*
 * Puts the packets of a station on one line of time, across connections that
 * broke off: what comes again after a break is left out, what is missing is
 * known.
 *
 * The rules are those of the recorder of the Android app (stream_recorder.c),
 * where they were found with real stations and tested with 25 kinds of faults.
 */
#include <cstdint>
#include <vector>

extern "C" {
#include <libavformat/avformat.h>
}

namespace ss {

class Timeline {
public:
    struct Spot {
        bool take;       /* false: this packet was there already */
        bool follows;    /* it goes on exactly where the last one ended */
        int64_t at;      /* where it belongs, in microseconds */
        int64_t length;  /* 0: not known */
        int64_t missing; /* what was lost before it, in microseconds; -1: something, but not how much */
    };

    explicit Timeline(int64_t now) : begun_at_(now), heard_at_(now) {}

    /* A connection was opened, the first one or one after a break. */
    void connected(bool hls, int64_t now);
    Spot put(const AVPacket *p, const AVStream *in, int64_t now);

    /*
     * After a break: whether nothing tells yet if this packet is new. A radio
     * server begins anywhere, also in the middle of a frame, and what is read
     * then may look like a packet without being one. When known ones follow,
     * it was that; when several like it come, the broadcast went on without us.
     */
    bool doubts(const AVPacket *p) const;
    /* The connection broke off. Tells how much was missing before it, when only now that can be known, else 0. */
    int64_t broke_off();

    /* The listener went to another place in a file: what comes now belongs there. */
    void jump(int64_t at);

    /* How long ago the last packet came. */
    int64_t away(int64_t now) const { return now - heard_at_; }
    int64_t end() const { return next_; }

    /*
     * Where the broadcast itself is: ahead of the clock by as much as this
     * connection got us at best. A radio server sends some seconds at once and
     * HLS comes in pieces, so the last packet alone says little.
     */
    int64_t edge(int64_t now) const { return lead_ == INT64_MIN ? next_ : lead_ + (now - begun_at_); }
    bool begun() const { return packets_ > 0; }

    /* Whether this connection gave the same packets as the one before it, no more and no less: a file, not a broadcast. */
    bool same_again() const { return came_ > 0 && came_ == came_before_ && !new_; }

private:
    enum Place { New, Known, Next, Unsure };
    Place place(uint32_t sum);
    bool join(const AVStream *in, int64_t ts, int64_t duration, uint32_t sum, bool same_start, int64_t now, int64_t *missing);

    static const int HEARD = 4096; /* packets to compare with after a break, 80 s or more */

    bool hls_ = false;
    int64_t came_ = 0;                /* packets of this connection, */
    int64_t came_before_ = 0;         /* and of the one before it */
    bool new_ = false;                /* one of them was not known yet */
    bool started_ = false;            /* the first packet of this connection came, */
    int64_t first_ts_ = AV_NOPTS_VALUE; /* its timestamp, */
    int64_t first_at_ = 0;            /* and when that was */
    int64_t offset_ = AV_NOPTS_VALUE; /* from the timestamps of the stream to ours */
    int64_t next_ = 0;                /* where the next packet belongs */

    bool joining_ = false;
    int64_t joining_since_ = 0;
    int64_t source_end_ = AV_NOPTS_VALUE; /* where the last packet ended, in the timestamps of the stream */
    AVRational source_base_ = { 0, 1 };
    int64_t begun_at_;
    int64_t heard_at_;                /* when the last packet came */
    std::vector<uint32_t> heard_ = std::vector<uint32_t>(HEARD); /* the last packets, as checksums */
    int64_t packets_ = 0;
    int64_t echo_ = 0;                /* the one that has to come now, when they come again; 0 before that is known */

    int64_t lead_ = INT64_MIN;        /* how far this connection got us ahead of the clock at best */
    int64_t lead_before_ = INT64_MIN; /* and the one before it, */
    bool settling_ = false;           /* when only the difference tells what was missed */
};

} // namespace ss
