# ServeStream for Windows

윈도우 7 SP1부터 윈도우 11까지, 32비트와 64비트에서 돌아가는 라디오 재생기입니다. 안드로이드 앱은 이 저장소의 [`master`](https://github.com/whyzner/ServeStreamReborn/tree/master) 브랜치에 있습니다.

아직 만드는 중입니다. 지금은 방송국을 듣는 창까지 되어 있습니다. 무엇이 되어 있고 무엇을 시험했는지는 [CHANGELOG.md](CHANGELOG.md)에, 이어서 개발하는 데 필요한 것은 [HANDOVER.md](HANDOVER.md)에 있습니다.

## 빌드

우분투 24.04에서 빌드합니다.

```
sudo apt install g++-mingw-w64 nasm make perl pkg-config libssl-dev zip
third_party/build.sh x86_64    # 64비트용 FFmpeg와 OpenSSL
third_party/build.sh i686      # 32비트용
./build_app.sh x86_64 && ./build_app.sh i686
./pack.sh                      # 두 가지를 압축 파일 하나로
```

`build/app-x86_64`와 `build/app-i686`은 그대로 윈도우에 옮기면 켜집니다.

## 라이선스

Apache License 2.0. 같이 쓰는 FFmpeg는 LGPL 3, OpenSSL은 Apache 2.0입니다. FFmpeg에 넣은 수정은 `third_party/ffmpeg.patch`에 있습니다.
