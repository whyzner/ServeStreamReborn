# 개발 인수인계 (윈도우)

- 이 브랜치에는 윈도우 버전만 있음. 안드로이드는 `master`, 클래식은 `classic`. 안드로이드의 버전 번호가 커밋 수로 정해져서 따로 둠
- 규칙(사용자): 커밋마다 CHANGELOG에 적기. 시험한 것만 됐다고 적기. GitHub Actions는 빌드와 발행에만 쓰기. 공개 발행은 사용자가 말할 때만. 앱 아이콘은 안드로이드 것 그대로. 메트로 화면은 메트로답게
- 지원: 윈도우 7 SP1 이상, x86과 x64. 따로 설치할 것 없이 켜져야 함. 윈도우 7에 없는 함수를 부르지 않기

## 엔진 (`src/engine`)

방송국 → `Session`(받아 두기) → `Decoder` → `Ring` → `Output`(소리 카드)

- `address`: 주소가 어디로 이어지는지 읽기. 안드로이드의 `StreamPointer`와 같은 규칙
- `connection`: 연결 하나. 끊기면 그걸로 끝이고 다시 여는 것은 `session`의 일
- `timeline`: 끊긴 앞뒤를 이어 붙이는 규칙. 안드로이드 녹음기(`stream_recorder.c`)에서 가져옴
- `session`: 방송국 하나를 자기 스레드에서 받고, 끊기면 `retry`의 간격으로 다시 엶. 받은 것은 풀지 않은 채로 쌓아 둠. `shelf`가 그 선반이고, 타임시프트(`shift_to`)는 듣는 자리를 선반 위에서 옮기는 것. 안드로이드 앱이 이 폴더를 그대로 복사해 쓰므로(`app/src/main/jni/timeshift/engine`) 여기서 고친 뒤 그쪽에도 복사할 것
- `player`: 모두를 묶음. 어느 함수도 네트워크를 기다리지 않음. 푸는 일은 이 스레드가 함
- `ring`: 소리가 시작하고 멎을 때 0.008초 동안 줄이고 키워서 "틱" 소리가 나지 않게 함

기록(`log`)에는 방송 주소의 서버 이름만 남김. 뒷부분에는 비밀번호나 그 사람만의 토큰이 있을 수 있음.

## 시험

```
third_party/build.sh linux
python3 tests/media.py build/media          # 시험 방송 만들기
tests/build.sh address                      # 또는 thread
export LD_LIBRARY_PATH=$PWD/build/ffmpeg-linux/lib
build/tests-address/unit
python3 tests/run.py build/tests-address/play build/media build/run 8
python3 tests/breaks.py build/tests-address/play build/media build/breaks ice/full.mp3 full.mp3
```

`tests/station.py`는 시계대로 흘러가는 가짜 방송국이고, 주소 하나로 고장을 냄. `tests/compare.py`는 나온 소리가 원본의 어디인지 찾아서 빠진 곳과 겹친 곳을 말함.
