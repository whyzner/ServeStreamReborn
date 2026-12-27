#!/bin/bash
# Both builds in one file, to try them out:
#
#   ./pack.sh
#
# Needs both to be built (build_app.sh). Leaves build/ServeStream-Windows-<version>.zip. The names in it are
# plain ASCII, and the text has a mark and the line ends of Windows: Windows 7 can read nothing else.
set -e
cd "$(dirname "$0")"
V=$(sed -n 's/^#define VERSION_SHORT "\(.*\)"/\1/p' src/app/version.h); NAME=ServeStream-Windows-$V; P=build/$NAME
export TZ=UTC SOURCE_DATE_EPOCH=1798329600
rm -rf "$P" "$P.zip"; mkdir -p "$P/licenses"
cp -r build/app-x86_64 "$P/64bit"; cp -r build/app-i686 "$P/32bit"
text() { { printf '\xef\xbb\xbf'; sed "s/@VERSION@/$V/; s/\r*$/\r/" "$1"; } > "$2"; }
text assets/windows/README.txt "$P/README.txt"
S=build/licenses; L=$P/licenses
text LICENSE $L/ServeStream-Apache-2.0.txt
text $S/COPYING.LGPLv3 $L/FFmpeg-LGPL-3.txt
text $S/COPYING.GPLv3 $L/FFmpeg-GPL-3-which-LGPL-3-refers-to.txt
text $S/OpenSSL.txt $L/OpenSSL-Apache-2.0.txt
text assets/windows/licenses/NotoSansKR-OFL.txt $L/NotoSansKR-OFL-1.1.txt
text /usr/share/doc/mingw-w64-x86-64-dev/copyright $L/mingw-w64.txt
find "$P" -exec touch -h -d @$SOURCE_DATE_EPOCH {} +
( cd build; find "$NAME" | sort | zip -q -X -9 "$NAME.zip" -@ )
( cd "$P"; find . -type f | sort | xargs -d '\n' sha256sum )
ls -la "$P.zip"
