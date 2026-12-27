#!/usr/bin/env python3
"""Finds what was played in what was sent.

    compare.py played.f32 reference.f32 [rate]

Both are stereo floats. Says from where of the reference each stretch of sound came, and what lies
between the stretches: silence, something missing, something heard twice. The last line is for
scripts: stretches, seconds of sound, seconds missing, seconds heard twice, the longest silence
inside, and the largest difference."""
import os
import sys
import tempfile
import numpy as np

try:
    import fcntl
except ImportError:                                 # Windows: there nobody runs two of them
    fcntl = None

RATE = int(sys.argv[3]) if len(sys.argv) > 3 else 48000
MS = RATE // 1000


class Reference:
    def __init__(self, b):
        self.b = b; self.mono = b[:, 0].astype(np.float32)
        self.n = RATE // 10
        self.size = 1 << int(np.ceil(np.log2(len(b) + self.n)))
        self.f = np.fft.rfft(self.mono, self.size)
        self.power = np.concatenate([[0], np.cumsum(self.mono.astype(np.float64) ** 2)])

    def find(self, piece):
        x = piece[:, 0]
        c = np.fft.irfft(self.f * np.conj(np.fft.rfft(x, self.size)), self.size)[:len(self.b) - self.n]
        e = np.sqrt(np.maximum(self.power[self.n:self.n + len(c)] - self.power[:len(c)], 1e-9) * max(float((x.astype(np.float64) ** 2).sum()), 1e-9))
        k = int(np.argmax(c / e)); return k, float(c[k] / e[k])


def main():
    turn = open(os.path.join(tempfile.gettempdir(), 'servestream-compare.lock'), 'w')
    if fcntl:
        fcntl.flock(turn, fcntl.LOCK_EX)            # one at a time: it takes a gigabyte
    a = np.fromfile(sys.argv[1], dtype=np.float32).reshape(-1, 2)
    ref = Reference(np.fromfile(sys.argv[2], dtype=np.float32).reshape(-1, 2)); b = ref.b
    blocks = len(a) // MS
    loud = (np.abs(a[:blocks * MS]).reshape(blocks, -1).max(axis=1) > 1e-6) if blocks else np.zeros(0, bool)
    out, i, worst, where = [], 0, 0.0, 0.0
    while i < blocks:
        if not loud[i]:
            i += 1; continue
        for late in (20, 60, 120):                  # behind the fade in, and the first frames of a decoder
            at = (i + late) * MS
            if at + ref.n > len(a):
                break
            k, q = ref.find(a[at:at + ref.n])
            if q >= 0.95:
                break
        if at + ref.n > len(a):
            break
        if q < 0.95:
            if out and out[-1][2] is None:
                out[-1][1] = (i + 100) * MS
            else:
                out.append([i * MS, (i + 100) * MS, None, q])
            i += 100; continue
        d = k - at; end = min(blocks, (len(b) - d) // MS)
        while i * MS + d < 0:                       # sound from before the beginning: what an encoder puts there
            i += 1
        x, y = a[i * MS:end * MS], b[i * MS + d:end * MS + d]
        n = len(x) // MS
        err = np.abs(x - y).reshape(n, -1).max(axis=1)
        level = np.abs(y).reshape(n, -1).max(axis=1); mine = np.abs(x).reshape(n, -1).max(axis=1)
        bad = err > 0.02
        bad[:120] &= mine[:120] > level[:120] * 1.5 + 0.02  # a decoder needs a few frames until it is right
        # quieter than it was sent, for a moment: a fade
        fade = bad & (mine <= level * 1.02)
        real = bad & ~fade
        run, stop = 0, n
        for j in np.nonzero(bad)[0]:
            if real[j] or not loud[i + j]:
                stop = j; break
            run = run + 1 if j and bad[j - 1] else 1
            if run > 40:
                stop = j - run + 1; break
        good = ~bad[:stop]
        if good.any():
            inner = err[120:max(stop - 60, 120)][good[120:max(stop - 60, 120)]]   # without the fades
            if len(inner) and float(inner.max()) > worst:
                worst = float(inner.max())
                where = (i + 120 + int(np.nonzero(good[120:max(stop - 60, 120)])[0][int(np.argmax(inner))])) / 1000
        if stop < 5:
            stop = 100
            out.append([i * MS, (i + stop) * MS, None, q])
        else:
            out.append([i * MS, (i + stop) * MS, i * MS + d, q])
        i += stop
    last, sound, missing, twice, quiet, unknown = None, 0, 0.0, 0.0, 0.0, 0
    for s in out:
        t = '%8.2f - %8.2f s' % (s[0] / RATE, s[1] / RATE)
        if s[2] is None:
            print(t, ' not found in what was sent (%.2f)' % s[3]); unknown += s[1] - s[0]; continue
        note = ''
        if last:
            gap = (s[0] - last[1]) / RATE; jump = (s[2] - (last[2] + last[1] - last[0])) / RATE; quiet = max(quiet, gap)
            if jump > 0.03: missing += jump
            if jump < -0.03: twice -= jump
            note = '   after %.2f s of silence, %s' % (gap, 'goes on where it was' if abs(jump) <= 0.03 else '%.2f s missing' % jump if jump > 0 else '%.2f s heard twice' % -jump)
        print(t, ' is %8.3f s and on%s' % (s[2] / RATE, note)); sound += s[1] - s[0]; last = s
    print('RESULT stretches=%d sound=%.2f missing=%.2f twice=%.2f silence=%.2f unknown=%.2f first=%.2f difference=%.6f at=%.2f' % (
        len([1 for s in out if s[2] is not None]), sound / RATE, missing, twice, quiet, unknown / RATE, out[0][0] / RATE if out else -1, worst, where))


main()
