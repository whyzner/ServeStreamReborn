#pragma once
/*
 * One connection to a station: finds the stream behind the address, opens it
 * and hands over its packets. When it breaks off, it is done; the caller makes
 * another one.
 */
#include "trouble.h"

#include <atomic>
#include <memory>
#include <string>

extern "C" {
#include <libavformat/avformat.h>
}

namespace ss {

/* How the sound of a station is packed. The decoder starts anew whenever this is another object. */
struct Format {
    AVCodecParameters *par = nullptr;
    AVRational base = { 0, 1 };
    std::string codec; /* "MP3" */
    int kbps = 0;      /* 0: not said */

    Format() = default;
    Format(const Format &) = delete;
    Format &operator=(const Format &) = delete;
    ~Format() { avcodec_parameters_free(&par); }
};

class Connection {
public:
    /* Everything that waits for the network gives up once stop is set. */
    explicit Connection(const std::atomic<bool> &stop);
    ~Connection();
    Connection(const Connection &) = delete;
    Connection &operator=(const Connection &) = delete;

    /* away: how long ago the last packet came, for one that follows another; -1 for the first one. */
    Trouble open(const std::string &address, int64_t away_us);

    /* The next packet of the sound: 0, or an error of FFmpeg when there is none any more. */
    int read(AVPacket *packet);

    /* Goes to another place in a file. */
    int seek(int64_t to_us);

    const AVStream *stream() const { return ic_->streams[stream_]; }
    std::shared_ptr<const Format> format() const { return format_; }
    bool is_hls() const;
    bool is_radio() const { return radio_; }  /* its server says so, whatever else it claims */
    int64_t length_us() const;                /* 0 for a broadcast */
    int64_t start_us() const;
    bool certificate_failed() const { return insecure_; }

    /* What the station calls what is on now. changed: since the last time this was asked. */
    std::string title(bool *changed);

    /*
     * Once for the whole program. certificates: the file with those that are trusted, as UTF-8; without
     * one no certificate is checked. agent: how the program calls itself to a station.
     */
    static void init(const std::string &certificates, const std::string &agent);

private:
    static int waiting(void *self);
    static int nested(AVFormatContext *ic, AVIOContext **pb, const char *url, int flags, AVDictionary **options);
    int request(const std::string &url, AVIOContext **pb);
    Trouble start(const std::string &url, AVIOContext *pb, int64_t away_us);
    void options(AVDictionary **o, const char *url, bool check) const;
    bool blame_certificate(const char *url);
    void within(int64_t us);
    void close();

    const std::atomic<bool> &stop_;
    std::atomic<int64_t> deadline_{ INT64_MAX };
    AVFormatContext *ic_ = nullptr;
    AVIOContext *pb_ = nullptr; /* opened by us, not by the demuxer */
    int (*open_nested_)(AVFormatContext *, AVIOContext **, const char *, int, AVDictionary **) = nullptr;
    int stream_ = -1;
    bool radio_ = false;
    bool insecure_ = false;
    int64_t heard_at_ = 0;
    std::shared_ptr<Format> format_;
    std::string title_;
    bool title_new_ = false;
};

} // namespace ss
