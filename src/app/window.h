#pragma once
/* The window of the program: the list of stations, and what plays beside it. */
#include "looks.h"
#include "paint.h"
#include "radio.h"

#include <windows.h>

#include <memory>
#include <string>
#include <vector>

class Window {
public:
    bool open(HINSTANCE program, int show);
    void play(int station) { radio_->play(station); }

private:
    enum What {
        Nothing, Close, Zoom, Shrink,     /* the buttons of every window */
        Play, Before, After, Mute, Live,
        Volume, Shift,                    /* bars to drag */
        Row, Remove, Theme, Log
    };
    struct Spot {
        Box box;
        What what = Nothing;
        int which = 0;
        bool operator==(const Spot &o) const { return what == o.what && which == o.which; }
    };

    static LRESULT CALLBACK told(HWND h, UINT m, WPARAM w, LPARAM l);
    static LRESULT CALLBACK told_field(HWND h, UINT m, WPARAM w, LPARAM l);
    LRESULT handle(UINT m, WPARAM w, LPARAM l);
    LRESULT frame(LPARAM l) const;

    /* drawing */
    void draw(const RECT &part);
    void draw_top(float w);
    void draw_side(float h);
    void draw_list(const Box &b, const ss::Status &s);
    void draw_player(const Box &b, const ss::Status &s);
    void draw_shift(const Box &b, const ss::Status &s);
    bool spot(const Box &b, What what, int which = 0); /* whether the mouse is on it */
    void button(const char *icon, const Box &b, float size, What what, Colour c, int which = 0);
    void station_button(float x, float y, bool after);

    /* what is done with it */
    Spot at(float x, float y) const;
    void pressed(const Spot &s, float x);
    void dragged(float x);
    void released();
    void pick(const Spot &s);
    bool key(WPARAM w, bool held);
    void shift_by(int64_t us);
    void typed();
    void paste();
    void tell(const std::wstring &text);

    void set_dpi(float dpi);
    void first_place();
    void show_chosen(); /* moves the list to the station that was chosen */
    void plain_frame();
    LRESULT quietly(UINT m, WPARAM w, LPARAM l);
    void place_field();
    void take_look();
    void changed(); /* draw again */
    void pace();    /* how often to draw by itself */
    void tick();
    void load();
    void save();

    HWND h_ = nullptr, field_ = nullptr;
    bool glass_ = false;       /* Windows puts the windows together itself: always, but for Windows 7 without Aero */
    HFONT field_font_ = nullptr;
    HBRUSH field_ground_ = nullptr;
    WNDPROC field_was_ = nullptr;
    bool was_typing_ = false;  /* when he went to another window: he comes back to paste an address */
    float dpi_ = 96;
    Canvas canvas_;
    Look look_ = LIGHT;
    int theme_ = 0; /* 0: as Windows is set, 1 light, 2 dark */
    std::unique_ptr<Radio> radio_;

    std::vector<Spot> spots_;
    Spot under_, down_;        /* the mouse is over it; it went down on it */
    float mouse_x_ = -1, mouse_y_ = -1;
    float drag_ = -1;          /* where a bar is dragged to, 0 to 1 */
    Box volume_bar_, shift_bar_, list_box_, bars_box_;
    float scroll_ = 0, scroll_most_ = 0;
    float muted_ = 0;          /* the volume to go back to */
    float bars_[3] = { 0, 0, 0 };
    std::wstring toast_;
    ULONGLONG toast_until_ = 0;
    UINT timer_ = 0, ticks_ = 0;
    int failed_ = 0;           /* drawings, one after the other */
    std::wstring name_; /* in the title of the window */
};
