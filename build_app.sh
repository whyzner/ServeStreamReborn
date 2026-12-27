#!/bin/bash
# ServeStream.exe and everything it needs, for Windows 7 SP1 and later:
#
#   ./build_app.sh x86_64|i686
#
# Needs mingw-w64 with the posix threads, and third_party/build.sh to have run for it.
# Leaves build/app-<target>, a folder that runs as it is; the symbols for reading a crash are beside it.
# The files come out the same wherever and whenever they are built.
set -e
export SOURCE_DATE_EPOCH=1798329600 LC_ALL=C TZ=UTC
cd "$(dirname "$0")"
A=$1; H=$A-w64-mingw32; F=build/ffmpeg-$A; O=build/obj-$A; OUT=build/app-$A; X=
[ -d "$F" ] || { echo "first: third_party/build.sh $A" >&2; exit 1; }
# 32 bit: Windows calls us with a stack that is aligned to 4 bytes, the compiler expects 16
[ $A = i686 ] && X="-march=pentium4 -msse2 -mfpmath=sse -mstackrealign"
mkdir -p $O "$OUT/art" "$OUT/fonts" build/src
FLAGS="-std=c++17 -g -O2 -Wall -Wextra $X -D_WIN32_WINNT=0x0601 -DWINVER=0x0601 -DUNICODE -D_UNICODE -DSECURITY_WIN32 -I$F/include"
for f in src/engine/*.cpp src/app/*.cpp; do
    o=$O/$(basename $f .cpp).o
    [ $o -nt $f ] && [ -z "$(find src -name '*.h' -newer $o)" ] || { echo "$f"; $H-g++-posix $FLAGS -c $f -o $o & }
    while [ "$(jobs -r | wc -l)" -ge "$(nproc)" ]; do sleep 0.05; done
done; wait
( cd src/app; $H-windres --codepage=65001 app.rc -O coff -o ../../$O/app.res )
$H-g++-posix -static -municode -mwindows $(for f in src/engine/*.cpp src/app/*.cpp; do echo $O/$(basename $f .cpp).o; done) $O/app.res -o $O/ServeStream.exe \
    -L$F/lib -Wl,-Bdynamic -lavformat -lavcodec -lswresample -lavutil -Wl,-Bstatic -ld2d1 -ldwrite -lwindowscodecs -lole32 -luuid -lavrt -lws2_32 -lshell32 -lgdi32 \
    -Wl,--major-subsystem-version,6,--minor-subsystem-version,1,--major-os-version,6,--minor-os-version,1,--dynamicbase,--nxcompat,--no-insert-timestamp
$H-objcopy --only-keep-debug $O/ServeStream.exe build/ServeStream-$A.debug
$H-strip -o "$OUT/ServeStream.exe" $O/ServeStream.exe

FONT=69975a0ac8472717870aefeab0a4d52739308d90856b9955313b2ad5e0148d68; f=build/src/NotoSansKR-Regular.otf
[ -s $f ] || curl -sfL -m 300 -o $f https://raw.githubusercontent.com/notofonts/noto-cjk/Sans2.004/Sans/SubsetOTF/KR/NotoSansKR-Regular.otf
echo "$FONT  $f" | sha256sum -c --quiet
cp $f "$OUT/fonts/"; cp $F/bin/*.dll assets/windows/cacert.pem "$OUT/"; cp assets/windows/icon.png assets/windows/icon-dark.png "$OUT/art/"

# what is not there on another PC must not be asked for: only what Windows 7 has itself, or what lies in this folder
for f in "$OUT"/*.exe "$OUT"/*.dll; do
    for d in $($H-objdump -p "$f" | sed -n 's/.*DLL Name: //p'); do
        case ${d,,} in
        advapi32.dll | avrt.dll | bcrypt.dll | crypt32.dll | d2d1.dll | dwrite.dll | gdi32.dll | kernel32.dll | msvcrt.dll | ole32.dll | shell32.dll | user32.dll | ws2_32.dll) ;;
        *) [ -f "$OUT/$d" ] || { echo "$f needs $d, which no Windows has" >&2; exit 1; } ;;
        esac
    done
done
echo "$OUT: $(du -sh "$OUT" | cut -f1)"
