#!/usr/bin/env python3
"""Plays the test station with all kinds of faults and checks every tenth of a second that was heard.

    run.py <play program> <media> <folder for results> [how many at once] [name ...]

The program may be a command with spaces, such as "wine play.exe"."""
import os
import re
import shlex
import subprocess
import sys
import threading
import time

PLAY, MEDIA, OUT = shlex.split(sys.argv[1]), sys.argv[2], sys.argv[3]
AT_ONCE = int(sys.argv[4]) if len(sys.argv) > 4 else 6
ONLY = sys.argv[5:]
HERE = os.path.dirname(os.path.abspath(__file__))
os.makedirs(OUT, exist_ok=True)

CERT = os.path.join(OUT, 'station.pem')             # one that only those know who are told: SS_CA
subprocess.run(['openssl', 'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '30', '-subj', '/CN=The test station', '-addext', 'subjectAltName=DNS:localhost',
                '-keyout', CERT + '.key', '-out', CERT + '.crt'], check=True, stderr=subprocess.DEVNULL)
with open(CERT, 'w') as f: f.write(open(CERT + '.crt').read() + open(CERT + '.key').read())

# https:<path> goes to the station through TLS, rtsp:<file> by RTP, mms:<file> as Windows Media over HTTP
# name, path, reference, seconds, [station: "second fault"], what must hold, [player: "second deed"], rate, pace, window, bytes
# whole: one stretch, nothing missing; otherwise limits for (stretches, missing, twice, silence)
WHOLE = (1, 0.03, 0.03, 0.03)
T = [
    ('MP3', 'ice/full.mp3', 'full.mp3', 10, [], WHOLE),
    ('MP3, changing bit rate', 'ice/vbr.mp3', 'vbr.mp3', 10, [], WHOLE),
    ('MP3, no icy headers', 'mute/full.mp3', 'full.mp3', 10, [], WHOLE),
    ('MP3 without a burst', 'ice/full.mp3', 'full.mp3', 12, ['-1 burst=0'], WHOLE),
    ('AAC', 'ice/full.aac', 'full.aac', 10, [], WHOLE),
    ('AAC, one channel', 'ice/mono.aac', 'mono.aac', 10, [], WHOLE),
    ('MP2', 'ice/full.mp2', 'full.mp2', 10, [], WHOLE),
    ('Vorbis', 'ice/full.ogg', 'full.ogg', 10, [], WHOLE),
    ('Opus', 'ice/full.opus', 'full.opus', 10, [], WHOLE),
    ('FLAC', 'ice/full.flac', 'full.flac', 10, [], WHOLE),
    ('WMA', 'ice/full.wma', 'full.wma', 10, [], WHOLE),
    ('44.1 kHz to 48 kHz', 'ice/full44.mp3', None, 10, [], None),
    ('44.1 kHz to 44.1 kHz', 'ice/full44.mp3', 'full44-44100', 10, [], WHOLE, [], 44100),
    ('HLS ts by API', 'api/ts', 'full.aac', 14, [], WHOLE),
    ('HLS fMP4 by JSON', 'json/fmp4', 'full.aac', 14, [], WHOLE),
    ('HLS packed AAC', 'hls/packed', 'full.aac', 14, [], WHOLE),
    ('PLS, first entry dead', 'pls/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('M3U, first entry dead', 'm3u/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('ASX, first entry dead', 'asx/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('XSPF, first entry dead', 'xspf/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('redirect', 'moved/ice/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('titles', 'title/full.mp3', 'full.mp3', 14, [], WHOLE),
    ('https', 'https:ice/full.mp3', 'full.mp3', 10, [], WHOLE),
    ('https, HLS by API, cut', 'https:api/ts', 'full.aac', 24, ['8 down=3'], WHOLE),
    ('https, nobody knows the certificate', 'https:api/ts', 'full.aac', 14, [], WHOLE),

    ('rtsp', 'rtsp:full.mp3', 'full.mp3', 10, [], WHOLE),
    ('rtsp by UDP', 'rtsp:full.mp3', 'full.mp3', 10, ['-1 udp=1'], WHOLE),
    ('rtsp cut', 'rtsp:full.mp3', 'full.mp3', 16, ['6 drop=1'], WHOLE),
    ('mms', 'mms:full.wma', 'full.wma', 10, [], WHOLE),
    ('mms cut', 'mms:full.wma', 'full.wma', 16, ['6 drop=1'], WHOLE),

    ('MP3 cut twice', 'ice/full.mp3', 'full.mp3', 22, ['6 drop=1', '14 drop=1'], WHOLE),
    ('AAC cut', 'mute/full.aac', 'full.aac', 16, ['6 drop=1'], WHOLE),
    ('Vorbis cut', 'ice/full.ogg', 'full.ogg', 16, ['6 drop=1'], (2, 0.2, 0.2, 0.1)),
    ('Opus cut', 'ice/full.opus', 'full.opus', 16, ['6 drop=1'], (2, 0.2, 0.2, 0.1)),
    ('MP3 away 3 s', 'ice/full.mp3', 'full.mp3', 20, ['6 down=3'], WHOLE),
    ('MP3 away 15 s', 'ice/full.mp3', 'full.mp3', 40, ['6 down=15'], (2, 16, 0.03, 16)),
    ('MP3 silent for 25 s', 'ice/full.mp3', 'full.mp3', 45, ['6 stall=25'], (3, 24, 0.03, 26)),
    ('HLS ts away 3 s', 'api/ts', 'full.aac', 24, ['6 down=3'], WHOLE),
    ('HLS packed away 8 s', 'api/packed', 'full.aac', 30, ['6 down=8'], (2, 0.03, 0.03, 8)),
    ('HLS fMP4 away 3 s', 'api/fmp4', 'full.aac', 24, ['6 down=3'], WHOLE),
    ('HLS ts away 25 s', 'api/ts', 'full.aac', 55, ['6 down=25'], (2, 22, 0.03, 26)),
    ('HLS token runs out every 8 s', 'api/ts', 'full.aac', 40, ['-1 ttl=8'], (2, 0.03, 0.03, 6)),
    ('HLS lists fail', 'api/ts', 'full.aac', 24, ['6 fail=2'], WHOLE),
    ('HLS segment gone', 'api/ts', 'full.aac', 24, ['6 lose=1'], (2, 2.3, 0.03, 2)),
    ('HLS broadcast ends', 'api/ts', 'full.aac', 30, ['6 end=1'], (1, 0.03, 0.03, 0.03)),
    ('station changes to AAC', 'ice/full.mp3', None, 16, ['6 swap=full.aac'], None),

    ('file', 'file/full.mp3', 'full.mp3', 8, [], WHOLE),
    ('file, seek', 'file/full.mp3', 'full.mp3', 12, [], (3, 400, 400, 0.6), ['4 seek=200', '8 seek=10']),
    ('file, played to its end', 'file/full.mp3', 'full.mp3', 12, [], (2, 400, 0.03, 0.6), ['3 seek=295']),
    ('pause for 2 s', 'ice/full.mp3', 'full.mp3', 12, [], (2, 2.6, 0.03, 2.2), ['4 pause', '6 resume']),
    ('pause for 2 s, a file', 'file/full.mp3', 'full.mp3', 12, [], (2, 0.03, 0.03, 2.2), ['4 pause', '6 resume']),
    ('pause for 33 s', 'ice/full.mp3', 'full.mp3', 44, [], (2, 35, 0.03, 35), ['4 pause', '37 resume']),
    ('another device at 44.1 kHz', 'ice/full.mp3', None, 14, [], None, ['5 plug=44100', '9 plug=48000']),
    ('device unplugged for 3 s', 'ice/full.mp3', 'full.mp3', 14, [], (2, 0.7, 0.03, 3.5), ['5 unplug', '8 plug=48000']),
    ('woken up', 'ice/full.mp3', 'full.mp3', 14, [], WHOLE, ['6 hurry']),
    # time shift: SS_WINDOW seconds are kept; "missing" and "twice" are where the listener jumps
    ('shift: back 5 s and live again', 'ice/full.mp3', 'full.mp3', 16, [], (3, 5.2, 5.2, 0.1), ['6 shift=5', '11 shift=0'], 48000, 1, 60),
    ('shift: pause for 6 s, go on, live', 'ice/full.mp3', 'full.mp3', 20, [], (3, 6.2, 0.03, 6.2), ['5 pause', '11 resume', '15 shift=0'], 48000, 1, 60),
    ('shift: HLS, back and live', 'api/ts', 'full.aac', 24, [], (3, 7.5, 7.5, 0.1), ['10 shift=7', '18 shift=0'], 48000, 1, 60),
    ('shift: HLS, pause for 10 s', 'hls/fmp4', 'full.aac', 24, [], (2, 0.03, 0.03, 10.2), ['5 pause', '15 resume'], 48000, 1, 60),
    ('shift: cut while behind', 'ice/full.mp3', 'full.mp3', 24, ['10 drop=1', '16 drop=1'], (2, 0.03, 5.2, 0.1), ['7 shift=5'], 48000, 1, 60),
    ('shift: away 8 s while 10 s behind', 'ice/full.aac', 'full.aac', 34, ['14 down=8'], (3, 5.2, 10.2, 0.1), ['12 shift=10'], 48000, 1, 60),
    ('shift: cut while paused', 'api/ts', 'full.aac', 26, ['8 down=3'], (2, 0.03, 0.03, 12.2), ['5 pause', '17 resume'], 48000, 1, 60),
    ('shift: paused longer than is kept', 'ice/full.mp3', 'full.mp3', 105, [], (3, 78, 0.03, 80.2), ['5 pause', '85 resume'], 48000, 1, 10),
    ('shift: further back than there is', 'ice/full.mp3', 'full.mp3', 14, [], (2, 0.03, 9, 0.1), ['8 shift=500'], 48000, 1, 60),
    ('shift: jumps while paused', 'ice/full.mp3', 'full.mp3', 18, [], (2, 0.03, 9, 6.2), ['8 pause', '9 shift=6', '10 shift=9', '11 shift=8', '14 resume'], 48000, 1, 60),
    ('shift: the window slides', 'ice/full.mp3', 'full.mp3', 40, [], (2, 0.03, 10.6, 0.1), ['25 shift=10'], 48000, 1, 10),
    ('shift: little memory', 'ice/full.flac', 'full.flac', 40, [], (2, 0.03, 15.5, 0.1), ['25 shift=20'], 48000, 1, 60, 1500000),
    ('shift: live, and what comes comes slowly', 'hls/ts', 'full.aac', 14, ['-1 slow=0.4'], WHOLE, [], 48000, 1, 60),
    ('shift: live, and the station jumps ahead', 'hls/fmp4', 'full.aac', 52, ['-1 late=6', '38 late=0'], WHOLE, [], 48000, 1, 60),
    ('shift: back to live, and it jumps ahead', 'hls/ts', 'full.aac', 40, ['-1 late=6', '26 late=0'], (3, 7.5, 7.5, 0.1), ['8 shift=5', '16 shift=0'], 48000, 1, 60),
    ('shift: a file goes on after a pause', 'file/full.mp3', 'full.mp3', 12, [], (2, 0.03, 0.03, 2.2), ['4 pause', '6 resume'], 48000, 1, 60),

    ('no such page', 'code/404', None, 6, [], None),
    ('denied', 'code/403', None, 6, [], None),
    ('web page', 'page', None, 6, [], None),
]
SAYS = {
    'https': 'certificate not in question', 'https, HLS by API, cut': 'certificate not in question', 'https, nobody knows the certificate': 'certificate failed',
    'shift: paused longer than is kept': r'not receiving', 'shift: the window slides': r'of 1[01]\.',  # what the program has to say, beyond the sound
    'shift: live, and the station jumps ahead': r'(?m)^ *49\.\d+ .*(, 0\.\d s behind|behind 0\.\d )',
    'shift: back to live, and it jumps ahead': r'(?m)^ *37\.\d+ .*(, 0\.\d s behind|behind 0\.\d )',
    'no such page': r'failed: not found', 'denied': r'failed: denied', 'web page': r'failed: not sound',
    'titles': r'title: 첫 번째 노래 - 가수[\s\S]*title: |title: [\s\S]*첫 번째', 'file, played to its end': r'\bended\b',
    'HLS broadcast ends': r'\bended\b', 'MP3 away 15 s': r'reconnecting', '44.1 kHz to 48 kHz': r'at the end: playing',
    'station changes to AAC': r'AAC \d+ kbps[\s\S]*at the end: playing', 'another device at 44.1 kHz': r'at the end: playing',
}
gate, results, lock = threading.Semaphore(AT_ONCE), [], threading.Lock()


def one(k, t):
    name, path, ref, secs, faults, must = t[:6]
    deeds, rate, pace = (t[6] if len(t) > 6 else []), (t[7] if len(t) > 7 else 48000), (t[8] if len(t) > 8 else 1)
    env = dict(os.environ, SS_WINDOW=str(t[9]) if len(t) > 9 else '', SS_BYTES=str(t[10]) if len(t) > 10 else '', SS_LIVE='1',
               SS_CA=HERE + '/../assets/windows/cacert.pem' if 'nobody' in name else CERT + '.crt')
    with gate:
        port = 9300 + k; base = '%s/%02d' % (OUT, k)
        station = subprocess.Popen([sys.executable, HERE + '/station.py', str(port), MEDIA, base + '.station', CERT], stderr=subprocess.DEVNULL)
        time.sleep(1.2)
        ctl = lambda q: subprocess.run(['curl', '-s', 'http://127.0.0.1:%d/ctl?%s' % (port, q)], stdout=subprocess.DEVNULL)
        timers = []
        for f in faults:
            at, q = f.split(' ')
            if float(at) < 0: ctl(q)
            else: timers.append(threading.Timer(float(at), ctl, [q]))
        for x in timers: x.start()
        pcm = base + '.f32'; began = time.time()
        a = 'mms://127.0.0.1:%d/mms/%s' % (port, path[4:]) if path.startswith('mms:') else 'https://localhost:%d/%s' % (port + 500, path[6:]) if path.startswith('https:') else 'rtsp://127.0.0.1:%d/rtsp/%s' % (port, path[5:]) if path.startswith('rtsp:') else 'http://127.0.0.1:%d/%s' % (port, path)
        r = subprocess.run(PLAY + [a, str(secs), pcm, str(rate), str(pace)] + deeds, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=secs + 60, env=env)
        took = time.time() - began; station.kill(); station.wait()
        text = r.stdout.decode('utf-8', 'replace'); said = [] if r.returncode == 0 else ['exit code %d' % r.returncode]
        if re.search(r'Sanitizer|runtime error', text): said.append('SANITIZER')
        if 'all threads ended' not in text: said.append('threads left')
        if took > secs + 5: said.append('took %.0f s' % took)
        if name in SAYS and not re.search(SAYS[name], text): said.append('did not say ' + SAYS[name])
        if name.startswith('shift: live') and (' ms behind' in text or 'shows LIVE' not in text): said.append('did not show LIVE all the time')
        res = ''
        if ref:
            c = subprocess.run([sys.executable, HERE + '/compare.py', pcm, '%s/ref-%s.f32' % (MEDIA, ref), str(rate)], stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout.decode()
            text += '\n' + c; res = c.strip().split('\n')[-1]
            v = dict(re.findall(r'(\w+)=([-\d.]+)', res))
            if not v:
                said.append('comparison failed')
            else:
                v = {a: float(b) for a, b in v.items()}
                if v['stretches'] > must[0] or v['stretches'] < 1: said.append('%d stretches' % v['stretches'])
                if v['missing'] > must[1]: said.append('%.2f s missing' % v['missing'])
                if v['twice'] > must[2]: said.append('%.2f s twice' % v['twice'])
                if v['silence'] > must[3]: said.append('%.2f s silent' % v['silence'])
                if v['unknown'] > 0: said.append('%.2f s unknown' % v['unknown'])
                # Opus never quite forgets how it began
                if v['difference'] > (0.02 if 'Opus' in name else 0.001): said.append('differs by %.4f' % v['difference'])
        if os.path.exists(pcm): os.remove(pcm)
        with open(base + '.txt', 'w') as f: f.write(name + '\n' + text + '\n' + open(base + '.station', errors='replace').read())
        with lock:
            results.append((k, name, said, res)); print('%s %02d %-32s %s %s' % ('ok  ' if not said else 'FAIL', k, name, res.replace('RESULT ', ''), '; '.join(said)), flush=True)


threads = [threading.Thread(target=one, args=(k, t)) for k, t in enumerate(T) if not ONLY or any(o in t[0] for o in ONLY)]
for x in threads: x.start()
for x in threads: x.join()
bad = [r for r in results if r[2]]
print('%d of %d passed%s' % (len(results) - len(bad), len(results), '' if not bad else ', failed: ' + ', '.join(r[1] for r in sorted(bad))))
sys.exit(1 if bad else 0)
