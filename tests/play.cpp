/*
 * Plays a station without a window, for the tests:
 *
 *   play <address> <seconds> [out.f32] [rate] [pace] ["<second> <what>[=value]" ...]
 *
 * what: play=<address> stop pause resume seek=<s> volume=<0-1> unplug plug=<rate> hurry shift=<s> window=<s>
 *
 * SS_WINDOW=<s> keeps so much for a time shift, SS_BYTES=<n> in at most so many bytes.
 * SS_LIVE=1 says each time a window would show LIVE, or no longer.
 */
#include "../src/engine/address.h"
#include "../src/engine/base.h"
#include "../src/engine/connection.h"
#include "../src/engine/player.h"
#ifdef _WIN32
#include <windows.h>
#endif
#include "clock_output.h"

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <mutex>

static int64_t t0;
static std::mutex lines;

static void say(const std::string &line)
{
    std::lock_guard<std::mutex> lock(lines);
    printf("%7.2f %s\n", (ss::now_us() - t0) / 1e6, line.c_str());
    fflush(stdout);
}

int main(int argc, char **argv)
{
    if (argc < 3) {
        return 1;
    }
    t0 = ss::now_us();
    ss::set_log(say);
    const char *ca = getenv("SS_CA");
    ss::Connection::init(ca ? ca : "", "ServeStream/1.0 (test)");
    const double seconds = atof(argv[2]);
    const std::string out = argc > 3 ? argv[3] : "";
    const int rate = argc > 4 ? atoi(argv[4]) : 48000;
    const double pace = argc > 5 ? atof(argv[5]) : 1;
    ClockOutput *clock = nullptr;
    std::unique_ptr<ss::Output> output;
#ifdef _WIN32
    if (out.empty() || out == "-") {
        CoInitializeEx(nullptr, COINIT_MULTITHREADED);
        output = ss::make_wasapi_output();
    }
#endif
    if (!output) {
        clock = new ClockOutput(out.empty() ? "/dev/null" : out, rate, pace);
        output.reset(clock);
    }

    struct Deed { double at; std::string what, value; };
    std::vector<Deed> deeds;
    for (int i = 6; i < argc; i++) {
        const std::string s = argv[i];
        const size_t space = s.find(' '), eq = s.find('=');
        deeds.push_back({ atof(s.c_str()), s.substr(space + 1, eq == std::string::npos ? eq : eq - space - 1), eq == std::string::npos ? "" : s.substr(eq + 1) });
    }
    std::sort(deeds.begin(), deeds.end(), [](const Deed &a, const Deed &b) { return a.at < b.at; });

    {
        ss::Player player(std::move(output));
        player.on_change([&] {
            const ss::Status s = player.status();
            char line[300];
            snprintf(line, sizeof line, "= %s%s%s, %s %d kbps, %s%s%s", ss::name_of(s.phase), s.trouble == ss::Trouble::None ? "" : ", ",
                     s.trouble == ss::Trouble::None ? "" : ss::name_of(s.trouble), s.codec.empty() ? "-" : s.codec.c_str(), s.kbps,
                     s.live ? "live" : "file", s.title.empty() ? "" : ", title: ", s.title.c_str());
            say(line);
        });
        const char *window = getenv("SS_WINDOW"), *bytes = getenv("SS_BYTES");
        const int64_t most_bytes = bytes && *bytes ? atoll(bytes) : 64 * 1024 * 1024;
        if (window && *window) {
            player.set_time_shift((int64_t) (atof(window) * 1e6), most_bytes);
        }
        player.play(ss::tidy_address(argv[1]));
        size_t next = 0;
        double shown = 0;
        const bool watch = getenv("SS_LIVE") != nullptr;
        int live = -1;
        for (;;) {
            const double at = (ss::now_us() - t0) / 1e6;
            if (at >= seconds) {
                break;
            }
            while (next < deeds.size() && deeds[next].at <= at) {
                const Deed &d = deeds[next++];
                say("> " + d.what + (d.value.empty() ? "" : " " + ss::hosts_only(d.value)));
                if (d.what == "play") player.play(ss::tidy_address(d.value));
                else if (d.what == "stop") player.stop();
                else if (d.what == "pause") player.pause();
                else if (d.what == "resume") player.resume();
                else if (d.what == "seek") player.seek((int64_t) (atof(d.value.c_str()) * 1e6));
                else if (d.what == "volume") player.set_volume((float) atof(d.value.c_str()));
                else if (d.what == "hurry") player.hurry(true);
                else if (d.what == "shift") player.shift_to((int64_t) (atof(d.value.c_str()) * 1e6));
                else if (d.what == "window") player.set_time_shift((int64_t) (atof(d.value.c_str()) * 1e6), most_bytes);
                else if (d.what == "unplug" && clock) clock->unplug();
                else if (d.what == "plug" && clock) clock->plug(atoi(d.value.c_str()));
                else say("?");
            }
            if (watch) {
                const ss::Status s = player.status();
                const int is = !s.shifts ? -1 : s.shift < 3000000;
                if (is != live) {
                    live = is;
                    say(is < 0 ? "no time shift" : is ? "shows LIVE" : "shows " + std::to_string(s.shift / 1000) + " ms behind");
                }
            }
            if (at >= shown + (window && *window ? 1 : 5)) {
                shown = at;
                const ss::Status s = player.status();
                char line[300];
                snprintf(line, sizeof line, ". %s, at %.1f s, %.1f s ahead, level %.2f, missed %.2f s in %d break(s)%s", ss::name_of(s.phase), s.position / 1e6,
                         s.ahead / 1e6, s.level, s.missed / 1e6, s.breaks, s.receiving ? "" : ", not receiving");
                if (s.shifts) {
                    snprintf(line + strlen(line), 100, ", %.1f s behind of %.1f", s.shift / 1e6, s.most / 1e6);
                }
                say(line);
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
        }
        const ss::Status s = player.status();
        char line[200];
        snprintf(line, sizeof line, "at the end: %s, heard %.2f s, missed %.2f s in %d break(s), %s", ss::name_of(s.phase), s.position / 1e6, s.missed / 1e6, s.breaks,
                 s.certificate_failed ? "certificate failed" : "certificate not in question");
        say(line);
    }
    say(ss::Session::all_gone(3000) ? "all threads ended" : "THREADS LEFT");
    return 0;
}
