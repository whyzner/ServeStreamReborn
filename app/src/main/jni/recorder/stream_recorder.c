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
#include <unistd.h>

#include <libavformat/avformat.h>
#include <libavformat/avio.h>
#include <libavutil/avutil.h>
#include <libavutil/dict.h>
#include <libavutil/mathematics.h>
#include <libavutil/mem.h>
#include <libavutil/time.h>

#include "stream_recorder.h"

#define SR_IO_BUFFER      (32 * 1024)
#define SR_FLUSH_USEC     (2 * 1000000LL)   /* what a kill can lose at most */

struct SRContext {
    AVFormatContext *ic;
    int stream;             /* the audio stream that is recorded */
    const char *muxer;      /* FFmpeg muxer name */
    const char *ext;        /* file extension */
    int fd;
    int write_error;        /* first error of write(), an AVERROR code */
    atomic_int stop;
    atomic_llong bytes;
    atomic_llong media_ms;
};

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
    atomic_init(&c->stop, 0);
    atomic_init(&c->bytes, 0);
    atomic_init(&c->media_ms, 0);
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

int sr_open(SRContext *c, const char *url, const char *user_agent)
{
    AVDictionary *options = NULL;
    unsigned int i;
    int ret;

    if (!c || !url || !url[0] || c->ic) {
        return AVERROR(EINVAL);
    }

    /* the same network settings as the FFmpeg player */
    if (user_agent && user_agent[0]) {
        av_dict_set(&options, "user_agent", user_agent, 0);
    }
    av_dict_set(&options, "rw_timeout", "15000000", 0);
    av_dict_set(&options, "reconnect", "1", 0);
    av_dict_set(&options, "reconnect_streamed", "1", 0);
    av_dict_set(&options, "reconnect_on_network_error", "1", 0);
    av_dict_set(&options, "reconnect_delay_max", "30", 0);

    c->ic = avformat_alloc_context();
    if (!c->ic) {
        av_dict_free(&options);
        return AVERROR(ENOMEM);
    }
    /* lets sr_stop() end a connect or a read that is waiting for the network */
    c->ic->interrupt_callback.callback = sr_interrupt;
    c->ic->interrupt_callback.opaque = c;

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
    c->stream = ret;

    /* do not download what is not recorded (video, other qualities of an HLS stream) */
    for (i = 0; i < c->ic->nb_streams; i++) {
        if ((int) i != c->stream) {
            c->ic->streams[i]->discard = AVDISCARD_ALL;
        }
    }

    sr_pick_format(c, c->ic->streams[c->stream]->codecpar);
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

int sr_run(SRContext *c, int fd, const char *title)
{
    AVFormatContext *oc = NULL;
    AVIOContext *pb = NULL;
    AVDictionary *options = NULL;
    AVPacket *pkt = NULL;
    AVStream *in, *out;
    uint8_t *buffer;
    int ret, header = 0, started = 0;
    int64_t offset = 0, next = 0, last = AV_NOPTS_VALUE;
    int64_t one_second, last_flush;

    if (!c || !c->ic || c->stream < 0 || fd < 0) {
        return AVERROR(EINVAL);
    }
    in = c->ic->streams[c->stream];
    c->fd = fd;

    ret = avformat_alloc_output_context2(&oc, NULL, c->muxer, NULL);
    if (ret < 0 || !oc) {
        ret = ret < 0 ? ret : AVERROR_MUXER_NOT_FOUND;
        goto end;
    }
    out = avformat_new_stream(oc, NULL);
    if (!out) {
        ret = AVERROR(ENOMEM);
        goto end;
    }
    ret = avcodec_parameters_copy(out->codecpar, in->codecpar);
    if (ret < 0) {
        goto end;
    }
    out->codecpar->codec_tag = 0; /* the tag belongs to the container it came from */
    out->time_base = in->time_base;
    if (title && title[0]) {
        av_dict_set(&oc->metadata, "title", title, 0);
    }

    buffer = av_malloc(SR_IO_BUFFER);
    if (!buffer) {
        ret = AVERROR(ENOMEM);
        goto end;
    }
    pb = avio_alloc_context(buffer, SR_IO_BUFFER, 1, c, NULL, sr_write, sr_seek);
    if (!pb) {
        av_free(buffer);
        ret = AVERROR(ENOMEM);
        goto end;
    }
    if (lseek64(fd, 0, SEEK_CUR) < 0) {
        pb->seekable = 0;
    }
    oc->pb = pb;
    oc->flags |= AVFMT_FLAG_CUSTOM_IO;

    if (!strcmp(c->muxer, "mp3")) {
        /*
         * The Xing frame (length and seek table, needed for variable bit rate
         * broadcasts) is filled in when the recording is closed. A recording
         * that is cut off keeps an empty one, which players skip.
         */
        av_dict_set(&options, "id3v2_version", "3", 0);
    }
    ret = avformat_write_header(oc, &options);
    av_dict_free(&options);
    if (ret < 0) {
        goto end;
    }
    header = 1;

    pkt = av_packet_alloc();
    if (!pkt) {
        ret = AVERROR(ENOMEM);
        goto end;
    }

    one_second = av_rescale_q(1, (AVRational) { 1, 1 }, out->time_base);
    last_flush = av_gettime_relative();

    for (;;) {
        int64_t ts, t, duration, now;

        if (atomic_load(&c->stop)) {
            ret = SR_STOPPED;
            break;
        }
        ret = av_read_frame(c->ic, pkt);
        if (ret == AVERROR(EAGAIN)) {
            av_usleep(10000);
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
            av_packet_unref(pkt);
            ret = SR_STOPPED;
            break;
        }
        if (pkt->stream_index != c->stream || pkt->size <= 0
                || (pkt->flags & AV_PKT_FLAG_CORRUPT)) {
            av_packet_unref(pkt);
            continue;
        }

        /*
         * The file starts at zero and its timestamps only go up, whatever the
         * broadcast does: live streams start anywhere, some carry no
         * timestamps at all, and a reconnect or an HLS playlist that wraps
         * around jumps backwards or far ahead.
         */
        duration = pkt->duration > 0
                ? av_rescale_q(pkt->duration, in->time_base, out->time_base) : 0;
        ts = pkt->dts != AV_NOPTS_VALUE ? pkt->dts : pkt->pts;
        if (ts == AV_NOPTS_VALUE) {
            t = next;
        } else {
            ts = av_rescale_q(ts, in->time_base, out->time_base);
            if (!started) {
                offset = -ts;
                started = 1;
            }
            t = ts + offset;
            if (t < next - one_second || t > next + 10 * one_second) {
                offset = next - ts;
                t = next;
            }
        }
        if (last != AV_NOPTS_VALUE && t <= last) {
            t = last + 1;
        }
        last = t;
        next = t + duration;

        pkt->pts = pkt->dts = t;
        pkt->duration = duration;
        pkt->stream_index = 0;
        pkt->pos = -1;

        ret = av_write_frame(oc, pkt);
        av_packet_unref(pkt);
        if (ret < 0) {
            break;
        }
        if (c->write_error) {
            ret = c->write_error;
            break;
        }
        atomic_store(&c->media_ms, av_rescale_q(next, out->time_base, (AVRational) { 1, 1000 }));

        now = av_gettime_relative();
        if (now - last_flush >= SR_FLUSH_USEC) {
            av_write_frame(oc, NULL); /* lets the muxer hand over what it holds back */
            avio_flush(pb);
            last_flush = now;
            if (c->write_error) {
                ret = c->write_error;
                break;
            }
        }
    }

end:
    if (header) {
        int trailer = av_write_trailer(oc);
        if (ret >= 0 && trailer < 0) {
            ret = trailer;
        }
    }
    if (pb) {
        avio_flush(pb);
        av_freep(&pb->buffer);
        avio_context_free(&pb);
    }
    if (oc) {
        oc->pb = NULL;
        avformat_free_context(oc);
    }
    av_packet_free(&pkt);
    if (ret >= 0 && c->write_error) {
        ret = c->write_error;
    }
    fsync(fd);
    c->fd = -1;
    return ret;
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

int sr_write_failed(const SRContext *c)
{
    return c && c->write_error != 0;
}

void sr_release(SRContext *c)
{
    if (!c) {
        return;
    }
    if (c->ic) {
        avformat_close_input(&c->ic);
    }
    free(c);
}
