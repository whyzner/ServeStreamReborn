#!/usr/bin/env python3
"""On a real Windows with a sound card (one that does not exist will do, as VB-CABLE): opens the program, plays
real stations and the test station, listens to what the sound card is given, and breaks things.

    windows.py <folder> [x86_64|i686 ...]
    windows.py <folder> nocard              only what the program does on a PC without a sound card

<folder> holds what was built on Linux: app-<target>, tests-<target> and media. Needs numpy, pillow and
imageio-ffmpeg. Pictures of the window are printed as text between SHOT lines, for want of a place to keep them."""
import base64
import ctypes
import io
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.request
from ctypes import wintypes

import numpy as np
from PIL import ImageGrab

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(sys.argv[1])
TARGETS = sys.argv[2:] or ['x86_64', 'i686']
STATIONS = ['SBS 파워FM', 'SBS 러브FM', 'MBC FM4U', 'KBS 클래식FM', 'EBS FM', 'CBS 표준FM', '라디오 서울']
OWN = 'http://127.0.0.1:9800'
u = ctypes.WinDLL('user32', use_last_error=True)
u.FindWindowExW.restype = u.SetFocus.restype = wintypes.HWND
u.FindWindowExW.argtypes = [wintypes.HWND, wintypes.HWND, wintypes.LPCWSTR, wintypes.LPCWSTR]
u.PostMessageW.argtypes = u.SendMessageW.argtypes = [wintypes.HWND, wintypes.UINT, wintypes.WPARAM, wintypes.LPARAM]
u.SetProcessDPIAware()
k = ctypes.WinDLL('kernel32')
k.SetErrorMode(0x8003)      # a program that cannot start says so with its exit code, not with a window that waits
bad = []
# this PC has the tools of programmers: what lies about in their folders must not make up for what we forgot
CLEAN = dict(os.environ, PATH=';'.join([os.path.join(os.environ['SystemRoot'], 'System32'), os.environ['SystemRoot']]))


def check(name, ok, detail=''):
    print('%s %s%s' % ('PASS' if ok else 'FAIL', name, ': ' + detail if detail else ''), flush=True)
    if not ok:
        bad.append(name)
    return ok


def picture(name, box=None):
    try:
        p = ImageGrab.grab(box, all_screens=True)
        b = io.BytesIO(); p.convert('RGB').quantize(128).save(b, 'PNG', optimize=True)
    except Exception as e:
        return print('no picture of %s: %s' % (name, e))
    t = base64.b64encode(b.getvalue()).decode()
    print('=====SHOT %s BEGIN=====' % name)
    for i in range(0, len(t), 3000):
        print(t[i:i + 3000])
    print('=====SHOT %s END=====' % name, flush=True)


class App:
    """The program, and what a listener does with it."""

    def __init__(self, target, data=None, args=()):
        self.data = data or tempfile.mkdtemp(prefix='ss-')
        self.seen = len(self.text())
        t = time.time()
        self.p = subprocess.Popen([os.path.join(ROOT, 'app-' + target, 'ServeStream.exe'), '--data', self.data, *args], env=CLEAN)
        self.h = None
        while time.time() < t + 20 and not self.h and self.p.poll() is None:
            time.sleep(0.05); self.h = self.window()
        self.took = time.time() - t

    def window(self):
        h = None
        while True:
            h = u.FindWindowExW(None, h, 'ServeStream', None)
            if not h:
                return None
            pid = wintypes.DWORD(); u.GetWindowThreadProcessId(h, ctypes.byref(pid))
            if pid.value == self.p.pid and u.IsWindowVisible(h):
                return h

    def text(self):
        try:
            return open(os.path.join(self.data, 'ServeStream.log'), encoding='utf-8', errors='replace').read()
        except OSError:
            return ''

    def mark(self):
        self.seen = len(self.text())

    def since(self):
        return self.text()[self.seen:]

    def wait(self, what, seconds):
        """Until the log says so, from the last mark on: how long that took, or None."""
        t = time.time()
        while time.time() < t + seconds and self.p.poll() is None:
            if re.search(what, self.since(), re.M):
                return time.time() - t
            time.sleep(0.05)
        return None

    def key(self, code):
        u.PostMessageW(self.h, 0x100, code, 1); u.PostMessageW(self.h, 0x101, code, 1)

    def click(self, x, y):
        """In the units of the window, from its right or lower edge when less than nothing."""
        r = wintypes.RECT(); u.GetClientRect(self.h, ctypes.byref(r)); at = (y + r.bottom if y < 0 else y) << 16 | (x + r.right if x < 0 else x)
        u.PostMessageW(self.h, 0x200, 0, at); time.sleep(0.1); u.PostMessageW(self.h, 0x201, 1, at); time.sleep(0.1); u.PostMessageW(self.h, 0x202, 0, at); time.sleep(0.5)

    def address(self, a):
        field = u.FindWindowExW(self.h, None, 'Edit', None)
        text = ctypes.create_unicode_buffer(a)
        u.SendMessageW(field, 0x0C, 0, ctypes.cast(text, ctypes.c_void_p).value)
        u.PostMessageW(field, 0x100, 0x0D, 1)

    def picture(self, name):
        r = wintypes.RECT(); u.SetForegroundWindow(self.h); time.sleep(0.4); u.GetWindowRect(self.h, ctypes.byref(r))
        picture(name, (r.left, r.top, r.right, r.bottom))

    def costs(self, seconds=5):
        """What it takes of the PC while it plays."""
        class Memory(ctypes.Structure):
            _fields_ = [('cb', wintypes.DWORD), ('faults', wintypes.DWORD)] + [(n, ctypes.c_size_t) for n in ('peak', 'now', 'a', 'b', 'c', 'd', 'e', 'f', 'private')]

        def times():
            t = [wintypes.FILETIME() for _ in range(4)]
            k.GetProcessTimes(wintypes.HANDLE(int(self.p._handle)), *[ctypes.byref(x) for x in t])
            return sum((x.dwHighDateTime << 32) + x.dwLowDateTime for x in t[2:]) / 1e7

        a = times(); time.sleep(seconds); b = times()
        m = Memory(); m.cb = ctypes.sizeof(m); h = wintypes.HANDLE(int(self.p._handle)); n = wintypes.DWORD()
        k.K32GetProcessMemoryInfo(h, ctypes.byref(m), m.cb); k.GetProcessHandleCount(h, ctypes.byref(n))
        return 'CPU %.1f %% of one core, memory %.0f MB (%.0f MB of its own), %d handles, %d GDI, %d USER' % (
            (b - a) / seconds * 100, m.now / 1e6, m.private / 1e6, n.value, u.GetGuiResources(h, 0), u.GetGuiResources(h, 1))

    def close(self):
        u.PostMessageW(self.h, 0x10, 0, 0)
        try:
            return self.p.wait(15)
        except subprocess.TimeoutExpired:
            self.p.kill(); return 'did not close'


LEFT, UP, RIGHT, DOWN, END, SPACE = 0x25, 0x26, 0x27, 0x28, 0x23, 0x20


class Listen:
    """What the sound card is given, for so many seconds from now on. When somebody begins to listen the
    card falters for a moment, and gives what it had last: that is over before this returns."""
    WARM = 3

    def __init__(self, target, seconds):
        self.file = tempfile.mktemp('.f32')
        self.p = subprocess.Popen([os.path.join(ROOT, 'tests-' + target, 'listen.exe'), str(seconds + self.WARM), self.file], stdout=subprocess.PIPE, text=True, env=CLEAN)
        time.sleep(self.WARM)

    def end(self):
        said = self.p.communicate()[0].strip(); print('   ', said)
        m = re.search(r'(\d+) Hz', said); self.rate = int(m.group(1)) if m else 48000
        self.pcm = np.fromfile(self.file, np.float32).reshape(-1, 2) if os.path.exists(self.file) else np.zeros((0, 2), np.float32)
        self.pcm = self.pcm[self.WARM * self.rate:]; self.pcm.tofile(self.file)
        return self.pcm

    def loudness(self):
        return 20 * np.log10(np.sqrt(np.mean(self.pcm.astype(np.float64) ** 2)) + 1e-9) if len(self.pcm) else -180

    def holes(self, least=0.002):
        """Silences between sounds: [(second, length)]. In those that are not ours the tone of listen.exe is missing, too."""
        x = self.pcm.astype(np.float64); y = np.zeros_like(x)
        y[2:] = x[2:] - 2 * np.cos(2 * np.pi * 0.43) * x[1:-1] + x[:-2]     # everything but the tone
        still = np.abs(y).max(axis=1) < 1e-6
        d = np.flatnonzero(np.diff(np.r_[0, still.astype(np.int8), 0])).reshape(-1, 2); r = []
        for a, b in d:
            if a > 2 and b < len(still) and b - a >= least * self.rate:
                ms = self.rate // 1000
                level = lambda i: '%.0f' % (1000 * np.abs(y[i:i + ms]).max() / 3.8) if 0 <= i < len(y) else '-'
                tone = np.abs(x[a + 2:b]).max() if b > a + 2 else 0
                print('    %.3f s: %.0f ms of silence, %s. Before it, in thousandths and ms: %s, after it: %s' % (
                    a / self.rate, (b - a) / ms, 'and the PC played nothing at all' if tone < 1e-5 else 'ours alone',
                    ' '.join(level(a - k * ms) for k in range(10, 0, -1)), ' '.join(level(b + k * ms) for k in range(10))))
                r.append((round(float(a) / self.rate, 2), round(float(b - a) / self.rate, 3)))
        return r


def reference(name, rate, known={}):
    """What a decoder makes of what the test station sends."""
    if (name, rate) not in known:
        import imageio_ffmpeg
        out = os.path.join(tempfile.gettempdir(), 'ref-%s-%d.f32' % (os.path.basename(name), rate))
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), '-v', 'error', '-y', '-i', os.path.join(ROOT, 'media', name), '-ac', '2', '-ar', str(rate), '-f', 'f32le', out], check=True)
        known[name, rate] = out
    return known[name, rate]


def compare(l, name):
    """Which part of what was sent each twentieth of a second is. compare.py wants every sample to be the same, but
    here the sound went through Windows and the driver, which moves it by part of a sample: a filter of nine
    samples may lie between the two, and nothing else."""
    ref = np.fromfile(reference(name, l.rate), np.float32).reshape(-1, 2)[:, 0].astype(np.float64)
    x = l.pcm[:, 0].astype(np.float64); n = l.rate // 20
    size = 1 << int(np.ceil(np.log2(len(ref) + n))); f = np.fft.rfft(ref, size); power = np.concatenate([[0], np.cumsum(ref ** 2)])

    def fits(b, k):
        """How much of it is left over when it is taken for what was sent at k, and how loud it is then."""
        if k < 4 or k + n + 4 > len(ref):
            return 1.0, 0.0, 1.0
        y = np.lib.stride_tricks.sliding_window_view(ref[k - 4:k + n + 4], 9)
        w, *_ = np.linalg.lstsq(y, b, rcond=None); rest = b - y @ w
        return float(np.sqrt((rest ** 2).sum() / (b ** 2).sum())), float(w.sum()), float(np.abs(rest).max())

    def find(b):
        c = np.fft.irfft(f * np.conj(np.fft.rfft(b, size)), size)[:len(ref) - n]
        return int(np.argmax(c / np.sqrt(np.maximum(power[n:n + len(c)] - power[:len(c)], 1e-9))))

    r = dict(stretches=0, sound=0.0, missing=0.0, twice=0.0, silence=0.0, unknown=0.0)
    k = -1; begun = None; quiet = searched = 0; gains = []; most = 0.0      # k: what must come next
    for i in range(0, len(x) - n + 1, n):
        b = x[i:i + n]
        if np.abs(b).max() < 2e-3:  # (the quietest twentieth of what is sent is 0.06)
            quiet += 1; continue
        left, gain, peak = fits(b, k)
        if left > 0.05:
            searched += 1; now = k
            if searched < 60:
                k = find(b); left, gain, peak = fits(b, k)
            if left > 0.05:
                r['unknown'] += 0.05; print('    %6.2f s is nothing that was sent (%.3f left over)' % (i / l.rate, left))
                k = now + n if begun else -1; continue
            jump = (k - now) / l.rate if begun else 0
            print('    %6.2f s is %8.3f s%s' % (i / l.rate, k / l.rate, ', %.2f s of silence before, %+.3f s' % (quiet / 20, jump) if begun else ''))
            # (a twentieth that is half silent is not found, so that the place after a pause may be out by as much twice)
            r['stretches'] += abs(jump) > 0.11 or not begun; r['missing'] += max(jump, 0); r['twice'] += max(-jump, 0)
        elif quiet and begun:
            print('    %6.2f s goes on where it was after %.2f s of silence' % (i / l.rate, quiet / 20))
        if begun:
            r['silence'] = max(r['silence'], quiet / 20)
        begun = True; quiet = 0; k += n; gains.append(gain); most = max(most, peak); r['sound'] += 0.05
    print('    %.4f to %.4f times as loud as it was sent, differs by %.5f at most, %s' % (min(gains or [0]), max(gains or [0]), most, ' '.join('%s=%.2f' % v for v in r.items())))
    return r


def real(target):
    """The seven stations that the program knows."""
    app = App(target, args=('--play', '0'))
    if not check('%s opens' % target, bool(app.h), 'window after %.1f s, exit %s' % (app.took, app.p.poll())):
        return print(app.text())
    app.seen = 0; played = 0
    for i, name in enumerate(STATIONS):
        t = app.wait(r' playing$', 30)
        if t is None:
            check('%s %s' % (target, name), False, 'not after 30 s\n' + app.since()); app.mark(); app.key(DOWN); continue
        if i == 0:
            app.picture(target + '-1')
        l = Listen(target, 8); l.end(); holes = l.holes()
        plays = re.search(r'  plays \S+ (.*)', app.since())
        ok = l.loudness() > -60 and not re.search(r'ran out of sound|ran dry|CRASH', app.since())
        played += check('%s %s' % (target, name), ok, 'after %.1f s, %s, %.0f dB, silences %s' % (t, plays.group(1) if plays else '?', l.loudness(), holes[:6]))
        if i in (0, len(STATIONS) - 1):
            print('    ' + app.costs())
        app.mark()
        if i < len(STATIONS) - 1:
            app.key(DOWN)
    app.picture(target + '-2')
    app.click(100, -85); app.click(-70, 23); app.picture(target + '-dark'); app.click(-70, 23)
    check('%s closes' % target, app.close() == 0, 'exit %s' % app.p.returncode)
    print(app.text())


def silent():
    app = App('x86_64', args=('--play', '0'))
    app.seen = 0
    t = app.wait(r' playing \(no sound device\)$', 40)
    app.picture('nocard')
    check('a PC without a sound card', t is not None and app.close() == 0, 'after %s s' % t); print(app.text())


def ctl(what):
    urllib.request.urlopen(OWN + '/ctl?' + what, timeout=5).read()


class Station:
    """The test station, for one test: it has nothing left to send after five minutes."""

    def __enter__(self):
        self.p = subprocess.Popen([sys.executable, '-I', os.path.join(HERE, 'station.py'), '9800', os.path.join(ROOT, 'media'), os.path.join(tempfile.gettempdir(), 'station.log')])
        time.sleep(2)

    def __exit__(self, *_):
        self.p.kill(); self.p.wait()


def faults(target):
    """The test station: every sample is known, so nothing can hide."""
    app = App(target)
    if not app.h:
        return check('%s opens again' % target, False, 'exit %s' % app.p.poll())
    try:
        with Station():
            l = Listen(target, 120)
            app.address(OWN + '/api/ts'); t = app.wait(r' playing$', 15); l.end()
        r = compare(l, 'full.aac'); holes = l.holes()
        check('%s HLS for two minutes' % target, t is not None and r['sound'] > 115 and r['stretches'] == 1 and r['missing'] < 0.02 and r['unknown'] < 0.17 + 0.1 * len(holes),
              'silences %s, %s' % (holes, ' '.join('%s=%.2f' % v for v in r.items())))

        with Station():
            app.mark(); l = Listen(target, 45)
            app.address(OWN + '/ice/full.mp3'); t = app.wait(r' playing$', 15)
            time.sleep(14); app.key(LEFT); time.sleep(5); app.key(END); time.sleep(5); app.key(SPACE); time.sleep(4); app.key(SPACE); time.sleep(5); l.end()
        r = compare(l, 'full.mp3')
        check('%s MP3: back 10 s, to the present, pause' % target, t is not None and abs(r['twice'] - 10) < 0.5 and abs(r['missing'] - 10) < 0.5 and r['stretches'] == 3 and r['unknown'] < 0.7 and 3 < r['silence'] < 5,
              ' '.join('%s=%.2f' % v for v in r.items()))
        holes = l.holes(); check('%s no silence while it plays' % target, all(b > 3 or b < 0.06 for a, b in holes), str(holes))

        with Station():
            app.mark(); app.address(OWN + '/ice/full.mp3'); app.wait(r' playing$', 15)
            l = Listen(target, 40); time.sleep(5); ctl('down=12&drop=1'); l.end()
        r = compare(l, 'full.mp3')
        check('%s cut for 12 s, goes on by itself' % target, bool(re.search(r'reconnecting[\s\S]*playing', app.since())) and r['sound'] > 20, 'longest silence %.1f s' % r['silence'])
        app.picture(target + '-3')

        for how in ('device', 'service', 'rate'):
            with Station():
                app.mark(); app.address(OWN + '/ice/full.mp3'); app.wait(r' playing$', 15); time.sleep(3)
                app.mark(); card(how, False)
                t = app.wait(r'the sound device is gone|another sound device|sound device: ', 10); print(app.since())
                check('%s the sound card is taken away (%s)' % (target, how), t is not None and app.p.poll() is None)
                time.sleep(3); app.picture('%s-%s' % (target, how)); app.mark(); card(how, True)
                t = app.wait(r'sound device: ', 30)
                time.sleep(2); l = Listen(target, 5); l.end()
                check('%s the sound card comes back (%s)' % (target, how), t is not None and l.loudness() > -60, 'after %s s, %.0f dB' % (t, l.loudness()))
    finally:
        code = app.close(); print(app.text())
        check('%s closes again' % target, code == 0 and 'CRASH' not in app.text(), 'exit %s' % code)


def card(how, on, known={}):
    """device: the sound card is switched off in the sound settings, for a program that plays the same as when it is
    unplugged. service: the part of Windows is stopped that all sound goes through. rate: the card is set to another rate."""
    if how == 'service':
        c = ['powershell', '-NoProfile', '-Command', 'Start-Service Audiosrv' if on else 'Stop-Service Audiosrv -Force']
    else:
        c = [os.path.join(ROOT, 'tests-x86_64', 'listen.exe'), how] + ([known[how]] if on else [])
    r = subprocess.run(c, capture_output=True, text=True, errors='replace')
    known[how] = r.stdout.strip().split(' ')[-1]
    print('   ', ' '.join(c[-2:]), '|', ' '.join(r.stdout.split())[:300], ' '.join(r.stderr.split())[:300])


if TARGETS == ['nocard']:
    silent(); sys.exit(bool(bad))
picture('desktop')
for target in TARGETS:
    r = subprocess.run([os.path.join(ROOT, 'tests-' + target, 'unit.exe')], capture_output=True, text=True, errors='replace')
    check('%s unit' % target, r.returncode == 0, r.stdout.strip().split('\n')[-1])
    real(target)
    faults(target)
r = subprocess.run(['powershell', '-NoProfile', '-Command', "Get-WinEvent -FilterHashtable @{LogName='Application'; Level=2; StartTime=(Get-Date).AddMinutes(-30)} -ErrorAction SilentlyContinue | Where-Object Message -like '*ServeStream*' | Format-List TimeCreated, Message"], capture_output=True, text=True, errors='replace')
check('Windows knows of no crash', not r.stdout.strip(), r.stdout.strip()[:1500])
print('\n%s' % ('ALL PASSED' if not bad else 'FAILED: ' + '; '.join(bad)))
sys.exit(bool(bad))
