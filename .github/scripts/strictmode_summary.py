#!/usr/bin/env python3
"""Summarise StrictMode violations from logcat dumps (log-only penalty).

Usage: strictmode_summary.py <logcat file> [<logcat file> ...]
Groups by violation type and the first app frame, counts repeats (the same
dump may be read twice), prints the most frequent first with a short stack.
"""
import re, sys
from collections import OrderedDict

APP = 'net.sourceforge.servestream'
records = OrderedDict()
cur = None

def flush():
    global cur
    if not cur:
        return
    frames = cur['frames']
    app_frames = [f for f in frames if APP in f and 'AuditTestRunner' not in f
                  and '.test.' not in f and 'Test.' not in f]
    first = app_frames[0] if app_frames else (frames[0] if frames else '?')
    key = (cur['kind'], first)
    r = records.setdefault(key, {'count': 0, 'msg': cur['msg'], 'frames': frames[:8]})
    r['count'] += 1
    cur = None

line_re = re.compile(r'StrictMode[^:]*:\s?(.*)$')
for path in sys.argv[1:]:
    try:
        lines = open(path, errors='replace').read().splitlines()
    except OSError:
        continue
    for line in lines:
        m = line_re.search(line)
        if not m:
            continue
        text = m.group(1).strip()
        if 'policy violation' in text:
            flush()
            km = re.search(r'android\.os\.strictmode\.(\w+)', text)
            kind = km.group(1) if km else text.split(':')[-1].strip()[:80]
            cur = {'kind': kind, 'msg': text[:200], 'frames': []}
        elif cur is not None and text.startswith('at '):
            cur['frames'].append(text[3:])
        elif cur is not None and text and not text.startswith('at ') and cur['frames']:
            # message continuation after the stack (e.g. "Caused by"), keep going
            pass
flush()

if not records:
    print('STRICTMODE: no violations logged')
    sys.exit(0)
total = sum(r['count'] for r in records.values())
print('STRICTMODE: %d distinct violation(s), %d log entries' % (len(records), total))
for (kind, first), r in sorted(records.items(), key=lambda kv: -kv[1]['count']):
    print('--- %s  x%d  at %s' % (kind, r['count'], first))
    for f in r['frames'][:6]:
        print('      ' + f)
