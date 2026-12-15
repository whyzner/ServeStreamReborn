#!/bin/bash
# Leak verdict from the heap dump LeakTest writes after closing every screen:
# an instance reachable through strong references from a GC root is a leak
# (printed with its path, exit 1); instances nothing holds are not.
T="timeout 120"
$T adb pull /sdcard/Download/leak.hprof /tmp/leak.hprof >/dev/null 2>&1 || { echo "LEAKTRACE: no heap dump"; exit 1; }
P=net.sourceforge.servestream.activity
echo "=====LEAKTRACE BEGIN====="
timeout 900 python3 .github/scripts/hprof_path.py /tmp/leak.hprof $P.MainActivity $P.MediaPlayerActivity $P.SettingsActivity \
  $P.AboutActivity $P.AddUrlActivity $P.NowPlayingActivity $P.BluetoothOptionsActivity $P.AlarmClockActivity $P.SetAlarmActivity 2>&1 | head -80
rc=${PIPESTATUS[0]}
echo "=====LEAKTRACE END====="
[ "$rc" = 0 ] && echo "LEAKTRACE: no screen is held by a strong reference" || echo "LEAKTRACE: LEAK (see paths above)"
exit $rc
