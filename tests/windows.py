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
        """Silences between sounds: [(second, length)]"""
        still = np.abs(self.pcm).max(axis=1) < 1e-7
        d = np.flatnonzero(np.diff(np.r_[0, still.astype(np.int8), 0])).reshape(-1, 2)
        return [(round(float(a) / self.rate, 2), round(float(b - a) / self.rate, 3)) for a, b in d if a > 0 and b < len(still) and b - a >= least * self.rate]


def reference(name, rate, known={}):
    """What a decoder makes of what the test station sends."""
    if (name, rate) not in known:
        import imageio_ffmpeg
        out = os.path.join(tempfile.gettempdir(), 'ref-%s-%d.f32' % (os.path.basename(name), rate))
        subprocess.run([imageio_ffmpeg.get_ffmpeg_exe(), '-v', 'error', '-y', '-i', os.path.join(ROOT, 'media', name), '-ac', '2', '-ar', str(rate), '-f', 'f32le', out], check=True)
        known[name, rate] = out
    return known[name, rate]


def compare(l, name):
    """The last line of compare.py as numbers. Windows may turn the sound down a little on the way: that is taken out first."""
    ref = reference(name, l.rate)
    b = np.fromfile(ref, np.float32).reshape(-1, 2)
    first = int(np.argmax(np.abs(l.pcm).max(axis=1) > 1e-3)) if len(l.pcm) else 0
    gain = 1.0
    if len(l.pcm) > first + l.rate * 5:
        piece = l.pcm[first + l.rate * 3:first + l.rate * 3 + l.rate // 2, 0].astype(np.float64); n = 1 << int(np.ceil(np.log2(len(b) + len(piece))))
        c = np.fft.irfft(np.fft.rfft(b[:, 0], n) * np.conj(np.fft.rfft(piece, n)), n)[:len(b) - len(piece)]
        k = int(np.argmax(np.abs(c))); y = b[k:k + len(piece), 0].astype(np.float64)
        if (y ** 2).sum() > 0:
            gain = float((piece * y).sum() / (y ** 2).sum())
            print('    gain %.5f, differs by %.6f at most then' % (gain, float(np.abs(piece - gain * y).max())))
    if 0.05 < gain < 20 and abs(gain - 1) > 1e-4:
        (l.pcm / gain).astype(np.float32).tofile(l.file)
    r = subprocess.run([sys.executable, '-I', os.path.join(HERE, 'compare.py'), l.file, ref, str(l.rate)], capture_output=True, text=True)
    print('    ' + r.stdout.strip().replace('\n', '\n    ') + r.stderr[-500:])
    last = r.stdout.strip().split('\n')[-1]
    return {k: float(v) for k, v in re.findall(r'(\w+)=([-\d.]+)', last)}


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
            l = Listen(target, 30)
            app.address(OWN + '/api/ts'); t = app.wait(r' playing$', 15); l.end()
        r = compare(l, 'full.aac')
        check('%s HLS' % target, t is not None and r.get('sound', 0) > 20 and r['missing'] == r['twice'] == r['unknown'] == 0 and not l.holes(), 'silences %s' % l.holes()[:5])

        with Station():
            app.mark(); l = Listen(target, 45)
            app.address(OWN + '/ice/full.mp3'); t = app.wait(r' playing$', 15)
            time.sleep(14); app.key(LEFT); time.sleep(5); app.key(END); time.sleep(5); app.key(SPACE); time.sleep(4); app.key(SPACE); time.sleep(5); l.end()
        r = compare(l, 'full.mp3')
        check('%s MP3: back 10 s, to the present, pause' % target, t is not None and abs(r.get('twice', 0) - 10) < 1 and r['unknown'] == 0 and 3 < r['silence'] < 5, '')
        check('%s no silence while it plays' % target, all(b > 3 or b < 0.06 for a, b in l.holes()), str(l.holes()))

        with Station():
            app.mark(); app.address(OWN + '/ice/full.mp3'); app.wait(r' playing$', 15)
            l = Listen(target, 40); time.sleep(5); ctl('down=12&drop=1'); l.end()
        r = compare(l, 'full.mp3')
        check('%s cut for 12 s, goes on by itself' % target, bool(re.search(r'reconnecting[\s\S]*playing', app.since())) and r.get('sound', 0) > 20 and l.loudness() > -60, 'longest silence %.1f s' % r.get('silence', -1))
        app.picture(target + '-3')

        for how in ('device', 'service'):
            with Station():
                app.mark(); app.address(OWN + '/ice/full.mp3'); app.wait(r' playing$', 15); time.sleep(3)
                app.mark(); card(how, False)
                t = app.wait(r'the sound device is gone|another sound device', 10); print(app.since())
                check('%s the sound card is taken away (%s)' % (target, how), t is not None and app.p.poll() is None)
                time.sleep(3); app.picture('%s-%s' % (target, how)); app.mark(); card(how, True)
                t = app.wait(r'sound device: ', 30)
                time.sleep(2); l = Listen(target, 5); l.end()
                check('%s the sound card comes back (%s)' % (target, how), t is not None and l.loudness() > -60, 'after %s s, %.0f dB' % (t, l.loudness()))
    finally:
        code = app.close(); print(app.text())
        check('%s closes again' % target, code == 0 and 'CRASH' not in app.text(), 'exit %s' % code)


def card(how, on):
    """The driver of the sound card is stopped and started, or the part of Windows that all sound goes through."""
    if how == 'device':
        s = "Get-PnpDevice -Class MEDIA | Where-Object FriendlyName -like '*CABLE*' | ForEach-Object { pnputil /%s-device $_.InstanceId }" % ('enable' if on else 'disable')
    else:
        s = 'Start-Service Audiosrv' if on else 'Stop-Service Audiosrv -Force'
    r = subprocess.run(['powershell', '-NoProfile', '-Command', s], capture_output=True, text=True, errors='replace')
    print('   ', s, '|', ' '.join(r.stdout.split())[:300], ' '.join(r.stderr.split())[:300])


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
