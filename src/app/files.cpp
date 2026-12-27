#include "files.h"

#include "../engine/base.h"
#include "version.h"

#include <windows.h>

#include <share.h>
#include <shlobj.h>

#include <algorithm>
#include <cstdio>
#include <exception>
#include <mutex>

namespace files {

static std::wstring g_own; /* see keep_in() */
static std::mutex g_mutex;
static FILE *g_log;
static size_t g_long; /* what is in it already */

static const size_t LOG_MOST = 1024 * 1024; /* then it is put aside, and the one that was aside goes */

std::wstring wide(const std::string &s)
{
    const int n = s.empty() ? 0 : MultiByteToWideChar(CP_UTF8, 0, s.data(), (int) s.size(), nullptr, 0);
    std::wstring w((size_t) n, 0);
    if (n) {
        MultiByteToWideChar(CP_UTF8, 0, s.data(), (int) s.size(), &w[0], n);
    }
    return w;
}

std::string narrow(const std::wstring &w)
{
    const int n = w.empty() ? 0 : WideCharToMultiByte(CP_UTF8, 0, w.data(), (int) w.size(), nullptr, 0, nullptr, nullptr);
    std::string s((size_t) n, 0);
    if (n) {
        WideCharToMultiByte(CP_UTF8, 0, w.data(), (int) w.size(), &s[0], n, nullptr, nullptr);
    }
    return s;
}

std::wstring program()
{
    std::wstring p(1024, 0);
    p.resize(GetModuleFileNameW(nullptr, &p[0], (DWORD) p.size()));
    return p.substr(0, p.find_last_of(L'\\'));
}

static std::wstring folder(int which)
{
    if (!g_own.empty()) {
        return g_own;
    }
    wchar_t p[MAX_PATH];
    if (FAILED(SHGetFolderPathW(nullptr, which | CSIDL_FLAG_CREATE, nullptr, SHGFP_TYPE_CURRENT, p))) {
        return program();
    }
    const std::wstring ours = std::wstring(p) + L"\\ServeStream";
    CreateDirectoryW(ours.c_str(), nullptr);
    return ours;
}

std::wstring data() { return folder(CSIDL_APPDATA); }
std::wstring logs() { return folder(CSIDL_LOCAL_APPDATA); }

void keep_in(const std::wstring &f)
{
    g_own = f;
    CreateDirectoryW(f.c_str(), nullptr);
}

bool read(const std::wstring &path, std::string &text)
{
    FILE *f = _wfsopen(path.c_str(), L"rb", _SH_DENYNO);
    if (!f) {
        return false;
    }
    text.clear();
    char part[4096];
    for (size_t n; (n = fread(part, 1, sizeof part, f)) > 0;) {
        text.append(part, n);
    }
    const bool ok = !ferror(f);
    fclose(f);
    return ok;
}

bool write(const std::wstring &path, const std::string &text)
{
    const std::wstring beside = path + L".new";
    FILE *f = _wfopen(beside.c_str(), L"wb");
    if (!f) {
        return false;
    }
    bool ok = fwrite(text.data(), 1, text.size(), f) == text.size();
    ok = fflush(f) == 0 && ok;
    ok = fclose(f) == 0 && ok;
    ok = ok && MoveFileExW(beside.c_str(), path.c_str(), MOVEFILE_REPLACE_EXISTING | MOVEFILE_WRITE_THROUGH);
    if (!ok) {
        DeleteFileW(beside.c_str());
    }
    return ok;
}

/* With the lock held. */
static void open_log()
{
    const std::wstring path = logs() + L"\\ServeStream.log";
    if (g_log) {
        fclose(g_log);
        g_log = nullptr;
    }
    WIN32_FILE_ATTRIBUTE_DATA a;
    g_long = GetFileAttributesExW(path.c_str(), GetFileExInfoStandard, &a) ? a.nFileSizeLow : 0;
    if (g_long > LOG_MOST) {
        MoveFileExW(path.c_str(), (path + L".old").c_str(), MOVEFILE_REPLACE_EXISTING);
        g_long = 0;
    }
    g_log = _wfsopen(path.c_str(), L"ab", _SH_DENYWR);
}

void note(const std::string &line)
{
    SYSTEMTIME t;
    GetLocalTime(&t);
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_log) {
        g_long += (size_t) std::max(0, fprintf(g_log, "%02d-%02d %02d:%02d:%02d.%03d %s\r\n", t.wMonth, t.wDay, t.wHour, t.wMinute, t.wSecond, t.wMilliseconds,
                                               line.c_str()));
        fflush(g_log);
        if (g_long > LOG_MOST) {
            open_log();
        }
    }
}

void start_log()
{
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        open_log();
    }

    /* GetVersionEx() tells every program that Windows is as old as the program says it knows */
    RTL_OSVERSIONINFOW v = {};
    v.dwOSVersionInfoSize = sizeof v;
    typedef LONG(WINAPI * Get)(RTL_OSVERSIONINFOW *);
    const Get get = (Get) (void *) GetProcAddress(GetModuleHandleW(L"ntdll.dll"), "RtlGetVersion");
    if (get) {
        get(&v);
    }
    SYSTEM_INFO i;
    GetNativeSystemInfo(&i);
    char line[200];
    snprintf(line, sizeof line, "---- ServeStream %s, %d bit, on Windows %lu.%lu.%lu (%s), %lu processors", VERSION_TEXT, (int) sizeof(void *) * 8,
             v.dwMajorVersion, v.dwMinorVersion, v.dwBuildNumber, i.wProcessorArchitecture == PROCESSOR_ARCHITECTURE_INTEL ? "32 bit" : "64 bit",
             i.dwNumberOfProcessors);
    note(line);
    ss::set_log(note);
}

/* ---- crashes ---- */

/* "avformat-61.dll+0x1234", when the address is in a program file that came with us */
static bool place(const void *at, char *text, size_t size)
{
    HMODULE m;
    wchar_t p[MAX_PATH];
    if (!GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS | GET_MODULE_HANDLE_EX_FLAG_UNCHANGED_REFCOUNT, (LPCWSTR) at, &m)
            || !GetModuleFileNameW(m, p, MAX_PATH)) {
        return false;
    }
    const wchar_t *name = wcsrchr(p, L'\\');
    snprintf(text, size, "%ls+0x%llx", name ? name + 1 : p, (unsigned long long) ((const char *) at - (const char *) m));
    return true;
}

static LONG WINAPI crashed(EXCEPTION_POINTERS *e)
{
    static LONG once;
    if (InterlockedExchange(&once, 1)) {
        return EXCEPTION_CONTINUE_SEARCH;
    }
    char where[300] = "?", line[600];
    place(e->ExceptionRecord->ExceptionAddress, where, sizeof where);
    snprintf(line, sizeof line, "CRASH 0x%08lx at %s, thread %lu", e->ExceptionRecord->ExceptionCode, where, GetCurrentThreadId());
    note(line);

    /* no walk through the stack, but everything on it that points into the code of a program file */
#ifdef _WIN64
    const uintptr_t *at = (const uintptr_t *) e->ContextRecord->Rsp;
#else
    const uintptr_t *at = (const uintptr_t *) e->ContextRecord->Esp;
#endif
    MEMORY_BASIC_INFORMATION b;
    if (VirtualQuery(at, &b, sizeof b)) {
        const uintptr_t *end = (const uintptr_t *) ((const char *) b.BaseAddress + b.RegionSize);
        for (int found = 0; at < end && found < 60; at++) {
            MEMORY_BASIC_INFORMATION c;
            if (*at > 0x10000 && VirtualQuery((const void *) *at, &c, sizeof c) && c.Type == MEM_IMAGE
                    && (c.Protect & (PAGE_EXECUTE | PAGE_EXECUTE_READ | PAGE_EXECUTE_READWRITE)) && place((const void *) *at, where, sizeof where)) {
                note(std::string("    ") + where);
                found++;
            }
        }
    }
    return EXCEPTION_CONTINUE_SEARCH; /* and Windows says what it always says */
}

void watch_for_crashes()
{
    SetUnhandledExceptionFilter(crashed);
    std::set_terminate([] {
        note("CRASH: an exception that nobody caught");
        RaiseException(0xE0535300, EXCEPTION_NONCONTINUABLE, 0, nullptr);
        TerminateProcess(GetCurrentProcess(), 3);
    });
}

} // namespace files
