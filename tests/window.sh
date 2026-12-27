#!/bin/bash
# Runs the program with its window in Wine (as Windows 7) and does what a person would do:
#
#   tests/window.sh x86_64|i686 <folder for pictures> step...
#
# steps: "wait 2"  "shot name"  "click x y"  "drag x1 y1 x2 y2"  "wheel x y -3"  "type text"  "key space"  "size 1000 700"
# DESKTOP=1 gives it a whole desktop as Windows has one, 1400 by 900: then the window can be maximized, and steps count from the corner of the screen.
# STATION=1 starts a station for it at http://127.0.0.1:9800 (see station.py). RECORD=file.f32 keeps the sound. ARGS="--play 2" goes to the program. DATA=folder keeps settings and log (default: a new one).
cd "$(dirname "$0")/.."
A=$1; OUT=$2; shift 2; mkdir -p "$OUT"; T=build/window-$A; DATA=${DATA:-$(mktemp -d /tmp/ss-data.XXXX)}
export WINEPREFIX=${WINEPREFIX:-$HOME/.wine} PULSE_SERVER=unix:/tmp/servestream-pulse/native
rm -rf $T && cp -r build/app-$A $T
# Wine has no Segoe UI: this one is close to it
[ -f build/src/OpenSans-Regular.ttf ] && cp build/src/OpenSans-Regular.ttf $T/fonts/
if ! pactl info > /dev/null 2>&1; then
    mkdir -p /tmp/servestream-pulse
    pulseaudio -n --exit-idle-time=-1 --daemonize --log-target=file:/tmp/servestream-pulse/log \
        -L "module-null-sink sink_name=card format=float32le rate=48000 channels=2" \
        -L "module-native-protocol-unix auth-anonymous=1 socket=/tmp/servestream-pulse/native" > /dev/null 2>&1 < /dev/null; sleep 1
fi
export DISPLAY=:77; NAME=ServeStream; [ -n "$DESKTOP" ] && NAME="servestream - Wine"
pgrep -f "Xvfb :77" > /dev/null || { Xvfb :77 -screen 0 1400x900x24 > /tmp/xvfb.log 2>&1 & sleep 2; }
W=(env -i HOME="$HOME" PATH=/usr/bin:/bin LANG=ko_KR.UTF-8 DISPLAY=:77 PULSE_SERVER=$PULSE_SERVER WINEPREFIX="$WINEPREFIX" WINEDEBUG=${WINEDEBUG:--all} LIBGL_ALWAYS_SOFTWARE=1)
"${W[@]}" wineserver -k > /dev/null 2>&1; "${W[@]}" wineserver -p60 > /dev/null 2>&1 < /dev/null # (one that wine.sh left knows of no screen)
if [ -n "$STATION" ]; then
    pkill -f "station.py 9800"; sleep 0.3
    setsid python3 -I tests/station.py 9800 build/media build/station-9800.log > /dev/null 2>&1 < /dev/null & sleep 1
fi
if [ -n "$RECORD" ]; then parec -d card.monitor --format=float32le --rate=48000 --channels=2 --latency-msec=50 > "$RECORD" & R=$!; fi
"${W[@]}" wine ${DESKTOP:+explorer /desktop=servestream,1400x900} $T/ServeStream.exe --data "$(winepath -w "$DATA" 2>/dev/null || echo "Z:$DATA")" $ARGS > $OUT/wine.txt 2>&1 & P=$!
for i in $(seq 1 40); do ID=$(xdotool search --name "$NAME" 2>/dev/null | tail -1); [ -n "$ID" ] && break; sleep 0.5; done
[ -n "$DESKTOP" ] && sleep 3
[ -n "$ID" ] || { echo "no window"; tail -5 $OUT/wine.txt; exit 1; }
at() { eval "$(xdotool getwindowgeometry --shell $ID | grep '^[XY]=')"; }
for s in "$@"; do
    set -- $s; at
    case $1 in
    wait) sleep $2 ;;
    shot) import -window root -crop "$(xdotool getwindowgeometry --shell $ID | awk -F= '/^X/{x=$2}/^Y/{y=$2}/WIDTH/{w=$2}/HEIGHT/{h=$2}END{print w"x"h"+"x"+"y}')" +repage "$OUT/$2.png" ;;
    click) xdotool mousemove $((X+$2)) $((Y+$3)) sleep 0.15 click 1 ;;
    move) xdotool mousemove $((X+$2)) $((Y+$3)) ;;
    drag) xdotool mousemove $((X+$2)) $((Y+$3)) mousedown 1 sleep 0.2 mousemove $((X+($2+$4)/2)) $((Y+$5)) sleep 0.2 mousemove $((X+$4)) $((Y+$5)) sleep 0.2 mouseup 1 ;;
    wheel) xdotool mousemove $((X+$2)) $((Y+$3)); for i in $(seq 1 ${4#-}); do xdotool click $([ $4 -lt 0 ] && echo 5 || echo 4); done ;;
    type) xdotool type --delay 20 "${s#type }" ;;
    key) xdotool key $2 ;;
    size) xdotool windowsize $ID $2 $3 ;;
    *) echo "? $s" ;;
    esac
done
if kill -0 $P 2>/dev/null; then echo "open at the end"; [ -n "$KEEP" ] || { at; xdotool key alt+F4; for i in $(seq 1 16); do kill -0 $P 2>/dev/null || break; sleep 0.5; done; kill -0 $P 2>/dev/null && { echo "DID NOT CLOSE"; kill $P; }; }; else echo "closed"; fi
[ -n "$R" ] && { sleep 0.3; kill $R; }
cat "$DATA/settings.txt" 2>/dev/null | tr -d '\r' > $OUT/settings.txt; cp "$DATA/ServeStream.log" $OUT/log.txt 2>/dev/null
grep -c CRASH $OUT/log.txt | sed 's/^/crashes: /'
