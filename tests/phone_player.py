#!/usr/bin/env python3
"""Hears the test station with the player of the Android app: tests/phone_player.py <android repository> <media> <folder for results>

Its C code as it is there, with an address sanitizer. The sound has to be what was sent, without a gap, and the clock has to
show how much of a broadcast was heard, or the place in a file."""
import os
import re
import subprocess
import sys
import time
import numpy as np

REPO, MEDIA, OUT = map(os.path.abspath, sys.argv[1:4]); HERE = os.path.dirname(os.path.abspath(__file__)); F = HERE + '/../build/ffmpeg-linux'
os.makedirs(OUT + '/stub/android', exist_ok=True); os.makedirs(OUT + '/stub/libswscale', exist_ok=True)
open(OUT + '/stub/libswscale/swscale.h', 'w').close()
with open(OUT + '/stub/android/log.h', 'w') as f:
    f.write('#pragma once\n#include <stdio.h>\n' + ''.join('#define ANDROID_LOG_%s %d\n' % (n, k) for n, k in (('INFO', 4), ('WARN', 5), ('ERROR', 6), ('DEBUG', 3), ('VERBOSE', 2)))
            + '#define __android_log_print(level, tag, ...) (fprintf(stderr, "%d ", level), fprintf(stderr, __VA_ARGS__), fputc(10, stderr))\n')
PLAY = OUT + '/phone_player'
subprocess.run(['gcc', '-O1', '-g', '-w', '-fsanitize=address,undefined', '-I' + OUT + '/stub', '-I' + F + '/include', '-I' + REPO + '/app/src/main/jni/player',
                '-o', PLAY, HERE + '/phone_player.c', '-L' + F + '/lib', '-Wl,-rpath,' + os.path.abspath(F) + '/lib', '-lavformat', '-lavcodec', '-lswresample', '-lavutil', '-lm', '-lpthread'], check=True)
frames = open(MEDIA + '/full.mp3', 'rb').read(); i = 0
if frames[:3] == b'ID3': i = 10 + (frames[6] << 21 | frames[7] << 14 | frames[8] << 7 | frames[9])
with open(OUT + '/long.mp3', 'wb') as f: f.write(frames[i:] * 9)                      # 45 minutes

PORT = 9890; H = 'http://127.0.0.1:%d/' % PORT
PAUSE = ['3', 'pause', '5', 'resume']; SEEK = ['2', 'seek=200000', '5', 'seek=10000']
# address, reference, seconds, deeds, stretches, where the clock has to be at the end (None: as much as was heard)
T = [(H + a, r, 8, d, 1, None) for a, r, d in (
        ('hls/ts', 'full.aac', []), ('hls/fmp4', 'full.aac', PAUSE), ('hls/packed', 'full.aac', []), ('ice/full.mp3', 'full.mp3', []), ('ice/full.aac', 'full.aac', PAUSE),
        ('ice/full.ogg', 'full.ogg', []), ('ice/full.opus', 'full.opus', PAUSE), ('ice/full.flac', 'full.flac', []))]
T += [('mms://127.0.0.1:%d/mms/full.wma' % PORT, 'full.wma', 8, PAUSE, 1, None), ('rtsp://127.0.0.1:%d/rtsp/full.mp3' % PORT, 'full.mp3', 8, [], 1, None)]
T += [(H + 'file/' + a, a, 8, SEEK, 3, 13) for a in ('full.mp3', 'full.aac', 'full.flac', 'full.ogg', 'full.wma', 'full.mp2')]
T += [(OUT + '/long.mp3', 'full.mp3', 8, ['3', 'seek=2437000'], 2, 2442)]              # beyond 2 147 483 ms
station = subprocess.Popen([sys.executable, HERE + '/station.py', str(PORT), MEDIA, OUT + '/station'], stderr=subprocess.DEVNULL); time.sleep(1.5); bad = 0
for url, ref, secs, deeds, stretches, clock in T:
    r = subprocess.run([PLAY, url, OUT + '/x.s16', str(secs)] + deeds, stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=90)
    text = r.stdout.decode() + r.stderr.decode('utf-8', 'replace'); v = dict(re.findall(r'(\w+)=([-\d.]+)', text.split('RESULT')[-1])); said = []
    if r.returncode or 'Sanitizer' in text or 'runtime error' in text or not v: said.append('failed: ' + text[-300:])
    else:
        (np.fromfile(OUT + '/x.s16', np.int16).astype(np.float32) / 32768).tofile(OUT + '/x.f32')
        c = subprocess.run([sys.executable, HERE + '/compare.py', OUT + '/x.f32', '%s/ref-%s.f32' % (MEDIA, ref), v['rate']], stdout=subprocess.PIPE).stdout.decode().strip().split('\n')[-1]
        w = {a: float(b) for a, b in re.findall(r'(\w+)=([-\d.]+)', c)}
        if w.get('stretches') != stretches or w['unknown'] > 0 or w['silence'] > 0.1 or w['difference'] > (0.02 if 'opus' in url else 0.001): said.append(c)
        at, heard = int(v['position']) / 1000, float(v['written']) / 1000
        if abs(at - (heard if clock is None else clock)) > (0.2 if clock is None else 1.5): said.append('the clock shows %.1f s, %.1f s were heard' % (at, heard))
        if heard < secs - (2.5 if deeds else 0.5) - 1: said.append('only %.1f s heard' % heard)
    bad += bool(said); print('%s %-44s %s' % ('FAIL' if said else 'ok  ', url.replace(OUT + '/', ''), '; '.join(said) or 'clock %s ms' % v['position']), flush=True)
station.kill(); print('%d of %d passed' % (len(T) - bad, len(T))); sys.exit(bad > 0)
