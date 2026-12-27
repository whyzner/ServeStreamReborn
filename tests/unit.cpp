/* Tests of the parts that need no network and no sound card. */
#include "../src/engine/address.h"
#include "../src/engine/base.h"
#include "../src/engine/retry.h"
#include "../src/engine/ring.h"
#include "../src/engine/timeline.h"

#include <cmath>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

using namespace ss;

static int checks, failed;

static void same(const std::string &is, const std::string &should, const char *what, int line)
{
    checks++;
    if (is != should) {
        failed++;
        printf("line %d: %s\n    is     \"%s\"\n    should \"%s\"\n", line, what, is.c_str(), should.c_str());
    }
}
static void same(long long is, long long should, const char *what, int line)
{
    same(std::to_string(is), std::to_string(should), what, line);
}
#define SAME(is, should) same(is, should, #is, __LINE__)
#define TRUE(what) same(!!(what), 1, #what, __LINE__)
#define FALSE(what) same(!!(what), 0, #what, __LINE__)

static std::string all(const ReadReply &r)
{
    static const char *const names[] = { "unknown", "pointer", "hls", "playlist", "page" };
    std::string s = names[(int) r.kind];
    for (auto &a : r.addresses) {
        s += " " + a;
    }
    return s;
}

static void addresses()
{
    const std::string from = "http://radio.example/dir/list?x=1";
    const std::string sbs = "https://radiolive.sbs.co.kr/powerfm/powerfm.stream/playlist.m3u8?token=abc&expires=1";

    /* the cases of the Android app */
    SAME(all(read_reply("text/plain", sbs, from)), "pointer " + sbs);
    SAME(all(read_reply("text/html;charset=UTF-8", "  " + sbs + "\r\n", from)), "pointer " + sbs);
    SAME(all(read_reply("text/plain", "\xEF\xBB\xBF" + sbs, from)), "pointer " + sbs);
    SAME(all(read_reply("application/json", "\"https:\\/\\/a.example\\/live\\/x.m3u8\"", from)), "pointer https://a.example/live/x.m3u8");
    SAME(all(read_reply("application/json", "{\"home\":\"https://www.example.com/\",\"url\":\"https:\\/\\/cdn.example\\/live\\/playlist.m3u8?t=1\"}", from)),
         "pointer https://cdn.example/live/playlist.m3u8?t=1");
    SAME(all(read_reply("application/json", "[\"https://only.example/page\"]", from)), "pointer https://only.example/page");
    SAME(all(read_reply("application/json", "{\"status\":\"off air\"}", from)), "page");
    SAME(all(read_reply("application/json", "{\"a\":\"https:\\/\\/c.example\\/x.m3u8?a=1\\u0026b=2\"}", from)), "pointer https://c.example/x.m3u8?a=1&b=2");
    SAME(all(read_reply("text/plain", "", from)), "page");
    SAME(all(read_reply("text/plain", "hello world", from)), "page");
    SAME(all(read_reply("text/html", "<html><body>https://a/b</body></html>", from)), "page");
    SAME(all(read_reply("text/plain", "https://a/b and more words", from)), "page");
    SAME(all(read_reply("text/plain", "https://a.example/" + std::string(16 * 1024, 'x'), from)).substr(0, 8), "playlist"); /* too long for a pointer */

    const std::string hls = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nseg1.aac\n";
    SAME(all(read_reply("application/vnd.apple.mpegurl", hls, from)), "hls");
    SAME(all(read_reply("text/plain", hls, from)), "hls");
    SAME(all(read_reply("audio/x-mpegurl", "#EXTM3U\r\n#EXT-X-TARGETDURATION:10\r\n", from)), "hls");
    SAME(all(read_reply("", "\xEF\xBB\xBF#EXTM3U\n#EXT-X-ENDLIST\n", from)), "hls");

    SAME(all(read_reply("audio/x-mpegurl", "#EXTM3U\n#EXTINF:-1,Radio\nhttp://a.example/stream\n", from)), "playlist http://a.example/stream");
    SAME(all(read_reply("audio/x-mpegurl", "live.mp3\r\n/root.mp3\n../up.mp3\n//other.example/x\n?y=2\n", from)),
         "playlist http://radio.example/dir/live.mp3 http://radio.example/root.mp3 http://radio.example/up.mp3 http://other.example/x http://radio.example/dir/list?y=2");
    SAME(all(read_reply("text/plain", "# comment\nhttp://a.example/1\nhttp://a.example/2\nhttp://a.example/1\n", from)), "playlist http://a.example/1 http://a.example/2");
    SAME(all(read_reply("audio/x-pn-realaudio", "rtsp://a.example/x.rm\n--stop--\n", from)), "playlist rtsp://a.example/x.rm");
    SAME(all(read_reply("audio/x-scpls", "[playlist]\nnumberofentries=2\nFile1=http://a.example:8000/\nTitle1=http://not.example/\nfile2=http://b.example/;\nLength1=-1\n", from)),
         "playlist http://a.example:8000/ http://b.example/;");
    SAME(all(read_reply("text/plain", "\r\n[Playlist]\r\nFile1=http://a.example/x\r\n", from)), "playlist http://a.example/x");
    SAME(all(read_reply("audio/x-scpls", "[playlist]\nNumberOfEntries=0\n", from)), "page");
    SAME(all(read_reply("video/x-ms-asf", "[Reference]\r\nRef1=http://a.example/x?MSWMExt=.asf\r\nRef2=http://a.example/y\r\n", from)),
         "playlist http://a.example/x?MSWMExt=.asf http://a.example/y");
    SAME(all(read_reply("video/x-ms-asf", "<ASX version=\"3.0\">\n<ENTRY><REF HREF = \"mms://a.example/x?a=1&amp;b=2\" /></ENTRY>\n<entry><ref href='http://b.example/y'></entry></ASX>", from)),
         "playlist mmsh://a.example/x?a=1&b=2 http://b.example/y");
    SAME(all(read_reply("application/xspf+xml", "<?xml version=\"1.0\"?>\n<playlist><trackList><track><location>http://a.example/x&amp;y</location></track></trackList></playlist>", from)),
         "playlist http://a.example/x&y");
    SAME(all(read_reply("application/xspf+xml", "<?xml version=\"1.0\"?><!DOCTYPE p [<!ENTITY e SYSTEM \"file:///etc/passwd\">]><playlist><location>&e;</location></playlist>", from)), "page");
    SAME(all(read_reply("audio/x-mpegurl", "#EXTM3U\nfile:///C:/secret.mp3\nC:\\x.mp3\njavascript:alert(1)\nhttp://a.example/x\n", from)),
         "playlist http://radio.example/dir/C:\\x.mp3 http://radio.example/dir/javascript:alert(1) http://a.example/x"); /* nothing from this PC */
    SAME(all(read_reply("application/octet-stream", std::string("\xFF\xFB\x90\x00", 4), from)), "unknown");

    FALSE(may_be_text("audio/mpeg"));
    FALSE(may_be_text("audio/aacp; charset=x"));
    FALSE(may_be_text("application/ogg"));
    FALSE(may_be_text("video/mp2t"));
    TRUE(may_be_text(""));
    TRUE(may_be_text("text/html; charset=UTF-8"));
    TRUE(may_be_text("application/json;charset=utf-8"));
    TRUE(may_be_text("audio/x-mpegurl"));
    TRUE(may_be_text("application/vnd.apple.mpegurl"));
    TRUE(may_be_text("AUDIO/X-SCPLS"));
    TRUE(may_be_text("video/x-ms-asf"));

    SAME(tidy_address("  http://a.example/x \n"), "http://a.example/x");
    SAME(tidy_address("\"https://a.example/x\""), "https://a.example/x");
    SAME(tidy_address("a.example:8000/live"), "http://a.example:8000/live");
    SAME(tidy_address("localhost:9000"), "http://localhost:9000");
    SAME(tidy_address("icy://a.example:8000"), "http://a.example:8000");
    SAME(tidy_address("HTTP://A.example/X"), "http://A.example/X");
    SAME(tidy_address("mms://a.example/x"), "mmsh://a.example/x");
    SAME(tidy_address("http://a.example/방송 1.mp3?q=가"), "http://a.example/%EB%B0%A9%EC%86%A1%201.mp3?q=%EA%B0%80");
    SAME(tidy_address("http://a.example/%EB%B0%A9.mp3"), "http://a.example/%EB%B0%A9.mp3");
    SAME(tidy_address("SBS 파워FM"), "");
    SAME(tidy_address("radio"), "");
    SAME(tidy_address("me@mail.example"), "");
    SAME(tidy_address("file:///C:/x.mp3"), "");
    SAME(tidy_address("http://"), "");
    SAME(tidy_address(""), "");

    SAME(join_address("http://a.example", "x"), "http://a.example/x");
    SAME(join_address("http://a.example/a/b/c?d", "../../../x"), "http://a.example/x");
    SAME(join_address("https://a.example/a/", "./x"), "https://a.example/a/x");
}

static void text()
{
    SAME(hosts_only("opens https://me:secret@a.example:8000/live/abc?token=1 now"), "opens https://a.example:8000/... now");
    SAME(hosts_only("http://a.example/ http://b.example"), "http://a.example http://b.example");
    SAME(hosts_only("'http://a.example/x?u=http://b.example/y'."), "'http://a.example/...'.");
    SAME(hosts_only("no address"), "no address");
    SAME(hosts_only("://"), "://");
    SAME(hosts_only("http://a@b@c/x"), "http://c/...");

    SAME(to_utf8("가나다 ABC"), "가나다 ABC");
    SAME(to_utf8("\xEF\xBB\xBF\xEA\xB0\x80"), "가");
    SAME(to_utf8("\xB0\xA1\xB3\xAA\xB4\xD9 - ABC"), "가나다 - ABC"); /* EUC-KR */
    SAME(to_utf8("Caf\xE9 del Mar"), "Café del Mar");
    SAME(to_utf8("\x93quoted\x94"), "“quoted”");
    SAME(to_utf8(""), "");
    TRUE(is_utf8("\xF0\x9F\x8E\xB5"));
    FALSE(is_utf8("\xC0\x80"));
    FALSE(is_utf8("\xED\xA0\x80"));
    FALSE(is_utf8("\xE0\x80\x80"));
    FALSE(is_utf8("\xF4\x90\x80\x80"));
    FALSE(is_utf8("\xEA\xB0"));
    FALSE(is_utf8("\x80"));
}

static void retries()
{
    Retry r;
    SAME(r.next(), 0);
    SAME(r.next(), 1000);
    r.spent(29000);
    SAME(r.next(), 1000);
    r.spent(1000);
    SAME(r.next(), 3000);
    r.spent(30000);
    SAME(r.next(), 10000);
    r.held(29999);
    SAME(r.next(), 10000);
    for (int i = 0; i < 4; i++) {
        r.spent(10 * 60 * 1000); /* the PC slept: that counts as a minute */
    }
    SAME(r.next(), 30000);
    for (int i = 0; i < 60; i++) {
        r.spent(60 * 1000);
    }
    SAME(r.next(), -1);
    r.held(30000);
    SAME(r.next(), 0);
}

static std::vector<float> steady(size_t frames)
{
    return std::vector<float>(frames * 2, 1.f);
}

static void ring()
{
    Ring r;
    r.reset(48000);
    std::vector<float> out(48000 * 2), in = steady(30000);
    SAME(r.read(out.data(), 480), 0);
    SAME(r.write(in.data(), 30000, 1000000, 48000, 0), 24000); /* half a second fits */
    SAME(r.at(), 1000000 - 30000 * 1000000LL / 48000);
    SAME(r.room(), 0);
    SAME(r.read(out.data(), 480), 480);
    TRUE(out[0] > 0 && out[0] < 0.01);               /* fades in, */
    for (int i = 1; i < 384; i++) {
        TRUE(out[i * 2] >= out[i * 2 - 2] && out[i * 2] - out[i * 2 - 2] < 0.004);
    }
    SAME((int) (out[479 * 2] * 1000), 1000);
    SAME(r.read(out.data(), 24000), 23520);           /* and out when it ends */
    SAME((int) (out[23000 * 2] * 1000), 1000);
    TRUE(out[23519 * 2] < 0.01);
    TRUE(out[23520 * 2] == 0 && out[24000 * 2 - 1] == 0);
    TRUE(r.silent());

    r.write(in.data(), 100, 0, 48000, 0);
    SAME(r.read(out.data(), 480), 0);                 /* too little to begin with */
    r.write(in.data(), 20000, 0, 48000, 0);
    SAME(r.read(out.data(), 4800), 4800);
    r.hold(true);
    const size_t before = r.frames();
    SAME(r.read(out.data(), 4800), 384);              /* a pause fades out and keeps the rest */
    SAME(before - r.frames(), 384);
    SAME(r.read(out.data(), 4800), 0);
    r.hold(false);
    SAME(r.read(out.data(), 4800), 4800);
    r.cut();
    SAME(r.frames(), 384);
    SAME(r.read(out.data(), 4800), 384);
    TRUE(out[383 * 2] < 0.01);
    SAME(r.write(in.data(), 100, 0, 44100, 0), 100);     /* made for another device: dropped */
    SAME(r.frames(), 0);

    /* another place in the broadcast: the old sound fades out, and what was decoded for it comes too late */
    r.write(in.data(), 20000, 0, 48000, 0);
    r.read(out.data(), 4800);
    r.next(1);
    SAME(r.frames(), 384);
    SAME(r.write(in.data(), 5000, 0, 48000, 0), 5000);
    SAME(r.frames(), 384);
    SAME(r.write(in.data(), 5000, 0, 48000, 1), 5000);
    SAME(r.frames(), 5384);

    /* the device was cut off at once: only the new sound is left, and it fades in */
    r.silenced();
    SAME(r.frames(), 5000);
    TRUE(r.silent());
    SAME(r.read(out.data(), 480), 480);
    TRUE(out[0] < 0.01);
    SAME((int) (out[479 * 2] * 1000), 1000);
    r.next(2);
    SAME(r.read(out.data(), 100), 100);               /* some of the way down was heard */
    r.silenced();
    SAME(r.frames(), 0);
    SAME(r.read(out.data(), 480), 0);
    r.write(in.data(), 3000, 0, 48000, 2);
    r.read(out.data(), 1000);
    r.silenced();                                     /* without a jump nothing is lost */
    SAME(r.frames(), 2000);
}

/* Packets with content of their own, as they come from a station. */
struct Sender {
    AVStream *stream;
    AVPacket *packet = av_packet_alloc();
    AVFormatContext *ic = avformat_alloc_context();
    explicit Sender(int wrap = 33)
    {
        stream = avformat_new_stream(ic, nullptr);
        stream->time_base = { 1, 90000 };
        stream->pts_wrap_bits = wrap;
    }
    ~Sender()
    {
        av_packet_free(&packet);
        avformat_free_context(ic);
    }
    /* the packet with this number: 20 ms each */
    const AVPacket *get(int number, int64_t first_ts, bool stamps = true, int content = -1)
    {
        av_packet_unref(packet);
        av_new_packet(packet, 8);
        const int64_t c = content < 0 ? number : content;
        memcpy(packet->data, &c, 8);
        packet->dts = packet->pts = stamps ? first_ts + number * 1800LL : AV_NOPTS_VALUE;
        if (stamps && stream->pts_wrap_bits == 33) {
            packet->dts = packet->pts = packet->dts & ((1LL << 33) - 1);
        }
        packet->duration = 1800;
        return packet;
    }
};

static void timeline()
{
    const int64_t SEC = 1000000;
    {   /* a radio server that begins again with something from before the break */
        Sender s;
        Timeline t(0);
        int64_t now = 0;
        t.connected(false, now);
        for (int i = 0; i < 100; i++) {
            const Timeline::Spot p = t.put(s.get(i, 0, false), s.stream, now += 20000);
            TRUE(p.take && p.follows);
            SAME(p.at, i * 20000);
        }
        SAME(t.broke_off(), 0);
        t.connected(false, now += SEC);
        for (int i = 60; i < 100; i++) {
            FALSE(t.put(s.get(i, 0, false), s.stream, now).take);
        }
        const Timeline::Spot p = t.put(s.get(100, 0, false), s.stream, now);
        TRUE(p.take && p.follows);
        SAME(p.missing, 0);
        SAME(p.at, 100 * 20000);
        FALSE(t.same_again());
    }
    {   /* a connection that begins in the middle of a frame: what is read first is no packet */
        Sender s;
        Timeline t(0);
        t.connected(false, 0);
        for (int i = 0; i < 100; i++) { FALSE(t.doubts(s.get(i, 0, false))); t.put(s.get(i, 0, false), s.stream, 1000); }
        t.broke_off();
        t.connected(false, 2000);
        TRUE(t.doubts(s.get(0, 0, false, 777777)));
        FALSE(t.doubts(s.get(80, 0, false)));
        for (int i = 80; i < 90; i++) { FALSE(t.put(s.get(i, 0, false), s.stream, 3000).take); }
        TRUE(t.doubts(s.get(0, 0, false, 888888)));
        for (int i = 90; i < 100; i++) { FALSE(t.put(s.get(i, 0, false), s.stream, 3000).take); }
        FALSE(t.doubts(s.get(100, 0, false)));
        TRUE(t.put(s.get(100, 0, false), s.stream, 3000).follows);
        FALSE(t.doubts(s.get(101, 0, false)));
    }
    {   /* it comes back too late: how much is missing shows when it breaks off again */
        Sender s;
        Timeline t(0);
        int64_t now = 0;
        t.connected(false, now);
        for (int i = 0; i < 200; i++) { t.put(s.get(i, 0, false), s.stream, i < 100 ? now : now += 20000); }  /* a burst of 2 s */
        t.broke_off();
        t.connected(false, now += 5 * SEC);
        for (int i = 350; i < 550; i++) {
            const Timeline::Spot p = t.put(s.get(i, 0, false), s.stream, i < 450 ? now : now += 20000);
            TRUE(p.take);
            if (i == 350) { SAME(p.missing, -1); FALSE(p.follows); }
        }
        TRUE(std::llabs(t.broke_off() - 3 * SEC) < 50000);
    }
    {   /* HLS: the timestamps belong to the broadcast, also across their wrap */
        Sender s;
        Timeline t(0);
        int64_t now = 0, first = (1LL << 33) - 50 * 1800;
        t.connected(true, now);
        for (int i = 0; i < 100; i++) { TRUE(t.put(s.get(i, first), s.stream, now += 20000).follows); }
        SAME(t.end(), 100 * 20000);
        t.broke_off();
        t.connected(true, now += 3 * SEC);
        for (int i = 50; i < 100; i++) { FALSE(t.put(s.get(i, first), s.stream, now).take); }
        TRUE(t.put(s.get(100, first), s.stream, now).follows);
        t.broke_off();
        t.connected(true, now += 10 * SEC);
        Timeline::Spot p = t.put(s.get(400, first), s.stream, now);
        TRUE(p.take && !p.follows);
        SAME(p.missing, 299 * 20000);
        /* a segment that could not be loaded */
        t.put(s.get(401, first), s.stream, now);
        p = t.put(s.get(502, first), s.stream, now += 2 * SEC);
        TRUE(p.take && !p.follows);
        SAME(p.missing, 100 * 20000);
        SAME(p.at, 103 * 20000);
    }
    {   /* silence: many packets are the same, and only the timestamps tell */
        Sender s;
        Timeline t(0);
        int64_t now = 0;
        t.connected(true, now);
        for (int i = 0; i < 100; i++) { t.put(s.get(i, 0, true, 7), s.stream, now += 20000); }
        t.broke_off();
        t.connected(true, now += SEC);
        for (int i = 80; i < 100; i++) { FALSE(t.put(s.get(i, 0, true, 7), s.stream, now).take); }
        TRUE(t.put(s.get(100, 0, true, 7), s.stream, now).follows);
    }
    {   /* a file that comes without its length, asked for twice */
        Sender s;
        Timeline t(0);
        t.connected(false, 0);
        for (int i = 0; i < 100; i++) { t.put(s.get(i, 0, false), s.stream, 1000); }
        FALSE(t.same_again());
        t.broke_off();
        t.connected(false, 2000);
        for (int i = 0; i < 100; i++) { t.put(s.get(i, 0, false), s.stream, 3000); }
        TRUE(t.same_again());
    }
    {   /* another place in a file */
        Sender s;
        Timeline t(0);
        t.connected(false, 0);
        for (int i = 0; i < 10; i++) { t.put(s.get(i, 0), s.stream, 1000); }
        t.jump(60 * SEC);
        const Timeline::Spot p = t.put(s.get(3000, 0), s.stream, 2000);
        TRUE(p.take && p.follows);
        SAME(p.at, 60 * SEC);
    }
}

int main()
{
    addresses();
    text();
    retries();
    ring();
    timeline();
    printf("%d checks, %d failed\n", checks, failed);
    return failed ? 1 : 0;
}
