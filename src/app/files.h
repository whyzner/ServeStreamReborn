#pragma once
/* Where the program keeps things, and its log. Text is UTF-8 everywhere but in the calls to Windows. */
#include <string>

namespace files {

std::wstring wide(const std::string &utf8);
std::string narrow(const std::wstring &text);

std::wstring program(); /* the folder of the program */
std::wstring data();    /* settings and stations */
std::wstring logs();    /* the log and what is left of a crash */
void keep_in(const std::wstring &folder); /* all of that in this folder instead: for tests */

bool read(const std::wstring &path, std::string &text);

/* All of it or nothing: what was there before stays when something goes wrong. */
bool write(const std::wstring &path, const std::string &text);

/* From now on what the engine has to say is written down, too. */
void start_log();
void note(const std::string &line);

/* Should the program crash, the log tells where. */
void watch_for_crashes();

} // namespace files
