#!/bin/bash
# Runs the app's DevicesTest one test per process, so that a test which turns
# WebView off or opens screens cannot disturb the next one. Prints one line per
# test: PASS, FAIL (with the first line of the error, then the test output and
# the relevant log) or SKIP (the test cannot run on this device; the reason is
# the JUnit assumption message). Exit code 1 if any test failed.
# Usage: device_tests.sh <app package> [test class] [pattern of Class#test]   (app and test APK installed)
PKG=${1:?package}
RUNNER="$PKG.test/net.sourceforge.servestream.AuditTestRunner"
NAME=${2:-DevicesTest}
ONLY=${3:-.}
CLASS=net.sourceforge.servestream.$NAME
# the test names, from a dry run (nothing is executed)
list() {
  timeout 180 adb shell am instrument -w -r -e log true -e class "$CLASS" "$RUNNER" 2>&1 | tr -d '\r' > /tmp/names.txt
  sed -n 's/^INSTRUMENTATION_STATUS: test=//p' /tmp/names.txt | sort -u | sed "s/^/$NAME#/" | grep -E "$ONLY" | sed 's/^.*#//'
}
names=$(list)
# once more: a small emulator is sometimes still busy with the app that was just installed
[ -z "$names" ] && { tail -5 /tmp/names.txt; sleep 20; names=$(list); }
if [ -z "$names" ]; then
  echo "FAIL  device tests: no tests found"
  exit 1
fi
failed=0
for n in $names; do
  adb logcat -c >/dev/null 2>&1
  out=$(timeout 600 adb shell am instrument -w -r -e class "$CLASS#$n" "$RUNNER" 2>&1 | tr -d '\r')
  code=$(sed -n 's/^INSTRUMENTATION_STATUS_CODE: //p' <<< "$out" | grep -v '^1$' | tail -1)
  why=$(sed -n 's/^INSTRUMENTATION_STATUS: stack=//p' <<< "$out" | head -1 | cut -c1-240)
  # what the test noted (timings, packages, charsets), passed or not
  adb logcat -d -v brief -s DevicesTest:I TimeShift:I TimeShiftPlayer:I 2>/dev/null | grep "DevicesTest\|TimeShift" | sed 's/^/      note: /' | cut -c1-260 | tail -8
  case "$code" in
    0) echo "PASS  device test $n" ;;
    -4) echo "SKIP  device test $n (${why#org.junit.AssumptionViolatedException: })" ;;
    *)
      failed=1
      [ -z "$why" ] && why=$(grep -m1 -E "shortMsg=|longMsg=" <<< "$out")
      echo "FAIL  device test $n ${why:-(no result)}"
      echo "----- $n: test output"
      grep -vE "^INSTRUMENTATION_STATUS: (class|current|id|numtests|stream)=" <<< "$out" | tail -25
      echo "----- $n: log"
      adb logcat -d -v brief 2>/dev/null | grep -E "DevicesTest|TimeShift|/Recorder|AudioTrack|AndroidRuntime|FATAL|Fatal signal|ActivityManager: (Killing|Force|Process .* has died)|WebView|FFmpeg|TAG  |libc|DEBUG" | tail -60
      echo "-----"
      ;;
  esac
  # WebView back on in any case (one test turns it off for a moment)
  adb shell pm enable com.google.android.webview >/dev/null 2>&1
  adb shell pm enable com.android.webview >/dev/null 2>&1
done
exit $failed
