#include "decoder.h"

#include "base.h"

#include <cstring>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/channel_layout.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

namespace ss {

void Decoder::close()
{
    avcodec_free_context(&codec_);
    av_frame_free(&frame_);
    swr_free(&swr_);
    av_channel_layout_uninit(&in_layout_);
    format_.reset();
}

void Decoder::skip()
{
    if (codec_) {
        avcodec_flush_buffers(codec_);
    }
    swr_free(&swr_);
}

bool Decoder::open(const std::shared_ptr<const Format> &format)
{
    close();
    format_ = format;
    const AVCodec *codec = avcodec_find_decoder(format->par->codec_id);
    codec_ = codec ? avcodec_alloc_context3(codec) : nullptr;
    frame_ = av_frame_alloc();
    if (!codec_ || !frame_ || avcodec_parameters_to_context(codec_, format->par) < 0) {
        avcodec_free_context(&codec_);
        return false;
    }
    codec_->pkt_timebase = format->base;
    codec_->thread_count = 1;
    const int r = avcodec_open2(codec_, codec, nullptr);
    if (r < 0) {
        log("cannot decode %s (%d)", format->codec.c_str(), r);
        avcodec_free_context(&codec_);
        return false;
    }
    return true;
}

bool Decoder::put(const std::shared_ptr<const Format> &format, const AVPacket *packet, int rate, std::vector<float> &pcm)
{
    if (format != format_) {
        std::shared_ptr<const Format> old = format_;
        const bool same = old && codec_ && old->par->codec_id == format->par->codec_id
                && old->par->extradata_size == format->par->extradata_size
                && (!old->par->extradata_size || !memcmp(old->par->extradata, format->par->extradata, old->par->extradata_size));
        if (same) {
            format_ = format; /* another connection to the same station: the sound goes on */
        } else if (!open(format)) {
            return false;
        }
    }
    if (!codec_) {
        return false;
    }
    int r = avcodec_send_packet(codec_, packet);
    if (r == AVERROR(EAGAIN)) {
        drain(rate, pcm);
        r = avcodec_send_packet(codec_, packet);
    }
    return drain(rate, pcm) && r >= 0;
}

void Decoder::finish(int rate, std::vector<float> &pcm)
{
    if (codec_) {
        avcodec_send_packet(codec_, nullptr);
        drain(rate, pcm);
        avcodec_flush_buffers(codec_);
    }
}

bool Decoder::drain(int rate, std::vector<float> &pcm)
{
    for (;;) {
        const int r = avcodec_receive_frame(codec_, frame_);
        if (r == AVERROR(EAGAIN) || r == AVERROR_EOF) {
            return true;
        }
        if (r < 0) {
            return false;
        }
        const bool ok = frame_->nb_samples <= 0 || convert(rate, pcm);
        av_frame_unref(frame_);
        if (!ok) {
            return false;
        }
    }
}

bool Decoder::convert(int rate, std::vector<float> &pcm)
{
    AVFrame *f = frame_;
    if (f->sample_rate <= 0 || f->ch_layout.nb_channels <= 0) {
        return false;
    }
    if (!swr_ || in_rate_ != f->sample_rate || in_format_ != f->format || out_rate_ != rate || av_channel_layout_compare(&in_layout_, &f->ch_layout)) {
        AVChannelLayout in = {}, stereo = AV_CHANNEL_LAYOUT_STEREO;
        swr_free(&swr_);
        if (f->ch_layout.order == AV_CHANNEL_ORDER_UNSPEC) {
            av_channel_layout_default(&in, f->ch_layout.nb_channels);
        } else {
            av_channel_layout_copy(&in, &f->ch_layout);
        }
        int r = swr_alloc_set_opts2(&swr_, &stereo, AV_SAMPLE_FMT_FLT, rate, &in, (AVSampleFormat) f->format, f->sample_rate, 0, nullptr);
        if (r >= 0 && in.nb_channels == 1) {
            const double both[] = { 1, 1 }; /* as loud as the same sound from a stereo station; FFmpeg would take 3 dB away */
            r = swr_set_matrix(swr_, both, 1);
        }
        av_channel_layout_uninit(&in);
        if (r < 0 || swr_init(swr_) < 0) {
            swr_free(&swr_);
            return false;
        }
        av_channel_layout_uninit(&in_layout_);
        av_channel_layout_copy(&in_layout_, &f->ch_layout);
        in_rate_ = f->sample_rate;
        in_format_ = f->format;
        out_rate_ = rate;
    }
    const int most = swr_get_out_samples(swr_, f->nb_samples);
    if (most < 0) {
        return false;
    }
    const size_t had = pcm.size();
    pcm.resize(had + (size_t) most * 2);
    uint8_t *to = (uint8_t *) (pcm.data() + had);
    const int n = swr_convert(swr_, &to, most, (const uint8_t **) f->extended_data, f->nb_samples);
    pcm.resize(had + (size_t) (n > 0 ? n : 0) * 2);
    return n >= 0;
}

} // namespace ss
