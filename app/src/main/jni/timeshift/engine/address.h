#pragma once
/*
 * What a station's address leads to.
 *
 * Some stations hand out an address that answers with a line of text (or JSON)
 * holding the real one, often with a token that runs out after a few hours:
 * SBS, MBC and KBS do. Others give a playlist. The station keeps the address
 * the listener typed; where it leads is looked up again every time.
 */
#include <string>
#include <vector>

namespace ss {

enum class Reply {
    Unknown,  /* no text we know: most likely sound with a wrong label */
    Pointer,  /* the address of the stream */
    Hls,      /* a broadcast in segments, played as one stream */
    Playlist, /* one or more addresses to try in turn */
    Page      /* a web page: nothing to play here */
};

struct ReadReply {
    Reply kind = Reply::Unknown;
    std::vector<std::string> addresses;
};

/* Whether a reply of this type may be text to read rather than sound to play. */
bool may_be_text(const std::string &mime);

/* Reads the text that came from "from" (the address after redirects). */
ReadReply read_reply(const std::string &mime, const std::string &body, const std::string &from);

/* What was typed or pasted, as an address: "" when it cannot be one. */
std::string tidy_address(const std::string &typed);

/* An address found inside the reply of another one. */
std::string join_address(const std::string &from, const std::string &found);

/* http and https; the others (rtsp, mms, rtmp, files) go straight to FFmpeg. */
bool is_web(const std::string &address);

} // namespace ss
