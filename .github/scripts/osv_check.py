#!/usr/bin/env python3
"""Look up known vulnerabilities (OSV.dev) for the app's Java libraries.

Reads a Gradle `dependencies` report (resolved versions) and the jars in
app/libs, asks api.osv.dev, prints one line per library and every advisory
that affects the resolved version.
"""
import json, os, re, sys, urllib.request

report = open(sys.argv[1], errors='replace').read() if len(sys.argv) > 1 else ''
coords = {}
for line in report.splitlines():
    m = re.search(r'([\w.\-]+):([\w.\-]+):([\w.\-]+)(?: -> ([\w.\-]+))?', line)
    if not m or line.strip().startswith('('):
        continue
    g, a, v, resolved = m.groups()
    if '.' not in g:
        continue
    coords[(g, a)] = resolved or v
# local jars: name-version.jar, mapped to their Maven coordinates
JARS = {'jsoup': ('org.jsoup', 'jsoup'), 'jplaylistparser': ('net.sourceforge.jplaylistparser', 'jplaylistparser')}
for f in os.listdir('app/libs') if os.path.isdir('app/libs') else []:
    m = re.match(r'([a-z]+)-([\d.]+)\.jar$', f)
    if m and m.group(1) in JARS:
        coords[JARS[m.group(1)]] = m.group(2)

items = sorted(coords.items())
queries = [{'package': {'ecosystem': 'Maven', 'name': '%s:%s' % ga}, 'version': v} for ga, v in items]
results = []
for i in range(0, len(queries), 100):
    req = urllib.request.Request('https://api.osv.dev/v1/querybatch',
                                 data=json.dumps({'queries': queries[i:i + 100]}).encode(),
                                 headers={'Content-Type': 'application/json'})
    with urllib.request.urlopen(req, timeout=60) as r:
        results += json.load(r).get('results', [])

def detail(vid):
    try:
        with urllib.request.urlopen('https://api.osv.dev/v1/vulns/' + vid, timeout=30) as r:
            d = json.load(r)
        sev = ''
        for s in d.get('severity', []) or []:
            sev = s.get('score', '')
        ds = (d.get('database_specific') or {}).get('severity', '')
        aliases = ','.join(a for a in d.get('aliases', []) if a.startswith('CVE'))
        fixed = set()
        for aff in d.get('affected', []):
            for rng in aff.get('ranges', []):
                for ev in rng.get('events', []):
                    if 'fixed' in ev:
                        fixed.add(ev['fixed'])
        return '%s %s %s fixed in %s: %s' % (vid, aliases, ds or sev[:40], ','.join(sorted(fixed)) or '?',
                                            (d.get('summary') or '')[:120])
    except Exception as e:
        return '%s (details unavailable: %s)' % (vid, e)

vulnerable = 0
print('OSV: %d libraries checked' % len(items))
for (ga, v), res in zip(items, results):
    vulns = res.get('vulns') or []
    tag = 'VULNERABLE' if vulns else 'ok'
    print('  %-10s %s:%s %s' % (tag, ga[0], ga[1], v))
    for vu in vulns:
        vulnerable += 1
        print('      ' + detail(vu['id']))
print('OSV: %d advisories affect the resolved versions' % vulnerable)
