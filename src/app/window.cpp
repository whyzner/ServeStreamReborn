#include "window.h"

#include "../engine/address.h"
#include "../engine/base.h"
#include "../engine/session.h"
#include "files.h"
#include "icons.h"
#include "later.h"

#include <windowsx.h>

#include <commctrl.h>
#include <shellapi.h>

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cwchar>

static const float TOP = 46, SIDE = 204, PLAYER = 380, ROW = 56;
static const UINT CHANGED = WM_APP + 1; /* the engine has something new to show */
static const UINT NETWORK = WM_APP + 2; /* see watch_network() */

#ifndef WM_DPICHANGED
#define WM_DPICHANGED 0x02E0
#endif
#ifndef WM_DWMCOMPOSITIONCHANGED
#define WM_DWMCOMPOSITIONCHANGED 0x031E
#endif
#ifndef PBT_APMRESUMEAUTOMATIC
#define PBT_APMRESUMEAUTOMATIC 0x12
#endif

static Window *g_window;

/* ---- opening ---- */

static bool windows_is_dark()
{
    DWORD light = 1, size = sizeof light;
    HKEY k;
    if (RegOpenKeyExW(HKEY_CURRENT_USER, L"Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize", 0, KEY_QUERY_VALUE, &k) == ERROR_SUCCESS) {
        RegQueryValueExW(k, L"AppsUseLightTheme", nullptr, nullptr, (BYTE *) &light, &size);
        RegCloseKey(k);
    }
    return !light;
}

bool Window::open(HINSTANCE program, int show)
{
    g_window = this;
    radio_.reset(new Radio([this] { PostMessageW(h_, CHANGED, 0, 0); }));
    WNDCLASSEXW c = {};
    c.cbSize = sizeof c;
    c.lpfnWndProc = told;
    c.hInstance = program;
    c.hCursor = LoadCursorW(nullptr, IDC_ARROW);
    c.hIcon = LoadIconW(program, MAKEINTRESOURCEW(1));
    c.lpszClassName = L"ServeStream";
    if (!RegisterClassExW(&c)) {
        return false;
    }
    if (!CreateWindowExW(0, c.lpszClassName, L"ServeStream", WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN, CW_USEDEFAULT, CW_USEDEFAULT, 1200, 760, nullptr, nullptr, program, nullptr)) {
        return false;
    }
    typedef UINT(WINAPI * DpiOf)(HWND);
    const DpiOf dpi_of = later<DpiOf>(L"user32.dll", "GetDpiForWindow");
    UINT dpi = dpi_of ? dpi_of(h_) : 0;
    if (!dpi) {
        HDC dc = GetDC(nullptr);
        dpi = (UINT) GetDeviceCaps(dc, LOGPIXELSX);
        ReleaseDC(nullptr, dc);
    }

    field_ = CreateWindowExW(0, L"EDIT", L"", WS_CHILD | WS_VISIBLE | ES_AUTOHSCROLL, 0, 0, 10, 10, h_, (HMENU) 1, program, nullptr);
    field_was_ = (WNDPROC) SetWindowLongPtrW(field_, GWLP_WNDPROC, (LONG_PTR) told_field);
    SendMessageW(field_, EM_LIMITTEXT, 2000, 0);
    SendMessageW(field_, EM_SETCUEBANNER, TRUE, (LPARAM) L"방송 주소 입력");
    set_dpi((float) dpi);
    first_place();
    load();
    take_look();
    /* with the Korean input method on, letters come to a window as its business: here are only shortcuts */
    typedef HANDLE(WINAPI * Associate)(HWND, HANDLE);
    const Associate associate = later<Associate>(L"imm32.dll", "ImmAssociateContext");
    if (associate) {
        associate(h_, nullptr);
    }
    PostMessageW(h_, CHANGED, 0, 0);
    if (show != SW_SHOWNORMAL && show != SW_SHOWDEFAULT) {
        ShowWindow(h_, show);
    }
    ShowWindow(h_, SW_SHOW);
    return true;
}

/* What the screen that a window is on leaves for windows. */
static SIZE room_for(HWND h, RECT *where = nullptr)
{
    MONITORINFO i = {};
    i.cbSize = sizeof i;
    if (!GetMonitorInfoW(MonitorFromWindow(h, MONITOR_DEFAULTTONEAREST), &i)) {
        i.rcWork = { 0, 0, 1024, 728 };
    }
    if (where) {
        *where = i.rcWork;
    }
    return { i.rcWork.right - i.rcWork.left, i.rcWork.bottom - i.rcWork.top };
}

/* The first time: in the middle of the screen, and no larger than that. */
void Window::first_place()
{
    RECT r;
    const SIZE room = room_for(h_, &r);
    const int w = std::min<int>(1200 * dpi_ / 96, room.cx), h = std::min<int>(760 * dpi_ / 96, room.cy);
    SetWindowPos(h_, nullptr, r.left + (room.cx - w) / 2, r.top + (room.cy - h) / 2, w, h, SWP_NOZORDER | SWP_NOACTIVATE);
}

/* Windows 7 without Aero gives a window round corners, and draws a title bar of its own over ours: not on this one. */
void Window::plain_frame()
{
    typedef HRESULT(WINAPI * Composed)(BOOL *);
    typedef HRESULT(WINAPI * Dress)(HWND, LPCWSTR, LPCWSTR);
    const Composed composed = later<Composed>(L"dwmapi.dll", "DwmIsCompositionEnabled");
    const Dress dress = later<Dress>(L"uxtheme.dll", "SetWindowTheme");
    BOOL glass = FALSE;
    glass_ = composed && SUCCEEDED(composed(&glass)) && glass;
    if (dress) {
        dress(h_, glass_ ? nullptr : L"", glass_ ? nullptr : L"");
    }
}

/*
 * Without Aero, Windows also draws its title bar while it handles a new title or a new icon. On a
 * window that is not to be seen it draws nothing, so for that moment ours says that it is not.
 */
LRESULT Window::quietly(UINT m, WPARAM w, LPARAM l)
{
    const LONG_PTR style = GetWindowLongPtrW(h_, GWL_STYLE);
    if (glass_ || !(style & WS_VISIBLE)) {
        return DefWindowProcW(h_, m, w, l);
    }
    SetWindowLongPtrW(h_, GWL_STYLE, style & ~(LONG_PTR) WS_VISIBLE);
    const LRESULT r = DefWindowProcW(h_, m, w, l);
    SetWindowLongPtrW(h_, GWL_STYLE, GetWindowLongPtrW(h_, GWL_STYLE) | WS_VISIBLE);
    return r;
}

static int CALLBACK there_is(const LOGFONTW *, const TEXTMETRICW *, DWORD, LPARAM there)
{
    *(bool *) there = true;
    return 0;
}

static bool has_font(const wchar_t *name)
{
    LOGFONTW f = {};
    f.lfCharSet = DEFAULT_CHARSET;
    wcsncpy(f.lfFaceName, name, LF_FACESIZE - 1);
    bool there = false;
    HDC dc = GetDC(nullptr);
    EnumFontFamiliesExW(dc, &f, there_is, (LPARAM) &there, 0);
    ReleaseDC(nullptr, dc);
    return there;
}

void Window::set_dpi(float dpi)
{
    dpi_ = dpi;
    if (field_) {
        static const wchar_t *family;
        if (!family) {
            family = L"Malgun Gothic";
            if (!has_font(family) && AddFontResourceExW((files::program() + L"\\fonts\\NotoSansKR-Regular.otf").c_str(), FR_PRIVATE, nullptr)) {
                family = L"Noto Sans KR";
            }
        }
        HFONT was = field_font_;
        field_font_ = CreateFontW(-(int) (14 * dpi_ / 96 + .5f), 0, 0, 0, FW_NORMAL, FALSE, FALSE, FALSE, DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS,
                                  CLEARTYPE_QUALITY, DEFAULT_PITCH | FF_SWISS, family);
        SendMessageW(field_, WM_SETFONT, (WPARAM) field_font_, TRUE);
        if (was) {
            DeleteObject(was);
        }
        place_field();
    }
}

/* Where the field for an address is, in the bar at the top. */
static Box field_box(float w)
{
    const float room = std::min(400.f, w - SIDE - 170 - 40);
    return { std::max((w - room) / 2, SIDE + 10), 7, room, 32 };
}

void Window::place_field()
{
    RECT r;
    GetClientRect(h_, &r);
    const float k = dpi_ / 96;
    const Box b = field_box(r.right / k);
    SetWindowPos(field_, nullptr, (int) ((b.x + 38) * k), (int) ((b.y + 6.5f) * k), (int) ((b.w - 54) * k), (int) (20 * k), SWP_NOZORDER | SWP_NOACTIVATE);
}

void Window::take_look()
{
    look_ = (theme_ == 0 ? windows_is_dark() : theme_ == 2) ? DARK : LIGHT;
    if (field_ground_) {
        DeleteObject(field_ground_);
    }
    const Colour c = look_.ground;
    field_ground_ = CreateSolidBrush(RGB(c >> 16, (c >> 8) & 255, c & 255));
    HINSTANCE program = GetModuleHandleW(nullptr);
    for (int big = 0; big < 2; big++) {
        const int size = GetSystemMetrics(big ? SM_CXICON : SM_CXSMICON);
        SendMessageW(h_, WM_SETICON, big ? ICON_BIG : ICON_SMALL, (LPARAM) LoadImageW(program, MAKEINTRESOURCEW(look_.dark ? 2 : 1), IMAGE_ICON, size, size, LR_SHARED));
    }
    InvalidateRect(field_, nullptr, TRUE);
    changed();
}

/* ---- settings ---- */

void Window::load()
{
    std::string text;
    if (!files::read(files::data() + L"\\settings.txt", text)) {
        return;
    }
    std::string last;
    WINDOWPLACEMENT p = {};
    p.length = sizeof p;
    for (size_t from = 0; from < text.size();) {
        const size_t end = std::min(text.find('\n', from), text.size());
        std::string line = text.substr(from, end - from);
        from = end + 1;
        if (!line.empty() && line.back() == '\r') {
            line.pop_back();
        }
        const size_t eq = line.find('=');
        if (eq == std::string::npos) {
            continue;
        }
        const std::string key = line.substr(0, eq), value = line.substr(eq + 1);
        if (key == "volume") {
            radio_->set_volume((float) atoi(value.c_str()) / 100);
        } else if (key == "theme") {
            theme_ = value == "light" ? 1 : value == "dark" ? 2 : 0;
        } else if (key == "own") {
            const size_t tab = value.find('\t');
            if (tab != std::string::npos) {
                radio_->add(value.substr(tab + 1), value.substr(0, tab));
            }
        } else if (key == "last") {
            last = value;
        } else if (key == "window") {
            long x, y, w, h;
            int zoomed;
            if (sscanf(value.c_str(), "%ld %ld %ld %ld %d", &x, &y, &w, &h, &zoomed) == 5) {
                p.rcNormalPosition = { x, y, x + w, y + h };
                p.showCmd = zoomed ? SW_SHOWMAXIMIZED : SW_SHOWNORMAL;
            }
        }
    }
    for (size_t i = 0; i < radio_->stations().size(); i++) {
        if (radio_->stations()[i].address == last) {
            radio_->choose((int) i);
        }
    }
    /* not where no screen is any more */
    if (p.showCmd && MonitorFromRect(&p.rcNormalPosition, MONITOR_DEFAULTTONULL)) {
        SetWindowPlacement(h_, &p);
    }
}

void Window::save()
{
    std::string t = "volume=" + std::to_string((int) std::lround((muted_ > 0 ? muted_ : radio_->volume()) * 100)) + "\r\n";
    t += std::string("theme=") + (theme_ == 1 ? "light" : theme_ == 2 ? "dark" : "windows") + "\r\n";
    const std::vector<Station> &s = radio_->stations();
    if (radio_->chosen() < (int) s.size()) {
        t += "last=" + s[radio_->chosen()].address + "\r\n";
    }
    for (const Station &one : s) {
        if (one.own) {
            t += "own=" + one.name + "\t" + one.address + "\r\n";
        }
    }
    WINDOWPLACEMENT p = {};
    p.length = sizeof p;
    if (GetWindowPlacement(h_, &p)) {
        const RECT &r = p.rcNormalPosition;
        char line[100];
        snprintf(line, sizeof line, "window=%ld %ld %ld %ld %d\r\n", r.left, r.top, r.right - r.left, r.bottom - r.top, p.showCmd == SW_SHOWMAXIMIZED);
        t += line;
    }
    if (!files::write(files::data() + L"\\settings.txt", t)) {
        files::note("could not write the settings");
    }
}

/* ---- drawing ---- */

bool Window::spot(const Box &b, What what, int which)
{
    Spot s;
    s.box = b;
    s.what = what;
    s.which = which;
    spots_.push_back(s);
    return down_.what == Nothing ? b.has(mouse_x_, mouse_y_) : down_ == s; /* what the mouse went down on stays */
}

void Window::button(const char *icon, const Box &b, float size, What what, Colour c, int which)
{
    if (spot(b, what, which)) {
        canvas_.fill(b, look_.text, b.w / 2, .1f);
    }
    canvas_.icon(icon, { b.middle() - size / 2, b.centre() - size / 2, size, size }, c);
}

void Window::draw_top(float w)
{
    canvas_.fill({ 0, 0, w, TOP }, look_.side);
    canvas_.fill({ 0, TOP - 1, w, 1 }, look_.line);
    canvas_.picture(files::program() + (look_.dark ? L"\\art\\icon-dark.png" : L"\\art\\icon.png"), { 16, 10, 26, 26 });
    canvas_.text(L"ServeStream", { 53, 8, 140, 30 }, 15, look_.text);

    const Box f = field_box(w);
    canvas_.fill(f, look_.ground, 16);
    canvas_.edge(f, GetFocus() == field_ ? look_.key : look_.edge, 16, GetFocus() == field_ ? 1.6f : 1);
    canvas_.icon(I_SEARCH, { f.x + 11, f.y + 7, 18, 18 }, look_.dim);

    const float x = w - 138;
    const What what[] = { Shrink, Zoom, Close };
    Colour ink[3];
    for (int i = 0; i < 3; i++) {
        const Box b = { x + 46 * i, 0, 46, TOP - 1 };
        const bool over = spot(b, what[i]);
        if (over) {
            canvas_.fill(b, i == 2 ? 0xC42B1C : look_.text, 0, i == 2 ? 1 : .1f);
        }
        ink[i] = over && i == 2 ? 0xFFFFFF : look_.text;
    }
    canvas_.line(x + 17.5f, 23.5f, x + 28.5f, 23.5f, ink[0], 1);
    if (IsZoomed(h_)) {
        canvas_.edge({ x + 63, 20, 9, 9 }, ink[1]);
        canvas_.line(x + 65.5f, 18.5f, x + 74, 18.5f, ink[1], 1);
        canvas_.line(x + 73.5f, 18, x + 73.5f, 26, ink[1], 1);
    } else {
        canvas_.edge({ x + 63, 18, 11, 11 }, ink[1]);
    }
    canvas_.line(x + 109.5f, 18, x + 120.5f, 29, ink[2], 1.1f);
    canvas_.line(x + 120.5f, 18, x + 109.5f, 29, ink[2], 1.1f);
}

void Window::draw_side(float h)
{
    canvas_.fill({ 0, TOP, SIDE, h - TOP }, look_.side);
    canvas_.fill({ SIDE, TOP, 1, h - TOP }, look_.line);
    const Box on = { 10, TOP + 16, SIDE - 20, 46 };
    canvas_.fill(on, look_.pill, 23);
    canvas_.icon(I_RADIO, { 28, on.y + 11, 24, 24 }, look_.on_pill);
    canvas_.text(L"방송국", { 66, on.y, 110, on.h }, 16, look_.on_pill, 500);

    const struct { const char *icon; const wchar_t *text; What what; } below[] = {
        { look_.dark ? I_LIGHT : I_DARK, look_.dark ? L"밝은 화면으로" : L"어두운 화면으로", Theme },
        { I_FILE, L"기록 보기", Log },
    };
    float y = h - 16 - 46 * 2;
    for (const auto &m : below) {
        const Box b = { 10, y, SIDE - 20, 46 };
        if (spot(b, m.what)) {
            canvas_.fill(b, look_.text, 23, .08f);
        }
        canvas_.icon(m.icon, { 28, y + 12, 22, 22 }, look_.dim);
        canvas_.text(m.text, { 66, y, 116, 46 }, 15, look_.text);
        y += 46;
    }
}

void Window::show_chosen()
{
    const float row = ROW * radio_->chosen(), high = list_box_.h;
    if (high > 0) { /* else nothing was drawn yet */
        scroll_ = row < scroll_ ? row : row + ROW > scroll_ + high ? row + ROW + 12 - high : scroll_;
    }
}

void Window::draw_list(const Box &b, const ss::Status &s)
{
    canvas_.text(L"방송국", { b.x, b.y + 10, 300, 40 }, 28, look_.text, 500);
    const bool first = list_box_.h <= 0;
    list_box_ = { b.x, b.y + 68, b.w, b.h - 68 };
    bars_box_ = {};
    if (first) {
        show_chosen();
    }
    const std::vector<Station> &all = radio_->stations();
    scroll_most_ = std::max(0.f, all.size() * ROW + 12 - list_box_.h);
    scroll_ = std::min(std::max(scroll_, 0.f), scroll_most_);
    canvas_.clip(list_box_);
    for (int i = 0; i < (int) all.size(); i++) {
        const Box r = { b.x, list_box_.y + ROW * i - scroll_, b.w, ROW };
        if (r.bottom() <= list_box_.y || r.y >= list_box_.bottom()) {
            continue;
        }
        const bool on = i == radio_->chosen();
        const float top = std::max(r.y, list_box_.y), end = std::min(r.bottom(), list_box_.bottom());
        bool over = spot({ r.x, top, r.w, end - top }, Row, i) || (r.has(mouse_x_, mouse_y_) && list_box_.has(mouse_x_, mouse_y_) && down_.what == Nothing);
        over = over || (down_.what == Remove && down_.which == i); /* its button must still be there when the mouse is let go */
        if (on) {
            canvas_.fill(r, look_.row, 8);
        } else {
            canvas_.fill({ r.x, r.bottom() - 1, r.w, 1 }, look_.line);
            if (over) {
                canvas_.fill(r, look_.text, 8, .05f);
            }
        }
        canvas_.fill({ r.x + 10, r.y + 6, 44, 44 }, look_.pill, 11);
        canvas_.icon(I_RADIO, { r.x + 18, r.y + 14, 28, 28 }, look_.on_pill);
        canvas_.text(files::wide(all[i].name), { r.x + 68, r.y, r.w - 68 - 58, ROW }, 17, look_.text);
        if (all[i].own && over) {
            button(I_CLOSE, { r.right() - 50, r.y + 8, 40, 40 }, 20, Remove, look_.dim, i);
        } else if (on && s.phase == ss::Phase::Playing) {
            bars_box_ = { r.right() - 40, r.centre() - 10, 18, 20 };
            for (int k = 0; k < 3; k++) {
                const float high = 4 + 14 * bars_[k];
                canvas_.fill({ bars_box_.x + 7.f * k, bars_box_.bottom() - 1 - high, 4, high }, look_.key);
            }
        }
    }
    canvas_.unclip();
    if (scroll_most_ > 0) {
        const float all_of_it = list_box_.h + scroll_most_, high = std::max(30.f, list_box_.h * list_box_.h / all_of_it);
        canvas_.fill({ b.right() + 6, list_box_.y + (list_box_.h - high) * scroll_ / scroll_most_, 5, high }, look_.dim, 2.5f, .5f);
    }
    if (!toast_.empty()) {
        const float wide = std::min(b.w, 420.f);
        const Box t = { b.middle() - wide / 2, b.bottom() - 64, wide, 44 };
        canvas_.fill(t, look_.text, 8);
        canvas_.text(toast_, t.in(8), 14, look_.ground, 400, Side::Middle);
    }
}

/* The radio with an arrow, as in the app: another station, not another song. */
void Window::station_button(float x, float y, bool after)
{
    button(I_RADIO, { x, y, 56, 56 }, 28, after ? After : Before, look_.text);
    const float m = y + 30, to = after ? x + 52 : x + 4, back = after ? -5.f : 5.f;
    canvas_.line(to + back, m - 6, to, m, look_.text, 2.4f);
    canvas_.line(to + back, m + 6, to, m, look_.text, 2.4f);
}

static std::wstring clock_text(int64_t us)
{
    const long long s = us / 1000000;
    wchar_t t[40];
    if (s >= 3600) {
        swprintf(t, 40, L"%lld:%02lld:%02lld", s / 3600, s / 60 % 60, s % 60);
    } else {
        swprintf(t, 40, L"%lld:%02lld", s / 60, s % 60);
    }
    return t;
}

/* As on the phone: what is that near counts as live, and so does the last bit of the bar. */
static const int64_t LIVE_WITHIN = 3 * 1000000LL, WORTH_IT = 5 * 1000000LL;

void Window::draw_shift(const Box &b, const ss::Status &s)
{
    shift_bar_ = {};
    const bool file = s.length > 0 && !s.live, dragging = down_.what == Shift && drag_ >= 0;
    if ((!file && !s.shifts) || s.phase == ss::Phase::Stopped || s.phase == ss::Phase::Connecting || s.phase == ss::Phase::Failed) {
        return;
    }
    float part = 1;
    std::wstring left, right;
    bool lit = false, usable = true;
    if (file) {
        const int64_t at = dragging ? (int64_t) (s.length * (double) drag_) : s.position;
        part = (float) at / s.length;
        left = clock_text(at);
        right = clock_text(s.length);
    } else {
        const int64_t behind = dragging ? drag_ >= .98f ? 0 : (int64_t) (s.most * (1. - drag_)) : s.shift;
        lit = behind < LIVE_WITHIN;
        usable = s.most >= WORTH_IT;
        part = lit || s.most <= 0 ? 1 : 1 - (float) ((double) behind / s.most);
        left = lit ? clock_text(s.position) : L"-" + clock_text(behind);
        right = L"LIVE";
    }
    part = std::min(std::max(part, 0.f), 1.f);
    canvas_.text(left, { b.x, b.y, 62, b.h }, 14, look_.dim);
    const Box bar = { b.x + 66, b.centre() - 2, b.w - 66 - 62, 4 };
    canvas_.fill(bar, look_.pill, 2);
    canvas_.fill({ bar.x, bar.y, bar.w * part, bar.h }, look_.key, 2);
    if (usable) {
        shift_bar_ = bar;
        const bool over = spot({ bar.x - 8, b.y, bar.w + 16, b.h }, Shift);
        canvas_.disc(bar.x + bar.w * part, b.centre(), over ? 9 : 7, look_.key);
    }
    const Box r = { b.right() - 54, b.y, 54, b.h };
    if (!file && !lit && spot({ r.x - 4, r.y - 6, r.w + 12, r.h + 12 }, Live)) {
        canvas_.fill({ r.x, r.y - 1, r.w + 4, r.h + 2 }, look_.text, 8, .08f);
    }
    canvas_.text(right, r, 14, lit ? look_.key : file ? look_.dim : look_.text, file ? 400 : 600, Side::Right);
}

void Window::draw_player(const Box &b, const ss::Status &s)
{
    canvas_.fill({ b.x, b.y, 1, b.h }, look_.line);
    const std::vector<Station> &all = radio_->stations();
    if (all.empty()) {
        return;
    }
    const Station &now = all[std::min(radio_->chosen(), (int) all.size() - 1)];
    const wchar_t *head = L"지금 재생 중";
    if (s.phase == ss::Phase::Stopped || s.phase == ss::Phase::Failed) {
        head = L"재생할 방송국";
    } else if (s.phase == ss::Phase::Connecting) {
        head = L"연결 중";
    } else if (s.phase == ss::Phase::Paused) {
        head = L"일시정지";
    }
    canvas_.text(head, { b.x + 28, b.y + 14, b.w - 56, 36 }, 22, look_.text);

    /* from the bottom up: the picture takes what is left */
    const float low = b.bottom(), volume = low - 52, big = low - 164, shift = big - 46;
    const float room = shift - 100 - (b.y + 62), size = std::min(236.f, room) < 48 ? 0 : std::min(236.f, room);
    const float top = b.y + 62 + (room - size) / 2;
    const Box tile = { b.middle() - size / 2, top, size, size };
    if (size > 0) {
        canvas_.fill(tile, look_.pill, size * .12f);
        canvas_.icon(I_RADIO, tile.in(size * .19f), look_.on_pill);
    }

    canvas_.text(files::wide(now.name), { b.x + 20, tile.bottom() + 14, b.w - 40, 34 }, 23, look_.text, 400, Side::Middle);
    const bool wrong = s.phase == ss::Phase::Failed || !s.device;
    canvas_.text(Radio::say(s), { b.x + 12, tile.bottom() + 48, b.w - 24, 22 }, 14, wrong ? look_.wrong : look_.dim, 400, Side::Middle);
    canvas_.text(files::wide(s.title), { b.x + 20, tile.bottom() + 70, b.w - 40, 22 }, 14, look_.text, 400, Side::Middle);

    draw_shift({ b.x + 28, shift, b.w - 56, 26 }, s);

    station_button(b.x + 58, big + 10, false);
    station_button(b.right() - 114, big + 10, true);
    const bool over = spot({ b.middle() - 38, big, 76, 76 }, Play);
    canvas_.disc(b.middle(), big + 38, 38, look_.key);
    if (over) {
        canvas_.disc(b.middle(), big + 38, 38, look_.on_key, .12f);
    }
    canvas_.icon(Radio::plays(s) ? I_PAUSE : I_PLAY, { b.middle() - 19, big + 19, 38, 38 }, look_.on_key);

    const float loud = down_.what == Volume && drag_ >= 0 ? drag_ : radio_->volume();
    button(loud > 0 ? I_VOLUME_UP : I_VOLUME_OFF, { b.x + 20, volume - 8, 40, 40 }, 24, Mute, look_.text);
    volume_bar_ = { b.x + 70, volume + 10, b.w - 98 - 40, 4 };
    canvas_.fill(volume_bar_, look_.pill, 2);
    canvas_.fill({ volume_bar_.x, volume_bar_.y, volume_bar_.w * loud, 4 }, look_.key, 2);
    const bool on_bar = spot({ volume_bar_.x - 8, volume - 4, volume_bar_.w + 16, 32 }, Volume);
    canvas_.disc(volume_bar_.x + volume_bar_.w * loud, volume + 12, on_bar ? 9 : 7, look_.key);
    canvas_.text(std::to_wstring((int) std::lround(loud * 100)), { b.right() - 62, volume, 34, 24 }, 14, look_.dim, 400, Side::Right);
}

void Window::draw(const RECT &part)
{
    if (!canvas_.begin(h_, dpi_, part)) {
        return;
    }
    const float w = canvas_.width(), h = canvas_.height();
    const ss::Status s = radio_->status();
    spots_.clear();
    canvas_.clear(look_.ground);
    draw_side(h);
    draw_list({ SIDE + 22, TOP, w - SIDE - PLAYER - 44, h - TOP }, s);
    draw_player({ w - PLAYER, TOP, PLAYER, h - TOP }, s);
    draw_top(w);
    if (canvas_.end()) {
        failed_ = 0;
    } else if (++failed_ < 5) {
        changed();
    } else if (failed_ == 5) {
        files::note("cannot draw");
    }

    const std::vector<Station> &all = radio_->stations();
    std::wstring name = L"ServeStream";
    if (s.phase != ss::Phase::Stopped && radio_->chosen() < (int) all.size()) {
        name = files::wide(all[radio_->chosen()].name) + L" - ServeStream";
    }
    if (name != name_) {
        name_ = name;
        SetWindowTextW(h_, name.c_str());
    }
}

void Window::changed() { InvalidateRect(h_, nullptr, FALSE); }

/* The bars in the list move with the sound; a clock needs a second; and what stands still costs nothing. */
void Window::pace()
{
    const ss::Status s = radio_->status();
    const bool seen = IsWindowVisible(h_) && !IsIconic(h_);
    const UINT every = !seen ? 0 : s.phase == ss::Phase::Playing ? 80 : s.phase == ss::Phase::Stopped && toast_.empty() ? 0 : 500;
    if (every != timer_) {
        timer_ = every;
        if (every) {
            SetTimer(h_, 1, every, nullptr);
        } else {
            KillTimer(h_, 1);
        }
    }
    const float level = s.phase == ss::Phase::Playing ? std::min(1.f, std::sqrt(s.level) * 1.2f) : 0;
    const float t = GetTickCount() / 1000.f;
    for (int k = 0; k < 3; k++) {
        const float to = level * (.55f + .45f * std::fabs(std::sin(t * (4.1f + 1.3f * k) + k * 1.7f)));
        bars_[k] += (to - bars_[k]) * .5f;
    }
    if (!toast_.empty() && GetTickCount64() > toast_until_) {
        toast_.clear();
        changed();
    }
}

/* While something plays, the bars in the list move all the time: only they are drawn then, and the rest twice a second. */
void Window::tick()
{
    pace();
    if (timer_ == 0 || timer_ >= 500 || ++ticks_ % 6 == 0 || bars_box_.w <= 0) {
        changed();
        return;
    }
    const float k = dpi_ / 96;
    const RECT r = { (LONG) (bars_box_.x * k), (LONG) (bars_box_.y * k), (LONG) (bars_box_.right() * k) + 1, (LONG) (bars_box_.bottom() * k) + 1 };
    InvalidateRect(h_, &r, FALSE);
}

void Window::tell(const std::wstring &text)
{
    toast_ = text;
    toast_until_ = GetTickCount64() + 5000;
    pace();
    changed();
}

/* ---- the mouse and the keys ---- */

Window::Spot Window::at(float x, float y) const
{
    for (size_t i = spots_.size(); i-- > 0;) {
        if (spots_[i].box.has(x, y)) {
            return spots_[i];
        }
    }
    return {};
}

void Window::pressed(const Spot &s, float x)
{
    down_ = s;
    drag_ = -1;
    SetCapture(h_);
    if (s.what == Volume || s.what == Shift) {
        dragged(x);
    }
    changed();
}

void Window::dragged(float x)
{
    const Box &b = down_.what == Volume ? volume_bar_ : shift_bar_;
    if (b.w > 0) {
        drag_ = std::min(std::max((x - b.x) / b.w, 0.f), 1.f);
        if (down_.what == Volume) {
            muted_ = 0;
            radio_->set_volume(drag_);
        }
    }
    changed();
}

void Window::released()
{
    const Spot was = down_;
    const float to = drag_;
    down_ = {};
    drag_ = -1;
    if (was.what == Shift && to >= 0) {
        const ss::Status s = radio_->status();
        if (s.length > 0 && !s.live) {
            radio_->seek((int64_t) (s.length * (double) to));
        } else {
            const int64_t behind = to >= .98f ? 0 : (int64_t) (s.most * (1. - to));
            radio_->shift_to(behind < LIVE_WITHIN ? 0 : behind);
        }
    } else if (was.what == Volume) {
        save();
    } else if (was.what != Nothing && at(mouse_x_, mouse_y_) == was) {
        pick(was);
    }
    changed();
}

void Window::pick(const Spot &s)
{
    switch (s.what) {
    case Close: PostMessageW(h_, WM_CLOSE, 0, 0); break;
    case Zoom: ShowWindow(h_, IsZoomed(h_) ? SW_RESTORE : SW_MAXIMIZE); break;
    case Shrink: ShowWindow(h_, SW_MINIMIZE); break;
    case Play: radio_->press(); break;
    case Before:
    case After:
        radio_->step(s.what == Before ? -1 : 1);
        show_chosen();
        save();
        break;
    case Live: radio_->shift_to(0); break;
    case Mute:
        if (radio_->volume() > 0) {
            muted_ = radio_->volume();
            radio_->set_volume(0);
        } else {
            radio_->set_volume(muted_ > 0 ? muted_ : .5f);
            muted_ = 0;
        }
        break;
    case Row:
        if (s.which != radio_->chosen() || !Radio::plays(radio_->status())) {
            if (s.which == radio_->chosen() && radio_->status().phase == ss::Phase::Paused) {
                radio_->press(); /* goes on where it was */
            } else {
                radio_->play(s.which);
            }
            save();
        }
        break;
    case Remove: radio_->remove(s.which); save(); break;
    case Theme:
        theme_ = look_.dark ? 1 : 2;
        take_look();
        save();
        break;
    case Log: ShellExecuteW(h_, L"open", L"notepad.exe", (L"\"" + files::logs() + L"\\ServeStream.log\"").c_str(), nullptr, SW_SHOWNORMAL); break;
    default: break;
    }
}

void Window::shift_by(int64_t us)
{
    const ss::Status s = radio_->status();
    if (s.length > 0 && !s.live) {
        radio_->seek(std::max<int64_t>(0, s.position - us));
    } else if (s.shifts && s.most >= WORTH_IT) {
        const int64_t to = std::min(std::max<int64_t>(s.shift + us, 0), s.most);
        radio_->shift_to(to < LIVE_WITHIN && us < 0 ? 0 : to);
    }
}

bool Window::key(WPARAM w, bool held)
{
    const bool control = GetKeyState(VK_CONTROL) < 0;
    if (held && (w == VK_SPACE || (!control && (w == VK_UP || w == VK_DOWN)))) {
        return true; /* once for every time it is pressed, not as long as it is down */
    }
    switch (w) {
    case VK_SPACE: radio_->press(); break;
    case VK_DOWN:
    case VK_UP:
        if (control) {
            muted_ = 0;
            radio_->set_volume(radio_->volume() + (w == VK_UP ? .05f : -.05f));
        } else {
            radio_->step(w == VK_UP ? -1 : 1);
            show_chosen();
        }
        save();
        break;
    case VK_LEFT: shift_by(10 * 1000000LL); break;
    case VK_RIGHT: shift_by(-10 * 1000000LL); break;
    case VK_END: radio_->shift_to(0); break;
    case 'L':
        if (!control) {
            return false;
        }
        SetFocus(field_);
        SendMessageW(field_, EM_SETSEL, 0, -1);
        break;
    case 'V':
        if (!control) {
            return false;
        }
        paste();
        break;
    default: return false;
    }
    changed();
    return true;
}

/* What was copied goes into the field for an address, whatever he clicked on before. */
void Window::paste()
{
    SetFocus(field_);
    SendMessageW(field_, EM_SETSEL, 0, -1);
    SendMessageW(field_, WM_PASTE, 0, 0);
}

/* An address was typed, or pasted: it plays, and stays in the list. */
void Window::typed()
{
    wchar_t text[2001];
    GetWindowTextW(field_, text, 2001);
    const std::string address = ss::tidy_address(files::narrow(text));
    if (address.empty()) {
        tell(L"http://로 시작하는 방송 주소를 넣어 주세요.");
        return;
    }
    SetWindowTextW(field_, L"");
    SetFocus(h_);
    radio_->play(radio_->add(address));
    show_chosen();
    save();
    changed();
}

LRESULT CALLBACK Window::told_field(HWND h, UINT m, WPARAM w, LPARAM l)
{
    Window *self = g_window;
    if (m == WM_KEYDOWN && w == VK_ESCAPE) {
        SetWindowTextW(h, L"");
        SetFocus(self->h_);
        return 0;
    }
    if (m == WM_KEYDOWN && w == VK_RETURN) {
        self->typed();
        return 0;
    }
    if (m == WM_CHAR && (w == VK_RETURN || w == VK_ESCAPE || w == 1 || w == 127)) {
        if (w == 1) { /* Ctrl+A, which a field of one line does not know before Windows 10 */
            SendMessageW(h, EM_SETSEL, 0, -1);
        }
        return 0; /* else it beeps, or writes a box */
    }
    if (m == WM_SETFOCUS || m == WM_KILLFOCUS) {
        self->changed();
    }
    return CallWindowProcW(self->field_was_, h, m, w, l);
}

/* ---- the window itself ---- */

/* Which part of the window that is: we draw its frame, but Windows moves and sizes it. */
LRESULT Window::frame(LPARAM l) const
{
    RECT r;
    GetWindowRect(h_, &r);
    const int x = GET_X_LPARAM(l), y = GET_Y_LPARAM(l), edge = std::max(4, (int) (6 * dpi_ / 96));
    if (!IsZoomed(h_)) {
        const bool left = x < r.left + edge, right = x >= r.right - edge, top = y < r.top + edge, bottom = y >= r.bottom - edge;
        if (top) {
            return left ? HTTOPLEFT : right ? HTTOPRIGHT : HTTOP;
        }
        if (bottom) {
            return left ? HTBOTTOMLEFT : right ? HTBOTTOMRIGHT : HTBOTTOM;
        }
        if (left || right) {
            return left ? HTLEFT : HTRIGHT;
        }
    }
    POINT p = { x, y };
    ScreenToClient(h_, &p);
    const float k = 96 / dpi_, fx = p.x * k, fy = p.y * k;
    RECT c;
    GetClientRect(h_, &c);
    return fy < TOP && at(fx, fy).what == Nothing && !field_box(c.right * k).has(fx, fy) ? HTCAPTION : HTCLIENT;
}

LRESULT CALLBACK Window::told(HWND h, UINT m, WPARAM w, LPARAM l)
{
    if (m == WM_NCCREATE) {
        g_window->h_ = h;
    }
    return g_window->h_ == h ? g_window->handle(m, w, l) : DefWindowProcW(h, m, w, l);
}

LRESULT Window::handle(UINT m, WPARAM w, LPARAM l)
{
    const float k = 96 / dpi_;
    switch (m) {
    /* ---- the frame ---- */
    case WM_CREATE: {
        /* the shadow of a window that has no frame of its own */
        struct Margins { int l, r, t, b; };
        typedef HRESULT(WINAPI * Extend)(HWND, const Margins *);
        const Extend extend = later<Extend>(L"dwmapi.dll", "DwmExtendFrameIntoClientArea");
        const Margins one = { 0, 0, 0, 1 };
        if (extend) {
            extend(h_, &one);
        }
        plain_frame();
        SetWindowPos(h_, nullptr, 0, 0, 0, 0, SWP_FRAMECHANGED | SWP_NOMOVE | SWP_NOSIZE | SWP_NOZORDER | SWP_NOACTIVATE);
        return 0;
    }
    case WM_NCCALCSIZE:
        if (w) {
            if (IsZoomed(h_)) { /* else it hangs over the edges of the screen */
                MONITORINFO i = {};
                i.cbSize = sizeof i;
                RECT &r = ((NCCALCSIZE_PARAMS *) l)->rgrc[0];
                if (GetMonitorInfoW(MonitorFromRect(&r, MONITOR_DEFAULTTONEAREST), &i)) {
                    r = i.rcWork;
                    if (EqualRect(&i.rcWork, &i.rcMonitor)) {
                        r.bottom -= 2; /* a taskbar that hides needs an edge to come back from */
                    }
                }
            }
            return 0;
        }
        break;
    case WM_NCHITTEST: return frame(l);
    case WM_NCACTIVATE: return DefWindowProcW(h_, m, w, -1); /* without a title bar of the old kind over ours */
    case WM_NCPAINT:
    case 0x00AE: /* WM_NCUAHDRAWCAPTION and _DRAWFRAME: Windows 7 without Aero draws one here */
    case 0x00AF: return 0;
    case WM_SETTEXT:
    case WM_SETICON: return quietly(m, w, l);
    case WM_NCRBUTTONUP:
        if (w == HTCAPTION) {
            HMENU menu = GetSystemMenu(h_, FALSE);
            const bool zoomed = IsZoomed(h_);
            EnableMenuItem(menu, SC_RESTORE, zoomed ? MF_ENABLED : MF_GRAYED);
            EnableMenuItem(menu, SC_MAXIMIZE, zoomed ? MF_GRAYED : MF_ENABLED);
            EnableMenuItem(menu, SC_MOVE, zoomed ? MF_GRAYED : MF_ENABLED);
            EnableMenuItem(menu, SC_SIZE, zoomed ? MF_GRAYED : MF_ENABLED);
            const int id = TrackPopupMenu(menu, TPM_RETURNCMD | TPM_RIGHTBUTTON, GET_X_LPARAM(l), GET_Y_LPARAM(l), 0, h_, nullptr);
            if (id) {
                PostMessageW(h_, WM_SYSCOMMAND, id, 0);
            }
            return 0;
        }
        break;
    case WM_DWMCOMPOSITIONCHANGED: /* Aero was turned on or off */
        plain_frame();
        return 0;
    case WM_GETMINMAXINFO: {
        const SIZE room = room_for(h_); /* large letters on a small screen: then what fits */
        ((MINMAXINFO *) l)->ptMinTrackSize = { std::min<LONG>(940 / k, room.cx), std::min<LONG>(620 / k, room.cy) };
        return 0;
    }
    case WM_SIZE:
        canvas_.resize(h_);
        if (field_) {
            place_field();
        }
        pace();
        changed();
        return 0;
    case WM_DPICHANGED: {
        const RECT *r = (const RECT *) l;
        set_dpi((float) LOWORD(w));
        SetWindowPos(h_, nullptr, r->left, r->top, r->right - r->left, r->bottom - r->top, SWP_NOZORDER | SWP_NOACTIVATE);
        changed();
        return 0;
    }

    /* ---- drawing ---- */
    case WM_PAINT: {
        RECT part;
        if (!GetUpdateRect(h_, &part, FALSE)) {
            GetClientRect(h_, &part);
        }
        ValidateRect(h_, nullptr); /* before it is drawn: what asks for the next drawing meanwhile must not be lost */
        draw(part);
        return 0;
    }
    case WM_ERASEBKGND: return 1;
    case WM_TIMER:
        tick();
        return 0;
    case CHANGED:
        pace();
        changed();
        return 0;
    case WM_CTLCOLOREDIT: {
        const Colour t = look_.text, g = look_.ground;
        SetTextColor((HDC) w, RGB(t >> 16, (t >> 8) & 255, t & 255));
        SetBkColor((HDC) w, RGB(g >> 16, (g >> 8) & 255, g & 255));
        return (LRESULT) field_ground_;
    }
    case WM_SETTINGCHANGE:
        if (l && !wcscmp((const wchar_t *) l, L"ImmersiveColorSet")) {
            take_look();
        }
        break;

    /* ---- the mouse ---- */
    case WM_MOUSEMOVE: {
        mouse_x_ = GET_X_LPARAM(l) * k;
        mouse_y_ = GET_Y_LPARAM(l) * k;
        if (down_.what == Volume || down_.what == Shift) {
            dragged(mouse_x_);
            return 0;
        }
        const Spot now = at(mouse_x_, mouse_y_);
        if (!(now == under_)) {
            under_ = now;
            changed();
        }
        TRACKMOUSEEVENT e = { sizeof e, TME_LEAVE, h_, 0 };
        TrackMouseEvent(&e);
        return 0;
    }
    case WM_MOUSELEAVE:
        mouse_x_ = mouse_y_ = -1;
        under_ = {};
        changed();
        return 0;
    case WM_LBUTTONDOWN: {
        SetFocus(h_);
        mouse_x_ = GET_X_LPARAM(l) * k;
        mouse_y_ = GET_Y_LPARAM(l) * k;
        const Spot s = at(mouse_x_, mouse_y_);
        if (s.what != Nothing) {
            pressed(s, mouse_x_);
        }
        return 0;
    }
    case WM_LBUTTONUP:
        if (down_.what != Nothing) {
            mouse_x_ = GET_X_LPARAM(l) * k;
            mouse_y_ = GET_Y_LPARAM(l) * k;
            released();
            ReleaseCapture();
        }
        return 0;
    case WM_CAPTURECHANGED: /* something else took the mouse */
        if ((HWND) l != h_ && down_.what != Nothing) {
            down_ = {};
            drag_ = -1;
            changed();
        }
        return 0;
    case WM_MOUSEWHEEL: {
        POINT p = { GET_X_LPARAM(l), GET_Y_LPARAM(l) };
        ScreenToClient(h_, &p);
        const float turns = GET_WHEEL_DELTA_WPARAM(w) / 120.f;
        if (list_box_.has(p.x * k, p.y * k)) {
            scroll_ = std::min(std::max(scroll_ - turns * ROW * 2, 0.f), scroll_most_);
        } else if (p.x * k > list_box_.right()) {
            muted_ = 0;
            radio_->set_volume(radio_->volume() + turns * .05f);
        }
        changed();
        return 0;
    }

    /* ---- keys, power, the end ---- */
    case WM_ACTIVATE:
        if (LOWORD(w) == WA_INACTIVE) {
            was_typing_ = GetFocus() == field_;
        }
        break;
    case WM_SETFOCUS:
        if (was_typing_) {
            was_typing_ = false;
            SetFocus(field_);
        }
        return 0;
    case WM_KEYDOWN:
        if (key(w, l & (1 << 30))) {
            return 0;
        }
        break;
    case NETWORK:
        radio_->hurry(false);
        return 0;
    case WM_POWERBROADCAST:
        if (w == PBT_APMRESUMEAUTOMATIC) {
            files::note("the PC woke up");
            radio_->hurry(true);
        }
        return TRUE;
    case WM_ENDSESSION:
        if (w) {
            save();
        }
        return 0;
    case WM_CLOSE:
        save();
        DestroyWindow(h_);
        return 0;
    case WM_DESTROY:
        ShowWindow(h_, SW_HIDE);
        radio_.reset(); /* nothing it says comes here any more */
        ss::Session::all_gone(2000);
        PostQuitMessage(0);
        return 0;
    }
    return DefWindowProcW(h_, m, w, l);
}
