#!/bin/bash
# Static audit run in CI (build job, workflow input "audit"): Android Lint with
# every check on, unit tests, dependency tree, OSV advisories, APK inspection.
set -uo pipefail
PKG=${1:?package}
echo "===== AUDIT: lint (all checks, translations included)"
# translations are checked here even though the normal build leaves them out
sed -i "s/disable 'MissingTranslation', 'ExtraTranslation'/xmlReport true/" app/build.gradle
gradle :app:lintDebug --continue -q > /tmp/lint-run.log 2>&1 || true
tail -5 /tmp/lint-run.log
python3 - <<'PY'
import glob, collections, xml.etree.ElementTree as ET
files = glob.glob('app/build/reports/lint-results-debug.xml') or glob.glob('app/build/**/lint-results*.xml', recursive=True)
if not files:
    print('LINT: no report found'); raise SystemExit
root = ET.parse(files[0]).getroot()
by = collections.OrderedDict()
for issue in root.iter('issue'):
    key = (issue.get('severity'), issue.get('category'), issue.get('id'))
    loc = issue.find('location')
    where = ''
    if loc is not None:
        f = loc.get('file', '').split('/app/src/main/')[-1].split('/drag-sort-listview/')[-1]
        where = '%s:%s' % (f, loc.get('line', ''))
    by.setdefault(key, []).append((where, issue.get('message', '')))
order = {'Fatal': 0, 'Error': 1, 'Warning': 2, 'Information': 3}
total = sum(len(v) for v in by.values())
print('LINT: %d issues, %d kinds' % (total, len(by)))
for (sev, cat, iid), items in sorted(by.items(), key=lambda kv: (order.get(kv[0][0], 9), kv[0][1], -len(kv[1]))):
    print('LINTKIND %s | %s | %s | %d' % (sev, cat, iid, len(items)))
for (sev, cat, iid), items in sorted(by.items(), key=lambda kv: (order.get(kv[0][0], 9), kv[0][1], -len(kv[1]))):
    print('--- %s %s %s (%d)' % (sev, cat, iid, len(items)))
    cap = 400 if iid in ('UnusedResources', 'MissingTranslation', 'UnsafeIntentLaunch', 'TrustAllX509TrustManager') else 25
    for where, msg in items[:cap]:
        print('    %s  %s' % (where, msg[:220]))
    if len(items) > cap:
        print('    ... %d more' % (len(items) - cap))
PY
git checkout -- app/build.gradle

echo "===== AUDIT: dependencies"
gradle :app:dependencies --configuration debugRuntimeClasspath -q > /tmp/deps.txt 2>&1 || true
grep -E '^[+\\| ]' /tmp/deps.txt | sed 's/[|+\\ -]*//' | sort -u | head -120
echo "===== AUDIT: OSV advisories"
python3 .github/scripts/osv_check.py /tmp/deps.txt || echo "OSV lookup failed"

echo "===== AUDIT: APK"
APK=$(find app/build/outputs/apk/debug -name '*.apk' | head -1)
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
ls -l "$APK"
"$BT/aapt2" dump badging "$APK" | grep -E "^package|sdkVersion|targetSdkVersion|application-debuggable|uses-permission|native-code" || true
"$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK" > /tmp/manifest-tree.txt 2>&1
echo "manifest: debuggable=$(grep -c 'android:debuggable' /tmp/manifest-tree.txt) allowBackup=$(grep -A0 'android:allowBackup' /tmp/manifest-tree.txt | grep -o '=[^ ]*' | head -1) cleartext=$(grep 'usesCleartextTraffic' /tmp/manifest-tree.txt | grep -o '=[^ ]*' | head -1)"
echo "exported components:"
python3 - <<'PY'
import re
lines = open('/tmp/manifest-tree.txt').read().splitlines()
cur = None
comps = []
for l in lines:
    m = re.match(r'\s*E: (activity|activity-alias|service|receiver|provider) ', l)
    if m:
        cur = {'kind': m.group(1), 'name': '', 'exported': None, 'perm': '', 'filters': 0}
        comps.append(cur)
        continue
    if cur is None:
        continue
    if re.match(r'\s*E: intent-filter', l):
        cur['filters'] += 1
    m = re.search(r'A: android:name\(0x01010003\)="([^"]+)"', l)
    if m and not cur['name']:
        cur['name'] = m.group(1)
    m = re.search(r'A: android:exported\(0x01010010\)=\(type 0x12\)0x(\w+)', l)
    if m:
        cur['exported'] = m.group(1) != '0'
    m = re.search(r'A: android:permission\(0x01010006\)="([^"]+)"', l)
    if m:
        cur['perm'] = m.group(1)
for c in comps:
    exp = c['exported'] if c['exported'] is not None else c['filters'] > 0
    if exp:
        print('  %-14s %s%s' % (c['kind'], c['name'], ('  (permission ' + c['perm'] + ')') if c['perm'] else ''))
PY
"$BT/apksigner" verify --print-certs "$APK" | head -6
echo "size by folder (bytes):"
unzip -l "$APK" | awk 'NR>3 && NF>=4 {split($4,p,"/"); d=(p[2]!="" ? p[1]"/"p[2] : p[1]); s[d]+=$1} END {for (k in s) printf "%10d %s\n", s[k], k}' | sort -rn | head -14

echo "===== AUDIT: native libraries in the APK"
rm -rf /tmp/apklib && mkdir -p /tmp/apklib && unzip -q -o "$APK" 'lib/*' -d /tmp/apklib
for abi in /tmp/apklib/lib/*; do
  echo "  $(basename $abi): $(ls $abi | tr '\n' ' ')"
done
A64=/tmp/apklib/lib/arm64-v8a
for f in "$A64"/*.so; do
  v=$(strings "$f" | grep -m1 -E '^OpenSSL [0-9]+\.[0-9]+\.[0-9]+ |^Lavf[0-9]|^Lavc[0-9]|^Lavu[0-9]|^Lsws[0-9]|^Lswr[0-9]' || true)
  [ -n "$v" ] && echo "  $(basename $f): $v"
done
grep -hE '^(FFMPEG|OPENSSL)_VERSION=' app/src/main/ffmpeg/build_ffmpeg_modern.sh
echo "===== AUDIT: jar API use (Android 5-6 have no java.util.function / stream)"
for j in $(find ~/.gradle/caches -name 'jsoup-*.jar' 2>/dev/null | sort -u | head -3); do
  rm -rf /tmp/jarx && mkdir -p /tmp/jarx && unzip -q -o "$j" -d /tmp/jarx
  echo "  $(basename $j): $(grep -rl 'java/util/function\|java/util/stream' /tmp/jarx --include=*.class | wc -l) classes reference java.util.function/stream"
done
echo "===== AUDIT: end"
