#!/usr/bin/env python3
"""Makes the broadcasts of the test station: five minutes in which no moment is like another.

    media.py <folder>

Noise whose colour and loudness change all the time, so that every tenth of a second can be found
again in what was played. ref-48000.f32 is not the noise itself but what a decoder makes of it, one
file for each kind of packing: only what gets lost or comes twice on the way may differ."""
import os
import struct
import subprocess
import sys
import numpy as np

OUT = sys.argv[1]
os.makedirs(OUT, exist_ok=True)
LENGTH = 300


def run(*a):
    subprocess.run(['ffmpeg', '-v', 'error', '-y', *a], check=True)


def noise(rate):
    rng = np.random.default_rng(rate)
    n = LENGTH * rate
    x = np.zeros((n, 2), np.float32)
    step = rate // 20
    f = np.fft.rfftfreq(step * 2, 1 / rate)
    window = np.hanning(step * 2 + 1)[:-1]
    for i in range(0, n - step * 2, step):
        for c in range(2):
            middle = rng.uniform(300, 6000)
            colour = np.exp(-((f - middle) / (middle * 0.5)) ** 2) + 0.05 * (f < 9000)
            s = np.fft.irfft(colour * (rng.normal(size=len(f)) + 1j * rng.normal(size=len(f))))
            x[i:i + step * 2, c] += (s / (np.abs(s).max() + 1e-9) * window * rng.uniform(0.08, 0.5)).astype(np.float32)
    return x


def reference(name, rate=48000):
    same = ['-af', 'pan=stereo|c0=c0|c1=c0'] if name.startswith('mono') else ['-ac', '2']   # both sides as loud as the one
    run('-i', f'{OUT}/{name}', *same, '-ar', str(rate), '-f', 'f32le', f'{OUT}/ref-{name}.f32')


def segments(kind, src, *args):
    os.makedirs(f'{OUT}/{kind}', exist_ok=True)
    run('-copyts', '-i', src, '-c', 'copy', '-f', 'hls', '-hls_time', '2', '-hls_list_size', '0', '-output_ts_offset', '1000', *args, f'{OUT}/{kind}/all.m3u8')


def packed(src):
    """Audio only: plain ADTS segments that begin with an ID3 tag holding the time of the broadcast."""
    os.makedirs(f'{OUT}/packed', exist_ok=True)
    b = open(src, 'rb').read(); frames = []; i = 0
    while i + 7 <= len(b):
        n = ((b[i + 3] & 3) << 11) | (b[i + 4] << 3) | (b[i + 5] >> 5); frames.append(b[i:i + n]); i += n
    per = 94; out = ['#EXTM3U', '#EXT-X-TARGETDURATION:3', '#EXT-X-MEDIA-SEQUENCE:0']
    sync = lambda v: bytes([(v >> 21) & 127, (v >> 14) & 127, (v >> 7) & 127, v & 127])
    for k in range(len(frames) // per):
        ts = int(round(90000 * 1000 + k * per * 1024 * 90000 / 48000)) & ((1 << 33) - 1)
        data = b'com.apple.streaming.transportStreamTimestamp\0' + struct.pack('>Q', ts)
        fr = b'PRIV' + sync(len(data)) + b'\0\0' + data
        open(f'{OUT}/packed/s{k:05d}.aac', 'wb').write(b'ID3\x04\0\0' + sync(len(fr)) + fr + b''.join(frames[k * per:(k + 1) * per]))
        out += [f'#EXTINF:{per * 1024 / 48000:.6f},', f's{k:05d}.aac']
    open(f'{OUT}/packed/all.m3u8', 'w').write('\n'.join(out) + '\n')


for rate in (48000, 44100):
    noise(rate).tofile(f'{OUT}/n.f32')
    src = ['-f', 'f32le', '-ar', str(rate), '-ac', '2', '-i', f'{OUT}/n.f32']
    if rate == 48000:
        run(*src, '-c:a', 'libmp3lame', '-b:a', '128k', '-write_xing', '0', '-id3v2_version', '0', f'{OUT}/full.mp3')
        run(*src, '-c:a', 'libmp3lame', '-q:a', '4', '-write_xing', '0', '-id3v2_version', '0', f'{OUT}/vbr.mp3')
        run(*src, '-c:a', 'aac', '-b:a', '96k', '-aac_pns', '0', '-f', 'adts', f'{OUT}/full.aac')
        run(*src, '-c:a', 'aac', '-b:a', '48k', '-ac', '1', '-aac_pns', '0', '-f', 'adts', f'{OUT}/mono.aac')
        run(*src, '-c:a', 'libvorbis', '-b:a', '112k', f'{OUT}/full.ogg')
        run(*src, '-c:a', 'libopus', '-b:a', '96k', f'{OUT}/full.opus')
        run(*src, '-c:a', 'flac', '-sample_fmt', 's16', f'{OUT}/full.flac')
        run(*src, '-c:a', 'mp2', '-b:a', '192k', f'{OUT}/full.mp2')
        run(*src, '-c:a', 'wmav2', '-b:a', '128k', '-f', 'asf', f'{OUT}/full.wma')
        for n in ('full.mp3', 'vbr.mp3', 'full.aac', 'mono.aac', 'full.ogg', 'full.opus', 'full.flac', 'full.mp2', 'full.wma'):
            reference(n)
        segments('ts', f'{OUT}/full.aac', '-hls_segment_filename', f'{OUT}/ts/s%05d.ts')
        segments('fmp4', f'{OUT}/full.aac', '-bsf:a', 'aac_adtstoasc', '-hls_segment_type', 'fmp4', '-hls_segment_filename', f'{OUT}/fmp4/s%05d.m4s')
        packed(f'{OUT}/full.aac')
    else:
        run(*src, '-c:a', 'libmp3lame', '-b:a', '128k', '-write_xing', '0', '-id3v2_version', '0', f'{OUT}/full44.mp3')
        reference('full44.mp3', 44100); os.rename(f'{OUT}/ref-full44.mp3.f32', f'{OUT}/ref-full44-44100.f32'); reference('full44.mp3')
    os.remove(f'{OUT}/n.f32')
print(' '.join(sorted(os.listdir(OUT))))
