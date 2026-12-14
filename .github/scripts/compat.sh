#!/bin/bash
# Android version compatibility check (one emulator per API level in CI):
# install, open, play a live stream, rotate, leave and return, media keys,
# notification, and no crash or ANR. Works from API 21 up.
PKG=${1:?package}
STREAM=${STREAM:-https://stream1.rcast.net/73730}
MAIN="$PKG/net.sourceforge.servestream.activity.MainActivity"
T="timeout 60"
APK=$(find apk -name '*.apk' | head -1)
SDK=$($T adb shell getprop ro.build.version.sdk | tr -d '\r')
RESULTS=""
pass() { echo "CHECK API $SDK $1: PASS"; RESULTS="$RESULTS\nPASS  API $SDK $1"; }
fail() { echo "CHECK API $SDK $1: FAIL ${2:-}"; RESULTS="$RESULTS\nFAIL  API $SDK $1 ${2:-}"; }
# old Androids list every process with plain ps, newer ones need -A
alive() { { $T adb shell ps; $T adb shell ps -A 2>/dev/null; } | tr -d '\r' | awk -v p="$PKG" '$NF == p {f=1} END {exit !f}'; }
session_state() {
  $T adb shell dumpsys media_session 2>/dev/null | tr -d '\r' | awk -v pkg="$PKG" '
    /^[[:space:]]*package=/ { mine = ($1 == "package=" pkg) }
    mine && match($0, /state=PlaybackState [{]state=[A-Z_]*[(]?[0-9]+/) {
      s = substr($0, RSTART, RLENGTH); sub(/.*[^0-9]/, "", s); print s; exit }'
}
shot() {
  $T adb exec-out screencap -p > "/tmp/$1.png" 2>/dev/null || $T adb shell screencap -p | sed 's/\r$//' > "/tmp/$1.png"
  local out="/tmp/$1.png"
  if command -v convert >/dev/null 2>&1; then convert "$out" -resize 50% -quality 70 "/tmp/$1.jpg" && out="/tmp/$1.jpg"; fi
  echo "=====SHOT $1 BEGIN====="; base64 -w 3000 "$out"; echo "=====SHOT $1 END====="
}

echo "Android API level: $SDK, model: $($T adb shell getprop ro.product.model | tr -d '\r')"
$T adb logcat -G 8M >/dev/null 2>&1
GRANT=""; [ "$SDK" -ge 23 ] && GRANT="-g"
if $T adb install -r $GRANT "$APK" >/tmp/install.log 2>&1; then pass "install"; else fail "install" "$(tail -1 /tmp/install.log)"; fi
[ "$SDK" -ge 33 ] && $T adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
$T adb logcat -c

out=$($T adb shell am start -W -n "$MAIN" 2>&1)
sleep 6
if echo "$out" | grep -q "Status: ok\|Complete" && alive; then pass "opens"; else fail "opens" "$(echo "$out" | tail -1)"; fi
shot compat_api${SDK}_main

$T adb shell am start -W -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n "$MAIN" >/dev/null 2>&1
state=""; for i in $(seq 1 30); do state=$(session_state); [ "$state" = 3 ] && break; sleep 2; done
if [ "$state" = 3 ]; then pass "plays a live stream"; else fail "plays a live stream" "(media session state ${state:-none})"; fi
sleep 5
shot compat_api${SDK}_player
if $T adb shell dumpsys notification | grep -q "pkg=$PKG"; then pass "playback notification"; else fail "playback notification"; fi

$T adb shell settings put system accelerometer_rotation 0
$T adb shell settings put system user_rotation 1; sleep 5
$T adb shell settings put system user_rotation 0; sleep 5
if alive && [ "$(session_state)" = 3 ]; then pass "rotation while playing"; else fail "rotation while playing" "(state $(session_state))"; fi

$T adb shell input keyevent KEYCODE_HOME; sleep 6
if alive && [ "$(session_state)" = 3 ]; then pass "keeps playing in the background"; else fail "keeps playing in the background" "(state $(session_state))"; fi
$T adb shell am start -W -n "$MAIN" >/dev/null 2>&1; sleep 4
if alive; then pass "returns to the app"; else fail "returns to the app"; fi

$T adb shell input keyevent 127; sleep 4   # media pause
s=$(session_state); if [ "$s" = 2 ]; then pass "media pause key"; else fail "media pause key" "(state $s)"; fi
$T adb shell input keyevent 126; sleep 6   # media play
s=$(session_state); if [ "$s" = 3 ] || [ "$s" = 6 ]; then pass "media play key"; else fail "media play key" "(state $s)"; fi
$T adb shell input keyevent 127

crash=$($T adb logcat -d | grep -c "FATAL EXCEPTION\|ANR in $PKG\|Fatal signal")
if [ "$crash" = 0 ]; then pass "no crash or ANR"; else fail "no crash or ANR" "($crash)"; $T adb logcat -d | grep -A15 "FATAL EXCEPTION\|ANR in $PKG\|Fatal signal" | head -40; fi

summary=$(printf '%b' "$RESULTS")
if grep -q '^FAIL' <<< "$summary"; then
  echo "=====LOGCAT BEGIN====="
  $T adb logcat -d -v time | grep -E "servestream|AndroidRuntime|ActivityManager|libc|DEBUG|FFmpeg|MediaPlayer|AudioTrack|MultiPlayer|StreamPointer|lowmemorykiller" | grep -v "writeAudio" | tail -300
  echo "=====LOGCAT END====="
fi
echo "=====RESULTS BEGIN====="; printf '%s\n' "$summary"; echo "=====RESULTS END====="
grep -q '^FAIL' <<< "$summary" && exit 1
exit 0
