#pragma once
/* The stations and the one that plays: what the window shows, and what its buttons do. */
#include "../engine/player.h"

#include <functional>
#include <string>
#include <vector>

struct Station {
    std::string name;
    std::string address;
    bool own = false; /* the listener typed it */
};

class Radio {
public:
    /* changed is called on threads of the engine, too. */
    explicit Radio(std::function<void()> changed);
    ~Radio();

    const std::vector<Station> &stations() const { return stations_; }
    int chosen() const { return chosen_; }

    /* Adds what the listener typed, or finds it in the list. */
    int add(const std::string &address, const std::string &name = "");
    void remove(int i);

    void choose(int i); /* for later, without a sound */
    void play(int i);
    void step(int by);  /* to the next station, or the one before */
    void press();       /* the big button: plays, pauses, goes on */
    void stop();
    void shift_to(int64_t us) { player_.shift_to(us); }
    void seek(int64_t us) { player_.seek(us); }
    void set_volume(float v);
    float volume() const { return volume_; }

    /* The PC slept, or the network came back. */
    void hurry(bool reopen) { player_.hurry(reopen); }

    ss::Status status() const { return player_.status(); }

    /* What is going on, in a few words. */
    static std::wstring say(const ss::Status &s);
    static bool plays(const ss::Status &s); /* or tries to: the button pauses */

private:
    ss::Player player_;
    std::vector<Station> stations_;
    int chosen_ = 0;
    float volume_ = 1;
};
