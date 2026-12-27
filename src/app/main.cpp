/*
 * ServeStream for Windows.
 *
 *   ServeStream.exe [--data <folder>] [--play <n>]
 *
 * --data keeps the settings and the log in that folder, and lets a second one run beside the first: for tests.
 */
#include "../engine/connection.h"
#include "files.h"
#include "later.h"
#include "paint.h"
#include "version.h"
#include "window.h"

#include <windows.h>

#include <objbase.h>
#include <shellapi.h>

#include <cwchar>
#include <string>

/* What changed since: the network has another address, so it is worth trying again at once. */
static DWORD WINAPI watch_network(void *)
{
    typedef DWORD(WINAPI * Wait)(HANDLE *, OVERLAPPED *);
    const Wait wait = later<Wait>(L"iphlpapi.dll", "NotifyAddrChange");
    while (wait && wait(nullptr, nullptr) == NO_ERROR) {
        Sleep(500); /* there are several in a row */
        HWND h = FindWindowW(L"ServeStream", nullptr);
        DWORD whose = 0;
        if (h && GetWindowThreadProcessId(h, &whose) && whose == GetCurrentProcessId()) {
            PostMessageW(h, WM_APP + 2, 0, 0);
        }
    }
    return 0;
}

int WINAPI wWinMain(HINSTANCE program, HINSTANCE, LPWSTR, int show)
{
    SetErrorMode(SEM_FAILCRITICALERRORS); /* a card reader without a card is no reason for a window */
    int n = 0, play = -1;
    bool apart = false;
    LPWSTR *arg = CommandLineToArgvW(GetCommandLineW(), &n);
    for (int i = 1; arg && i + 1 < n; i++) {
        if (!wcscmp(arg[i], L"--data")) {
            files::keep_in(arg[++i]);
            apart = true;
        } else if (!wcscmp(arg[i], L"--play")) {
            play = (int) wcstol(arg[++i], nullptr, 10);
        }
    }
    LocalFree(arg);

    if (!apart) {
        CreateMutexW(nullptr, FALSE, L"ServeStream.One");
        if (GetLastError() == ERROR_ALREADY_EXISTS) {
            HWND h = FindWindowW(L"ServeStream", nullptr);
            if (h) {
                if (IsIconic(h)) {
                    ShowWindow(h, SW_RESTORE);
                }
                SetForegroundWindow(h);
            }
            return 0;
        }
    }

    files::start_log();
    files::watch_for_crashes();
    CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    const std::wstring trusted = files::program() + L"\\cacert.pem";
    const bool there = GetFileAttributesW(trusted.c_str()) != INVALID_FILE_ATTRIBUTES;
    if (!there) {
        files::note("cacert.pem is not there: certificates are not checked");
    }
    ss::Connection::init(there ? files::narrow(trusted) : "", VERSION_AGENT);

    static Window window;
    if (!Canvas::start(files::program() + L"\\fonts") || !window.open(program, show)) {
        files::note("no window");
        MessageBoxW(nullptr, L"창을 열 수 없습니다. 윈도우 7 서비스 팩 1 이상이어야 합니다.", L"ServeStream", MB_ICONERROR);
        return 1;
    }
    CloseHandle(CreateThread(nullptr, 0, watch_network, nullptr, 0, nullptr));
    if (play >= 0) {
        window.play(play);
    }
    MSG m;
    while (GetMessageW(&m, nullptr, 0, 0) > 0) {
        TranslateMessage(&m);
        DispatchMessageW(&m);
    }
    files::note("ends");
    return 0;
}
