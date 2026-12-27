#!/bin/bash
# The test player for Windows, and what listens to the sound card: tests/build_windows.sh x86_64|i686
cd "$(dirname "$0")/.."
A=$1; H=$A-w64-mingw32; O=build/tests-$A; F=build/ffmpeg-$A; mkdir -p $O; X=
# 32 bit: Windows calls us with a stack that is aligned to 4 bytes, the compiler expects 16
[ $A = i686 ] && X="-march=pentium4 -msse2 -mfpmath=sse -mstackrealign"
for f in src/engine/*.cpp tests/play.cpp tests/unit.cpp; do
    o=$O/$(basename $f .cpp).o
    [ $o -nt $f ] && [ -z "$(find src/engine tests -name '*.h' -newer $o)" ] || { echo $f; $H-g++-posix -std=c++17 -g -O2 -Wall -Wextra $X -D_WIN32_WINNT=0x0601 -DUNICODE -D_UNICODE -I$F/include -c $f -o $o & }
    while [ "$(jobs -r | wc -l)" -ge "$(nproc)" ]; do sleep 0.05; done
done; wait
E=$(ls $O/{address,base,connection,decoder,output_wasapi,player,ring,session,shelf,timeline}.o)
for p in play unit; do
    $H-g++-posix -static $O/$p.o $E -o $O/$p.exe -L$F/lib -Wl,-Bdynamic -lavformat -lavcodec -lswresample -lavutil -Wl,-Bstatic -lole32 -luuid -lavrt -lws2_32 \
        -Wl,--major-subsystem-version,6,--minor-subsystem-version,1,--major-os-version,6,--minor-os-version,1 || exit 1
done
$H-g++-posix -static -O2 -Wall -Wextra $X -D_WIN32_WINNT=0x0601 tests/listen.cpp -o $O/listen.exe -lole32 -luuid || exit 1
cp $F/bin/*.dll $O/ && echo "built $O" && ls -la $O/play.exe
