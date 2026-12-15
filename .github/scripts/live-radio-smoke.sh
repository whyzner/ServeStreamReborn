#!/usr/bin/env bash
set -euo pipefail

station=${1:-}
if (( $# != 1 )); then
    echo 'Usage: live-radio-smoke.sh ebs|mbc-sfm|mbc-mfm|kbs|sbs|sbs-love|token-expiry' >&2
    exit 2
fi
case "$station" in
    ebs) url='https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8' ;;
    mbc-sfm) url='https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=sfm' ;;
    mbc-mfm) url='https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm' ;;
    kbs) url='https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/24' ;;
    sbs) url='https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y' ;;
    sbs-love) url='https://apis.sbs.co.kr/play-api/1.0/livestream/lovepc/lovefm?protocol=hls&ssl=Y' ;;
    # A local stand-in API whose stream address expires every 60 s (SBS tokens
    # last 12 h, too long for one CI job). It serves EBS FM's public HLS.
    token-expiry) url='http://10.0.2.2:8765/api/live' ;;
    *) echo 'Usage: live-radio-smoke.sh ebs|mbc-sfm|mbc-mfm|kbs|sbs|sbs-love|token-expiry' >&2; exit 2 ;;
esac

pkg=net.sourceforge.servestream.classic
namespace=net.sourceforge.servestream
activity="$pkg/$namespace.activity.MainActivity"
sustain_seconds=35

report() {
    printf '%s\n' "$1"
    if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then
        printf '%s\n\n' "$1" >> "$GITHUB_STEP_SUMMARY"
    fi
}

fail() {
    report "FAIL $station — $1"
    exit 1
}

device() {
    timeout 20 adb "$@"
}

start_activity() {
    local result
    result=$(device shell "$1" 2>/dev/null) || return 1
    [[ $result =~ Status:[[:space:]]+ok ]]
}

# Suppress raw dumpsys output, which can include signed media URLs.
session_playing() {
    device shell dumpsys media_session 2>/dev/null | awk -v pkg="$pkg" '
        /^[[:space:]]*package=/ {
            is_app = ($1 == "package=" pkg)
        }
        is_app && /state=PlaybackState [{]state=(3|PLAYING\(3\)),/ { found = 1 }
        END { exit !found }'
}

original_path_retained() {
    local authority_and_path=${url#https://}
    local with_default_port="https://${authority_and_path%%/*}:443/${authority_and_path#*/}"
    # UriBean may include port 443. The app's MediaSession metadata contains the track title.
    device shell dumpsys activity service "$pkg/$namespace.service.MediaPlaybackService" 2>/dev/null |
        awk -v url="$url" -v with_default_port="$with_default_port" '
            {
                sub(/^[[:space:]]+/, "")
                sub(/[[:space:]]+$/, "")
            }
            $0 == "Currently loaded:" { in_loaded = 1 }
            in_loaded && /^playing: (true|false)$/ {
                if (previous == url || previous == with_default_port) found = 1
                in_loaded = 0
            }
            { previous = $0 }
            END { exit !found }'
}

audio_started() {
    device shell dumpsys audio 2>/dev/null | awk -v uid="$uid" '
        index($0, "u/pid:" uid "/") && /state:started/ { found = 1 }
        END { exit !found }'
}

check_playback() {
    playing=0 original=0 audio=0
    if session_playing; then playing=1; fi
    if original_path_retained; then original=1; fi
    if audio_started; then audio=1; fi
    [[ $playing == 1 && $original == 1 && $audio == 1 ]]
}

report "Live radio — $station"
[[ -d apk ]] || fail 'APK artifact directory is missing'
mapfile -d '' -t apks < <(find apk -type f -name '*.apk' -print0)
(( ${#apks[@]} == 1 )) || fail 'Expected a single APK artifact'
[[ -s ${apks[0]} ]] || fail 'APK artifact is empty'
unzip -tq "${apks[0]}" AndroidManifest.xml >/dev/null 2>&1 || fail 'APK artifact has no valid manifest'

boot=$(device shell getprop sys.boot_completed 2>/dev/null) || fail 'ADB is unavailable'
[[ ${boot%$'\r'} == 1 ]] || fail 'Android boot did not complete'
timeout 120 adb install -r -g "${apks[0]}" >/dev/null 2>&1 || fail 'APK installation failed'
uid=$(device shell cmd package list packages -U "$pkg" 2>/dev/null | awk -v pkg="$pkg" '
    $1 == "package:" pkg && $2 ~ /^uid:[0-9]+$/ { sub(/^uid:/, "", $2); print $2 }'
) || fail 'Could not resolve application UID'
[[ $uid =~ ^[0-9]+$ ]] || fail 'Installed app package is missing'
report 'APK installed'

if [[ $station == token-expiry ]]; then
    proxy_log=$PWD/token-proxy.log
    : > "$proxy_log"
    python3 .github/scripts/token_expiry_proxy.py 8765 60 "$proxy_log" &
    proxy_pid=$!
    trap 'kill $proxy_pid 2>/dev/null || true' EXIT
    sleep 2
    curl -fsS -m 10 http://127.0.0.1:8765/api/live >/dev/null || fail 'Token expiry stand-in API did not start'
    : > "$proxy_log"
    report 'Token expiry stand-in API started (stream address valid for 60 seconds)'
fi

device logcat -c >/dev/null 2>&1 || true
start_activity "am start -W -n $activity" || fail 'App did not warm-launch'
sleep 3
# The quotes are interpreted by the device shell and preserve each query ampersand.
start_activity "am start -W --activity-clear-top --activity-single-top -a android.intent.action.VIEW -d '$url' -t audio/mpeg -n $activity" ||
    fail 'App did not accept the playback intent'
report 'Playback intent launched'

deadline=$((SECONDS + 90))
playing=0 original=0 audio=0
until check_playback; do
    if (( SECONDS >= deadline )); then
        fail "Playback was not ready within 90 seconds (playing=$playing original_url=$original audio_started=$audio)"
    fi
    sleep 3
done
report 'MediaSession is PLAYING, original URL is retained, and AudioTrack is started'

deadline=$((SECONDS + sustain_seconds))
while (( SECONDS < deadline )); do
    sleep 5
    check_playback ||
        fail "Playback did not sustain 35 seconds (playing=$playing original_url=$original audio_started=$audio)"
done
report "PASS $station — sustained playback with the original URL for at least 35 seconds"

# --- Token expiry (stand-in API) ---
# The address the API hands out stops working after 60 s, like an SBS token
# after 12 h. Playback must go on: the app has to ask the API again for a new
# address. Judged from the stand-in's own log: new tokens issued, and audio
# segments still downloaded after every expiry (longest pause between two
# successful segment downloads).
if [[ $station == token-expiry ]]; then
    watch_seconds=270
    report "Watching playback for ${watch_seconds} s across several token expiries"
    deadline=$((SECONDS + watch_seconds))
    down=0 longest_down=0
    while (( SECONDS < deadline )); do
        sleep 5
        if check_playback; then
            down=0
        else
            down=$((down + 5))
            (( down > longest_down )) && longest_down=$down
        fi
    done
    summary=$(python3 - "$proxy_log" <<'PY'
import json, sys
rows = [json.loads(l) for l in open(sys.argv[1]) if l.strip()]
api = [r for r in rows if r['kind'] == 'api']
seg = [r['t'] for r in rows if r['kind'] == 'segment']
expired = [r for r in rows if r['kind'] == 'expired']
gap = max((b - a for a, b in zip(seg, seg[1:])), default=-1)
since_last = (rows[-1]['t'] - seg[-1]) if seg and rows else -1
print(len(api), len(seg), len(expired), round(gap), round(since_last))
PY
)
    read -r api_count seg_count expired_count seg_gap seg_idle <<< "$summary"
    report "Stand-in API: $api_count token(s) issued, $seg_count audio segment(s) served, $expired_count expired request(s) refused, longest gap between segments ${seg_gap} s, app not playing for at most ${longest_down} s"
    if (( api_count < 4 )); then
        tail -40 "$proxy_log" | sed -E 's/"token": "[0-9a-f]+"/"token": "…"/' || true
        device logcat -d 2>/dev/null | grep -v writeAudio | grep -E "$(device shell pidof "$pkg" | tr -d '\r')" |
            grep -E 'MediaPlaybackService|MultiPlayer|FFmpeg|StreamPointer|hls|onError' | sed -E 's/\?[^ ]*//g' | tail -60 || true
        fail "The API was not asked again after the address expired (tokens issued: $api_count in ${watch_seconds} s)"
    fi
    if (( seg_gap > 60 )); then
        device logcat -d 2>/dev/null | grep -v writeAudio |
            grep -E 'MediaPlaybackService|MultiPlayer|FFmpeg|StreamPointer|hls|onError' | sed -E 's/\?[^ ]*//g' | tail -60 || true
        fail "Audio stalled for ${seg_gap} s around a token expiry"
    fi
    check_playback || fail "Not playing at the end of the token expiry watch (playing=$playing original_url=$original audio_started=$audio)"
    report "PASS $station — kept playing across $((api_count - 1)) token expiries (new address from the API each time)"
    exit 0
fi

# --- Network loss and return (airplane mode on the emulator) ---
# Counts the app's "API resolved" log lines (hosts only, no tokens) to see
# whether the station API is asked again after the network comes back.
api_requests() {
    device logcat -d -s StreamPointer:I 2>/dev/null | grep -c 'API resolved' || true
}
log_recovery_failure() {
    report "API requests at recovery failure: $before -> $(api_requests)"
    device logcat -d --uid="$uid" 2>/dev/null | grep -v 'writeAudio\|getCurrentPosition\|StrictMode' |
        sed -E 's#(https?://[A-Za-z0-9.-]+)[^[:space:]"<>]*#\1/[redacted]#g' | tail -150 || true

    device logcat -d -s ConnectivityService 2>/dev/null |
        grep -E 'validation passed|validation failed|default network' | tail -12 || true

    device shell dumpsys audio 2>/dev/null | awk -v uid="$uid" '
        index($0, "u/pid:" uid "/") {print}
    ' | tail -15 || true
}
before=$(api_requests)
report "API requests before the network drop: $before"
device shell cmd connectivity airplane-mode enable >/dev/null 2>&1 ||
    { device shell svc wifi disable; device shell svc data disable; } >/dev/null 2>&1 || true
report 'Network off (airplane mode) for 20 seconds'
sleep 20
device shell cmd connectivity airplane-mode disable >/dev/null 2>&1 ||
    { device shell svc wifi enable; device shell svc data enable; } >/dev/null 2>&1 || true
report 'Network back on'
# Within 120 s after the network returns, playback (session playing, original
# URL kept, audio started) must hold for 20 s in a row. A drop inside that
# window starts the 20 s again: a live stream keeps playing its buffer through
# a short outage and may stop once more while it reconnects after the network
# is back, which is the recovery itself. Each drop is reported.
network_back=$SECONDS
deadline=$((SECONDS + 120))
held_since='' drops=0 was_playing=''
playing=0 original=0 audio=0
while :; do
    if check_playback; then
        [[ -n $held_since ]] || held_since=$SECONDS
        was_playing=1
        (( SECONDS - held_since >= 20 )) && break
    else
        if [[ -n $was_playing ]]; then
            drops=$((drops + 1))
            report "Playback stopped $((SECONDS - network_back))s after the network returned (playing=$playing original_url=$original audio_started=$audio)"
        fi
        held_since='' was_playing=''
    fi
    if (( SECONDS >= deadline )); then
        log_recovery_failure
        fail "Playback did not recover and hold 20 seconds within 120 seconds after the network returned (playing=$playing original_url=$original audio_started=$audio)"
    fi
    sleep 3
done
recovered_after=$((held_since - network_back))
after=$(api_requests)
report "PASS $station — playing again about ${recovered_after}s after the network returned and held 20 s ($drops stop(s) while reconnecting); API requests $before -> $after"
