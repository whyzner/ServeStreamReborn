#!/bin/bash
# Runs a program of the tests in Wine (as Windows 7), with a sound card that does not exist:
#   tests/wine.sh program.exe [arguments]          RECORD=file.f32 keeps what came out of it (48 kHz, stereo, floats)
export PULSE_SERVER=unix:/tmp/servestream-pulse/native
unset LD_LIBRARY_PATH
if ! pactl info > /dev/null 2>&1; then
    mkdir -p /tmp/servestream-pulse
    pulseaudio -n --exit-idle-time=-1 --daemonize --log-target=file:/tmp/servestream-pulse/log \
        -L "module-null-sink sink_name=card format=float32le rate=48000 channels=2" \
        -L "module-native-protocol-unix auth-anonymous=1 socket=/tmp/servestream-pulse/native" 2> /dev/null
    sleep 1
fi
# the server of Wine outlives the programs: it must not hold on to our output
env -i HOME="$HOME" PATH=/usr/bin:/bin WINEPREFIX="${WINEPREFIX:-$HOME/.wine}" wineserver -p60 > /dev/null 2>&1 < /dev/null
if [ -n "$RECORD" ]; then
    parec -d card.monitor --format=float32le --rate=48000 --channels=2 --latency-msec=50 > "$RECORD" & P=$!; sleep 0.3
fi
env -i HOME="$HOME" PATH=/usr/bin:/bin LANG=C.UTF-8 PULSE_SERVER=$PULSE_SERVER WINEPREFIX="${WINEPREFIX:-$HOME/.wine}" WINEDEBUG="${WINEDEBUG:--all}" SS_CA="$SS_CA" SS_WINDOW="$SS_WINDOW" SS_BYTES="$SS_BYTES" wine "$@"; R=$?
[ -n "$P" ] && { sleep 0.5; kill $P; wait $P 2> /dev/null; }
exit $R
