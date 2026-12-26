#!/usr/bin/env python3
"""Cuts a broadcast again and again and checks that nothing of it is lost or heard twice.

    breaks.py <play program> <media> <folder> <path> <reference> [seconds] [how many at once]"""
import os, random, re, shlex, subprocess, sys, threading, time
PLAY, MEDIA, OUT, PATH, REF = shlex.split(sys.argv[1]), sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5]
SECS, N = int(sys.argv[6]) if len(sys.argv) > 6 else 60, int(sys.argv[7]) if len(sys.argv) > 7 else 4
HERE = os.path.dirname(os.path.abspath(__file__)); os.makedirs(OUT, exist_ok=True); bad = 0
def one(k):
    global bad
    port = 9600 + k + 20 * (hash(PATH) % 50); base = '%s/%s-%d' % (OUT, PATH.replace('/', '-'), k)
    s = subprocess.Popen([sys.executable, HERE + '/station.py', str(port), MEDIA, base + '.station'], stderr=subprocess.DEVNULL); time.sleep(1.2)
    stop = []
    def cut():
        time.sleep(3)
        while not stop:
            subprocess.run(['curl', '-s', 'http://127.0.0.1:%d/ctl?drop=1' % port], stdout=subprocess.DEVNULL); time.sleep(random.uniform(1.0, 3.0))
    threading.Thread(target=cut, daemon=True).start()
    r = subprocess.run(PLAY + ['http://127.0.0.1:%d/%s' % (port, PATH), str(SECS), base + '.f32'], stdout=subprocess.PIPE, stderr=subprocess.STDOUT); stop.append(1); s.kill()
    text = r.stdout.decode('utf-8', 'replace'); c = subprocess.run([sys.executable, HERE + '/compare.py', base + '.f32', '%s/ref-%s.f32' % (MEDIA, REF)], stdout=subprocess.PIPE).stdout.decode()
    open(base + '.txt', 'w').write(text + '\n' + c); os.remove(base + '.f32'); res = c.strip().split('\n')[-1]
    ok = 'stretches=1 ' in res and 'missing=0.00 twice=0.00' in res and r.returncode == 0 and 'Sanitizer' not in text; bad += not ok
    print('ok  ' if ok else 'FAIL', PATH, len(re.findall('connection over', text)) - 1, 'breaks', res, flush=True)
t = [threading.Thread(target=one, args=(k,)) for k in range(N)]
for x in t: x.start()
for x in t: x.join()
sys.exit(bad > 0)
