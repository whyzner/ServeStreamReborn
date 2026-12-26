#!/bin/bash
# OpenSSL and FFmpeg for ServeStream: sound only, for Windows 7 and later.
#
#   third_party/build.sh x86_64|i686|linux
#
# Leaves build/ffmpeg-<target> with bin, include and lib. "linux" is for the tests, which run
# the same engine under the sanitizers.
set -e
cd "$(dirname "$0")/.."
ROOT=$PWD; T=$1; OUT=$ROOT/build; mkdir -p "$OUT/src"
FFMPEG=n7.1.5; FFMPEG_SUM=e3963a50831c985933e1a625ed566ec4c7adb5c012c34fa9f84438e1d61bdacc
OPENSSL=3.5.10; OPENSSL_SUM=809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03

fetch() { # file address checksum
    [ -s "$OUT/src/$1" ] || curl -sfL -m 600 -o "$OUT/src/$1" "$2"
    echo "$3  $OUT/src/$1" | sha256sum -c --quiet
}
fetch ffmpeg.tar.gz "https://github.com/FFmpeg/FFmpeg/archive/refs/tags/$FFMPEG.tar.gz" $FFMPEG_SUM

case $T in
x86_64 | i686)
    H=$T-w64-mingw32; SSL=$OUT/openssl-$T
    if [ ! -f "$SSL/lib/libssl.a" ]; then
        fetch openssl.tar.gz "https://github.com/openssl/openssl/releases/download/openssl-$OPENSSL/openssl-$OPENSSL.tar.gz" $OPENSSL_SUM
        S=$OUT/src/openssl-$T; rm -rf "$S"; mkdir -p "$S"; tar -xf "$OUT/src/openssl.tar.gz" -C "$S" --strip-components=1
        ( cd "$S"; M=mingw64; [ $T = i686 ] && M=mingw
          ./Configure $M --cross-compile-prefix=$H- no-shared no-asm no-tests no-ui-console no-comp no-engine no-dso no-docs \
              -D_WIN32_WINNT=0x0601 --prefix="$SSL" --openssldir="$SSL/ssl" --libdir=lib
          make -j"$(nproc)" build_libs; make install_dev ) > "$OUT/openssl-$T.log" 2>&1
    fi
    export PKG_CONFIG_LIBDIR=$SSL/lib/pkgconfig
    TARGET=(--enable-cross-compile --target-os=mingw32 --arch=$T --cross-prefix=$H- --pkg-config=pkg-config --pkg-config-flags=--static
        --enable-w32threads --extra-cflags="-O2 -D_WIN32_WINNT=0x0601 -I$SSL/include" --extra-ldflags="-L$SSL/lib -static-libgcc"
        --extra-libs="-lcrypt32 -lws2_32 -lbcrypt -lgdi32") ;;
linux) TARGET=(--extra-cflags="-O2 -g") ;;
*) echo "which one: x86_64, i686 or linux" >&2; exit 1 ;;
esac

S=$OUT/src/ffmpeg-$T; rm -rf "$S" "$OUT/ffmpeg-$T"; mkdir -p "$S"; tar -xf "$OUT/src/ffmpeg.tar.gz" -C "$S" --strip-components=1
( cd "$S"; patch -p1 < "$ROOT/third_party/ffmpeg.patch"
  ./configure --prefix="$OUT/ffmpeg-$T" "${TARGET[@]}" --enable-shared --disable-static --enable-small --disable-programs --disable-doc \
      --disable-debug --disable-autodetect --disable-everything --disable-avdevice --disable-avfilter --disable-postproc --disable-swscale \
      --enable-swresample --enable-openssl --enable-version3 \
      --enable-protocol=file,http,https,tcp,tls,udp,rtp,pipe,mmsh,mmst,rtmp,rtmps,rtmpt,rtmpts,crypto,data,httpproxy \
      --enable-demuxer=aac,mp3,ogg,flac,hls,mpegts,mpegps,mov,asf,asf_o,flv,live_flv,rtsp,rtp,sdp,matroska,wav,aiff,au,rm,nsv,loas,ac3,eac3,amr,ape,mpegvideo \
      --enable-decoder=aac,aac_latm,mp1float,mp2float,mp3float,vorbis,opus,flac,alac,wmav1,wmav2,wmapro,wmalossless,wmavoice,ac3,eac3,cook,ra_144,ra_288,sipr,atrac3,nellymoser,speex,amrnb,amrwb,ape,pcm_s16le,pcm_s16be,pcm_s24le,pcm_s24be,pcm_s32le,pcm_f32le,pcm_u8,pcm_s8,pcm_alaw,pcm_mulaw,adpcm_ima_wav,adpcm_ms,mjpeg,png \
      --enable-parser=aac,aac_latm,mpegaudio,vorbis,opus,flac,ac3,cook,sipr --enable-bsf=aac_adtstoasc,mp3_header_decompress,extract_extradata,null \
      --enable-muxer=mp3,adts,ogg,opus,matroska,flac,mp2
  make -j"$(nproc)"; make install ) > "$OUT/ffmpeg-$T.log" 2>&1
[ $T = linux ] || $H-strip "$OUT/ffmpeg-$T"/bin/*.dll
echo "$T: done"
