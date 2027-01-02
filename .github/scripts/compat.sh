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
# Android's system_server process id: a change means Android restarted its
# framework (every app is stopped then), which is noted separately from the app's results
sspid() { { $T adb shell ps; $T adb shell ps -A 2>/dev/null; } | tr -d '\r' | awk '$NF == "system_server" {print $2; exit}'; }
SS=""
ss_check() {
  local now; now=$(sspid)
  if [ -n "$SS" ] && [ -n "$now" ] && [ "$now" != "$SS" ]; then
    echo "NOTE API $SDK: Android restarted its framework during '$1' (system_server $SS -> $now)"
    RESULTS="$RESULTS\nINFO  API $SDK Android framework restarted during '$1' (system_server $SS -> $now)"
    RESTARTED=1
  fi
  [ -n "$now" ] && SS=$now
}
shot() {
  $T adb exec-out screencap -p > "/tmp/$1.png" 2>/dev/null || $T adb shell screencap -p | sed 's/\r$//' > "/tmp/$1.png"
  local out="/tmp/$1.png"
  if command -v convert >/dev/null 2>&1; then convert "$out" -resize 50% -quality 70 "/tmp/$1.jpg" && out="/tmp/$1.jpg"; fi
  echo "=====SHOT $1 BEGIN====="; base64 -w 3000 "$out"; echo "=====SHOT $1 END====="
}

# why it does not play: what the app, its player and the audio focus had to say
why() {
  echo "----- API $SDK: not playing, state $(session_state)"
  $T adb logcat -d -v time 2>/dev/null | grep -E "MediaFocusControl|MediaPlaybackService|MultiPlayer|AudioFocus|BECOMING_NOISY|FFmpegMediaPlayer.*(message received|error|Error)|ConnectivityReceiver" \
    | grep -v "getCurrentPosition\|onSessionPlaybackStateChanged" | tail -40 | cut -c1-260
  $T adb shell dumpsys audio 2>/dev/null | tr -d '\r' | grep -A8 "Audio Focus stack\|focus commands" | head -24
  echo "-----"
}

echo "Android API level: $SDK, model: $($T adb shell getprop ro.product.model | tr -d '\r'), memory page size: $($T adb shell getconf PAGE_SIZE 2>/dev/null | tr -d '\r')"
$T adb logcat -G 8M >/dev/null 2>&1

# Lets the system settle before the app is installed: the system_server process
# must stay the same for 30 s (at most 2 minutes). A framework restart here
# happens without the app and is reported as such.
settle() {
  local first now stable=0
  SS=$(sspid); first=$SS
  [ -n "$SS" ] && for i in $(seq 1 24); do
    sleep 5; now=$(sspid)
    if [ -n "$now" ] && [ "$now" = "$SS" ]; then stable=$((stable + 5)); else stable=0; [ -n "$now" ] && SS=$now; fi
    [ $stable -ge 30 ] && break
  done
  echo "system_server before the checks: $first -> $SS (stable ${stable}s)"
  if [ -n "$first" ] && [ -n "$SS" ] && [ "$first" != "$SS" ]; then
    RESULTS="$RESULTS\nINFO  API $SDK Android framework restarted by itself before the app was installed (system_server $first -> $SS)"
  fi
}

# a web page with links: the app looks for stream links with its own HTML link
# reader (checks it runs on this Android version); served from the runner (10.0.2.2)
mkdir -p /tmp/webpage && cat > /tmp/webpage/index.html <<'HTML'
<!DOCTYPE html><html><head><title>Music</title></head><body>
<h1>Index of /music</h1><a href="../">Parent</a>
<a href="song%201.mp3">song 1.mp3</a> <a href="live.pls">live.pls</a> <a href="http://stream.example/radio.m3u">radio</a>
</body></html>
HTML
# The server runs only around the web page step (at most 2 minutes): a server
# still running when the script ends keeps the CI step waiting for it.
WEB_PID=""
web_server() {
  [ -n "$WEB_PID" ] && kill "$WEB_PID" 2>/dev/null
  (cd /tmp/webpage && exec timeout 120 python3 -m http.server 8766 </dev/null >/dev/null 2>&1) &
  WEB_PID=$!
  sleep 2
}
trap '[ -n "$WEB_PID" ] && kill "$WEB_PID" 2>/dev/null' EXIT

run_checks() {
  GRANT=""; [ "$SDK" -ge 23 ] && GRANT="-g"
  # (else Android explains over the app how to leave the full screen, sooner or later)
  $T adb shell settings put secure immersive_mode_confirmations confirmed >/dev/null 2>&1
  # one retry: the emulator's package manager is sometimes still busy right after boot
  # (Android 7.0 compiles the whole app while it installs it: that takes minutes in an emulator)
  if timeout 240 adb install -r $GRANT "$APK" >/tmp/install.log 2>&1 || { sleep 15; timeout 240 adb install -r $GRANT "$APK" >/tmp/install.log 2>&1; }; then pass "install"; else fail "install" "$(tail -1 /tmp/install.log)"; fi
  [ "$SDK" -ge 33 ] && $T adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS >/dev/null 2>&1
  ss_check "install"
  $T adb logcat -c

  out=$($T adb shell am start -W -n "$MAIN" 2>&1)
  sleep 6
  if echo "$out" | grep -q "Status: ok\|Complete" && alive; then pass "opens"; else fail "opens" "$(echo "$out" | tail -1)"; fi
  shot compat_api${SDK}_main
  ss_check "opens"

  $T adb shell am start -W -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n "$MAIN" >/dev/null 2>&1
  state=""; for i in $(seq 1 30); do state=$(session_state); [ "$state" = 3 ] && break; sleep 2; done
  if [ "$state" = 3 ]; then pass "plays a live stream"; else
    fail "plays a live stream" "(media session state ${state:-none})"
    # is it the station, the network of the emulator or the app?
    $T adb logcat -d -v brief | grep -E "System.err|MultiPlayer|MediaPlaybackService|FFmpegMediaPlayer" | grep -v "[[:space:]]at android\.\|[[:space:]]at java\." | cut -c1-220 | tail -30
    $T adb shell ping -c 1 -W 5 "$(echo "$STREAM" | sed -E 's|^[a-z]+://([^/:]+).*|\1|')" 2>&1 | head -3
  fi
  ss_check "plays a live stream"
  sleep 5
  shot compat_api${SDK}_player
  if $T adb shell dumpsys notification | grep -q "pkg=$PKG"; then pass "playback notification"; else fail "playback notification"; fi

  $T adb shell settings put system accelerometer_rotation 0
  $T adb shell settings put system user_rotation 1; sleep 5
  $T adb shell settings put system user_rotation 0; sleep 5
  if alive && [ "$(session_state)" = 3 ]; then pass "rotation while playing"; else fail "rotation while playing" "(state $(session_state))"; why; fi

  $T adb shell input keyevent KEYCODE_HOME; sleep 6
  if alive && [ "$(session_state)" = 3 ]; then pass "keeps playing in the background"; else fail "keeps playing in the background" "(state $(session_state))"; why; fi
  $T adb shell am start -W -n "$MAIN" >/dev/null 2>&1; sleep 4
  if alive; then pass "returns to the app"; else fail "returns to the app"; fi

  $T adb shell input keyevent 127; sleep 4   # media pause
  s=$(session_state); if [ "$s" = 2 ]; then pass "media pause key"; else fail "media pause key" "(state $s)"; fi
  $T adb shell input keyevent 126; sleep 6   # media play
  s=$(session_state); if [ "$s" = 3 ] || [ "$s" = 6 ]; then pass "media play key"; else fail "media play key" "(state $s)"; fi
  $T adb shell input keyevent 127

  web_server
  $T adb shell am start -W -a android.intent.action.VIEW -d "http://10.0.2.2:8766/index.html" -n "$MAIN" >/dev/null 2>&1
  sleep 10
  shot compat_api${SDK}_webpage
  if alive && [ "$(app_crashes)" = 0 ]; then pass "web page links"; else fail "web page links"; fi
  ss_check "the remaining checks"

  crash=$(app_crashes)
  if [ "$crash" = 0 ]; then pass "no crash or ANR"; else fail "no crash or ANR" "($crash)"; fi
  # every crash in the log, the app's or not, for the record
  $T adb logcat -d | grep -A15 "FATAL EXCEPTION\|ANR in \|Fatal signal" | head -40
}

# The app's own device tests for what differs between Android versions (alarms
# after a restart or force stop, missing apps, text in old code pages, unusual
# sample rates, Let's Encrypt on old Android), one test per process. One line
# per test: PASS, FAIL, or SKIP when the test cannot run on this version (it
# says why).
device_tests() {
  local tapk lines l
  tapk=$(find testapk -name '*.apk' 2>/dev/null | head -1)
  if [ -z "$tapk" ]; then RESULTS="$RESULTS\nINFO  API $SDK device tests not run (no test APK)"; return; fi
  if ! { timeout 240 adb install -r -t $GRANT "$tapk" >/tmp/install-test.log 2>&1 || { sleep 10; timeout 240 adb install -r -t $GRANT "$tapk" >/tmp/install-test.log 2>&1; }; }; then
    fail "device tests: install the test APK" "$(tail -1 /tmp/install-test.log)"; return
  fi
  # COMPAT_ONLY (a pattern): these tests of the classes it names instead of DevicesTest
  if [ -n "$COMPAT_ONLY" ]; then
    lines=$(for class in $(grep -oE '[A-Za-z0-9]+Test' <<< "$COMPAT_ONLY" | sort -u); do
      bash .github/scripts/device_tests.sh "$PKG" "$class" "$COMPAT_ONLY" 2>&1
    done)
  else
    lines=$(bash .github/scripts/device_tests.sh "$PKG" 2>&1)
  fi
  # what MetroPageTest saw, some of it
  for n in $($T adb shell ls /sdcard/Download/ 2>/dev/null | tr -d '\r' | tr ' ' '\n' | grep -E '^(turned_|on_(metro|player)_|(design|player)_0[379]_|(plays|in_player)_(vivo|xcover)_(20_|side_)?(korean|file)|swiped|qwerty_).*\.png$' | sed 's/\.png$//'); do
    $T adb pull /sdcard/Download/$n.png /tmp/$n.png >/dev/null 2>&1 || continue
    echo "=====SHOT $n BEGIN====="; base64 -w 3000 /tmp/$n.png; echo "=====SHOT $n END====="
  done
  echo "$lines"
  while IFS= read -r l; do
    case "$l" in
      "PASS  device test "*) pass "${l#PASS  }" ;;
      "SKIP  device test "*) echo "CHECK API $SDK ${l#SKIP  }: SKIP"; RESULTS="$RESULTS\nSKIP  API $SDK ${l#SKIP  }" ;;
      "FAIL  device test"*) fail "${l#FAIL  }" ;;
    esac
  done <<< "$lines"
}

dump_logs() {
  echo "=====LOGCAT BEGIN====="
  $T adb logcat -d -v time | grep -E "servestream|MediaPlaybackService|MultiPlayer|FFmpeg|HTTPRequestTask|StreamPointer|AndroidRuntime|libc|DEBUG|ActivityManager: (START|Process|Killing|Start proc.*servestream)|ActivityTaskManager: START|lowmemorykiller|System now ready|Watchdog|WATCHDOG|Zygote|zygote|SystemServer|died|netd|init:" | grep -v "writeAudio\|MediaPlayerList\|Exported Denial" | tail -400
  # a crash or restart of the system itself
  echo "--- dropbox entries:"
  $T adb shell dumpsys dropbox 2>/dev/null | tr -d '\r' | grep -E "^[0-9]{4}-[0-9]{2}-[0-9]{2} " | tail -40
  for tag in system_server_crash system_server_native_crash system_server_watchdog system_server_anr SYSTEM_RESTART SYSTEM_TOMBSTONE data_app_crash data_app_native_crash; do
    $T adb shell dumpsys dropbox --print $tag 2>/dev/null | head -60
  done
  echo "=====LOGCAT END====="
}

RESTARTED=0
settle
run_checks
summary=$(printf '%b' "$RESULTS")
if grep -q '^FAIL' <<< "$summary"; then
  dump_logs
  if [ "$RESTARTED" = 1 ]; then
    # Android itself restarted its framework during the checks (every app is
    # stopped then): the checks run once more and the second run decides.
    # The first run's results stay in the report below.
    echo "NOTE API $SDK: the checks run once more after the Android framework restart"
    first=$summary
    RESULTS="" RESTARTED=0
    $T adb logcat -c
    settle
    run_checks
    summary=$(printf '%b' "$RESULTS")
    grep -q '^FAIL' <<< "$summary" && dump_logs
    summary="$summary
INFO  API $SDK first run (before the framework restart and the second run):
$(sed 's/^/        /' <<< "$first")"
  fi
fi
RESULTS=""
device_tests
# screens the tests left behind
for n in shift_light shift_classic shift_metro_dark shift_pano_metro_light shift_card side_light_360 side_classic_360 side_metro_dark_360 side_light_320 side_classic_320 side_metro_dark_320 side_light_555 side_metro_dark_555 upright_metro_dark_555 live_metro_dark; do
  rm -f "/tmp/$n.png"
  $T adb pull "/sdcard/Download/$n.png" "/tmp/$n.png" >/dev/null 2>&1 && [ -s "/tmp/$n.png" ] || continue
  out="/tmp/$n.png"
  if command -v convert >/dev/null 2>&1; then convert "$out" -resize 50% -quality 80 "/tmp/$n.jpg" && out="/tmp/$n.jpg"; fi
  echo "=====SHOT compat_api${SDK}_$n BEGIN====="; base64 -w 3000 "$out"; echo "=====SHOT compat_api${SDK}_$n END====="
done
if [ -n "$RESULTS" ]; then
  summary="$summary
$(printf '%b' "$RESULTS" | sed '/^$/d')"
fi
echo "=====RESULTS BEGIN====="; printf '%s\n' "$summary"; echo "=====RESULTS END====="
grep -q '^FAIL' <<< "$summary" && exit 1
exit 0
