#pragma once
/*
 * A sound card for the tests: takes sound by the clock and writes it to a file
 * of floats, so that every frame a listener would have heard can be checked.
 */
#include "../src/engine/base.h"
#include "../src/engine/output.h"

#include <atomic>
#include <cstdio>
#include <string>
#include <thread>
#include <vector>

class ClockOutput : public ss::Output {
public:
    /* pace: how fast its clock runs, 1.001 for one that is 0.1 % ahead */
    ClockOutput(const std::string &file, int rate, double pace = 1) : rate_(rate), pace_(pace)
    {
        file_ = fopen(file.c_str(), "wb");
    }
    ~ClockOutput() override
    {
        quit_ = true;
        if (thread_.joinable()) {
            thread_.join();
        }
        if (file_) {
            fclose(file_);
        }
    }
    void start(ss::Source *source) override
    {
        thread_ = std::thread([this, source] { run(source); });
    }
    void wake() override {}

    /* The device is unplugged, or another one is chosen. */
    void unplug() { gone_ = true; }
    void plug(int rate) { rate_ = rate; gone_ = false; }

private:
    void run(ss::Source *source)
    {
        std::vector<float> pcm;
        while (!quit_) {
            if (gone_) {
                source->lost();
                while (gone_ && !quit_) {
                    std::this_thread::sleep_for(std::chrono::milliseconds(5));
                }
                continue;
            }
            const int rate = rate_;
            source->opened(rate);
            const int64_t begun = ss::now_us();
            int64_t given = 0;
            while (!quit_ && !gone_ && rate_ == rate) {
                std::this_thread::sleep_for(std::chrono::milliseconds(10));
                const int64_t due = (int64_t) ((ss::now_us() - begun) * pace_ * rate / 1e6);
                const size_t n = (size_t) (due - given);
                pcm.assign(n * 2, -9.f);
                if (n) {
                    source->pull(pcm.data(), n, 0);
                    fwrite(pcm.data(), sizeof(float), n * 2, file_);
                }
                given = due;
            }
        }
    }

    std::atomic<int> rate_;
    const double pace_;
    std::atomic<bool> quit_{ false }, gone_{ false };
    FILE *file_;
    std::thread thread_;
};
