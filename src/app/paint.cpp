#include "paint.h"

#include <d2d1helper.h>
#include <wincodec.h>

#include <algorithm>
#include <cstdlib>
#include <unordered_map>
#include <vector>

template <class T> static void drop(T *&p)
{
    if (p) {
        p->Release();
        p = nullptr;
    }
}

static ID2D1Factory *g_d2d;
static IDWriteFactory *g_dw;
static IDWriteFontCollection *g_own;    /* the fonts that come with the program */
static IDWriteFontCollection *g_system;
static const wchar_t *g_latin = L"Segoe UI";
static bool g_latin_own;                /* no Segoe UI here (it is no Windows, but one that acts like it) */

/* ---- fonts from files ---- */

class FontFiles : public IDWriteFontFileEnumerator {
public:
    FontFiles(IDWriteFactory *factory, const std::vector<std::wstring> &paths) : factory_(factory), paths_(paths) {}
    virtual ~FontFiles() { drop(now_); }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id, void **out) override
    {
        if (id == __uuidof(IUnknown) || id == __uuidof(IDWriteFontFileEnumerator)) {
            *out = this;
            AddRef();
            return S_OK;
        }
        *out = nullptr;
        return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return InterlockedIncrement(&count_); }
    ULONG STDMETHODCALLTYPE Release() override
    {
        const LONG left = InterlockedDecrement(&count_);
        if (!left) {
            delete this;
        }
        return left;
    }
    HRESULT STDMETHODCALLTYPE MoveNext(BOOL *there) override
    {
        drop(now_);
        *there = FALSE;
        if (next_ >= paths_.size()) {
            return S_OK;
        }
        const HRESULT r = factory_->CreateFontFileReference(paths_[next_++].c_str(), nullptr, &now_);
        *there = SUCCEEDED(r);
        return r;
    }
    HRESULT STDMETHODCALLTYPE GetCurrentFontFile(IDWriteFontFile **out) override
    {
        *out = now_;
        if (!now_) {
            return E_FAIL;
        }
        now_->AddRef();
        return S_OK;
    }

private:
    LONG count_ = 1;
    IDWriteFactory *factory_;
    std::vector<std::wstring> paths_;
    size_t next_ = 0;
    IDWriteFontFile *now_ = nullptr;
};

static class FontLoader : public IDWriteFontCollectionLoader {
public:
    std::vector<std::wstring> paths;
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID id, void **out) override
    {
        if (id == __uuidof(IUnknown) || id == __uuidof(IDWriteFontCollectionLoader)) {
            *out = this;
            return S_OK;
        }
        *out = nullptr;
        return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return 1; } /* as long as the program */
    ULONG STDMETHODCALLTYPE Release() override { return 1; }
    HRESULT STDMETHODCALLTYPE CreateEnumeratorFromKey(IDWriteFactory *factory, const void *, UINT32, IDWriteFontFileEnumerator **out) override
    {
        *out = new FontFiles(factory, paths);
        return S_OK;
    }
} g_loader;

static bool has_family(IDWriteFontCollection *c, const wchar_t *name)
{
    UINT32 at;
    BOOL there = FALSE;
    return c && SUCCEEDED(c->FindFamilyName(name, &at, &there)) && there;
}

bool Canvas::start(const std::wstring &fonts)
{
    if (FAILED(D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, &g_d2d))
            || FAILED(DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED, __uuidof(IDWriteFactory), (IUnknown **) &g_dw))) {
        return false;
    }
    WIN32_FIND_DATAW f;
    const HANDLE look = FindFirstFileW((fonts + L"\\*.?tf").c_str(), &f);
    if (look != INVALID_HANDLE_VALUE) {
        do {
            g_loader.paths.push_back(fonts + L"\\" + f.cFileName);
        } while (FindNextFileW(look, &f));
        FindClose(look);
    }
    static const char key[] = "own";
    g_dw->RegisterFontCollectionLoader(&g_loader);
    if (g_loader.paths.empty() || FAILED(g_dw->CreateCustomFontCollection(&g_loader, key, sizeof key, &g_own))) {
        g_own = nullptr; /* then with the fonts of Windows alone */
    }
    g_dw->GetSystemFontCollection(&g_system);
    if (!has_family(g_system, g_latin)) {
        g_latin = L"Open Sans";
        g_latin_own = has_family(g_own, g_latin);
    }
    return true;
}

/* ---- the window to draw on ---- */

void Canvas::lose()
{
    for (auto &p : pictures_) {
        drop(p.second);
    }
    pictures_.clear();
    drop(brush_);
    drop(to_);
}

bool Canvas::begin(HWND window, float dpi, const RECT &part)
{
    RECT r;
    GetClientRect(window, &r);
    if (r.right <= 0 || r.bottom <= 0) {
        return false;
    }
    if (!to_) {
        const D2D1_HWND_RENDER_TARGET_PROPERTIES p = D2D1::HwndRenderTargetProperties(window, D2D1::SizeU(r.right, r.bottom), D2D1_PRESENT_OPTIONS_RETAIN_CONTENTS);
        if (FAILED(g_d2d->CreateHwndRenderTarget(D2D1::RenderTargetProperties(), p, &to_)) || FAILED(to_->CreateSolidColorBrush(D2D1::ColorF(0), &brush_))) {
            lose();
            return false;
        }
        dpi_ = 0;
        whole_ = true;
    }
    if (dpi != dpi_) {
        dpi_ = dpi;
        to_->SetDpi(dpi, dpi);
        whole_ = true;
    }
    const D2D1_SIZE_F s = to_->GetSize();
    width_ = s.width;
    height_ = s.height;
    part_ = { 0, 0, width_, height_ };
    if (!whole_) {
        const float k = 96 / dpi_;
        part_ = { part.left * k, part.top * k, (part.right - part.left) * k, (part.bottom - part.top) * k };
    }
    to_->BeginDraw();
    to_->SetTransform(D2D1::Matrix3x2F::Identity());
    clip(part_);
    return true;
}

bool Canvas::end()
{
    unclip();
    const HRESULT r = to_->EndDraw();
    if (FAILED(r)) { /* the graphics card was taken away, or worse */
        lose();
        return false;
    }
    whole_ = false;
    return true;
}

void Canvas::resize(HWND window)
{
    if (to_) {
        RECT r;
        GetClientRect(window, &r);
        whole_ = true;
        if (FAILED(to_->Resize(D2D1::SizeU(r.right, r.bottom)))) {
            lose();
        }
    }
}

/* ---- shapes ---- */

static D2D1_COLOR_F colour(Colour c, float alpha) { return D2D1::ColorF(((c >> 16) & 255) / 255.f, ((c >> 8) & 255) / 255.f, (c & 255) / 255.f, alpha); }
static D2D1_RECT_F rect(const Box &b) { return D2D1::RectF(b.x, b.y, b.x + b.w, b.y + b.h); }

ID2D1SolidColorBrush *Canvas::ink(Colour c, float alpha)
{
    brush_->SetColor(colour(c, alpha));
    return brush_;
}

void Canvas::clear(Colour c) { to_->Clear(colour(c, 1)); }

void Canvas::fill(const Box &b, Colour c, float radius, float alpha)
{
    if (!touched(b)) {
        return;
    }
    if (radius > 0) {
        to_->FillRoundedRectangle(D2D1::RoundedRect(rect(b), radius, radius), ink(c, alpha));
    } else {
        to_->FillRectangle(rect(b), ink(c, alpha));
    }
}

void Canvas::edge(const Box &b, Colour c, float radius, float thick)
{
    if (!touched(b)) {
        return;
    }
    to_->DrawRoundedRectangle(D2D1::RoundedRect(rect(b.in(thick / 2)), radius, radius), ink(c), thick);
}

void Canvas::disc(float x, float y, float r, Colour c, float alpha)
{
    if (touched({ x - r, y - r, 2 * r, 2 * r })) {
        to_->FillEllipse(D2D1::Ellipse(D2D1::Point2F(x, y), r, r), ink(c, alpha));
    }
}

void Canvas::line(float x1, float y1, float x2, float y2, Colour c, float thick)
{
    to_->DrawLine(D2D1::Point2F(x1, y1), D2D1::Point2F(x2, y2), ink(c), thick);
}

void Canvas::clip(const Box &b) { to_->PushAxisAlignedClip(rect(b), D2D1_ANTIALIAS_MODE_ALIASED); }
void Canvas::unclip() { to_->PopAxisAlignedClip(); }

/* ---- icons: the path data of Android's drawables, which is that of SVG ---- */

class PathReader {
public:
    PathReader(const char *data, ID2D1GeometrySink *sink) : p_(data), to_(sink) {}

    void read()
    {
        char what = 0;
        while (skip(), *p_) {
            if (!number_next()) {
                what = *p_++;
            }
            const bool relative = what >= 'a';
            const float ox = relative ? x_ : 0, oy = relative ? y_ : 0;
            bool curve = false;
            switch (relative ? what - 32 : what) {
            case 'M':
                finish(D2D1_FIGURE_END_OPEN);
                x_ = ox + number();
                y_ = oy + number();
                begin();
                what = relative ? 'l' : 'L';
                break;
            case 'Z':
                finish(D2D1_FIGURE_END_CLOSED);
                x_ = start_x_;
                y_ = start_y_;
                break;
            case 'L':
                x_ = ox + number();
                y_ = oy + number();
                line();
                break;
            case 'H':
                x_ = ox + number();
                line();
                break;
            case 'V':
                y_ = oy + number();
                line();
                break;
            case 'C':
            case 'S': {
                float ax = 2 * x_ - last_x_, ay = 2 * y_ - last_y_;
                if (what == 'C' || what == 'c') {
                    ax = ox + number();
                    ay = oy + number();
                }
                last_x_ = ox + number();
                last_y_ = oy + number();
                const float nx = ox + number(), ny = oy + number();
                if (!open_) {
                    begin();
                }
                to_->AddBezier(D2D1::BezierSegment(D2D1::Point2F(ax, ay), D2D1::Point2F(last_x_, last_y_), D2D1::Point2F(nx, ny)));
                x_ = nx;
                y_ = ny;
                curve = true;
                break;
            }
            default:
                return; /* none of our icons has anything else */
            }
            if (!curve) {
                last_x_ = x_;
                last_y_ = y_;
            }
        }
        finish(D2D1_FIGURE_END_OPEN);
    }

private:
    void skip()
    {
        while (*p_ == ' ' || *p_ == ',') {
            p_++;
        }
    }
    bool number_next()
    {
        skip();
        return (*p_ >= '0' && *p_ <= '9') || *p_ == '-' || *p_ == '+' || *p_ == '.';
    }
    float number()
    {
        /* not strtof(): "1.5.5" are two numbers here, and the language of the PC must not matter */
        skip();
        float sign = 1, v = 0, place = 1;
        if (*p_ == '-' || *p_ == '+') {
            sign = *p_++ == '-' ? -1.f : 1.f;
        }
        for (; *p_ >= '0' && *p_ <= '9'; p_++) {
            v = v * 10 + (*p_ - '0');
        }
        if (*p_ == '.') {
            for (p_++; *p_ >= '0' && *p_ <= '9'; p_++) {
                v += (*p_ - '0') * (place /= 10);
            }
        }
        return sign * v;
    }
    void begin()
    {
        to_->BeginFigure(D2D1::Point2F(x_, y_), D2D1_FIGURE_BEGIN_FILLED);
        start_x_ = x_;
        start_y_ = y_;
        open_ = true;
    }
    void line()
    {
        if (!open_) {
            begin();
        }
        to_->AddLine(D2D1::Point2F(x_, y_));
    }
    void finish(D2D1_FIGURE_END how)
    {
        if (open_) {
            to_->EndFigure(how);
        }
        open_ = false;
    }

    const char *p_;
    ID2D1GeometrySink *to_;
    bool open_ = false;
    float x_ = 0, y_ = 0, start_x_ = 0, start_y_ = 0, last_x_ = 0, last_y_ = 0;
};

static ID2D1PathGeometry *shape(const char *data)
{
    static std::unordered_map<const char *, ID2D1PathGeometry *> made;
    ID2D1PathGeometry *&g = made[data];
    if (!g) {
        ID2D1GeometrySink *sink = nullptr;
        if (FAILED(g_d2d->CreatePathGeometry(&g)) || FAILED(g->Open(&sink))) {
            drop(g);
            return nullptr;
        }
        sink->SetFillMode(D2D1_FILL_MODE_WINDING);
        PathReader(data, sink).read();
        sink->Close();
        sink->Release();
    }
    return g;
}

void Canvas::icon(const char *path, const Box &b, Colour c)
{
    ID2D1PathGeometry *g = touched(b) ? shape(path) : nullptr;
    if (g) {
        to_->SetTransform(D2D1::Matrix3x2F::Scale(b.w / 24, b.h / 24) * D2D1::Matrix3x2F::Translation(b.x, b.y));
        to_->FillGeometry(g, ink(c));
        to_->SetTransform(D2D1::Matrix3x2F::Identity());
    }
}

/* ---- pictures, read by Windows ---- */

bool Canvas::picture(const std::wstring &file, const Box &b)
{
    if (!touched(b)) {
        return true;
    }
    auto known = pictures_.find(file);
    if (known == pictures_.end()) {
        static IWICImagingFactory *wic;
        if (!wic) {
            CoCreateInstance(CLSID_WICImagingFactory, nullptr, CLSCTX_INPROC_SERVER, __uuidof(IWICImagingFactory), (void **) &wic);
        }
        ID2D1Bitmap *made = nullptr;
        IWICBitmapDecoder *decoder = nullptr;
        IWICBitmapFrameDecode *frame = nullptr;
        IWICFormatConverter *plain = nullptr;
        if (wic && SUCCEEDED(wic->CreateDecoderFromFilename(file.c_str(), nullptr, GENERIC_READ, WICDecodeMetadataCacheOnLoad, &decoder))
                && SUCCEEDED(decoder->GetFrame(0, &frame)) && SUCCEEDED(wic->CreateFormatConverter(&plain))
                && SUCCEEDED(plain->Initialize(frame, GUID_WICPixelFormat32bppPBGRA, WICBitmapDitherTypeNone, nullptr, 0, WICBitmapPaletteTypeCustom))) {
            to_->CreateBitmapFromWicBitmap(plain, nullptr, &made);
        }
        drop(plain);
        drop(frame);
        drop(decoder);
        known = pictures_.emplace(file, made).first;
    }
    if (!known->second) {
        return false;
    }
    to_->DrawBitmap(known->second, rect(b), 1, D2D1_BITMAP_INTERPOLATION_MODE_LINEAR);
    return true;
}

/* ---- text ---- */

/* The letters of Latin scripts, in the font of Windows; what is Korean in ours. */
static bool latin(wchar_t c) { return c < 0x250 || (c >= 0x2010 && c <= 0x2027); }

static IDWriteTextLayout *lay_out(const std::wstring &s, const Box &b, float size, int weight, Side side)
{
    IDWriteTextFormat *format = nullptr;
    IDWriteTextLayout *layout = nullptr;
    if (FAILED(g_dw->CreateTextFormat(g_own ? L"Noto Sans KR" : L"Malgun Gothic", g_own, (DWRITE_FONT_WEIGHT) weight, DWRITE_FONT_STYLE_NORMAL,
                                      DWRITE_FONT_STRETCH_NORMAL, size, L"ko-KR", &format))) {
        return nullptr;
    }
    format->SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP);
    format->SetTextAlignment(side == Side::Middle ? DWRITE_TEXT_ALIGNMENT_CENTER : side == Side::Right ? DWRITE_TEXT_ALIGNMENT_TRAILING : DWRITE_TEXT_ALIGNMENT_LEADING);
    format->SetParagraphAlignment(DWRITE_PARAGRAPH_ALIGNMENT_CENTER);
    format->SetLineSpacing(DWRITE_LINE_SPACING_METHOD_UNIFORM, size * 1.3f, size * 1.03f); /* the two fonts are of different height */
    IDWriteInlineObject *dots = nullptr;
    const DWRITE_TRIMMING trim = { DWRITE_TRIMMING_GRANULARITY_CHARACTER, 0, 0 };
    if (SUCCEEDED(g_dw->CreateEllipsisTrimmingSign(format, &dots))) {
        format->SetTrimming(&trim, dots);
    }
    if (SUCCEEDED(g_dw->CreateTextLayout(s.c_str(), (UINT32) s.size(), format, b.w, b.h, &layout))) {
        for (UINT32 i = 0; i < s.size();) {
            UINT32 end = i;
            while (end < s.size() && latin(s[end])) {
                end++;
            }
            if (end > i) {
                const DWRITE_TEXT_RANGE r = { i, end - i };
                layout->SetFontCollection(g_latin_own ? g_own : g_system, r);
                layout->SetFontFamilyName(g_latin, r);
            }
            i = std::max(end, i + 1);
        }
    }
    drop(dots);
    format->Release();
    return layout;
}

void Canvas::text(const std::wstring &s, const Box &b, float size, Colour c, int weight, Side side)
{
    if (s.empty() || b.w <= 0 || !touched(b)) {
        return;
    }
    /* most of what is on the screen is the same the next time */
    static std::unordered_map<std::wstring, IDWriteTextLayout *> known;
    const std::wstring key = std::to_wstring((int) (b.w * 8)) + L' ' + std::to_wstring((int) (b.h * 8)) + L' ' + std::to_wstring((int) (size * 8)) + L' '
            + std::to_wstring(weight * 4 + (int) side) + L' ' + s;
    if (known.size() > 400) {
        for (auto &k : known) {
            drop(k.second);
        }
        known.clear();
    }
    IDWriteTextLayout *&layout = known[key];
    if (!layout) {
        layout = lay_out(s, b, size, weight, side);
    }
    if (layout) {
        to_->DrawTextLayout(D2D1::Point2F(b.x, b.y), layout, ink(c), D2D1_DRAW_TEXT_OPTIONS_CLIP);
    }
}
