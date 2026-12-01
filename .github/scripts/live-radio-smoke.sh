#!/usr/bin/env bash
set -euo pipefail

station=${1:-}
if (( $# != 1 )); then
    echo 'Usage: live-radio-smoke.sh ebs|mbc-sfm|mbc-mfm|kbs|sbs' >&2
    exit 2
fi
case "$station" in
    ebs) url='https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8' ;;
    mbc-sfm) url='https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=sfm' ;;
    mbc-mfm) url='https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm' ;;
    kbs) url='https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/24' ;;
    sbs) url='https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y' ;;
    *) echo 'Usage: live-radio-smoke.sh ebs|mbc-sfm|mbc-mfm|kbs|sbs' >&2; exit 2 ;;
esac

pkg=net.sourceforge.servestream
activity="$pkg/.activity.MainActivity"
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

# Return only booleans from dumpsys. Metadata may contain a signed stream URL.
read_session() {
    device shell dumpsys media_session 2>/dev/null | awk -v pkg="$pkg" -v url="$url" '
        function finish() {
            if (is_app && playing) {
                app_plays = 1
                if (has_original) app_has_original = 1
            }
        }
        /^[[:space:]]*package=/ {
            finish()
            is_app = ($1 == "package=" pkg)
            playing = 0
            has_original = 0
        }
        is_app && /state=PlaybackState [{]state=(3|PLAYING\(3\)),/ { playing = 1 }
        is_app && /metadata:/ && index($0, "description=" url) { has_original = 1 }
        END {
            finish()
            printf "%d %d\n", app_plays, app_has_original
        }'
}

audio_started() {
    device shell dumpsys audio 2>/dev/null | awk -v uid="$uid" '
        index($0, "u/pid:" uid "/") && /state:started/ { found = 1 }
        END { exit !found }'
}

check_playback() {
    local session
    session=$(read_session) || return 1
    read -r playing original <<< "$session"
    audio=0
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
