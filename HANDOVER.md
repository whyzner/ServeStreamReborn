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

## 창 (`src/app`)

- `window`: 창 하나를 직접 그림. 누를 수 있는 곳(`Spot`)은 그릴 때마다 새로 적으므로, 누르고 있는 동안에도 그려져야 함(✕가 그래서 안 눌렸음). 재생 중에는 0.08초마다 막대 세 개만, 0.5초마다 전체를 그림
- `paint`: 그리기. 앞서 그린 것이 남아 있어서(`RETAIN_CONTENTS`) 바뀐 곳만 그릴 수 있음. `radio`: 목록과 재생. `files`: 설정(`%APPDATA%\ServeStream`)과 기록(`%LOCALAPPDATA%\ServeStream`). `later.h`: 윈도우 7에 없을 수 있는 함수는 여기로 부름
- 윈도우 7은 Aero가 꺼져 있으면 제목이나 아이콘이 바뀔 때 옛 제목 표시줄을 우리 창 위에 그림(`quietly()`가 막음). 이름이 한글인 파일은 윈도우 7의 탐색기가 압축에서 풀지 못하므로 묶음 안의 이름은 영문으로 둠
- 튕긴 자리 읽기: 기록의 `ServeStream.exe+0x1234`를 `x86_64-w64-mingw32-addr2line -e build/ServeStream-x86_64.debug 0x140001234`로 (32비트는 `0x401234`)

## 시험

`tests/window.sh`는 Wine에서 창을 켜고 사람이 하듯 누르며 그림을 찍음. `tests/windows.py`는 진짜 윈도우용이고, GitHub에서 `gh workflow run android-build.yml --ref windows`로 돌림. 파일 이름이 안드로이드 것인 까닭은 그 파일 첫머리에 있음. artifact는 쓰지 않음(계정의 저장 한도). 소리 카드로 나간 소리는 `listen.exe`가 받아 적는데, 들리지 않는 신호음(표본율의 0.43배, 0.0004)을 같이 내므로 빈틈이 생기면 우리 것인지 PC가 멈춘 것인지 알 수 있음. 가상 서버는 1~2분에 한 번쯤 0.03초씩 멈춤. 프로그램이 늦었으면 기록에 "held up", 소리 카드에 넘긴 것이 떨어졌으면 "ran dry"가 남음.

```
third_party/build.sh linux
python3 tests/media.py build/media          # 시험 방송 만들기
tests/build.sh address                      # 또는 thread
export LD_LIBRARY_PATH=$PWD/build/ffmpeg-linux/lib
build/tests-address/unit
tests/build_windows.sh x86_64               # 윈도우용 시험 프로그램. tests/wine.sh로 돌림
build/tests-address/unit_app                # 목록, 백업, JSON (윈도우를 모르는 부분)
tests/phone.sh <안드로이드 저장소> <android.jar>   # 백업 파일을 앱의 진짜 코드로 확인
python3 tests/phone_player.py <안드로이드 저장소> build/media build/run-phone   # 안드로이드 앱의 재생기(C 코드 그대로)로 듣기
python3 tests/run.py build/tests-address/play build/media build/run 8   # 9300~9900 포트를 씀: 창 시험이 띄운 방송국(9800)이 남아 있으면 첫 시나리오가 실패함
python3 tests/breaks.py build/tests-address/play build/media build/breaks ice/full.mp3 full.mp3
```

`tests/station.py`는 시계대로 흘러가는 가짜 방송국이고, 주소 하나로 고장을 냄. `tests/compare.py`는 나온 소리가 원본의 어디인지 찾아서 빠진 곳과 겹친 곳을 말함.
