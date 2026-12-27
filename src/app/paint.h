#pragma once
/*
 * Drawing with what every Windows since 7 has built in: Direct2D for shapes and pictures, DirectWrite for
 * text. Measures are in 1/96 of an inch; what that is in pixels depends on the screen.
 */
#include <windows.h>

#include <d2d1.h>
#include <dwrite.h>

#include <map>
#include <string>

struct Box {
    float x = 0, y = 0, w = 0, h = 0;
    float right() const { return x + w; }
    float bottom() const { return y + h; }
    float middle() const { return x + w / 2; }
    float centre() const { return y + h / 2; }
    bool has(float px, float py) const { return px >= x && px < x + w && py >= y && py < y + h; }
    Box in(float d) const { return { x + d, y + d, w - 2 * d, h - 2 * d }; }
};

typedef unsigned Colour; /* 0xRRGGBB */
enum class Side { Left, Middle, Right };

class Canvas {
public:
    Canvas() = default;
    ~Canvas() { lose(); }
    Canvas(const Canvas &) = delete;
    Canvas &operator=(const Canvas &) = delete;

    /* Once for the program. The fonts in this folder come before those of Windows. */
    static bool start(const std::wstring &fonts);

    /*
     * Between begin() and end() the rest may be called. begin: false when there is nothing to draw on. end: false when it has to be done again.
     * part: what has to be drawn, in pixels; the rest stays as it was the last time.
     */
    bool begin(HWND window, float dpi, const RECT &part);
    bool end();
    void resize(HWND window);

    float width() const { return width_; }
    float height() const { return height_; }
    void clear(Colour c);
    void fill(const Box &b, Colour c, float radius = 0, float alpha = 1);
    void edge(const Box &b, Colour c, float radius = 0, float thick = 1);
    void disc(float x, float y, float r, Colour c, float alpha = 1);
    void line(float x1, float y1, float x2, float y2, Colour c, float thick);
    void icon(const char *path, const Box &b, Colour c); /* an icon of the Android app, 24 by 24 */
    bool picture(const std::wstring &file, const Box &b);
    void clip(const Box &b);
    void unclip();

    /* One line, half way down the box, with "..." where it does not fit. */
    void text(const std::wstring &s, const Box &b, float size, Colour c, int weight = 400, Side side = Side::Left);

private:
    void lose();
    bool touched(const Box &b) const { return b.x < part_.right() && b.right() > part_.x && b.y < part_.bottom() && b.bottom() > part_.y; }
    ID2D1SolidColorBrush *ink(Colour c, float alpha = 1);

    ID2D1HwndRenderTarget *to_ = nullptr;
    ID2D1SolidColorBrush *brush_ = nullptr;
    std::map<std::wstring, ID2D1Bitmap *> pictures_;
    float width_ = 0, height_ = 0, dpi_ = 0;
    Box part_;          /* that is drawn now */
    bool whole_ = true; /* there is nothing yet that could stay */
};
