#include "address.h"

#include <algorithm>
#include <cstring>

namespace ss {

/* Longer replies are no pointers. */
static const size_t POINTER_MAX = 16 * 1024;

static char low(char c)
{
    return c >= 'A' && c <= 'Z' ? (char) (c + 32) : c;
}

static std::string lower(std::string s)
{
    std::transform(s.begin(), s.end(), s.begin(), low);
    return s;
}

static bool blank(char c)
{
    return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\f' || c == '\v' || c == 0;
}

static std::string trim(const std::string &s)
{
    size_t a = 0, b = s.size();
    while (a < b && blank(s[a])) {
        a++;
    }
    while (b > a && blank(s[b - 1])) {
        b--;
    }
    return s.substr(a, b - a);
}

static bool starts(const std::string &s, const char *with, size_t at = 0)
{
    const size_t n = strlen(with);
    if (at + n > s.size()) {
        return false;
    }
    for (size_t i = 0; i < n; i++) {
        if (low(s[at + i]) != with[i]) {
            return false;
        }
    }
    return true;
}

static bool has(const std::string &s, const char *what)
{
    return s.find(what) != std::string::npos;
}

static void replace_all(std::string &s, const std::string &what, const std::string &with)
{
    for (size_t at = 0; (at = s.find(what, at)) != std::string::npos; at += with.size()) {
        s.replace(at, what.size(), with);
    }
}

/* "http" of "http://...", "" without one. */
static std::string scheme(const std::string &address)
{
    const size_t end = address.find("://");
    if (end == std::string::npos || end == 0 || end > 10) {
        return "";
    }
    for (size_t i = 0; i < end; i++) {
        const char c = low(address[i]);
        if (!((c >= 'a' && c <= 'z') || (i && ((c >= '0' && c <= '9') || c == '+' || c == '-' || c == '.')))) {
            return "";
        }
    }
    return lower(address.substr(0, end));
}

static bool playable(const std::string &address)
{
    static const char *const known[] = { "http", "https", "rtsp", "rtmp", "rtmps", "rtmpt", "rtmpts", "mmsh", "mmst", "rtp", "udp" };
    const std::string s = scheme(address);
    for (const char *k : known) {
        if (s == k) {
            return address.size() > s.size() + 3;
        }
    }
    return false;
}

bool is_web(const std::string &address)
{
    const std::string s = scheme(address);
    return s == "http" || s == "https";
}

/* The types an address that only names another one comes with; some call the line a web page (SBS). */
static bool is_pointer_type(const std::string &mime)
{
    const std::string m = lower(mime);
    if (has(m, "mpegurl") || has(m, "scpls") || has(m, "audio/") || has(m, "video/")) {
        return false;
    }
    return has(m, "text/plain") || has(m, "text/html") || has(m, "json") || has(m, "javascript");
}

bool may_be_text(const std::string &mime)
{
    const std::string m = lower(trim(mime.substr(0, mime.find(';'))));
    if (m.empty() || starts(m, "text/") || has(m, "json") || has(m, "javascript") || has(m, "xml")) {
        return true;
    }
    static const char *const lists[] = { "mpegurl", "scpls", "pls+", "/pls", "x-ms-asf", "x-ms-asx", "x-ms-wax", "x-ms-wvx",
                                         "x-pn-realaudio", "octet-stream", "x-ms-wmz", "force-download" };
    return std::any_of(std::begin(lists), std::end(lists), [&](const char *l) { return has(m, l); });
}

static bool is_hls(const std::string &body)
{
    if (body.compare(0, 8, "#EXTM3U\n") && body.compare(0, 9, "#EXTM3U\r\n")) {
        return false;
    }
    for (size_t at = 0; (at = body.find("\n#EXT-X-", at)) != std::string::npos; at++) {
        const size_t name = at + 8;
        size_t end = name;
        while (end < body.size() && ((body[end] >= 'A' && body[end] <= 'Z') || (body[end] >= '0' && body[end] <= '9') || body[end] == '-')) {
            end++;
        }
        if (end > name && (end == body.size() || body[end] == ':' || body[end] == '\n' || body[end] == '\r')) {
            return true;
        }
    }
    return false;
}

/* Whether the address looks like sound or a playlist, for JSON that holds several. */
static bool names_media(const std::string &address)
{
    const std::string path = lower(address.substr(0, address.find_first_of("?#")));
    static const char *const ends[] = { ".m3u8", ".m3u", ".pls", ".mp3", ".aac", ".m4a", ".ogg", ".opus", ".flac" };
    return std::any_of(std::begin(ends), std::end(ends), [&](const char *e) {
        const size_t n = strlen(e);
        return path.size() > n && !path.compare(path.size() - n, n, e);
    });
}

/* The stream address inside a reply that is nothing but a pointer, else "". */
static std::string pointer(const std::string &body)
{
    std::string t = trim(body);
    if (t.empty() || t.size() > POINTER_MAX || t[0] == '#' || t[0] == '<' || has(lower(t), "[playlist]")) {
        return "";
    }
    std::string single = t;
    if (single.size() > 1 && single.front() == '"' && single.back() == '"') {
        single = single.substr(1, single.size() - 2);
        replace_all(single, "\\/", "/");
    }
    if (is_web(single) && std::none_of(single.begin(), single.end(), blank)) {
        return single;
    }
    if (t[0] != '{' && t[0] != '[') {
        return "";
    }
    /* JSON: an address that looks like a stream, else the first one */
    replace_all(t, "\\/", "/");
    replace_all(t, "\\u0026", "&");
    std::string first;
    for (size_t at = 0; (at = t.find("://", at)) != std::string::npos; at += 3) {
        size_t from = at >= 5 && starts(t, "https", at - 5) ? at - 5 : at >= 4 && starts(t, "http", at - 4) ? at - 4 : at;
        if (from == at) {
            continue;
        }
        size_t end = from;
        while (end < t.size() && !blank(t[end]) && !strchr("\"'<>\\", t[end])) {
            end++;
        }
        const std::string address = t.substr(from, end - from);
        if (names_media(address)) {
            return address;
        }
        if (first.empty()) {
            first = address;
        }
    }
    return first;
}

std::string join_address(const std::string &from, const std::string &found)
{
    std::string to = trim(found);
    if (to.empty() || !scheme(to).empty()) {
        return to;
    }
    const std::string s = scheme(from);
    if (s.empty()) {
        return "";
    }
    if (!to.compare(0, 2, "//")) {
        return s + ":" + to;
    }
    const size_t host = s.size() + 3;
    const size_t host_end = std::min(from.find_first_of("/?#", host), from.size());
    if (to[0] == '/') {
        return from.substr(0, host_end) + to;
    }
    const std::string whole = from.substr(0, std::min(from.find_first_of("?#", host), from.size()));
    if (to[0] == '?') {
        return whole + to;
    }
    const size_t slash = whole.rfind('/');
    std::string base = slash == std::string::npos || slash < host_end ? from.substr(0, host_end) + "/" : whole.substr(0, slash + 1);
    for (;;) { /* ./ and ../ */
        if (!to.compare(0, 2, "./")) {
            to.erase(0, 2);
        } else if (!to.compare(0, 3, "../")) {
            to.erase(0, 3);
            const size_t up = base.size() > host_end + 1 ? base.rfind('/', base.size() - 2) : std::string::npos;
            if (up != std::string::npos && up >= host_end) {
                base.erase(up + 1);
            }
        } else {
            return base + to;
        }
    }
}

/* What tidy_address() makes of the other names some schemes go by. */
static std::string known_scheme(const std::string &address)
{
    const std::string s = scheme(address);
    const std::string rest = address.substr(s.size());
    if (s == "icy" || s == "icyx" || s == "unsv" || s == "uvox") {
        return "http" + rest; /* Shoutcast */
    }
    if (s == "mms" || s == "mmsu") {
        return "mmsh" + rest; /* Windows Media over HTTP */
    }
    return s + rest;
}

static void add(ReadReply &r, const std::string &from, const std::string &found)
{
    const std::string a = known_scheme(join_address(from, found));
    if (playable(a) && r.addresses.size() < 50 && std::find(r.addresses.begin(), r.addresses.end(), a) == r.addresses.end()) {
        r.addresses.push_back(a);
    }
}

/* &amp; and the like in ASX and XSPF. Nothing else of XML is needed, so entities that a file declares itself do nothing. */
static std::string unescape(std::string s)
{
    static const char *const pairs[][2] = { { "&lt;", "<" }, { "&gt;", ">" }, { "&quot;", "\"" }, { "&apos;", "'" }, { "&#38;", "&" }, { "&#x26;", "&" }, { "&amp;", "&" } };
    for (auto &p : pairs) {
        replace_all(s, p[0], p[1]);
    }
    return s;
}

ReadReply read_reply(const std::string &mime, const std::string &raw, const std::string &from)
{
    ReadReply r;
    const std::string body = raw.compare(0, 3, "\xEF\xBB\xBF") ? raw : raw.substr(3);
    const std::string start = trim(body.substr(0, 4096)), head = lower(start);

    if (is_hls(body)) {
        r.kind = Reply::Hls;
        return r;
    }
    if (is_pointer_type(mime)) {
        const std::string to = pointer(body);
        if (!to.empty()) {
            r.kind = Reply::Pointer;
            r.addresses.push_back(to);
            return r;
        }
    }
    if (starts(head, "<asx") || (head[0] == '<' && has(head, "<asx"))) {
        /* <ref href="..."/>, in any case and with either quote */
        const std::string small = lower(body);
        for (size_t at = 0; (at = small.find("<ref", at)) != std::string::npos; at += 4) {
            const size_t end = small.find('>', at), href = small.find("href", at);
            if (end == std::string::npos || href == std::string::npos || href > end) {
                continue;
            }
            const size_t open = small.find_first_of("\"'", href);
            const size_t close = open == std::string::npos ? open : small.find(small[open], open + 1);
            if (close != std::string::npos) {
                add(r, from, unescape(body.substr(open + 1, close - open - 1)));
            }
        }
        r.kind = r.addresses.empty() ? Reply::Page : Reply::Playlist;
        return r;
    }
    if (head[0] == '<' && has(head, "<playlist")) {
        /* XSPF */
        for (size_t at = 0; (at = body.find("<location>", at)) != std::string::npos;) {
            at += 10;
            const size_t end = body.find("</location>", at);
            if (end == std::string::npos) {
                break;
            }
            const std::string address = unescape(trim(body.substr(at, end - at)));
            if (!scheme(address).empty()) {
                add(r, from, address);
            }
        }
        r.kind = r.addresses.empty() ? Reply::Page : Reply::Playlist;
        return r;
    }
    if (!head.empty() && head[0] == '<') {
        r.kind = Reply::Page;
        return r;
    }

    /* line by line: PLS (File1=...), the old kind of ASX (Ref1=...), M3U and RAM (bare addresses) */
    const bool pls = has(head, "[playlist]"), reference = has(head, "[reference]");
    const bool m3u = starts(head, "#extm3u") || has(lower(mime), "mpegurl");
    for (size_t at = 0; at < body.size();) {
        const size_t end = std::min(body.find_first_of("\r\n", at), body.size());
        const std::string line = trim(body.substr(at, end - at));
        at = end + 1;
        if (line.empty() || line[0] == '#' || line[0] == ';') {
            continue;
        }
        if (pls || reference) {
            const size_t eq = line.find('=');
            const char *key = pls ? "file" : "ref";
            const size_t n = strlen(key);
            if (eq != std::string::npos && eq > n && starts(line, key) && line[n] >= '0' && line[n] <= '9') {
                add(r, from, line.substr(eq + 1));
            }
        } else if (m3u || (playable(known_scheme(line)) && std::none_of(line.begin(), line.end(), blank))) {
            add(r, from, line);
        }
    }
    if (!r.addresses.empty()) {
        r.kind = Reply::Playlist;
    } else if (pls || reference || m3u || is_pointer_type(mime)) {
        r.kind = Reply::Page; /* a list without entries, or a message for people */
    }
    return r;
}

std::string tidy_address(const std::string &typed)
{
    std::string a = trim(typed);
    if (a.size() > 1 && ((a.front() == '"' && a.back() == '"') || (a.front() == '<' && a.back() == '>'))) {
        a = trim(a.substr(1, a.size() - 2));
    }
    a = a.substr(0, a.find_first_of("\r\n"));
    if (a.empty()) {
        return "";
    }
    if (scheme(a).empty()) {
        /* "host/path" or "host:8000", but not a word that is meant as a search */
        const std::string host = a.substr(0, a.find_first_of("/?#"));
        if (host.find('.') == std::string::npos && !starts(host, "localhost") && host[0] != '[') {
            return "";
        }
        if (host.find_first_of(" \t@\\") != std::string::npos || host.back() == '.') {
            return "";
        }
        a = "http://" + a;
    }
    a = known_scheme(a);
    if (!playable(a)) {
        return "";
    }
    std::string out;
    static const char hex[] = "0123456789ABCDEF";
    const size_t path = a.find_first_of("/?#", scheme(a).size() + 3);
    for (size_t i = 0; i < a.size(); i++) {
        const unsigned char c = (unsigned char) a[i];
        if (i >= path && (c <= ' ' || c >= 0x7F || c == '"' || c == '<' || c == '>')) { /* 한글.mp3, as a browser would ask for it */
            out += '%';
            out += hex[c >> 4];
            out += hex[c & 15];
        } else {
            out += (char) c;
        }
    }
    return out;
}

} // namespace ss
