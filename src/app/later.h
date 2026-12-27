#pragma once
/* Functions that not every Windows has, and that not every PC needs: asked for when they are wanted. */
#include <windows.h>

#include <string>

/* A library of Windows itself, from the folder of Windows: never one that lies beside the program under the same name. */
inline HMODULE windows_library(const wchar_t *name)
{
    wchar_t folder[MAX_PATH];
    const UINT n = GetSystemDirectoryW(folder, MAX_PATH);
    return n && n < MAX_PATH ? LoadLibraryW((std::wstring(folder) + L"\\" + name).c_str()) : nullptr;
}

/* nullptr where this Windows does not have it. The library stays. */
template <class T> T later(const wchar_t *library, const char *name)
{
    const HMODULE m = windows_library(library);
    return m ? (T) (void *) GetProcAddress(m, name) : nullptr;
}
