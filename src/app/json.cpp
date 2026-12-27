#include "json.h"

#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>

namespace json {

static const int DEEPEST = 100; /* lists within lists: more would be somebody who wants to use up the stack */

Value Value::of(bool b)
{
    Value v;
    v.kind_ = Bool;
    v.bool_ = b;
    return v;
}

Value Value::of(int64_t n)
{
    Value v;
    v.kind_ = Number;
    v.whole_number_ = n;
    v.number_ = (double) n;
    return v;
}

Value Value::of(std::string text)
{
    Value v;
    v.kind_ = Text;
    v.text_ = std::move(text);
    return v;
}

Value Value::list()
{
    Value v;
    v.kind_ = List;
    return v;
}

Value Value::object()
{
    Value v;
    v.kind_ = Object;
    return v;
}

std::string Value::text(const std::string &otherwise) const
{
    switch (kind_) {
    case Text: return text_;
    case Bool: return bool_ ? "true" : "false";
    case Number: return write();
    default: return otherwise;
    }
}

int64_t Value::number(int64_t otherwise) const
{
    if (kind_ == Number) {
        return whole_ ? whole_number_ : number_ >= -9e18 && number_ <= 9e18 ? (int64_t) number_ : otherwise;
    }
    if (kind_ == Text && !text_.empty()) {
        char *end = nullptr;
        const long long n = strtoll(text_.c_str(), &end, 10);
        return *end ? otherwise : n;
    }
    return otherwise;
}

bool Value::truth(bool otherwise) const
{
    if (kind_ == Bool) {
        return bool_;
    }
    if (kind_ == Number) {
        return number_ != 0;
    }
    return kind_ == Text && text_ == "true" ? true : kind_ == Text && text_ == "false" ? false : otherwise;
}

const Value *Value::find(const std::string &name) const
{
    for (size_t i = names_.size(); i-- > 0;) {
        if (names_[i] == name) {
            return &items_[i];
        }
    }
    return nullptr;
}

void Value::set(const std::string &name, Value v)
{
    for (size_t i = names_.size(); i-- > 0;) {
        if (names_[i] == name) {
            items_[i] = std::move(v);
            return;
        }
    }
    names_.push_back(name);
    items_.push_back(std::move(v));
}

std::string Value::take_text(const std::string &name)
{
    for (size_t i = names_.size(); i-- > 0;) {
        if (names_[i] == name) {
            return items_[i].kind_ == Text ? std::move(items_[i].text_) : items_[i].text();
        }
    }
    return "";
}

/* ---- writing ---- */

static void write_text(const std::string &t, std::string &to)
{
    to += '"';
    for (const char c : t) {
        switch (c) {
        case '"': to += "\\\""; break;
        case '\\': to += "\\\\"; break;
        case '\n': to += "\\n"; break;
        case '\r': to += "\\r"; break;
        case '\t': to += "\\t"; break;
        default:
            if ((unsigned char) c < 0x20 || c == 0x7f) {
                char code[8];
                snprintf(code, sizeof code, "\\u%04x", (unsigned char) c);
                to += code;
            } else {
                to += c;
            }
        }
    }
    to += '"';
}

void Value::write(std::string &to, bool in_lines, int depth) const
{
    const auto line = [&](int d) {
        if (in_lines) {
            to += '\n';
            to.append((size_t) d * 2, ' ');
        }
    };
    switch (kind_) {
    case Null: to += "null"; break;
    case Bool: to += bool_ ? "true" : "false"; break;
    case Text: write_text(text_, to); break;
    case Number: {
        char n[40];
        if (whole_) {
            snprintf(n, sizeof n, "%lld", (long long) whole_number_);
        } else {
            snprintf(n, sizeof n, "%.17g", number_);
        }
        to += n;
        break;
    }
    case List:
    case Object:
        to += kind_ == List ? '[' : '{';
        for (size_t i = 0; i < items_.size(); i++) {
            if (i) {
                to += ',';
            }
            line(depth + 1);
            if (kind_ == Object) {
                write_text(names_[i], to);
                to += in_lines ? ": " : ":";
            }
            items_[i].write(to, in_lines, depth + 1);
        }
        if (!items_.empty()) {
            line(depth);
        }
        to += kind_ == List ? ']' : '}';
        break;
    }
}

std::string Value::write(bool in_lines) const
{
    std::string s;
    write(s, in_lines, 0);
    return s;
}

/* ---- reading ---- */

static void add_letter(uint32_t u, std::string &to)
{
    if (u < 0x80) {
        to += (char) u;
    } else if (u < 0x800) {
        to += (char) (0xC0 | u >> 6);
        to += (char) (0x80 | (u & 63));
    } else if (u < 0x10000) {
        to += (char) (0xE0 | u >> 12);
        to += (char) (0x80 | (u >> 6 & 63));
        to += (char) (0x80 | (u & 63));
    } else {
        to += (char) (0xF0 | u >> 18);
        to += (char) (0x80 | (u >> 12 & 63));
        to += (char) (0x80 | (u >> 6 & 63));
        to += (char) (0x80 | (u & 63));
    }
}

/* How many bytes the letter takes that begins there, 0 when none does. */
static size_t letter(const std::string &t, size_t at)
{
    const auto b = [&](size_t i) { return at + i < t.size() ? (unsigned char) t[at + i] : 0; };
    const unsigned c = b(0);
    if (c < 0x80) {
        return 1;
    }
    const size_t n = c >= 0xC2 && c < 0xE0 ? 2 : c >= 0xE0 && c < 0xF0 ? 3 : c >= 0xF0 && c < 0xF5 ? 4 : 0;
    for (size_t i = 1; i < n; i++) {
        if ((b(i) & 0xC0) != 0x80) {
            return 0;
        }
    }
    /* too long for what it is, half a pair, or beyond the last letter */
    if ((c == 0xE0 && b(1) < 0xA0) || (c == 0xED && b(1) >= 0xA0) || (c == 0xF0 && b(1) < 0x90) || (c == 0xF4 && b(1) >= 0x90)) {
        return 0;
    }
    return n;
}

std::string whole_letters(const std::string &t)
{
    std::string s;
    s.reserve(t.size());
    for (size_t i = 0; i < t.size();) {
        const size_t n = letter(t, i);
        if (n) {
            s.append(t, i, n);
            i += n;
        } else {
            add_letter(0xFFFD, s);
            i++;
        }
    }
    return s;
}

class Reader {
public:
    explicit Reader(const std::string &t) : t_(t), at_(t.compare(0, 3, "\xEF\xBB\xBF") == 0 ? 3 : 0) {}

    bool all(Value &v)
    {
        if (!value(v, 0)) {
            return false;
        }
        space();
        return at_ == t_.size() || wrong("something after the end");
    }

    std::string why() const { return why_; }

private:
    char here() const { return at_ < t_.size() ? t_[at_] : 0; }

    void space()
    {
        while (at_ < t_.size() && (t_[at_] == ' ' || t_[at_] == '\n' || t_[at_] == '\r' || t_[at_] == '\t')) {
            at_++;
        }
    }

    bool wrong(const char *what)
    {
        if (why_.empty()) {
            why_ = std::string(what) + " at " + std::to_string(at_);
        }
        return false;
    }

    bool word(const char *w)
    {
        const size_t n = strlen(w);
        if (t_.compare(at_, n, w) != 0) {
            return wrong("no word that JSON has");
        }
        at_ += n;
        return true;
    }

    bool value(Value &v, int depth)
    {
        space();
        if (depth > DEEPEST) {
            return wrong("too deep");
        }
        v = Value();
        switch (here()) {
        case '{': v.kind_ = Value::Object; return parts(v, depth, '}');
        case '[': v.kind_ = Value::List; return parts(v, depth, ']');
        case '"': v.kind_ = Value::Text; return text(v.text_);
        case 't': v.kind_ = Value::Bool; v.bool_ = true; return word("true");
        case 'f': v.kind_ = Value::Bool; return word("false");
        case 'n': return word("null");
        default: v.kind_ = Value::Number; return number(v);
        }
    }

    bool parts(Value &v, int depth, char end)
    {
        at_++;
        space();
        if (here() == end && at_ < t_.size()) {
            at_++;
            return true;
        }
        for (;;) {
            if (end == '}') {
                std::string name;
                space();
                if (here() != '"') {
                    return wrong("no name");
                }
                if (!text(name)) {
                    return false;
                }
                space();
                if (here() != ':') {
                    return wrong("no colon");
                }
                at_++;
                v.names_.push_back(std::move(name));
            }
            v.items_.emplace_back();
            if (!value(v.items_.back(), depth + 1)) {
                return false;
            }
            space();
            if (here() == end) {
                at_++;
                return true;
            }
            if (here() != ',') {
                return wrong("no comma");
            }
            at_++;
        }
    }

    bool four(uint32_t &u)
    {
        u = 0;
        for (int i = 0; i < 4; i++) {
            const char c = here();
            const int d = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
            if (d < 0) {
                return wrong("no letter with that number");
            }
            u = u * 16 + (uint32_t) d;
            at_++;
        }
        return true;
    }

    bool text(std::string &s)
    {
        for (at_++;;) {
            const size_t from = at_;
            while (at_ < t_.size() && t_[at_] != '"' && t_[at_] != '\\' && (unsigned char) t_[at_] >= 0x20) {
                at_++;
            }
            s.append(t_, from, at_ - from);
            if (at_ >= t_.size()) {
                return wrong("a text without an end");
            }
            const char c = t_[at_];
            if (c == '"') {
                at_++;
                s = whole_letters(s);
                return true;
            }
            if (c != '\\') { /* a line break within a text is not allowed, but one knows what is meant */
                s += c;
                at_++;
                continue;
            }
            at_++;
            const char e = here();
            at_++;
            switch (e) {
            case 'n': s += '\n'; break;
            case 't': s += '\t'; break;
            case 'r': s += '\r'; break;
            case 'b': s += '\b'; break;
            case 'f': s += '\f'; break;
            case '"': case '\\': case '/': s += e; break;
            case 'u': {
                uint32_t u, second;
                if (!four(u)) {
                    return false;
                }
                if (u >= 0xD800 && u < 0xDC00 && t_.compare(at_, 2, "\\u") == 0) { /* two halves of one letter */
                    const size_t back = at_;
                    at_ += 2;
                    if (!four(second)) {
                        return false;
                    }
                    if (second >= 0xDC00 && second < 0xE000) {
                        u = 0x10000 + ((u - 0xD800) << 10) + (second - 0xDC00);
                    } else {
                        at_ = back;
                    }
                }
                add_letter(u >= 0xD800 && u < 0xE000 ? 0xFFFD : u, s);
                break;
            }
            default: at_--; return wrong("no such letter after a backslash");
            }
        }
    }

    bool number(Value &v)
    {
        const size_t from = at_;
        const auto digits = [&] {
            const size_t first = at_;
            while (here() >= '0' && here() <= '9') {
                at_++;
            }
            return at_ > first;
        };
        if (here() == '-') {
            at_++;
        }
        if (!digits()) {
            return wrong("nothing that JSON has");
        }
        bool whole = true;
        if (here() == '.') {
            at_++;
            whole = false;
            if (!digits()) {
                return wrong("half a number");
            }
        }
        if (here() == 'e' || here() == 'E') {
            at_++;
            whole = false;
            if (here() == '+' || here() == '-') {
                at_++;
            }
            if (!digits()) {
                return wrong("half a number");
            }
        }
        const std::string n = t_.substr(from, at_ - from);
        v.number_ = strtod(n.c_str(), nullptr);
        v.whole_ = whole && std::fabs(v.number_) < 9.2e18;
        if (v.whole_) {
            v.whole_number_ = strtoll(n.c_str(), nullptr, 10);
        } else if (!std::isfinite(v.number_)) {
            return wrong("a number that is too large");
        }
        return true;
    }

    const std::string &t_;
    size_t at_;
    std::string why_;
};

bool read(const std::string &text, Value &value, std::string *why)
{
    Reader r(text);
    const bool ok = r.all(value);
    if (!ok) {
        value = Value();
        if (why) {
            *why = r.why();
        }
    }
    return ok;
}

/* ---- base64 ---- */

static const char LETTERS[] = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

std::string to_base64(const std::string &b)
{
    std::string s;
    s.reserve((b.size() + 2) / 3 * 4);
    for (size_t i = 0; i < b.size(); i += 3) {
        const auto at = [&](size_t k) { return i + k < b.size() ? (uint32_t) (unsigned char) b[i + k] : 0; };
        const uint32_t n = at(0) << 16 | at(1) << 8 | at(2);
        s += LETTERS[n >> 18];
        s += LETTERS[n >> 12 & 63];
        s += i + 1 < b.size() ? LETTERS[n >> 6 & 63] : '=';
        s += i + 2 < b.size() ? LETTERS[n & 63] : '=';
    }
    return s;
}

bool from_base64(const std::string &text, std::string &bytes)
{
    bytes.clear();
    bytes.reserve(text.size() / 4 * 3 + 3);
    uint32_t n = 0;
    int have = 0, ends = 0;
    for (const char c : text) {
        if (c == '\r' || c == '\n' || c == ' ' || c == '\t') {
            continue;
        }
        if (c == '=') {
            ends++;
            continue;
        }
        const char *at = c ? strchr(LETTERS, c == '-' ? '+' : c == '_' ? '/' : c) : nullptr;
        if (!at || ends) {
            return false;
        }
        n = n << 6 | (uint32_t) (at - LETTERS);
        if (++have == 4) {
            bytes += (char) (n >> 16);
            bytes += (char) (n >> 8);
            bytes += (char) n;
            n = 0;
            have = 0;
        }
    }
    if (have == 1 || ends > 2) {
        return false;
    }
    if (have > 1) {
        bytes += (char) (n >> (have == 2 ? 4 : 10));
        if (have == 3) {
            bytes += (char) (n >> 2);
        }
    }
    return true;
}

} // namespace json
