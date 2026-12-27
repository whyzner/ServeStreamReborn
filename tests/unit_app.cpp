/* Tests of what the program keeps: JSON, the list of stations and the backup of the phone. */
#include "../src/app/json.h"
#include "../src/app/stations.h"

#include <cstdio>
#include <map>
#include <string>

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

/* In memory; what begins with "JPEG" is a picture. */
class Kept : public Pictures {
public:
    std::map<int, std::string> all;
    bool read(int id, std::string &bytes) override
    {
        const auto i = all.find(id);
        if (i == all.end()) return false;
        bytes = i->second;
        return true;
    }
    bool write(int id, const std::string &bytes) override
    {
        if (bytes.compare(0, 4, "JPEG")) return false;
        all[id] = bytes;
        return true;
    }
    void remove(int id) override { all.erase(id); }
};

static std::string again(const std::string &text)
{
    json::Value v;
    std::string why;
    return json::read(text, v, &why) ? v.write() : "! " + why;
}

static void reading()
{
    using json::Value;
    SAME(again("{}"), "{}");
    SAME(again(" [ ] "), "[]");
    SAME(again("\xEF\xBB\xBF{\"a\":1}"), "{\"a\":1}");
    SAME(again("{\"a\" : [1, -2, 3.5, 1e3, true, false, null, \"x\"]}"), "{\"a\":[1,-2,3.5,1000,true,false,null,\"x\"]}");
    SAME(again("\"\\u0041\\n\\t\\\"\\\\\\/\\b\""), "\"A\\n\\t\\\"\\\\/\\u0008\"");
    SAME(again("\"\\ud55c\\uAE00 \\ud83d\\ude00\""), "\"한글 😀\"");
    SAME(again("\"\\ud83d x\""), "\"\xEF\xBF\xBD x\"");
    SAME(again("\"\\ud83d\\u0041\""), "\"\xEF\xBF\xBD" "A\"");
    SAME(again("\"\\udc00\""), "\"\xEF\xBF\xBD\"");
    SAME(again("\"\xB0\xA1\""), "\"\xEF\xBF\xBD\xEF\xBF\xBD\"");    /* 가 as EUC-KR has it */
    SAME(again("\"\xED\xA0\x80\""), "\"\xEF\xBF\xBD\xEF\xBF\xBD\xEF\xBF\xBD\"");
    SAME(again("1766900000000"), "1766900000000");
    SAME(again("9223372036854775807"), "9.2233720368547758e+18");
    SAME(again("\"a\nb\""), "\"a\\nb\"");
    for (const char *bad : { "", " ", "{", "[1", "[1,]", "{\"a\"}", "{\"a\":}", "{a:1}", "tru", "01x", "-", "1.", "1e", "\"abc", "\"\\x\"", "\"\\u12\"", "{} x",
                             "[1 2]", "{\"a\":1,}", "nul", "1e999" }) {
        json::Value v;
        TRUE(!json::read(bad, v) && v.is(Value::Null));
    }
    std::string deep(100000, '[');
    SAME(again(deep), "! too deep at 101");
    std::string ok = std::string(90, '[') + std::string(90, ']');
    SAME(again(ok), ok);

    Value v;
    TRUE(json::read("{\"n\":\"80\",\"t\":80,\"b\":true,\"s\":\"true\",\"a\":1,\"a\":2,\"z\":null,\"x\":\"8a\"}", v));
    SAME(v.find("n")->number(), 80);
    SAME(v.find("t")->text(), "80");
    SAME(v.find("x")->number(-1), -1);
    TRUE(v.find("b")->truth() && v.find("s")->truth() && !v.find("n")->truth());
    SAME(v.find("a")->number(), 2);
    SAME(v.find("z")->text("nothing"), "nothing");
    TRUE(v.find("q") == nullptr);
    v.set("a", Value::of("new"));
    SAME(v.find("a")->text(), "new");

    for (const char *t : { "", "f", "fo", "foo", "foob", "fooba", "foobar" }) {
        std::string b;
        TRUE(json::from_base64(json::to_base64(t), b) && b == t);
    }
    SAME(json::to_base64("foob"), "Zm9vYg==");
    std::string b;
    TRUE(json::from_base64("Zm9v\r\nYmFy\n", b) && b == "foobar");
    TRUE(json::from_base64("Zm9vYg", b) && b == "foob");
    TRUE(!json::from_base64("Zm9v*", b));
    TRUE(!json::from_base64("Z", b));
    TRUE(!json::from_base64("Zg==Zg==", b));
    std::string every;
    for (int i = 0; i < 256; i++) every += (char) i;
    TRUE(json::from_base64(json::to_base64(every), b) && b == every);
}

static std::string parts(const std::string &a)
{
    const Parts p = parts_of(a);
    return p.protocol + "|" + (p.has_user ? p.user + ":" + p.password : "-") + "|" + p.host + "|" + std::to_string(p.port) + "|" + p.path + "|" + (p.has_query ? p.query : "-") + "|"
            + (p.has_reference ? p.reference : "-");
}

static void addresses()
{
    SAME(parts("http://a.example"), "http|-|a.example|-1||-|-");
    SAME(parts("HTTPS://A.example:8443/x/y?p=1&q=2#z"), "https|-|A.example|8443|/x/y|p=1&q=2|z");
    SAME(parts("http://me:s%40cret@a.example:80/x"), "http|me:s@cret|a.example|80|/x|-|-");
    SAME(parts("http://me@a.example/x"), "http|-|a.example|-1|/x|-|-");
    SAME(parts("http://[::1]:8000/live"), "http|-|[::1]|8000|/live|-|-");
    SAME(parts("http://[::1]/live"), "http|-|[::1]|-1|/live|-|-");
    SAME(parts("http://a/%ED%95%9C%EA%B8%80%20b.mp3?q=%2B&r=a+b"), "http|-|a|-1|/한글 b.mp3|q=+&r=a+b|-");
    SAME(parts("http://a/100%25?x=%23%3F"), "http|-|a|-1|/100%25|x=%23%3F|-");
    SAME(parts("http://a/%B0%A1"), "http|-|a|-1|/%B0%A1|-|-");           /* not UTF-8 */
    SAME(parts("http://a/%zz%4"), "http|-|a|-1|/%zz%4|-|-");
    SAME(parts("http://a?x=/y"), "http|-|a|-1||x=/y|-");
    SAME(parts("file:///sdcard/a b.mp3"), "file|-||-1|/sdcard/a b.mp3|-|-");

    /* there and back again */
    for (const char *a : { "http://a.example", "http://a.example/", "https://a.example:8443/x/y?p=1&q=2#z", "http://me:s%40cret@a.example/x", "http://[::1]:8000/live",
             "http://a/%ED%95%9C%EA%B8%80%20b.mp3?r=a+b", "http://a/100%25?x=%23%3F", "http://a/%B0%A1", "http://a?x=/y", "mmsh://a.example/live", "rtsp://a:8554/b",
             "https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y", "https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm",
             "http://onair1.radioseoul1650.com:8000/radioseoul.mp3", "file:///sdcard/a%20b.mp3" }) {
        SAME(address_of(parts_of(a)), a);
    }
    Parts p;
    p.protocol = "http"; p.host = "a.example"; p.port = 80; p.path = "/50% off/한글"; p.has_query = true; p.query = "a=b c&d=%41";
    SAME(address_of(p), "http://a.example/50%25%20off/%ED%95%9C%EA%B8%80?a=b%20c&d=%41");

    TRUE(same_address("http://A.example", "http://a.example:80/"));
    TRUE(same_address("https://a.example/x?y=1", "HTTPS://a.example:443/x?y=1"));
    TRUE(same_address("http://a/%ED%95%9C", "http://a/한"));
    FALSE(same_address("http://a.example/x", "https://a.example/x"));
    FALSE(same_address("http://a.example/x", "http://a.example/X"));
    FALSE(same_address("http://a.example/x", "http://a.example/x?"));
    FALSE(same_address("http://a.example/x?a=1", "http://a.example/x?a=2"));
    FALSE(same_address("http://a.example/x", "http://a.example:8000/x"));
    SAME(server_of("http://me:pw@a.example:8000/x"), "a.example:8000");
    SAME(server_of("https://a.example:443/x"), "a.example");
    SAME(server_of("file:///sdcard/Music/a%20b.mp3"), "a b.mp3");
}

static std::string names(const Stations &s, const std::vector<int> &which)
{
    std::string r;
    for (int i : which) r += (r.empty() ? "" : ",") + s.all()[i].name;
    return r;
}

static void list()
{
    Kept kept;
    Stations s(kept);
    kept.all[1] = "JPEG of a station that is gone";
    bool is_new = false;
    SAME(s.add(" One ", "http://one.example/a", &is_new), 0);
    TRUE(is_new && kept.all.empty());
    SAME(s.add("", "http://two.example:8000/b"), 1);
    SAME(s.add("Three", "http://three.example/c"), 2);
    SAME(s.add("Again", "http://ONE.example:80/a", &is_new), 0);
    TRUE(!is_new && s.size() == 3);
    SAME(names(s, s.which(Stations::Everything)), "One,two.example:8000,Three");
    SAME(names(s, s.which(Stations::Everything, " THREE ")), "Three");
    SAME(names(s, s.which(Stations::Everything, ":8000")), "two.example:8000");
    SAME(names(s, s.which(Stations::Everything, "nothing like it")), "");
    SAME(names(s, s.which(Stations::Favorites)), "");
    s.favor(2, true);
    s.favor(0, true);
    s.favor(9, true);
    SAME(names(s, s.which(Stations::Favorites)), "One,Three");
    SAME(names(s, s.which(Stations::Recent)), "");
    s.was_played(0, 100);
    s.was_played(2, 200);
    SAME(names(s, s.which(Stations::Recent)), "Three,One");

    s.move(0, 2);
    SAME(names(s, s.which(Stations::Everything)), "two.example:8000,Three,One");
    s.move(2, 0);
    SAME(names(s, s.which(Stations::Everything)), "One,two.example:8000,Three");
    s.move(0, 1);
    SAME(names(s, s.which(Stations::Everything)), "two.example:8000,One,Three");
    s.move(1, 0);
    s.move(0, 3);
    s.move(-1, 0);
    SAME(names(s, s.which(Stations::Everything)), "One,two.example:8000,Three");

    TRUE(s.change(1, "Two", "http://two.example/new"));
    FALSE(s.change(1, "Two", "http://three.example/c"));
    TRUE(s.change(1, "", "http://two.example/new"));
    SAME(s.all()[1].name, "two.example");

    TRUE(s.give_picture(1, "JPEG 2"));
    FALSE(s.give_picture(0, "GIF"));
    TRUE(s.all()[1].picture && !s.all()[0].picture);

    Stations t(kept);
    std::string why;
    TRUE(t.read(s.write(), &why));
    SAME(why, "");
    SAME(t.write(), s.write());
    SAME(names(t, t.which(Stations::Recent)), "Three,One");
    const int last = t.all().back().id;
    t.remove(2);
    SAME(t.all()[t.add("Four", "http://four.example")].id, last + 1);
    {
        Stations u(kept);
        TRUE(u.read(t.write()));
        u.remove(2);
        TRUE(u.read(u.write()));
        SAME(u.all()[u.add("Five", "http://five.example")].id, last + 2);   /* the number of a station that is gone is not given again */
    }
    const int picture = t.all()[1].id;
    TRUE(kept.all.count(picture));
    t.remove(1);
    TRUE(!kept.all.count(picture));

    const std::string before = t.write();
    for (const char *bad : { "", "[]", "{}", "{\"stations\":1}", "nonsense" }) {
        FALSE(t.read(bad, &why));
        SAME(t.write(), before);
    }
    TRUE(t.read("{\"stations\":[{\"id\":3,\"address\":\"http://a\"},{\"id\":3,\"address\":\"http://b\"},{\"id\":0,\"address\":\"http://c\"},{\"id\":5},7]}"));
    SAME(t.size(), 1);
    SAME(t.all()[t.add("x", "http://x")].id, 4);
}

/* As the Android app writes it: slashes with a backslash, letters as they are. */
static const char PHONE[] = "{\"backup\":{\"uri\":["
    "{\"nickname\":\"SBS 파워FM\",\"protocol\":\"https\",\"hostname\":\"apis.sbs.co.kr\",\"port\":443,\"path\":\"\\/play-api\\/1.0\\/livestream\\/powerpc\\/powerfm\",\"query\":\"protocol=hls&ssl=Y\",\"lastconnect\":1766800000,\"favorite\":true,\"image\":\"SlBFRyBvbmU=\"},"
    "{\"nickname\":\"라디오 서울\",\"protocol\":\"http\",\"hostname\":\"onair1.radioseoul1650.com\",\"port\":8000,\"path\":\"\\/radioseoul.mp3\",\"lastconnect\":-1},"
    "{\"nickname\":\"secret\",\"protocol\":\"http\",\"username\":\"me\",\"password\":\"pw\",\"hostname\":\"a.example\",\"port\":80,\"path\":\"\\/한글 이름.mp3\",\"query\":\"\",\"reference\":\"r\",\"lastconnect\":5,\"image\":\"R0lG\"},"
    "{\"protocol\":\"http\",\"hostname\":\"noname.example\",\"port\":80,\"path\":\"\",\"lastconnect\":0}"
    "]}}";

static void backup()
{
    Kept kept;
    Stations s(kept);
    Stations::Counts c;
    std::string why;
    TRUE(s.restore(PHONE, c, &why));
    SAME(why, "");
    SAME(c.stations, 4);
    SAME(c.in_file, 4);
    SAME(c.pictures, 1);
    SAME(c.pictures_in_file, 2);
    SAME(names(s, s.which(Stations::Everything)), "SBS 파워FM,라디오 서울,secret,noname.example");
    SAME(s.all()[0].address, "https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y");
    SAME(s.all()[1].address, "http://onair1.radioseoul1650.com:8000/radioseoul.mp3");
    SAME(s.all()[2].address, "http://me:pw@a.example/%ED%95%9C%EA%B8%80%20%EC%9D%B4%EB%A6%84.mp3?#r");
    SAME(s.all()[3].address, "http://noname.example");
    TRUE(s.all()[0].favorite && !s.all()[1].favorite && s.all()[0].picture && !s.all()[2].picture);
    SAME(names(s, s.which(Stations::Recent)), "SBS 파워FM,secret");
    SAME(kept.all[s.all()[0].id], "JPEG one");

    /* and back: the phone gets what it gave, without the picture that is none */
    const std::string out = s.backup(c);
    SAME(c.stations, 4);
    SAME(c.pictures, 1);
    std::string should = again(PHONE);
    should.erase(should.find(",\"image\":\"R0lG\""), 15);
    should.replace(should.find("{\"protocol\":\"http\",\"hostname\":\"noname"), 1, "{\"nickname\":\"noname.example\",");
    should.replace(should.find("\"lastconnect\":0"), 15, "\"lastconnect\":-1");
    SAME(out, should);

    /* once more: nothing is there twice */
    TRUE(s.restore(PHONE, c) && c.stations == 0 && c.pictures == 0 && s.size() == 4);
    TRUE(s.restore(out, c) && c.stations == 0 && s.size() == 4);

    /* a star and a picture come to a station that is here; the picture that is here stays, and so does the name */
    Kept other;
    Stations t(other);
    t.add("My SBS", s.all()[0].address);
    t.add("Seoul", s.all()[1].address);
    t.give_picture(0, "JPEG mine");
    TRUE(t.restore(PHONE, c));
    SAME(c.stations, 2);
    SAME(c.pictures, 0);
    SAME(names(t, t.which(Stations::Everything)), "My SBS,Seoul,secret,noname.example");
    TRUE(t.all()[0].favorite);
    SAME(other.all[t.all()[0].id], "JPEG mine");
    SAME(t.all()[0].played, 0);

    const std::string before = t.write();
    for (const char *bad : { "", "{}", "[]", "{\"backup\":{}}", "{\"backup\":{\"uri\":{}}}", "not json", "{\"backup\":{\"uri\":[" }) {
        FALSE(t.restore(bad, c, &why));
        SAME(t.write(), before);
        TRUE(!why.empty());
    }
    TRUE(t.restore("{\"backup\":{\"uri\":[{},7,{\"protocol\":\"http\"},{\"hostname\":\"x\"},{\"protocol\":\"http\",\"hostname\":\"y.example\",\"port\":\"8000\",\"username\":null}]}}", c));
    SAME(c.in_file, 1);
    SAME(t.all().back().address, "http://y.example:8000");

    /* what the app kept in a wrong form until 2.22 */
    static const char *const OLD[][3] = { /* as it is in the file; the name and the address it has to have */
        { "\"nickname\":\"rtsp://a.example:80/live#a.example:80\",\"protocol\":\"rtsp\",\"hostname\":\"a.example\",\"port\":80,\"path\":\"/live\",\"reference\":\"a.example\"",
          "rtsp://a.example/live", "rtsp://a.example/live" },
        { "\"nickname\":\"8554\",\"protocol\":\"rtsp\",\"hostname\":\"b.example\",\"port\":8554,\"path\":\"/live\",\"reference\":\"b.example:8554\"", "8554", "rtsp://b.example:8554/live" },
        { "\"nickname\":\"rtsp://c.example:80/live#me:pw@c.example:80\",\"protocol\":\"rtsp\",\"username\":\"me\",\"password\":\"pw\",\"hostname\":\"c.example\",\"port\":80,\"path\":\"/live\",\"reference\":\"me:pw@c.example\"",
          "rtsp://c.example/live", "rtsp://me:pw@c.example/live" },
        { "\"nickname\":\"Part\",\"protocol\":\"rtsp\",\"hostname\":\"d.example\",\"port\":80,\"path\":\"/live\",\"reference\":\"d.example.com\"", "Part", "rtsp://d.example:80/live#d.example.com" },
        { "\"nickname\":\"mms://e.example:-1/live\",\"protocol\":\"mms\",\"hostname\":\"e.example:-1\",\"port\":-1,\"path\":\"/live\"", "mms://e.example/live", "mms://e.example/live" },
        { "\"nickname\":\"Twice\",\"protocol\":\"mmsh\",\"hostname\":\"f.example:-1:-1\",\"port\":-1,\"path\":\"/live\"", "Twice", "mmsh://f.example/live" },
    };
    Kept none;
    Stations u(none);
    std::string file = "{\"backup\":{\"uri\":[";
    for (auto &o : OLD) {
        file += std::string(&o == OLD ? "{" : ",{") + o[0] + "}";
    }
    TRUE(u.restore(file + ",{" + OLD[0][0] + ":80\"}]}}", c) == false); /* (no JSON) */
    /* the first one once more, as playing it added it */
    TRUE(u.restore(file + ",{\"nickname\":\"Played\",\"protocol\":\"rtsp\",\"hostname\":\"a.example\",\"port\":80,\"path\":\"/live\",\"reference\":\"a.example:80\"}]}}", c));
    SAME(c.in_file, 7);
    SAME(c.stations, 6);
    for (size_t i = 0; i < sizeof OLD / sizeof OLD[0] && i < u.size(); i++) {
        SAME(u.all()[i].name, OLD[i][1]);
        SAME(u.all()[i].address, OLD[i][2]);
    }
}

int main()
{
    reading();
    addresses();
    list();
    backup();
    printf("%d checks, %d failed\n", checks, failed);
    return failed ? 1 : 0;
}
