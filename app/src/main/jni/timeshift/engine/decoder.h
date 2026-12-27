#pragma once
/* From the packets of a station to stereo sound at the rate of the sound card. */
#include "connection.h"

#include <memory>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
}

struct SwrContext;

namespace ss {

class Decoder {
public:
    Decoder() = default;
    ~Decoder() { close(); }
    Decoder(const Decoder &) = delete;
    Decoder &operator=(const Decoder &) = delete;

    /* Appends the sound of the packet to pcm, two floats a frame. False when the packet could not be read. */
    bool put(const std::shared_ptr<const Format> &format, const AVPacket *packet, int rate, std::vector<float> &pcm);

    /* The rest that is still inside, at the end of a file. */
    void finish(int rate, std::vector<float> &pcm);

    /* What comes next does not go on from what came before. */
    void skip();
    void close();

private:
    bool open(const std::shared_ptr<const Format> &format);
    bool drain(int rate, std::vector<float> &pcm);
    bool convert(int rate, std::vector<float> &pcm);

    std::shared_ptr<const Format> format_;
    AVCodecContext *codec_ = nullptr;
    AVFrame *frame_ = nullptr;
    SwrContext *swr_ = nullptr;
    /* what the converter was made for */
    int in_rate_ = 0, in_format_ = -1, out_rate_ = 0;
    AVChannelLayout in_layout_ = {};
};

} // namespace ss
