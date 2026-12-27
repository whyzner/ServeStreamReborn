#include "base.h"

#include <atomic>
#include <chrono>
#include <cstdarg>
#include <cstdio>
#include <vector>

#if defined(_WIN32)
#include <windows.h>
#elif !defined(__ANDROID__)
#include <iconv.h>
#endif

namespace ss {

int64_t now_us()
{
    return std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
}

static std::atomic<void (*)(const std::string &)> g_sink{nullptr};

void set_log(void (*sink)(const std::string &))
{
    g_sink = sink;
}

void log(const char *format, ...)
{
    auto sink = g_sink.load();
    if (!sink) {
        return;
    }
    char line[1000];
    va_list args;
    va_start(args, format);
    vsnprintf(line, sizeof line, format, args);
    va_end(args);
    sink(hosts_only(line));
}

std::string hosts_only(const std::string &text)
{
    std::string out;
    size_t from = 0;
    for (;;) {
        size_t colon = text.find("://", from);
        if (colon == std::string::npos) {
            return out + text.substr(from);
        }
        size_t host = colon + 3;
        size_t host_end = text.find_first_of("/?# \t\r\n\"'<>,;)", host);
        if (host_end == std::string::npos) {
            host_end = text.size();
        }
        size_t end = text.find_first_of(" \t\r\n\"'<>", host_end);
        if (end == std::string::npos) {
            end = text.size();
        }
        size_t at = text.rfind('@', host_end == 0 ? 0 : host_end - 1);
        if (at != std::string::npos && at >= host) {
            host = at + 1; /* user:password@ */
        }
        out += text.substr(from, colon + 3 - from) + text.substr(host, host_end - host);
        if (end > host_end + 1) {
            out += "/...";
        }
        from = end;
    }
}

bool is_utf8(const std::string &s)
{
    const size_t n = s.size();
    for (size_t i = 0; i < n;) {
        const unsigned char c = (unsigned char) s[i];
        const int more = c < 0x80 ? 0 : c >= 0xC2 && c <= 0xDF ? 1 : (c & 0xF0) == 0xE0 ? 2 : c >= 0xF0 && c <= 0xF4 ? 3 : -1;
        if (more < 0 || i + more >= n + (more == 0)) {
            return false;
        }
        for (int k = 1; k <= more; k++) {
            if (((unsigned char) s[i + k] & 0xC0) != 0x80) {
                return false;
            }
        }
        const unsigned char second = more ? (unsigned char) s[i + 1] : 0;
        if ((c == 0xE0 && second < 0xA0) || (c == 0xED && second > 0x9F) || (c == 0xF0 && second < 0x90) || (c == 0xF4 && second > 0x8F)) {
            return false; /* longer than needed, half of a pair, or past the end of Unicode */
        }
        i += more + 1;
    }
    return true;
}

#ifdef __ANDROID__

std::string to_utf8(const std::string &bytes)
{
    return bytes;
}

#else

/* The bytes of a Windows code page as UTF-8, or "" when they are not valid in it. */
static std::string from_code_page(unsigned page, const std::string &bytes)
{
#ifdef _WIN32
    int n = MultiByteToWideChar(page, MB_ERR_INVALID_CHARS, bytes.data(), (int) bytes.size(), nullptr, 0);
    if (n <= 0) {
        return "";
    }
    std::vector<wchar_t> wide(n);
    MultiByteToWideChar(page, MB_ERR_INVALID_CHARS, bytes.data(), (int) bytes.size(), wide.data(), n);
    int m = WideCharToMultiByte(CP_UTF8, 0, wide.data(), n, nullptr, 0, nullptr, nullptr);
    std::string out(m > 0 ? m : 0, 0);
    if (m > 0) {
        WideCharToMultiByte(CP_UTF8, 0, wide.data(), n, &out[0], m, nullptr, nullptr);
    }
    return out;
#else
    iconv_t with = iconv_open("UTF-8", ("CP" + std::to_string(page)).c_str());
    if (with == (iconv_t) -1) {
        return "";
    }
    std::string out(bytes.size() * 4 + 4, 0);
    char *in = const_cast<char *>(bytes.data()), *to = &out[0];
    size_t in_left = bytes.size(), left = out.size();
    size_t bad = iconv(with, &in, &in_left, &to, &left);
    iconv_close(with);
    if (bad == (size_t) -1) {
        return "";
    }
    out.resize(out.size() - left);
    return out;
#endif
}

static unsigned system_code_page()
{
#ifdef _WIN32
    return GetACP();
#else
    return 1252;
#endif
}

/* Korean in EUC-KR: every character that is not ASCII is a pair of the block that holds the syllables. */
static bool looks_korean(const std::string &s)
{
    int pairs = 0;
    for (size_t i = 0; i < s.size(); i++) {
        const unsigned char a = (unsigned char) s[i];
        if (a < 0x80) {
            continue;
        }
        const unsigned char b = i + 1 < s.size() ? (unsigned char) s[i + 1] : 0;
        if (a < 0xB0 || a > 0xC8 || b < 0xA1 || b == 0xFF) {
            return false;
        }
        pairs++;
        i++;
    }
    return pairs > 0;
}

std::string to_utf8(const std::string &bytes)
{
    std::string s = bytes.compare(0, 3, "\xEF\xBB\xBF") == 0 ? bytes.substr(3) : bytes;
    if (is_utf8(s)) {
        return s;
    }
    const unsigned own = system_code_page();
    const bool east_asian = own == 932 || own == 936 || own == 949 || own == 950;
    std::string out;
    /* a Korean station on a PC whose language is not Korean; in the code pages of the neighbours these bytes mean something too */
    if (!east_asian && looks_korean(s) && !(out = from_code_page(949, s)).empty()) {
        return out;
    }
    if (own != 65001 && !(out = from_code_page(own, s)).empty()) {
        return out;
    }
    if (!(out = from_code_page(1252, s)).empty()) {
        return out;
    }
    for (unsigned char c : s) { /* Latin-1 reads any byte */
        if (c < 0x80) {
            out += (char) c;
        } else {
            out += (char) (0xC0 | c >> 6);
            out += (char) (0x80 | (c & 0x3F));
        }
    }
    return out;
}

#endif

} // namespace ss
