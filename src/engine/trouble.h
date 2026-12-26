#pragma once
/* Why a station does not play, as far as the listener can do something about it. */

namespace ss {

enum class Trouble {
    None,
    NoSuchHost,  /* the name of the server is unknown, or there is no network */
    NoAnswer,    /* nobody answers, or not in time */
    Denied,      /* 401, 403: only for some, or the address ran out */
    NotFound,    /* 404, 410 */
    Busy,        /* the server has a problem of its own (5xx, too many listeners) */
    NotSound,    /* a web page, or something else without sound */
    Unsupported, /* sound of a kind that is not built in */
    BrokeOff,    /* it was there and is gone */
    Other
};

const char *name_of(Trouble t);

/* Trying again soon may help: the network, a server that restarts. */
bool may_pass(Trouble t);

} // namespace ss
