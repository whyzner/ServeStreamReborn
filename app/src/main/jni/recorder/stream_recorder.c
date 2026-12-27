/*
 * ServeStream: A HTTP stream browser/player for Android
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

#ifndef _LARGEFILE64_SOURCE
#define _LARGEFILE64_SOURCE
#endif

#include <errno.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

#include <libavformat/avformat.h>
#include <libavformat/avio.h>
#include <libavutil/avutil.h>
#include <libavutil/crc.h>
#include <libavutil/dict.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/opt.h>
#include <libavutil/time.h>

#include "stream_recorder.h"

#define SR_IO_BUFFER      (32 * 1024)
#define SR_FLUSH_USEC     (2 * 1000000LL)   /* what a kill can lose at most */
#define SR_OVERLAP_USEC   (600 * 1000000LL) /* how far back an HLS playlist may start after a break */
#define SR_CATCH_UP_USEC  (20 * 1000000LL)  /* how long skipping what is in the file already may take */
#define SR_HEARD          2048              /* packets to compare with after a break, 40 s or more */
#define SR_DOUBTFUL       8                 /* how many may come before it is clear whether they are new */
#define SR_PROBE          8192              /* bytes to look at for the first whole frame */

struct SRContext {
    /* the connection; opened again after a break */
    AVFormatContext *ic;
    int (*io_open)(AVFormatContext *, AVIOContext **, const char *, int, AVDictionary **);
    int aligned;            /* see sr_io_open() */
    int stream;             /* the audio stream that is recorded */
    int started;            /* the first packet came */
    int64_t first_ts;       /* its timestamp, */
    int64_t first_at;       /* and when that was */
    int same_start;         /* the connection before this one began with the same timestamp */
    int64_t offset;         /* from the timestamps of the stream to those of the file */
    int live;               /* see sr_is_live() */

    /* the file, from sr_begin() to sr_finish() */
    const char *muxer;      /* FFmpeg muxer name */
    const char *ext;        /* file extension */
    AVFormatContext *oc;
    AVIOContext *pb;
    AVCodecParameters *par; /* of the stream it was begun with */
    int fd;
    int header;             /* written: the file needs its trailer */
    int write_error;        /* first error of write(), an AVERROR code */
    int unfit;              /* packets in a row that the muxer did not take */
    int64_t next;           /* where the next packet belongs */
    int64_t last;           /* the last timestamp that was written */

    /* what goes on after a break has to fit what came before it */
    int joining;
    int64_t joining_since;
    int64_t source_end;     /* where the last recorded packet ended, in the timestamps of the stream */
    AVRational source_base;
    int64_t heard_at;       /* and when it came */
    uint32_t heard[SR_HEARD]; /* the last packets, as checksums */
    int64_t packets;        /* how many were recorded */
    int64_t echo;           /* the one that has to come now, when they come again; 0 before that is known */

    /* how much is missing */
    int64_t begun_at;
    int64_t lead;           /* how far this connection got the file ahead of the clock at best */
    int64_t lead_before;    /* and the one before it, */
    int settling;           /* when only the difference tells what was missed */

    atomic_int stop;
    atomic_llong bytes;
    atomic_llong media_ms;
    atomic_llong gap_us;
};

/* Microseconds, also while the phone sleeps. */
static int64_t sr_now(void)
{
    struct timespec t;
    clock_gettime(CLOCK_BOOTTIME, &t);
    return t.tv_sec * 1000000LL + t.tv_nsec / 1000;
}

static int sr_interrupt(void *opaque)
{
    return atomic_load(&((SRContext *) opaque)->stop);
}

SRContext *sr_create(void)
{
    SRContext *c = calloc(1, sizeof(*c));
    if (!c) {
        return NULL;
    }
    c->stream = -1;
    c->fd = -1;
    c->muxer = "matroska";
    c->ext = "mka";
    c->last = c->source_end = c->first_ts = AV_NOPTS_VALUE;
    atomic_init(&c->stop, 0);
    atomic_init(&c->bytes, 0);
    atomic_init(&c->media_ms, 0);
    atomic_init(&c->gap_us, 0);
    return c;
}

/*
 * ADTS (.aac) can only carry the plain AAC object types. Streams that come
 * with a header (RTMP, MP4 segments) say which one they use; anything else
 * goes into Matroska instead.
 */
static int sr_aac_fits_adts(const AVCodecParameters *par)
{
    int aot;
    if (!par->extradata || par->extradata_size < 2) {
        return 1; /* raw ADTS frames: copied as they are */
    }
    aot = par->extradata[0] >> 3;
    /* 1 Main, 2 LC, 3 SSR, 4 LTP; 5 SBR and 29 PS wrap an LC stream */
    return (aot >= 1 && aot <= 5) || aot == 29;
}

static void sr_pick_format(SRContext *c, const AVCodecParameters *par)
{
    switch (par->codec_id) {
    case AV_CODEC_ID_MP3:
        c->muxer = "mp3";
        c->ext = "mp3";
        break;
    case AV_CODEC_ID_AAC:
        if (sr_aac_fits_adts(par)) {
            c->muxer = "adts";
            c->ext = "aac";
        } else {
            c->muxer = "matroska";
            c->ext = "mka";
        }
        break;
    case AV_CODEC_ID_VORBIS:
    case AV_CODEC_ID_OPUS:
        c->muxer = "ogg";
        c->ext = "ogg";
        break;
    case AV_CODEC_ID_FLAC:
        c->muxer = "flac";
        c->ext = "flac";
        break;
    case AV_CODEC_ID_MP2:
        c->muxer = "mp2";
        c->ext = "mp2";
        break;
    default:
        c->muxer = "matroska";
        c->ext = "mka";
        break;
    }
}

static int sr_same_bytes(const uint8_t *a, int na, const uint8_t *b, int nb)
{
    return na == nb && (na <= 0 || !memcmp(a, b, (size_t) na));
}

/* The setup header of Vorbis, the last of the three; the one before it holds the title of the song. */
static int sr_vorbis_setup(const AVCodecParameters *par)
{
    int i;
    for (i = par->extradata_size - 7; i >= 0; i--) {
        if (!memcmp(par->extradata + i, "\x05vorbis", 7)) {
            return i;
        }
    }
    return 0;
}

/* Whether the file can go on with this stream: it was begun with the one before the break. */
static int sr_fits(const SRContext *c, const AVCodecParameters *par)
{
    const AVCodecParameters *old = c->par;
    int from = 0, old_from = 0;

    if (par->codec_id != old->codec_id) {
        return 0;
    }
    if (par->codec_id == AV_CODEC_ID_MP3 || par->codec_id == AV_CODEC_ID_MP2) {
        return 1; /* every frame says what it is */
    }
    /* so does AAC, or else its extradata; the sample rate found for HE-AAC differs from time to time */
    if (par->codec_id != AV_CODEC_ID_AAC && (par->sample_rate != old->sample_rate
            || par->ch_layout.nb_channels != old->ch_layout.nb_channels)) {
        return 0;
    }
    if (par->codec_id == AV_CODEC_ID_OPUS || par->codec_id == AV_CODEC_ID_FLAC) {
        return 1;
    }
    if (par->codec_id == AV_CODEC_ID_VORBIS) {
        from = sr_vorbis_setup(par);
        old_from = sr_vorbis_setup(old);
    }
    return sr_same_bytes(par->extradata + from, par->extradata_size - from,
            old->extradata + old_from, old->extradata_size - old_from);
}

/* The length of the AAC frame that begins here, 0 when none does. */
static int sr_adts(const uint8_t *d)
{
    const int n = (d[3] & 3) << 11 | d[4] << 3 | d[5] >> 5;
    return d[0] == 0xFF && (d[1] & 0xF6) == 0xF0 && (d[2] >> 2 & 15) < 13 && n > 7 ? n : 0;
}

/* Goes to the first AAC frame that has others right behind it, among what is in the buffer. */
static void sr_to_first_frame(AVIOContext *pb)
{
    const uint8_t *const d = pb->buf_ptr;
    const int64_t end = pb->buf_end - pb->buf_ptr;
    int64_t i, at;
    int frames, n;

    for (i = 0; i + 7 <= end; i++) {
        for (frames = 0, at = i; frames < 4 && at + 7 <= end; frames++, at += n) {
            n = sr_adts(d + at);
            /* the kind of sound does not change from one frame to the next */
            if (!n || d[at + 1] != d[i + 1] || d[at + 2] != d[i + 2] || ((d[at + 3] ^ d[i + 3]) & 0xC0)) {
                frames = 0;
                break;
            }
        }
        if (frames >= 2) {
            avio_skip(pb, i);
            return;
        }
    }
}

/*
 * A radio server begins in the middle of a frame. For AAC FFmpeg takes the first
 * bytes there that look like a header for one, once in fourteen times wrongly or
 * more often, and then loses its place: damaged frames would go into the file. So
 * the first thing that is opened, the stream itself, begins with a whole frame. The
 * segments of HLS, which come later, do that anyway.
 */
static int sr_io_open(AVFormatContext *s, AVIOContext **pb, const char *url, int flags, AVDictionary **options)
{
    SRContext *c = s->opaque;
    const int ret = c->io_open(s, pb, url, flags, options);

    if (ret >= 0 && !c->aligned) {
        const AVInputFormat *format = NULL;
        c->aligned = 1;
        av_probe_input_buffer2(*pb, &format, url, NULL, 0, SR_PROBE); /* puts back what it read */
        if (format && !strcmp(format->name, "aac")) {
            sr_to_first_frame(*pb);
            s->iformat = format; /* looking once more would lose what was skipped at another place */
        }
    }
    return ret;
}

int sr_open(SRContext *c, const char *url, const char *user_agent)
{
    AVDictionary *options = NULL;
    unsigned int i;
    int ret;

    if (!c || !url || !url[0]) {
        return AVERROR(EINVAL);
    }
    if (c->ic) {
        avformat_close_input(&c->ic); /* the connection that broke off */
    }
    c->stream = -1;

    if (user_agent && user_agent[0]) {
        av_dict_set(&options, "user_agent", user_agent, 0);
    }
    av_dict_set(&options, "rw_timeout", "15000000", 0);
    /*
     * A file goes on where it broke off. Not so a broadcast (reconnect_streamed):
     * the caller opens it again and knows what is missing, and FFmpeg would load
     * a file that comes without its length again and again.
     */
    av_dict_set(&options, "reconnect", "1", 0);
    av_dict_set(&options, "reconnect_delay_max", "30", 0);
    if (!strncmp(url, "rtsp:", 5)) {
        /* the sound inside the connection that is there anyway: UDP does not get through most networks */
        av_dict_set(&options, "rtsp_flags", "prefer_tcp", 0);
        av_dict_set(&options, "timeout", "15000000", 0);
    }
    if (!c->oc) {
        av_dict_set(&options, "reconnect_on_network_error", "1", 0);
    } else {
        /* an HLS playlist still lists some of what was sent during the break; segments last 2 s or more */
        int64_t away = (sr_now() - c->heard_at) / 1000000;
        av_dict_set_int(&options, "live_start_index", -(3 + FFMIN(away / 2, 57)), 0);
    }

    c->ic = avformat_alloc_context();
    if (!c->ic) {
        av_dict_free(&options);
        return AVERROR(ENOMEM);
    }
    /* lets sr_stop() end a connect or a read that is waiting for the network */
    c->ic->interrupt_callback.callback = sr_interrupt;
    c->ic->interrupt_callback.opaque = c;
    c->ic->opaque = c;
    c->io_open = c->ic->io_open;
    c->ic->io_open = sr_io_open;
    c->aligned = 0;

    ret = avformat_open_input(&c->ic, url, NULL, &options); /* frees c->ic when it fails */
    av_dict_free(&options);
    if (ret < 0) {
        c->ic = NULL;
        return ret;
    }

    ret = avformat_find_stream_info(c->ic, NULL);
    if (ret < 0) {
        avformat_close_input(&c->ic);
        return ret;
    }

    ret = av_find_best_stream(c->ic, AVMEDIA_TYPE_AUDIO, -1, -1, NULL, 0);
    if (ret < 0) {
        /* a codec without a decoder has no known layout: take the first audio stream */
        for (i = 0; i < c->ic->nb_streams; i++) {
            if (c->ic->streams[i]->codecpar->codec_type == AVMEDIA_TYPE_AUDIO) {
                ret = (int) i;
                break;
            }
        }
    }
    if (ret < 0) {
        avformat_close_input(&c->ic);
        return AVERROR_STREAM_NOT_FOUND;
    }
    if (c->oc && !sr_fits(c, c->ic->streams[ret]->codecpar)) {
        /* some servers send something else while the station is away */
        avformat_close_input(&c->ic);
        return AVERROR_STREAM_NOT_FOUND;
    }
    c->stream = ret;

    /* do not download what is not recorded (video, other qualities of an HLS stream) */
    for (i = 0; i < c->ic->nb_streams; i++) {
        if ((int) i != c->stream) {
            c->ic->streams[i]->discard = AVDISCARD_ALL;
        }
    }

    c->started = 0;
    if (c->oc) {
        c->joining = 1;
    } else {
        sr_pick_format(c, c->ic->streams[c->stream]->codecpar);
    }
    return 0;
}

const char *sr_extension(const SRContext *c)
{
    return c ? c->ext : "";
}

static int sr_write(void *opaque, const uint8_t *buf, int size)
{
    SRContext *c = opaque;
    int done = 0;

    while (done < size) {
        ssize_t n = write(c->fd, buf + done, (size_t) (size - done));
        if (n < 0) {
            if (errno == EINTR) {
                continue;
            }
            if (!c->write_error) {
                c->write_error = AVERROR(errno);
            }
            return AVERROR(errno);
        }
        done += (int) n;
    }
    atomic_fetch_add(&c->bytes, size);
    return size;
}

static int64_t sr_seek(void *opaque, int64_t offset, int whence)
{
    SRContext *c = opaque;
    off64_t pos;

    if (whence == AVSEEK_SIZE) {
        return AVERROR(ENOSYS);
    }
    whence &= ~AVSEEK_FORCE;
    pos = lseek64(c->fd, (off64_t) offset, whence);
    return pos < 0 ? AVERROR(errno) : (int64_t) pos;
}

int sr_begin(SRContext *c, int fd, const char *title)
{
    AVDictionary *options = NULL;
    AVStream *in, *out;
    uint8_t *buffer;
    int ret;

    if (!c || !c->ic || c->stream < 0 || c->oc || fd < 0) {
        return AVERROR(EINVAL);
    }
    in = c->ic->streams[c->stream];
    c->fd = fd;
    c->begun_at = c->heard_at = sr_now();
    c->lead = INT64_MIN;

    ret = avformat_alloc_output_context2(&c->oc, NULL, c->muxer, NULL);
    if (ret < 0 || !c->oc) {
        return ret < 0 ? ret : AVERROR_MUXER_NOT_FOUND;
    }
    out = avformat_new_stream(c->oc, NULL);
    c->par = avcodec_parameters_alloc();
    if (!out || !c->par) {
        return AVERROR(ENOMEM);
    }
    if ((ret = avcodec_parameters_copy(c->par, in->codecpar)) < 0
            || (ret = avcodec_parameters_copy(out->codecpar, in->codecpar)) < 0) {
        return ret;
    }
    out->codecpar->codec_tag = 0; /* the tag belongs to the container it came from */
    out->time_base = in->time_base;
    if (title && title[0]) {
        av_dict_set(&c->oc->metadata, "title", title, 0);
    }

    buffer = av_malloc(SR_IO_BUFFER);
    if (!buffer) {
        return AVERROR(ENOMEM);
    }
    c->pb = avio_alloc_context(buffer, SR_IO_BUFFER, 1, c, NULL, sr_write, sr_seek);
    if (!c->pb) {
        av_free(buffer);
        return AVERROR(ENOMEM);
    }
    if (lseek64(fd, 0, SEEK_CUR) < 0) {
        c->pb->seekable = 0;
    }
    c->oc->pb = c->pb;
    c->oc->flags |= AVFMT_FLAG_CUSTOM_IO;

    if (!strcmp(c->muxer, "mp3")) {
        /*
         * The Xing frame (length and seek table, needed for variable bit rate
         * broadcasts) is filled in when the recording is closed. A recording
         * that is cut off keeps an empty one, which players skip.
         */
        av_dict_set(&options, "id3v2_version", "3", 0);
    }
    ret = avformat_write_header(c->oc, &options);
    av_dict_free(&options);
    if (ret < 0) {
        return ret;
    }
    c->header = 1;
    return 0;
}

static int sr_is_hls(const SRContext *c)
{
    return c->ic->iformat && !strcmp(c->ic->iformat->name, "hls");
}

/* From b to a in microseconds, across the wrap of MPEG timestamps (33 bits, every 26.5 hours). */
static int64_t sr_since(const AVStream *in, int64_t a, int64_t b)
{
    int64_t d = a - b;
    if (in->pts_wrap_bits > 0 && in->pts_wrap_bits < 62) {
        int64_t wrap = 1LL << in->pts_wrap_bits;
        d %= wrap;
        if (d > wrap / 2) {
            d -= wrap;
        } else if (d < -wrap / 2) {
            d += wrap;
        }
    }
    return av_rescale_q(d, in->time_base, AV_TIME_BASE_Q);
}

enum { SR_NEW, SR_KNOWN, SR_NEXT, SR_UNSURE };

/*
 * Looks for a packet that comes after a break among the last ones recorded:
 * known, or the next one after them. Unsure when there are several like it, as
 * in silence.
 */
static int sr_place(SRContext *c, uint32_t sum)
{
    int64_t i, found = -1;

    if (c->echo > 0) {
        if (c->echo == c->packets) {
            return SR_NEXT;
        }
        if (c->heard[c->echo % SR_HEARD] == sum) {
            c->echo++;
            return SR_KNOWN;
        }
    }
    for (i = FFMAX(c->packets - SR_HEARD, 0); i < c->packets; i++) {
        if (c->heard[i % SR_HEARD] == sum) {
            if (found >= 0) {
                return SR_UNSURE;
            }
            found = i;
        }
    }
    if (found < 0) {
        return SR_NEW;
    }
    c->echo = found + 1;
    return SR_KNOWN;
}

/*
 * The first packets after a break: false for one that is in the file already.
 *
 * Both an HLS playlist, which is opened some segments back, and a radio server
 * begin with something from before the break. It comes at once, not in real
 * time, and is recognized by the packets themselves. Where they do not tell,
 * the timestamps of HLS do, which belong to the broadcast and not to the
 * connection, and they say how much is missing. They come second because
 * FFmpeg may give the first packets of a connection the time of the next
 * segment. For other streams sr_settle() finds out what is missing.
 */
static int sr_join(SRContext *c, const AVStream *in, int64_t ts, int64_t duration, uint32_t sum,
        int same_start, int64_t now)
{
    int catching_up = now - c->joining_since < SR_CATCH_UP_USEC;
    int place = sr_place(c, sum);
    int64_t ahead = -1;

    if (place == SR_KNOWN) {
        return 0;
    }
    if (place == SR_NEXT) {
        ahead = 0;
    } else if (sr_is_hls(c) && !same_start && ts != AV_NOPTS_VALUE && c->source_end != AV_NOPTS_VALUE
            && !av_cmp_q(in->time_base, c->source_base)) {
        ahead = sr_since(in, ts, c->source_end);
        if (ahead < 0 && ahead >= -av_rescale_q(duration, in->time_base, AV_TIME_BASE_Q) / 2) {
            ahead = 0;
        } else if (ahead < 0 && ahead > -SR_OVERLAP_USEC && catching_up) {
            return 0;
        } else if (ahead > now - c->heard_at + SR_OVERLAP_USEC) {
            ahead = -1; /* the broadcast counts from somewhere else now */
        }
    } else if (place == SR_UNSURE && catching_up) {
        return 0;
    }
    if (ahead >= 0) {
        atomic_fetch_add(&c->gap_us, ahead);
    } else {
        c->settling = 1;
        c->lead_before = c->lead;
    }
    c->lead = INT64_MIN;
    c->joining = 0;
    return 1;
}

/*
 * A radio server sends a few seconds at once and then keeps pace, so the file
 * is ahead of the clock by the same amount all the time. By how much less it
 * is ahead after a break, that much is missing.
 */
static void sr_settle(SRContext *c)
{
    if (c->settling && c->lead != INT64_MIN && c->lead_before != INT64_MIN && c->lead < c->lead_before) {
        atomic_fetch_add(&c->gap_us, c->lead_before - c->lead);
    }
    c->settling = 0;
}

/* Segments that could not be loaded, or that had left the playlist before they were: the time they lasted. */
static int64_t sr_skipped(const SRContext *c, const AVStream *in, int64_t ts, int64_t now)
{
    int64_t jump;
    if (c->offset == AV_NOPTS_VALUE || !sr_is_hls(c) || ts == AV_NOPTS_VALUE || c->source_end == AV_NOPTS_VALUE) {
        return 0;
    }
    jump = sr_since(in, ts, c->source_end);
    return jump > 1000000 && jump <= now - c->heard_at + 15 * 1000000LL ? jump : 0;
}

static int sr_flush(SRContext *c)
{
    av_write_frame(c->oc, NULL); /* lets the muxer hand over what it holds back */
    avio_flush(c->pb);
    return c->write_error;
}

/*
 * A station goes on after its connection broke off, a file on the network does
 * not. A file has a length, or it comes faster than anyone can listen to it.
 */
static int sr_looks_live(const SRContext *c, int64_t took_ms, int64_t got_ms)
{
    uint8_t *icy = NULL;
    int radio;

    if (c->ic->duration != AV_NOPTS_VALUE && c->ic->duration > 0) {
        return 0;
    }
    if (sr_is_hls(c) || !c->ic->url || strncmp(c->ic->url, "http", 4)) {
        return 1;
    }
    radio = c->ic->pb && av_opt_get(c->ic->pb, "icy_metadata_headers", AV_OPT_SEARCH_CHILDREN, &icy) >= 0
            && icy && icy[0];
    av_free(icy);
    return radio || (took_ms >= 20000 && got_ms <= took_ms + 60000);
}

static uint32_t sr_sum(const AVPacket *pkt)
{
    return av_crc(av_crc_get_table(AV_CRC_32_IEEE), 0, pkt->data, (size_t) pkt->size);
}

/*
 * After a break: whether nothing tells yet if this packet is new. A radio server
 * begins anywhere, also in the middle of a frame, and what is read then may look
 * like a packet without being one. When known ones follow, it was that; when
 * several like it come, the broadcast went on without us.
 */
static int sr_doubts(const SRContext *c, const AVPacket *pkt)
{
    uint32_t sum;
    int64_t i;

    if (!c->joining || sr_is_hls(c) || (c->echo > 0 && c->echo == c->packets)) {
        return 0;
    }
    sum = sr_sum(pkt);
    for (i = FFMAX(c->packets - SR_HEARD, 0); i < c->packets; i++) {
        if (c->heard[i % SR_HEARD] == sum) {
            return 0;
        }
    }
    return 1;
}

/* A packet that came at this time, into the file unless it is there already. 0, or an error that ends the recording. */
static int sr_put(SRContext *c, AVPacket *pkt, int64_t now)
{
    const AVStream *in = c->ic->streams[c->stream], *out = c->oc->streams[0];
    const int64_t one_second = av_rescale_q(1, (AVRational) { 1, 1 }, out->time_base);
    const uint32_t sum = sr_sum(pkt);
    int64_t ts = pkt->dts != AV_NOPTS_VALUE ? pkt->dts : pkt->pts, t, duration;
    int ret;

    if (!c->started) {
        /* a server that counts from the start of each connection says nothing about the broadcast */
        c->same_start = ts == c->first_ts && now - c->first_at > 30 * 1000000LL;
        c->first_ts = ts;
        c->first_at = now;
        c->started = 1;
        c->offset = AV_NOPTS_VALUE;
    }
    if (c->joining && !sr_join(c, in, ts, FFMAX(pkt->duration, 0), sum, c->same_start, now)) {
        av_packet_unref(pkt);
        return 0;
    }
    c->heard[c->packets++ % SR_HEARD] = sum;
    t = sr_skipped(c, in, ts, now);
    if (t > 0) {
        atomic_fetch_add(&c->gap_us, t);
        c->offset = AV_NOPTS_VALUE;
    }

    /*
     * The file starts at zero and its timestamps only go up, whatever the
     * broadcast does: live streams start anywhere, some carry no
     * timestamps at all, and a reconnect or an HLS playlist that wraps
     * around jumps backwards or far ahead.
     */
    duration = pkt->duration > 0
            ? av_rescale_q(pkt->duration, in->time_base, out->time_base) : 0;
    c->source_end = ts != AV_NOPTS_VALUE ? ts + FFMAX(pkt->duration, 0) : AV_NOPTS_VALUE;
    c->source_base = in->time_base;
    if (ts == AV_NOPTS_VALUE) {
        t = c->next;
    } else {
        ts = av_rescale_q(ts, in->time_base, out->time_base);
        if (c->offset == AV_NOPTS_VALUE) {
            c->offset = c->next - ts;
        }
        t = ts + c->offset;
        if (t < c->next - one_second || t > c->next + 10 * one_second) {
            c->offset = c->next - ts;
            t = c->next;
        }
    }
    if (c->last != AV_NOPTS_VALUE && t <= c->last) {
        t = c->last + 1;
    }
    c->last = t;
    c->next = t + duration;

    pkt->pts = pkt->dts = t;
    pkt->duration = duration;
    pkt->stream_index = 0;
    pkt->pos = -1;

    ret = av_write_frame(c->oc, pkt);
    av_packet_unref(pkt);
    if (ret < 0 && !c->write_error) {
        /* a damaged packet is left out; when none of them fits, opening the stream again does not help */
        if (++c->unfit < 100) {
            return 0;
        }
        c->write_error = ret;
    }
    if (c->write_error) {
        return c->write_error;
    }
    c->unfit = 0;
    c->heard_at = now;
    t = av_rescale_q(c->next, out->time_base, AV_TIME_BASE_Q);
    c->lead = FFMAX(c->lead, t - (now - c->begun_at));
    atomic_store(&c->media_ms, t / 1000);
    return 0;
}

int sr_copy(SRContext *c)
{
    /*
     * A connection that breaks off does so in the middle of a packet, and what
     * came of it looks like a whole one. So each waits until the next has come;
     * the last one of a broadcast is dropped, the next connection brings it again.
     */
    AVPacket *pkt, *waiting, *doubtful[SR_DOUBTFUL] = { NULL };
    int64_t came = 0, waited = 0, doubtful_came[SR_DOUBTFUL]; /* when that was */
    int64_t last_flush, since, before;
    int ret, i, in_doubt = 0;

    if (!c || !c->ic || c->stream < 0 || !c->header) {
        return AVERROR(EINVAL);
    }
    pkt = av_packet_alloc();
    waiting = av_packet_alloc();
    for (i = 0; i < SR_DOUBTFUL; i++) {
        doubtful[i] = av_packet_alloc();
        if (!doubtful[i]) {
            av_packet_free(&pkt);
        }
    }
    since = last_flush = c->joining_since = sr_now();
    c->echo = 0;
    before = atomic_load(&c->media_ms);

    for (ret = pkt && waiting ? 0 : AVERROR(ENOMEM); ret >= 0; ) {
        if (atomic_load(&c->stop)) {
            ret = SR_STOPPED;
            break;
        }
        ret = av_read_frame(c->ic, pkt);
        if (ret == AVERROR(EAGAIN)) {
            av_usleep(10000);
            ret = 0;
            continue;
        }
        if (ret < 0) {
            if (atomic_load(&c->stop) || ret == AVERROR_EXIT) {
                ret = SR_STOPPED;
            } else if (ret == AVERROR_EOF) {
                ret = SR_ENDED;
            }
            break;
        }
        if (atomic_load(&c->stop)) {
            /* a read that was cut short by the stop may hold half a frame */
            ret = SR_STOPPED;
            break;
        }
        if (pkt->stream_index != c->stream || pkt->size <= 0
                || (pkt->flags & AV_PKT_FLAG_CORRUPT)) {
            av_packet_unref(pkt);
            continue;
        }

        FFSWAP(AVPacket *, pkt, waiting);
        came = waited;
        waited = sr_now();
        if (!pkt->size) {
            continue; /* the first one */
        }
        if (sr_doubts(c, pkt)) {
            if (in_doubt < SR_DOUBTFUL) {
                av_packet_move_ref(doubtful[in_doubt], pkt);
                doubtful_came[in_doubt++] = came;
                continue;
            }
            /* so many are no junk, but the first one may be, and nobody misses it beside a gap */
            for (i = 1; i < in_doubt && ret >= 0; i++) {
                ret = sr_put(c, doubtful[i], doubtful_came[i]);
            }
        }
        for (i = 0; i < in_doubt; i++) {
            av_packet_unref(doubtful[i]);
        }
        in_doubt = 0;
        if (ret >= 0) {
            ret = sr_put(c, pkt, came);
        }
        if (ret >= 0 && waited - last_flush >= SR_FLUSH_USEC) {
            last_flush = waited;
            ret = sr_flush(c);
        }
    }
    c->live = sr_looks_live(c, (sr_now() - since) / 1000, atomic_load(&c->media_ms) - before);
    if (ret == AVERROR(EIO) && !c->live && !(c->ic->duration > 0)) {
        ret = SR_ENDED; /* how a file ends that came without its length */
    }
    if (waiting && waiting->size && (ret == SR_STOPPED || (ret == SR_ENDED && !c->live))) {
        const int error = sr_put(c, waiting, waited); /* nothing broke it off */
        if (error < 0) {
            ret = error;
        }
    }
    av_packet_free(&pkt);
    av_packet_free(&waiting);
    for (i = 0; i < SR_DOUBTFUL; i++) {
        av_packet_free(&doubtful[i]);
    }
    if (!c->write_error) {
        sr_flush(c); /* nothing is held back while the connection is away */
    }
    sr_settle(c);
    return ret >= 0 && c->write_error ? c->write_error : ret;
}

int sr_is_live(const SRContext *c)
{
    return c && c->live;
}

int sr_finish(SRContext *c)
{
    int ret = 0;

    if (!c || c->fd < 0) {
        return AVERROR(EINVAL);
    }
    if (c->header) {
        ret = av_write_trailer(c->oc);
        c->header = 0;
    }
    if (c->pb) {
        avio_flush(c->pb);
        av_freep(&c->pb->buffer);
        avio_context_free(&c->pb);
    }
    if (c->oc) {
        c->oc->pb = NULL;
        avformat_free_context(c->oc);
        c->oc = NULL;
    }
    fsync(c->fd);
    c->fd = -1;
    return c->write_error ? c->write_error : FFMIN(ret, 0);
}

void sr_stop(SRContext *c)
{
    if (c) {
        atomic_store(&c->stop, 1);
    }
}

int64_t sr_bytes(const SRContext *c)
{
    return c ? (int64_t) atomic_load(&c->bytes) : 0;
}

int64_t sr_media_ms(const SRContext *c)
{
    return c ? (int64_t) atomic_load(&c->media_ms) : 0;
}

int64_t sr_gap_ms(const SRContext *c)
{
    return c ? (int64_t) atomic_load(&c->gap_us) / 1000 : 0;
}

int64_t sr_silent_ms(const SRContext *c)
{
    return c ? (sr_now() - c->heard_at) / 1000 : 0;
}

int sr_write_failed(const SRContext *c)
{
    return c && c->write_error != 0;
}

void sr_release(SRContext *c)
{
    if (!c) {
        return;
    }
    if (c->fd >= 0) {
        sr_finish(c);
    }
    if (c->ic) {
        avformat_close_input(&c->ic);
    }
    avcodec_parameters_free(&c->par);
    free(c);
}
