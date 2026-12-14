#!/bin/bash
# Prints the reference path that keeps a closed screen in memory, from the heap
# dump LeakTest writes when it finds a leak (LeakCanary's shark-cli).
T="timeout 120"
$T adb pull /sdcard/Download/leak.hprof /tmp/leak.hprof >/dev/null 2>&1 || { echo "LEAKTRACE: no heap dump"; exit 0; }
ls -l /tmp/leak.hprof
if [ ! -x /tmp/shark/bin/shark-cli ]; then
  curl -sfL -o /tmp/shark.zip https://github.com/square/leakcanary/releases/download/v2.14/shark-cli-2.14.zip \
    && rm -rf /tmp/shark && mkdir -p /tmp/sharkx && unzip -q -o /tmp/shark.zip -d /tmp/sharkx \
    && mv "$(dirname "$(find /tmp/sharkx -name shark-cli -path '*bin*' | head -1)")/.." /tmp/shark || { echo "LEAKTRACE: shark-cli download failed"; exit 0; }
fi
echo "=====LEAKTRACE BEGIN====="
timeout 600 /tmp/shark/bin/shark-cli --hprof /tmp/leak.hprof analyze 2>&1 | grep -v "^\s*$" | head -150
echo "=====LEAKTRACE END====="
