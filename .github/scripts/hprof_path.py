#!/usr/bin/env python3
"""Shortest path from a GC root to every live instance of a class in an
Android .hprof heap dump (weak, soft and phantom referents are not followed).
usage: hprof_path.py <file.hprof> <fully.qualified.ClassName> [...]
Exit status 1 when any instance is reachable through strong references."""
import struct, sys
from collections import deque

data = open(sys.argv[1], 'rb').read()
target_names = set(sys.argv[2:])
p = data.index(b'\0') + 1
ID = struct.unpack('>I', data[p:p + 4])[0]; p += 12
fmt_id = '>I' if ID == 4 else '>Q'
def rid(o): return struct.unpack(fmt_id, data[o:o + ID])[0]
SIZE = {2: ID, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}

strings, class_name = {}, {}
classes = {}      # class id -> (super id, [(name id, type)], [(name id, type, value)])
inst = {}         # obj id -> (class id, offset, length)
objarr = {}       # obj id -> (offset, count, array class id)
roots = {}        # obj id -> root kind
ROOT_KIND = {0xFF: 'unknown', 0x01: 'JNI global', 0x02: 'JNI local', 0x03: 'Java frame', 0x04: 'native stack',
             0x05: 'sticky class', 0x06: 'thread block', 0x07: 'monitor', 0x08: 'thread', 0x89: 'interned string',
             0x8A: 'finalizing', 0x8B: 'debugger', 0x8C: 'reference cleanup', 0x8D: 'VM internal', 0x8E: 'JNI monitor'}
ROOT_EXTRA = {0xFF: 0, 0x01: ID, 0x02: 8, 0x03: 8, 0x04: 4, 0x05: 0, 0x06: 4, 0x07: 0, 0x08: 8, 0x89: 0,
              0x8A: 0, 0x8B: 0, 0x8C: 0, 0x8D: 0, 0x8E: 8, 0x90: 0}
n = len(data)
while p < n:
    tag = data[p]; length = struct.unpack('>I', data[p + 5:p + 9])[0]; body = p + 9; end = body + length; p = end
    if tag == 0x01:
        strings[rid(body)] = data[body + ID:end].decode('utf-8', 'replace')
    elif tag == 0x02:
        class_name[rid(body + 4)] = rid(body + 8 + ID)
    elif tag in (0x0C, 0x1C):
        q = body
        while q < end:
            st = data[q]; q += 1
            if st in ROOT_EXTRA:
                o = rid(q); q += ID + ROOT_EXTRA[st]
                if st != 0x90:
                    roots.setdefault(o, ROOT_KIND.get(st, hex(st)))
            elif st == 0x20:
                cid = rid(q); sup = rid(q + 4 + ID); q += 4 + 7 * ID + 4
                cp = struct.unpack('>H', data[q:q + 2])[0]; q += 2
                for _ in range(cp):
                    t = data[q + 2]; q += 3 + SIZE[t]
                ns = struct.unpack('>H', data[q:q + 2])[0]; q += 2
                statics = []
                for _ in range(ns):
                    nm = rid(q); t = data[q + ID]; v = rid(q + ID + 1) if t == 2 else None
                    statics.append((nm, t, v)); q += ID + 1 + SIZE[t]
                ni = struct.unpack('>H', data[q:q + 2])[0]; q += 2
                fields = []
                for _ in range(ni):
                    fields.append((rid(q), data[q + ID])); q += ID + 1
                classes[cid] = (sup, fields, statics)
            elif st == 0x21:
                o = rid(q); c = rid(q + 4 + ID); nb = struct.unpack('>I', data[q + 4 + 2 * ID:q + 8 + 2 * ID])[0]
                inst[o] = (c, q + 8 + 2 * ID, nb); q += 8 + 2 * ID + nb
            elif st == 0x22:
                o = rid(q); cnt = struct.unpack('>I', data[q + 4 + ID:q + 8 + ID])[0]; ac = rid(q + 8 + ID)
                objarr[o] = (q + 8 + 2 * ID, cnt, ac); q += 8 + 2 * ID + cnt * ID
            elif st == 0x23:
                cnt = struct.unpack('>I', data[q + 4 + ID:q + 8 + ID])[0]; t = data[q + 8 + ID]
                q += 9 + ID + cnt * SIZE[t]
            elif st == 0xC3:
                q += ID + 9
            elif st == 0xFE:
                q += 4 + ID
            else:
                sys.exit('unknown heap sub-record 0x%x at %d' % (st, q))

def cname(c): return strings.get(class_name.get(c), '?%x' % c)
ref_class = [c for c in classes if cname(c) == 'java.lang.ref.Reference']
targets = [o for o, (c, _, _) in inst.items() if cname(c) in target_names]
print('HPROF: %d instances, %d classes, %d roots; %d instance(s) of the %d screen classes in the heap'
      % (len(inst), len(classes), len(roots), len(targets), len(target_names)))
if not targets:
    sys.exit(0)

def edges(o):
    if o in inst:
        c, off, _ = inst[o]
        cc = c
        while cc in classes:
            sup, fields, _ = classes[cc]
            for nm, t in fields:
                if t == 2:
                    v = rid(off)
                    fname = strings.get(nm, '?')
                    if v and not (fname == 'referent' and cc in ref_class):
                        yield v, cname(cc).split('.')[-1] + '.' + fname
                off += SIZE[t]
            cc = sup
    elif o in objarr:
        off, cnt, ac = objarr[o]
        for i in range(cnt):
            v = rid(off + i * ID)
            if v:
                yield v, '[%d]' % i
    if o in classes:
        for nm, t, v in classes[o][2]:
            if t == 2 and v:
                yield v, 'static ' + cname(o).split('.')[-1] + '.' + strings.get(nm, '?')

def label(o):
    if o in inst: return cname(inst[o][0])
    if o in objarr: return cname(objarr[o][2]) if objarr[o][2] in class_name else 'Object[]'
    if o in classes: return 'class ' + cname(o)
    return '?'

prev = {}
queue = deque()
for r in roots:
    prev[r] = None; queue.append(r)
want = set(targets); found = []
while queue and want:
    o = queue.popleft()
    if o in want:
        found.append(o); want.discard(o)
    for v, via in edges(o):
        if v not in prev:
            prev[v] = (o, via); queue.append(v)
for t in found:
    chain = []; o = t
    while prev[o] is not None:
        par, via = prev[o]; chain.append((par, via)); o = par
    chain.reverse()
    print('PATH to %s @%x (root: %s %s)' % (label(t), t, roots.get(o), label(o)))
    for par, via in chain:
        print('    %s  --%s-->' % (label(par), via))
    print('    %s' % label(t))
for t in want:
    print('no strong path to %s @%x: not held by anything (only weakly/softly reachable or awaiting collection)' % (label(t), t))
sys.exit(1 if found else 0)
