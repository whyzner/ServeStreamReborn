#include "stations.h"

#include "json.h"

#include <algorithm>
#include <cstdlib>
#include <cstring>

using json::Value;

/* ---- letters ---- */

static std::string small(std::string s)
{
    for (char &c : s) {
        if (c >= 'A' && c <= 'Z') {
            c = (char) (c + 32);
        }
    }
    return s;
}

static std::string trimmed(const std::string &s)
{
    const size_t a = s.find_first_not_of(" \t\r\n"), b = s.find_last_not_of(" \t\r\n");
    return a == std::string::npos ? "" : s.substr(a, b - a + 1);
}

static int digit(char c)
{
    return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
}

static bool escaped(const std::string &s, size_t i)
{
    return s[i] == '%' && i + 2 < s.size() && digit(s[i + 1]) >= 0 && digit(s[i + 2]) >= 0;
}

/*
 * %ED%95%9C is 한. What would mean something else then stays as it is: the signs that part an
 * address, and letters in an encoding other than UTF-8.
 */
static std::string plain(const std::string &s)
{
    std::string out;
    for (size_t i = 0; i < s.size();) {
        if (!escaped(s, i)) {
            out += s[i++];
            continue;
        }
        std::string bytes;
        size_t to = i;
        while (to < s.size() && escaped(s, to)) {
            const char c = (char) (digit(s[to + 1]) * 16 + digit(s[to + 2]));
            if (strchr("%#?", c) || (unsigned char) c < 0x20 || c == 0x7f) {
                break;
            }
            bytes += c;
            to += 3;
        }
        if (to == i || json::whole_letters(bytes) != bytes) {
            to = std::max(to, i + 3);
            out.append(s, i, to - i);
        } else {
            out += bytes;
        }
        i = to;
    }
    return out;
}

/* The other way: what must not stand in an address becomes %xx. */
static std::string escape(const std::string &s, const char *also)
{
    static const char hex[] = "0123456789ABCDEF";
    std::string out;
    for (size_t i = 0; i < s.size(); i++) {
        const unsigned char c = (unsigned char) s[i];
        if (c <= ' ' || c >= 0x7F || strchr("\"<>\\^`{|}", c) || (c == '%' && !escaped(s, i)) || strchr(also, c)) {
            out += '%';
            out += hex[c >> 4];
            out += hex[c & 15];
        } else {
            out += (char) c;
        }
    }
    return out;
}

/* ---- addresses ---- */

static int usual_port(const std::string &protocol)
{
    /* those that the Android app writes down when there is none in the address; for the others (mms) it writes -1 */
    static const struct { const char *name; int port; } KNOWN[] = { { "http", 80 }, { "https", 443 }, { "rtsp", 554 }, { "rtmp", 1935 } };
    for (auto &k : KNOWN) {
        if (protocol == k.name) {
            return k.port;
        }
    }
    return -1;
}

Parts parts_of(const std::string &address)
{
    Parts p;
    const size_t colon = address.find("://");
    if (colon == std::string::npos) {
        p.path = address;
        return p;
    }
    p.protocol = small(address.substr(0, colon));
    std::string rest = address.substr(colon + 3);
    size_t at = rest.find('#');
    if (at != std::string::npos) {
        p.has_reference = true;
        p.reference = plain(rest.substr(at + 1));
        rest.resize(at);
    }
    at = rest.find('?');
    if (at != std::string::npos) {
        p.has_query = true;
        p.query = plain(rest.substr(at + 1));
        rest.resize(at);
    }
    at = rest.find('/');
    if (at != std::string::npos) {
        p.path = plain(rest.substr(at));
        rest.resize(at);
    }
    at = rest.rfind('@');
    if (at != std::string::npos) {
        const std::string who = rest.substr(0, at);
        const size_t between = who.find(':');
        if (between != std::string::npos) { /* one without a password is none for the phone */
            p.has_user = true;
            p.user = plain(who.substr(0, between));
            p.password = plain(who.substr(between + 1));
        }
        rest = rest.substr(at + 1);
    }
    at = rest.rfind(':');
    if (at != std::string::npos && rest.find(']', at) == std::string::npos) { /* [::1]:80 */
        const std::string n = rest.substr(at + 1);
        p.port = !n.empty() && n.size() < 6 && n.find_first_not_of("0123456789") == std::string::npos ? atoi(n.c_str()) : -1;
        rest.resize(at);
    }
    p.host = rest;
    return p;
}

std::string address_of(const Parts &p)
{
    std::string a = p.protocol.empty() ? "" : small(p.protocol) + "://";
    if (p.has_user) {
        a += escape(p.user, ":/?#@") + ":" + escape(p.password, "/?#@") + "@";
    }
    a += p.host;
    if (p.port > 0 && p.port != usual_port(small(p.protocol))) {
        a += ":" + std::to_string(p.port);
    }
    a += escape(p.path, "");
    if (p.has_query) {
        a += "?" + escape(p.query, "#");
    }
    if (p.has_reference) {
        a += "#" + escape(p.reference, "");
    }
    return a;
}

bool same_address(const std::string &a, const std::string &b)
{
    if (a == b) {
        return true;
    }
    const Parts p = parts_of(a), q = parts_of(b);
    const auto port = [](const Parts &x) { return x.port > 0 ? x.port : usual_port(x.protocol); };
    const auto path = [](const Parts &x) { return x.path.empty() ? "/" : x.path; };
    return p.protocol == q.protocol && small(p.host) == small(q.host) && port(p) == port(q) && path(p) == path(q) && p.has_query == q.has_query
            && p.query == q.query && p.user == q.user && p.password == q.password;
}

std::string server_of(const std::string &address)
{
    const Parts p = parts_of(address);
    if (p.host.empty()) {
        const size_t slash = p.path.find_last_of("/\\");
        return slash == std::string::npos ? p.path : p.path.substr(slash + 1);
    }
    return p.port > 0 && p.port != usual_port(p.protocol) ? p.host + ":" + std::to_string(p.port) : p.host;
}

/* ---- the list ---- */

std::vector<int> Stations::which(Which w, const std::string &search) const
{
    const std::string what = small(trimmed(search));
    std::vector<int> r;
    for (int i = 0; i < (int) all_.size(); i++) {
        const Station &s = all_[i];
        if ((w == Favorites && !s.favorite) || (w == Recent && s.played <= 0)) {
            continue;
        }
        if (what.empty() || small(s.name).find(what) != std::string::npos || small(s.address).find(what) != std::string::npos) {
            r.push_back(i);
        }
    }
    if (w == Recent) {
        std::stable_sort(r.begin(), r.end(), [&](int a, int b) { return all_[a].played > all_[b].played; });
    }
    return r;
}

int Stations::find(const std::string &address) const
{
    for (size_t i = 0; i < all_.size(); i++) {
        if (same_address(all_[i].address, address)) {
            return (int) i;
        }
    }
    return -1;
}

int Stations::with_id(int id) const
{
    for (size_t i = 0; i < all_.size(); i++) {
        if (all_[i].id == id) {
            return (int) i;
        }
    }
    return -1;
}

int Stations::add(const std::string &name, const std::string &address, bool *is_new)
{
    const int there = find(address);
    if (is_new) {
        *is_new = there < 0;
    }
    if (there >= 0) {
        return there;
    }
    Station s;
    s.id = next_++;
    s.name = trimmed(name).empty() ? server_of(address) : trimmed(name);
    s.address = address;
    pictures_.remove(s.id); /* one may lie there from a list that is gone */
    all_.push_back(std::move(s));
    return (int) all_.size() - 1;
}

bool Stations::change(int at, const std::string &name, const std::string &address)
{
    if (at < 0 || at >= (int) all_.size()) {
        return false;
    }
    const int there = find(address);
    if (there >= 0 && there != at) {
        return false; /* another one has this address */
    }
    all_[at].name = trimmed(name).empty() ? server_of(address) : trimmed(name);
    all_[at].address = address;
    return true;
}

void Stations::remove(int at)
{
    if (at >= 0 && at < (int) all_.size()) {
        pictures_.remove(all_[at].id);
        all_.erase(all_.begin() + at);
    }
}

void Stations::move(int from, int to)
{
    const int n = (int) all_.size();
    if (from < 0 || from >= n || to < 0 || to >= n || from == to) {
        return;
    }
    if (from < to) {
        std::rotate(all_.begin() + from, all_.begin() + from + 1, all_.begin() + to + 1);
    } else {
        std::rotate(all_.begin() + to, all_.begin() + from, all_.begin() + from + 1);
    }
}

void Stations::favor(int at, bool yes)
{
    if (at >= 0 && at < (int) all_.size()) {
        all_[at].favorite = yes;
    }
}

void Stations::was_played(int at, int64_t now)
{
    if (at >= 0 && at < (int) all_.size()) {
        all_[at].played = now;
    }
}

bool Stations::give_picture(int at, const std::string &bytes)
{
    if (at < 0 || at >= (int) all_.size() || bytes.empty() || !pictures_.write(all_[at].id, bytes)) {
        return false;
    }
    all_[at].picture = true;
    return true;
}

void Stations::take_picture(int at)
{
    if (at >= 0 && at < (int) all_.size()) {
        pictures_.remove(all_[at].id);
        all_[at].picture = false;
    }
}

/* ---- on disk ---- */

std::string Stations::write() const
{
    Value list = Value::list();
    for (const Station &s : all_) {
        Value v = Value::object();
        v.set("id", Value::of(s.id));
        v.set("name", Value::of(s.name));
        v.set("address", Value::of(s.address));
        if (s.favorite) {
            v.set("favorite", Value::of(true));
        }
        if (s.played > 0) {
            v.set("played", Value::of(s.played));
        }
        if (s.picture) {
            v.set("picture", Value::of(true));
        }
        list.add(std::move(v));
    }
    Value all = Value::object();
    all.set("next", Value::of(next_));
    all.set("stations", std::move(list));
    return all.write(true) + "\n";
}

bool Stations::read(const std::string &text, std::string *why)
{
    Value all;
    if (!json::read(text, all, why)) {
        return false;
    }
    const Value *list = all.find("stations"), *next = all.find("next");
    if (!list || !list->is(Value::List)) {
        if (why) {
            *why = "no stations";
        }
        return false;
    }
    std::vector<Station> now;
    int last = 0;
    for (const Value &v : list->items()) {
        Station s;
        const auto say = [&](const char *name) {
            const Value *x = v.find(name);
            return x ? x->text() : "";
        };
        s.id = (int) (v.find("id") ? v.find("id")->number() : 0);
        s.address = say("address");
        s.name = say("name");
        s.favorite = v.find("favorite") && v.find("favorite")->truth();
        s.picture = v.find("picture") && v.find("picture")->truth();
        s.played = v.find("played") ? v.find("played")->number() : 0;
        if (s.address.empty() || s.id <= 0 || std::any_of(now.begin(), now.end(), [&](const Station &o) { return o.id == s.id; })) {
            continue; /* somebody wrote in the file by hand */
        }
        last = std::max(last, s.id);
        now.push_back(std::move(s));
    }
    all_ = std::move(now);
    next_ = std::max(last + 1, (int) (next ? next->number() : 1));
    return true;
}

/* ---- the backup of the phone ---- */

std::string Stations::backup(Counts &counts)
{
    counts = Counts();
    std::string out = "{\"backup\":{\"uri\":[";
    for (const Station &s : all_) {
        const Parts p = parts_of(s.address);
        Value v = Value::object();
        v.set("nickname", Value::of(s.name));
        v.set("protocol", Value::of(p.protocol));
        if (p.has_user) { /* the phone takes "null" for a name: what there is not must not be there */
            v.set("username", Value::of(p.user));
            v.set("password", Value::of(p.password));
        }
        v.set("hostname", Value::of(p.host));
        v.set("port", Value::of(p.port > 0 ? p.port : usual_port(p.protocol)));
        v.set("path", Value::of(p.path));
        if (p.has_query) {
            v.set("query", Value::of(p.query));
        }
        if (p.has_reference) {
            v.set("reference", Value::of(p.reference));
        }
        v.set("lastconnect", Value::of(s.played > 0 ? s.played : (int64_t) -1));
        if (s.favorite) {
            v.set("favorite", Value::of(true));
        }
        std::string picture;
        if (s.picture && pictures_.read(s.id, picture) && !picture.empty()) {
            v.set("image", Value::of(json::to_base64(picture)));
            counts.pictures++;
        }
        out += counts.stations++ ? "," : "";
        out += v.write();
    }
    counts.in_file = counts.stations;
    counts.pictures_in_file = counts.pictures;
    return out + "]}}";
}

/*
 * The app kept some addresses in a wrong form until 2.22, and its backups still have them (AddressRepair there):
 * rtsp://host/live as port 80, with the server once more in the place of what follows a #;
 * mms://host/live, which has no port, with a ":-1" behind the server for each time it was played.
 */
static bool put_right(Parts &p)
{
    if (p.protocol == "rtsp" && p.has_reference && !p.host.empty()) {
        const std::string server = p.reference.substr(p.reference.rfind('@') + 1); /* (none: npos + 1 is 0) */
        const size_t n = p.host.size();
        if (server.compare(0, n, p.host) == 0 && (server.size() == n || (server[n] == ':' && server.find_first_not_of("0123456789", n + 1) == std::string::npos))) {
            p.has_reference = false;
            p.reference.clear();
            p.port = p.port == 80 ? -1 : p.port;
            return true;
        }
    }
    bool changed = false;
    while (p.protocol.compare(0, 3, "mms") == 0 && p.host.size() > 3 && p.host.compare(p.host.size() - 3, 3, ":-1") == 0) {
        p.host.resize(p.host.size() - 3);
        changed = true;
    }
    return changed;
}

bool Stations::restore(const std::string &text, Counts &counts, std::string *why)
{
    counts = Counts();
    Value all;
    if (!json::read(text, all, why)) {
        return false;
    }
    const Value *in = all.find("backup"), *list = in ? in->find("uri") : nullptr;
    if (!list || !list->is(Value::List)) {
        if (why) {
            *why = "no backup of ServeStream";
        }
        return false;
    }
    for (const Value &row : list->items()) {
        const auto say = [&](const char *name, bool *there = nullptr) {
            const Value *x = row.find(name);
            const bool is = x && !x->is(Value::Null);
            if (there) {
                *there = is;
            }
            return is ? x->text() : std::string();
        };
        Parts p;
        bool password = false;
        p.protocol = say("protocol");
        p.user = say("username", &p.has_user);
        p.password = say("password", &password);
        p.has_user = p.has_user && password;
        p.host = say("hostname");
        p.port = (int) (row.find("port") ? row.find("port")->number(-1) : -1);
        p.path = say("path");
        p.query = say("query", &p.has_query);
        p.reference = say("reference", &p.has_reference);
        if (p.protocol.empty() || (p.host.empty() && p.path.empty())) {
            continue;
        }
        std::string name = say("nickname");
        if (put_right(p) && name.compare(0, p.protocol.size() + 3, p.protocol + "://") == 0) {
            Parts shown = p; /* nobody gave it a name: it is called by its address */
            shown.has_user = false;
            name = address_of(shown);
        }
        counts.in_file++;
        const std::string address = address_of(p);
        bool is_new = false;
        const int at = add(name, address, &is_new);
        if (is_new) {
            counts.stations++;
            all_[at].played = std::max<int64_t>(row.find("lastconnect") ? row.find("lastconnect")->number() : 0, 0);
        }
        if (row.find("favorite") && row.find("favorite")->truth()) {
            all_[at].favorite = true;
        }
        const Value *image = row.find("image");
        if (image && image->is(Value::Text)) {
            counts.pictures_in_file++;
            std::string bytes;
            if (!all_[at].picture && json::from_base64(image->text(), bytes) && give_picture(at, bytes)) {
                counts.pictures++;
            }
        }
    }
    return true;
}
