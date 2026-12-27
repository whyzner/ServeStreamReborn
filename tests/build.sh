#!/bin/bash
# The tests for Linux: tests/build.sh [address|thread|none]   (which sanitizer; address also checks undefined behaviour)
cd "$(dirname "$0")/.."
S=${1:-address}; O=build/tests-$S; F=build/ffmpeg-linux; mkdir -p $O
case $S in address) X="-fsanitize=address,undefined -fno-sanitize-recover=undefined";; thread) X="-fsanitize=thread";; *) X="";; esac
for f in src/engine/{base,address,connection,timeline,session,shelf,ring,decoder,player}.cpp tests/play.cpp tests/unit.cpp; do
    o=$O/$(basename $f .cpp).o
    [ $o -nt $f ] && [ -z "$(find src/engine tests -name '*.h' -newer $o)" ] || { echo $f; g++ -std=c++17 -g -O1 -Wall -Wextra $X -I$F/include -c $f -o $o & }
    while [ "$(jobs -r | wc -l)" -ge "$(nproc)" ]; do sleep 0.05; done
done; wait
E="$O/base.o $O/address.o $O/connection.o $O/timeline.o $O/session.o $O/shelf.o $O/ring.o $O/decoder.o $O/player.o"
L="-L$F/lib -Wl,-rpath,$PWD/$F/lib -lavformat -lavcodec -lswresample -lavutil -lpthread"
g++ $X $O/play.o $E $L -o $O/play && { [ ! -f $O/unit.o ] || g++ $X $O/unit.o $E $L -o $O/unit; } || exit 1
# the parts of the program that know nothing of Windows
g++ -std=c++17 -g -O1 -Wall -Wextra $X tests/unit_app.cpp src/app/json.cpp src/app/stations.cpp -o $O/unit_app && echo "built $O"
