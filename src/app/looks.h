#pragma once
/* The colours of the themes: those of the Android app. */
#include "paint.h"

struct Look {
    bool dark;
    Colour ground, side, text, dim, line, edge, pill, on_pill, key, on_key, row, wrong;
};

static const Look LIGHT = { false, 0xFCF9FE, 0xF1F0FD, 0x1B1B21, 0x5E5E6A, 0xDDDCE8, 0xA9A9B8, 0xD6D8F9, 0x1C2660, 0x515E91, 0xFFFFFF, 0xE1E1F9, 0xBA1A1A };
static const Look DARK = { true, 0x121318, 0x1A1B22, 0xE4E2EA, 0xB4B3C0, 0x2C2D36, 0x5B5C6A, 0x3A437A, 0xE0E3FF, 0xBAC3FF, 0x1F2A5C, 0x262A44, 0xFFB4AB };
