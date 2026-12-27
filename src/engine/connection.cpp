#include "connection.h"

#include "address.h"
#include "base.h"

#include <cstring>
#include <deque>
#include <map>
#include <mutex>
#include <thread>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavutil/opt.h>
}

namespace ss {

/* How long the parts of opening a station may take, and how long it may send nothing. */
static const int64_t REQUEST = 10 * 1000000LL;
static const int64_t OPEN = 20 * 1000000LL;
static const int64_t SILENCE = 10 * 1000000LL;
static const int64_t SILENCE_HLS = 20 * 1000000LL; /* it comes in pieces of several seconds */

/* What has a destructor here is never destroyed: the thread of a connection may outlive the end of the program by a moment. */
static std::string &g_certificates = *new std::string, &g_agent = *new std::string;

/* ---- what FFmpeg complains about, for the log and to tell one failure from another ---- */

struct Complaints {
    std::string last;
    int lines = 0;
    int64_t since = 0;
};
static std::mutex g_mutex;
static std::map<std::thread::id, Complaints *> &g_complaints = *new std::map<std::thread::id, Complaints *>; /* by the thread that opens a connection */

static void complain(void *context, int level, const char *format, va_list args)
{
    if (level > AV_LOG_WARNING) {
        return;
    }
    char line[800];
    int prefix = 1;
    av_log_format_line2(context, level, format, args, line, sizeof line, &prefix);
    size_t n = strlen(line);
    while (n && (line[n - 1] == '\n' || line[n - 1] == '\r')) {
        line[--n] = 0;
    }
    if (!n) {
        return;
    }
    bool write = false;
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        auto it = g_complaints.find(std::this_thread::get_id());
        if (it != g_complaints.end()) {
            Complaints &c = *it->second;
            const int64_t now = now_us();
            if (now - c.since > 10 * 1000000LL) {
                c.since = now;
                c.lines = 0;
            }
            write = ++c.lines <= 12; /* a damaged stream has something to say about every packet */
            if (level <= AV_LOG_ERROR) {
                c.last = line;
            }
        }
    }
    if (write) {
        log("  %s", line);
    }
}

class Listening {
public:
    Listening()
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        Complaints *&slot = g_complaints[std::this_thread::get_id()];
        outer_ = slot;
        slot = &mine_;
    }
    ~Listening()
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (outer_) {
            g_complaints[std::this_thread::get_id()] = outer_;
        } else {
            g_complaints.erase(std::this_thread::get_id());
        }
    }
    static bool heard(const char *what)
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        auto it = g_complaints.find(std::this_thread::get_id());
        return it != g_complaints.end() && it->second->last.find(what) != std::string::npos;
    }
    static void forget()
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        auto it = g_complaints.find(std::this_thread::get_id());
        if (it != g_complaints.end()) {
            it->second->last.clear();
        }
    }

private:
    Complaints mine_;
    Complaints *outer_;
};

const char *name_of(Trouble t)
{
    switch (t) {
    case Trouble::None: return "none";
    case Trouble::NoSuchHost: return "no such host";
    case Trouble::NoAnswer: return "no answer";
    case Trouble::Denied: return "denied";
    case Trouble::NotFound: return "not found";
    case Trouble::Busy: return "busy";
    case Trouble::NotSound: return "not sound";
    case Trouble::Unsupported: return "unsupported";
    case Trouble::BrokeOff: return "broke off";
    case Trouble::Other: break;
    }
    return "other";
}

bool may_pass(Trouble t)
{
    return t == Trouble::NoSuchHost || t == Trouble::NoAnswer || t == Trouble::Busy || t == Trouble::BrokeOff;
}

static Trouble trouble_of(int error)
{
    switch (error) {
    case AVERROR_HTTP_UNAUTHORIZED:
    case AVERROR_HTTP_FORBIDDEN:
        return Trouble::Denied;
    case AVERROR_HTTP_NOT_FOUND:
        return Trouble::NotFound;
    case AVERROR_HTTP_TOO_MANY_REQUESTS:
    case AVERROR_HTTP_SERVER_ERROR:
        return Trouble::Busy;
    case AVERROR_HTTP_BAD_REQUEST:
    case AVERROR_HTTP_OTHER_4XX:
        return Trouble::NotFound;
    case AVERROR_INVALIDDATA:
    case AVERROR_STREAM_NOT_FOUND:
        return Trouble::NotSound;
    case AVERROR_DECODER_NOT_FOUND:
    case AVERROR_DEMUXER_NOT_FOUND:
    case AVERROR_PROTOCOL_NOT_FOUND:
        return Trouble::Unsupported;
    default:
        break;
    }
    if (Listening::heard("resolve hostname")) {
        return Trouble::NoSuchHost;
    }
    /* EIO, ETIMEDOUT, ECONNREFUSED, EOF in the middle of the headers ... */
    return Trouble::NoAnswer;
}

void Connection::init(const std::string &certificates, const std::string &agent)
{
    g_certificates = certificates;
    g_agent = agent;
    av_log_set_callback(complain);
    avformat_network_init();
}

Connection::Connection(const std::atomic<bool> &stop) : stop_(stop)
{
}

Connection::~Connection()
{
    close();
}

void Connection::close()
{
    if (ic_) {
        avformat_close_input(&ic_);
    }
    if (pb_) {
        avio_closep(&pb_);
    }
    stream_ = -1;
}

int Connection::waiting(void *self)
{
    const Connection *c = static_cast<Connection *>(self);
    return c->stop_.load() || now_us() > c->deadline_.load();
}

void Connection::within(int64_t us)
{
    deadline_ = us == INT64_MAX ? us : now_us() + us;
}

static bool has_password(const char *url)
{
    const char *host = strstr(url, "://");
    if (!host) {
        return false;
    }
    host += 3;
    const size_t n = strcspn(host, "/?#");
    return memchr(host, '@', n) != nullptr;
}

void Connection::options(AVDictionary **o, const char *url, bool check) const
{
    av_dict_set(o, "user_agent", g_agent.c_str(), 0);
    av_dict_set(o, "rw_timeout", "15000000", 0);
    /* a file goes on where it broke off; a broadcast is opened again by the caller, who knows what is missing */
    av_dict_set(o, "reconnect", "1", 0);
    av_dict_set(o, "reconnect_delay_max", "10", 0);
    if (!strncmp(url, "rtsp:", 5)) {
        /* the sound inside the connection that is there anyway: UDP does not get through most networks, and that takes 10 s to find out */
        av_dict_set(o, "rtsp_flags", "prefer_tcp", 0);
        av_dict_set(o, "timeout", "15000000", 0);
    }
    if (!strncmp(url, "https", 5) && !g_certificates.empty()) {
        av_dict_set(o, "ca_file", g_certificates.c_str(), 0);
        av_dict_set(o, "tls_verify", check ? "1" : "0", 0);
    }
}

/*
 * A station whose certificate has run out, or belongs to another name, plays
 * all the same, like the many that have none (http). Only a password is not
 * handed to a server that cannot say who it is.
 */
bool Connection::blame_certificate(const char *url)
{
    if (strncmp(url, "https", 5) || insecure_ || !Listening::heard("certificate verify failed")) {
        return false;
    }
    log("the certificate does not hold: %s", url);
    if (has_password(url)) {
        return false;
    }
    insecure_ = true;
    return true;
}

int Connection::request(const std::string &url, AVIOContext **pb)
{
    AVIOInterruptCB interrupt = { waiting, this };
    for (;;) {
        AVDictionary *o = nullptr;
        options(&o, url.c_str(), !insecure_);
        Listening::forget();
        const int r = avio_open2(pb, url.c_str(), AVIO_FLAG_READ, &interrupt, &o);
        av_dict_free(&o);
        if (r >= 0 || !blame_certificate(url.c_str())) {
            return r;
        }
    }
}

/* What a demuxer opens by itself: the lists and segments of HLS. */
int Connection::nested(AVFormatContext *ic, AVIOContext **pb, const char *url, int flags, AVDictionary **given)
{
    Connection *c = static_cast<Connection *>(ic->opaque);
    for (;;) {
        AVDictionary *o = nullptr;
        if (given) {
            av_dict_copy(&o, *given, 0);
        }
        c->options(&o, url, !c->insecure_);
        Listening::forget();
        const int r = c->open_nested_(ic, pb, url, flags, &o);
        av_dict_free(&o);
        if (r >= 0 || !c->blame_certificate(url)) {
            return r;
        }
    }
}

static std::string option(void *of, const char *name)
{
    uint8_t *value = nullptr;
    std::string s;
    if (of && av_opt_get(of, name, AV_OPT_SEARCH_CHILDREN, &value) >= 0 && value) {
        s = (const char *) value;
    }
    av_free(value);
    return s;
}

/* The text of a reply, up to 64 KB; "" as soon as it turns out to be something else. */
static std::string read_text(AVIOContext *pb)
{
    std::string text;
    unsigned char buffer[4096];
    while (text.size() < 64 * 1024) {
        const int n = avio_read_partial(pb, buffer, sizeof buffer);
        if (n <= 0) {
            break;
        }
        for (int i = 0; i < n; i++) {
            if (buffer[i] < 9 || (buffer[i] == 0xFF && (i + 1 < n ? buffer[i + 1] >= 0xE0 && buffer[i + 1] != 0xFE : false))) {
                return ""; /* no text has such bytes; the second is how MP3 and AAC begin */
            }
        }
        text.append((const char *) buffer, n);
    }
    return text;
}

Trouble Connection::open(const std::string &address, int64_t away_us)
{
    Listening listening;
    std::deque<std::string> todo{ address };
    Trouble last = Trouble::NotSound;

    for (int looked = 0; !todo.empty() && looked < 12 && !stop_; looked++) {
        const std::string url = todo.front();
        todo.pop_front();
        close();
        if (!is_web(url)) {
            if ((last = start(url, nullptr, away_us)) == Trouble::None) {
                return last;
            }
            continue;
        }

        AVIOContext *pb = nullptr;
        within(REQUEST);
        const int r = request(url, &pb);
        if (r < 0) {
            last = trouble_of(r);
            log("  %s: %s", url.c_str(), name_of(last));
            continue;
        }
        const std::string mime = option(pb, "mime_type");
        if (!may_be_text(mime)) {
            if ((last = start(url, pb, away_us)) == Trouble::None) {
                return last;
            }
            continue;
        }

        std::string from = option(pb, "location"); /* after redirects */
        if (from.empty()) {
            from = url;
        }
        const std::string text = read_text(pb);
        avio_closep(&pb);
        const ReadReply reply = read_reply(mime, text, from);
        switch (reply.kind) {
        case Reply::Pointer:
        case Reply::Playlist:
            log("  %s leads to %s%s", url.c_str(), reply.addresses[0].c_str(), reply.addresses.size() > 1 ? " and others" : "");
            todo.insert(todo.begin(), reply.addresses.begin(), reply.addresses.end());
            break;
        case Reply::Page:
            log("  %s answers with a page (%s)", url.c_str(), mime.c_str());
            last = Trouble::NotSound;
            break;
        case Reply::Hls:
        case Reply::Unknown:
            if ((last = start(url, nullptr, away_us)) == Trouble::None) {
                return last;
            }
            break;
        }
    }
    close();
    return stop_ ? Trouble::BrokeOff : last;
}

static std::string codec_name(AVCodecID id)
{
    switch (id) {
    case AV_CODEC_ID_MP3: return "MP3";
    case AV_CODEC_ID_MP2: return "MP2";
    case AV_CODEC_ID_MP1: return "MP1";
    case AV_CODEC_ID_AAC:
    case AV_CODEC_ID_AAC_LATM: return "AAC";
    case AV_CODEC_ID_VORBIS: return "Vorbis";
    case AV_CODEC_ID_OPUS: return "Opus";
    case AV_CODEC_ID_FLAC: return "FLAC";
    case AV_CODEC_ID_ALAC: return "ALAC";
    case AV_CODEC_ID_AC3: return "AC-3";
    case AV_CODEC_ID_EAC3: return "E-AC-3";
    case AV_CODEC_ID_WMAV1:
    case AV_CODEC_ID_WMAV2:
    case AV_CODEC_ID_WMAPRO:
    case AV_CODEC_ID_WMALOSSLESS:
    case AV_CODEC_ID_WMAVOICE: return "WMA";
    default: break;
    }
    std::string s = id >= AV_CODEC_ID_FIRST_AUDIO && id < AV_CODEC_ID_ADPCM_IMA_QT ? "PCM" : avcodec_get_name(id);
    for (char &c : s) {
        c = c >= 'a' && c <= 'z' ? (char) (c - 32) : c;
    }
    return s;
}

/* The length of the AAC frame that begins here, 0 when none does. */
static int adts(const uint8_t *d)
{
    const int n = (d[3] & 3) << 11 | d[4] << 3 | d[5] >> 5;
    return d[0] == 0xFF && (d[1] & 0xF6) == 0xF0 && (d[2] >> 2 & 15) < 13 && n > 7 ? n : 0;
}

/*
 * An AAC broadcast begins in the middle of a frame. FFmpeg takes the first
 * bytes there that look like a header for one, once in fourteen times wrongly,
 * and may then cut one of the next frames in two. So go to the first frame that
 * has others right behind it. What was read for the guess is still in the buffer.
 */
static void to_first_frame(AVIOContext *pb)
{
    const uint8_t *const d = pb->buf_ptr;
    const int64_t end = pb->buf_end - pb->buf_ptr;
    for (int64_t i = 0; i + 7 <= end; i++) {
        int frames = 0;
        int64_t at = i;
        while (frames < 4 && at + 7 <= end) {
            const int n = adts(d + at);
            /* the kind of sound does not change from one frame to the next */
            if (!n || d[at + 1] != d[i + 1] || d[at + 2] != d[i + 2] || (d[at + 3] ^ d[i + 3]) & 0xC0) {
                frames = 0;
                break;
            }
            frames++;
            at += n;
        }
        if (frames >= 2) {
            avio_skip(pb, i);
            return;
        }
    }
}

/*
 * What kind of stream this is. FFmpeg would read four seconds of an MP3
 * broadcast before it is sure, and the listener would wait for them; a few
 * frames in a row tell as much. Null: leave it to FFmpeg after all.
 */
static const AVInputFormat *guess(AVIOContext *pb, const char *url)
{
    for (unsigned size = 4096; size <= 16384; size *= 2) {
        const AVInputFormat *f = nullptr;
        const int score = av_probe_input_buffer2(pb, &f, url, nullptr, 0, size); /* puts back what it read */
        if (f && score >= AVPROBE_SCORE_RETRY) {
            if (!strcmp(f->name, "aac")) {
                to_first_frame(pb);
            }
            return f;
        }
        if (score < 0 && score != AVERROR_INVALIDDATA) {
            break;
        }
    }
    return nullptr;
}

/* Opens the stream itself. pb, if there is one, is its connection already and belongs to us from here on. */
Trouble Connection::start(const std::string &url, AVIOContext *pb, int64_t away_us)
{
    int r;
    AVDictionary *o = nullptr;

    pb_ = pb;
    within(OPEN);
    ic_ = avformat_alloc_context();
    if (!ic_) {
        return Trouble::Other;
    }
    ic_->interrupt_callback = { waiting, this };
    ic_->opaque = this;
    open_nested_ = ic_->io_open;
    ic_->io_open = nested;
    ic_->pb = pb;
    ic_->max_analyze_duration = 3 * AV_TIME_BASE;
    options(&o, url.c_str(), !insecure_);
    if (away_us >= 0) {
        /* an HLS list still holds some of what was sent while we were away; its segments last 2 s or more */
        const int64_t away = away_us / 1000000;
        av_dict_set_int(&o, "live_start_index", away > 90 ? -3 : -(3 + away / 2), 0);
    }
    Listening::forget();
    r = avformat_open_input(&ic_, url.c_str(), pb ? guess(pb, url.c_str()) : nullptr, &o); /* frees ic_ when it fails */
    av_dict_free(&o);
    if (r >= 0) {
        r = avformat_find_stream_info(ic_, nullptr);
    }
    if (r >= 0) {
        r = av_find_best_stream(ic_, AVMEDIA_TYPE_AUDIO, -1, -1, nullptr, 0);
    }
    if (r < 0) {
        const Trouble t = trouble_of(r);
        char why[128];
        av_strerror(r, why, sizeof why);
        log("  cannot open %s: %s (%s)", url.c_str(), why, name_of(t));
        close();
        return t;
    }
    stream_ = r;
    for (unsigned i = 0; i < ic_->nb_streams; i++) {
        if ((int) i != stream_) {
            ic_->streams[i]->discard = AVDISCARD_ALL; /* do not load pictures and other qualities */
        }
    }

    const AVStream *s = ic_->streams[stream_];
    if (!avcodec_find_decoder(s->codecpar->codec_id)) {
        log("  no decoder for %s", avcodec_get_name(s->codecpar->codec_id));
        close();
        return Trouble::Unsupported;
    }
    format_ = std::make_shared<Format>();
    format_->par = avcodec_parameters_alloc();
    if (!format_->par || avcodec_parameters_copy(format_->par, s->codecpar) < 0) {
        close();
        return Trouble::Other;
    }
    format_->base = s->time_base;
    format_->codec = codec_name(s->codecpar->codec_id);
    const std::string icy = option(ic_->pb, "icy_metadata_headers");
    radio_ = !icy.empty();
    int64_t bits = s->codecpar->bit_rate;
    const size_t br = icy.find("icy-br:");
    if (br != std::string::npos && atoi(icy.c_str() + br + 7) > 0) {
        bits = atoi(icy.c_str() + br + 7) * 1000LL;
    }
    format_->kbps = (int) ((bits + 500) / 1000);
    title_.clear();
    title_new_ = false;
    title(nullptr);
    heard_at_ = now_us();
    log("  plays %s: %s, %s %d kbps, %d Hz, %d channel(s)%s%s", url.c_str(), ic_->iformat->name, format_->codec.c_str(), format_->kbps,
        s->codecpar->sample_rate, s->codecpar->ch_layout.nb_channels, radio_ ? ", radio" : "", length_us() > 0 ? ", a file" : "");
    return Trouble::None;
}

bool Connection::is_hls() const
{
    return ic_ && !strcmp(ic_->iformat->name, "hls");
}

int64_t Connection::length_us() const
{
    return ic_ && !radio_ && ic_->duration != AV_NOPTS_VALUE && ic_->duration > 0 ? ic_->duration : 0;
}

int64_t Connection::start_us() const
{
    return ic_ && ic_->start_time != AV_NOPTS_VALUE ? ic_->start_time : 0;
}

int Connection::read(AVPacket *packet)
{
    Listening listening;
    const int64_t limit = is_hls() ? SILENCE_HLS : SILENCE;
    for (;;) {
        /* counted from the last sound: pictures that go on do not make a broadcast */
        deadline_ = heard_at_ + limit;
        const int r = av_read_frame(ic_, packet);
        if (stop_) {
            av_packet_unref(packet);
            return AVERROR_EXIT;
        }
        if (r == AVERROR(EAGAIN)) {
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
            if (now_us() > heard_at_ + limit) {
                return AVERROR(ETIMEDOUT);
            }
            continue;
        }
        if (r < 0) {
            return r == AVERROR_EXIT || now_us() > heard_at_ + limit ? AVERROR(ETIMEDOUT) : r;
        }
        if (packet->stream_index != stream_ || packet->size <= 0 || (packet->flags & AV_PKT_FLAG_CORRUPT)) {
            av_packet_unref(packet);
            continue;
        }
        heard_at_ = now_us();
        if (ic_->event_flags & AVFMT_EVENT_FLAG_METADATA_UPDATED) {
            ic_->event_flags &= ~AVFMT_EVENT_FLAG_METADATA_UPDATED;
            title(nullptr);
        }
        return 0;
    }
}

int Connection::seek(int64_t to_us)
{
    Listening listening;
    within(OPEN);
    const int64_t at = to_us + start_us();
    const int r = avformat_seek_file(ic_, -1, INT64_MIN, at, at, 0);
    heard_at_ = now_us();
    return r;
}

std::string Connection::title(bool *changed)
{
    std::string t;
    const AVDictionaryEntry *e = av_dict_get(ic_->metadata, "StreamTitle", nullptr, 0);
    if (e) {
        t = to_utf8(e->value);
    } else if (!radio_ && (e = av_dict_get(ic_->metadata, "title", nullptr, 0))) {
        t = to_utf8(e->value);
        if ((e = av_dict_get(ic_->metadata, "artist", nullptr, 0)) && e->value[0]) {
            t = to_utf8(e->value) + " - " + t;
        }
    }
    const size_t a = t.find_first_not_of(" \t\r\n"), b = t.find_last_not_of(" \t\r\n");
    t = a == std::string::npos ? "" : t.substr(a, b - a + 1);
    if (t != title_) {
        title_ = t;
        title_new_ = true;
    }
    if (changed) {
        *changed = title_new_;
        title_new_ = false;
    }
    return title_;
}

} // namespace ss
