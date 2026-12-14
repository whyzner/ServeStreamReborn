#!/bin/bash
# Prints the reference path that keeps a closed screen in memory, from the heap
# dump LeakTest writes when it finds a leak. usage: leak_trace.sh <test output file>
T="timeout 120"
$T adb pull /sdcard/Download/leak.hprof /tmp/leak.hprof >/dev/null 2>&1 || { echo "LEAKTRACE: no heap dump"; exit 0; }
names=$(grep -o "[A-Za-z]*Activity: [0-9]* of" "$1" 2>/dev/null | cut -d: -f1 | sort -u)
echo "=====LEAKTRACE BEGIN====="
for n in $names; do
  timeout 900 python3 .github/scripts/hprof_path.py /tmp/leak.hprof "net.sourceforge.servestream.activity.$n" 2>&1 | head -60
done
echo "=====LEAKTRACE END====="
