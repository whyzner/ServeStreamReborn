#pragma once
/* What every part of the engine uses: the clock, the log and the text of stations. */
#include <cstdint>
#include <string>

namespace ss {

/* Microseconds of a clock that only goes forward. */
int64_t now_us();

/*
 * One line for the log file. Of an address only the host is kept: the rest may
 * hold a password, or the token a station gave to this listener.
 */
void log(const char *format, ...) __attribute__((format(gnu_printf, 1, 2)));
void set_log(void (*sink)(const std::string &line));
std::string hosts_only(const std::string &text);

/*
 * Text that a station sent (the title of a song) as UTF-8. Old servers send it
 * in the code page of their country.
 */
std::string to_utf8(const std::string &bytes);

/* Whether every byte belongs to well-formed UTF-8. */
bool is_utf8(const std::string &bytes);

} // namespace ss
