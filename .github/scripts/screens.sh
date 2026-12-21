#!/bin/bash
# Screen size and density matrix (API 36): small, normal and large phones,
# phones on their side, tablets both ways, foldables (inner and cover screens).
# Opens the app and the player on each, checks it stays up, takes screenshots.
PKG=${1:?package}
STREAM=${STREAM:-https://stream1.rcast.net/73730}
MAIN="$PKG/net.sourceforge.servestream.activity.MainActivity"
T="timeout 60"
# Crashes of the app itself: a Java crash ("FATAL EXCEPTION" then "Process: <pkg>,"),
# an ANR, or a native crash (libc "Fatal signal" naming the app's process, or the
# crash dump header ">>> <pkg> <<<"). A crash of another process, such as the
# uiautomator tool, is not the app's.
app_crashes() {
  ${T:-} adb logcat -d 2>/dev/null | awk -v pkg="$PKG" '
    BEGIN { comm = "(" substr(pkg, length(pkg) - 14) ")" }
    /FATAL EXCEPTION/ { fe = NR }
    fe && NR <= fe + 2 && index($0, "Process: " pkg ",") { n++; fe = 0 }
    index($0, "ANR in " pkg " ") || index($0, "ANR in " pkg "\r") { n++ }
    /Fatal signal/ && index($0, comm) { n++ }
    index($0, ">>> " pkg " <<<") { n++ }
    END { print n + 0 }'
}
APK=$(find apk -name '*.apk' | head -1)
RESULTS=""
# screenshots go into the job log; shrink them first when ImageMagick is there
emit() {
  local f="/tmp/$1.png" out="/tmp/$1.png"
  if command -v convert >/dev/null 2>&1; then convert "$f" -resize 50% -quality 70 "/tmp/$1.jpg" && out="/tmp/$1.jpg"; fi
  echo "=====SHOT $1 BEGIN====="; base64 -w 3000 "$out"; echo "=====SHOT $1 END====="
}
$T adb install -r -g "$APK" >/dev/null
$T adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
$T adb shell settings put system accelerometer_rotation 0
# name size density [font scale]: the last rows are the accessibility settings
# many people use (large and largest text up to 200 % on Android 14+, largest
# display size), which other makers' phones ship with by default too
SIZES="small_phone 720x1280 320
phone 1080x2400 420
large_phone 1440x3200 560
phone_land 2400x1080 420
small_phone_land 1280x720 320
tablet_port 1600x2560 320
tablet_land 2560x1600 320
small_tablet 1200x1920 240
fold_inner 2208x1840 420
fold_inner_port 1840x2208 420
fold_cover 904x2316 420
fold_cover_land 2316x904 420
phone_font130 1080x2400 420 1.3
phone_font200 1080x2400 420 2.0
small_phone_font200 720x1280 320 2.0
phone_display_largest 1080x2400 546
small_phone_land_font200 1280x720 320 2.0"
first=1
# read the list on its own descriptor: adb shell would swallow standard input
while read -r name size dens font <&3; do
  $T adb shell wm size "$size"; $T adb shell wm density "$dens"
  $T adb shell settings put system font_scale "${font:-1.0}"; sleep 3
  $T adb logcat -c
  $T adb shell am start -W -n "$MAIN" >/dev/null 2>&1; sleep 5
  ok=1
  $T adb shell pidof $PKG >/dev/null || ok=0
  top=$($T adb shell dumpsys activity activities | grep -m1 topResumedActivity)
  echo "$top" | grep -q "$PKG" || ok=0
  $T adb exec-out screencap -p > /tmp/screen_${name}_main.png; emit screen_${name}_main
  if [ $first = 1 ]; then
    $T adb shell am start -W -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n "$MAIN" >/dev/null 2>&1; sleep 12; first=0
  else
    $T adb shell am start -W -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n "$MAIN" >/dev/null 2>&1; sleep 6
  fi
  $T adb shell pidof $PKG >/dev/null || ok=0
  $T adb exec-out screencap -p > /tmp/screen_${name}_player.png; emit screen_${name}_player
  crash=$(app_crashes)
  [ "$crash" = 0 ] || { ok=0; $T adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -20; }
  if [ $ok = 1 ]; then res=PASS; else res=FAIL; fi
  echo "CHECK screen $name ($size @ $dens dpi, text ${font:-1.0}x): $res"
  RESULTS="$RESULTS\n$res  screen $name $size @ ${dens}dpi, text ${font:-1.0}x"
  $T adb shell input keyevent KEYCODE_BACK; sleep 1
done 3<<< "$SIZES"
$T adb shell wm size reset; $T adb shell wm density reset; $T adb shell settings put system font_scale 1.0
summary=$(printf '%b' "$RESULTS")
echo "=====RESULTS BEGIN====="; printf '%s\n' "$summary"; echo "=====RESULTS END====="
grep -q '^FAIL' <<< "$summary" && exit 1
exit 0
