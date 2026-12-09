# ServeStream Reborn 개발 인수인계

기준은 원격 `master`의 `2d0ee95`과 공개 릴리스 `v2.9.8`이다. 이 작업은 `codex/servestream-hls-handover`에서 진행한다. Git 커밋 수가 APK 버전에 반영되므로 검증 로그에 나온 APK 버전은 빌드 시점의 HEAD를 기준으로 해석한다.

## 기존 작업과 브랜치

| 대상 | 확인한 내용 |
| --- | --- |
| `master` | Metro 파노라마와 대화면 2분할, 테마별 설정 UI, 이미지 백업·복원, Android Auto, 방송 API 주소 재생이 커밋되어 있다. `7d86b65`에서 방송 주소를 돌려주는 API를 지원하고 `2d0ee95`에서 `text/html`로 응답하는 SBS 방식과 BOM을 처리했다. |
| `hls-test` | `master` 이후 실방송 재현, FFmpeg 진단 로깅, HLS 단일 스트림 처리 및 KBS JSON 테스트를 추가한 3개 실험 커밋이 있다. 끝 커밋은 `e4e15ba`이다. |
| `diag-sbs` | 방송사 응답, 토큰, 세그먼트, User-Agent를 조사한 임시 브랜치다. 끝 커밋은 `25f207c`이다. |
| `diag-restore` | `fe2b09f`의 방송국 10개 이미지 복원 검사가 `master`의 `0cbbe20`에 포함돼 있다. 브랜치 자체의 CI #65는 취소됐다. |
| `classic` | 독립 패키지 `net.sourceforge.servestream.classic`의 1.0.7 릴리스 브랜치다. 마지막 수정은 백업·복원 화면 상태바 아이콘 보정이다. |

공개 PR 목록에서 열린 PR 0개와 닫힌 PR 0개를 확인했다. [PR 목록](https://github.com/whyzner/ServeStreamReborn/pulls?q=is%3Apr)

기존 GitHub Actions는 [master #131](https://github.com/whyzner/ServeStreamReborn/actions/runs/46003398266), [hls-test #134](https://github.com/whyzner/ServeStreamReborn/actions/runs/46013177392), [classic #129](https://github.com/whyzner/ServeStreamReborn/actions/runs/45971200931)에 성공을 표시한다. 개별 테스트 로그 URL은 HTTP 404를 반환했다. 당시 스모크 스크립트는 개별 검사에서 FAIL을 기록해도 `exit 0`으로 종료했으므로 과거 실행 상태로 개별 테스트 결과를 확정할 수 없다.

## 이번 수정

- 번들 `AutoDetectParser`로 기존 경로를 재현했을 때, 두 세그먼트가 든 HLS 미디어 매니페스트에서 세그먼트 URL 두 개가 각각 트랙으로 등록됐다.
- Claude의 `hls-test` 수정안을 이어서 `#EXTM3U` 헤더와 줄 시작의 `#EXT-X-` 태그를 함께 확인한다. HLS 원본 주소는 단일 스트림으로 저장하고 재생한다. 일반 M3U는 기존 파서에서 여러 트랙으로 처리한다.
- URL 저장, 재생 큐 생성, `text/html` 응답의 재생/웹 탐색 분기에 같은 판별을 사용한다. 수정 범위는 Java 재생·저장 분기와 테스트 스크립트다.
- HLS와 일반 M3U를 함께 검사하는 계측 테스트를 추가했다. 스모크 결과에 FAIL이 하나라도 있으면 CI 종료 코드에 반영한다.

## 완료된 검증

| 검사 | 실제 관측 결과 |
| --- | --- |
| 디버그 및 계측 APK 빌드 | JDK 17 + Gradle 8.11.1 + SDK 36 + NDK 27.2.12479018에서 성공. 첫 빌드 8분 42초, Gradle 오프라인 재실행 18초. |
| 16KB 정렬 | ELF 라이브러리 21개(3 ABI), APK ZIP 정렬 모두 통과. |
| 파서 회귀 | JVM 재현 스크립트 10개 통과. HLS 헤더·태그, BOM/CRLF, HTML MIME, 일반 M3U/PLS와 웹페이지, SBS 방식 API 주소, KBS 형태 JSON, 본문 탐색 한도를 검사했다. |
| 스모크 종료 코드 | `bash -n` 통과. PASS만 있는 입력은 0, FAIL이 섞인 입력은 1을 반환했다. |
| 로컬 API 36 설치·실행 | AOSP ATD 부팅 완료 후 파일 전송 방식으로 앱·계측 APK 두 개 모두 설치 성공. `MainActivity`의 `topResumedActivity`와 Android의 `Displayed` 로그를 확인했다. |
| 로컬 계측 | `recognisesPointerReplies`, `hlsIsOneStreamAndM3uStaysAPlaylist`를 실행했다. 러너 결과는 `OK (2 tests)`다. |
| 로컬 HLS 재생 | 직접 HLS 주소는 `PLAYING(3)` 및 HTTP 200 세그먼트 4개를 확인했다. `text/html` API 응답은 HLS 주소로 연결되어 세그먼트 3개가 HTTP 200으로 내려왔고 세션에 원래 API 주소가 표시됐다. |
| GitHub Actions #135 | `14927af`에서 APK 빌드·업로드, 16KB 검사, Google APIs API 36/KVM 스모크 작업 성공. 스크립트는 계측 테스트 30건과 재생·회전·대화면·언어 등을 검사하며 FAIL이 있으면 종료 코드 1을 반환한다. [실행 결과](https://github.com/whyzner/ServeStreamReborn/actions/runs/46531861612) |

## 재실행과 오류 기록

```bash
source /workspace/servestream-toolchain/activate.sh
cd /workspace/ServeStreamReborn
gradle --no-daemon --max-workers=4 assembleDebug :app:assembleDebugAndroidTest
bash .github/scripts/check16k.sh
```

- 초기 래퍼 다운로드는 `UnknownHostException: services.gradle.org`로 중단됐다. 플랫폼 HTTPS 프록시와 CA를 Java에 설정하고, 공식 SHA-256으로 확인한 Gradle 배포본으로 복구했다.
- SDK 설치가 끝나기 전에 병행한 첫 빌드는 `NDK is not installed`로 실패했다. NDK의 `source.properties`가 생성될 때까지 설치를 마친 뒤 재실행해 해결했다.
- KVM을 사용할 수 없다. 기본 `-accel off` 실행은 `Software CPU emulation (-accel off) is not supported` 오류를 반환했고, 에뮬레이터가 안내한 `ANDROID_I_WANT_MY_TCG=yes`로 시작했다. 설치·시작 지침은 클라우드 환경 초안에도 저장했다.
- 초기 설치 오류 원문은 현재 인스턴스의 `hls-check/device-install-before-boot.log`에 있다. ADB의 `device` 상태와 패키지 서비스 시작을 확인한 후에도, `sys.boot_completed=1`이 될 때까지 Android가 설치를 거부했다.
- Google APIs API 36 이미지의 부팅 실패 로그 핵심은 다음과 같다. 앱 설치 전 Android 기본 역할 초기화에서 재현됐다. Android 설정 서비스를 통한 제한 시간 변경 시도도 `Broken pipe (32)`로 끝났다. AOSP ATD API 36 이미지(`servestream-api36-atd`)는 main 스레드가 61초간 막혀 watchdog이 한 차례 재시작한 뒤 부팅을 완료했다. 첫 부팅에 약 13분이 걸렸다.

  ```text
  Watchdog: *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 67s
      at com.android.role.RoleService.maybeGrantDefaultRolesSync(RoleService.java:335)
      at com.android.role.RoleService.onUserStarting(RoleService.java:297)
  Watchdog: *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 70s
  ```

- 작업 브랜치에서 #135를 실행하기 위해 추가한 임시 push 트리거는 검증 완료 후 제거했다. CI 원래 트리거에서 작업 브랜치를 다시 검증할 때는 워크플로의 `workflow_dispatch`로 브랜치를 선택한다.
- AOSP ATD의 부팅 후 `adb install -r -g`는 180초 제한에 걸려 종료 코드 124를 반환했다. `adb install --no-streaming -r -g <APK 경로>`로 두 APK를 설치해 해결했다. 앱을 차갑게 띄운 첫 `am start -W`는 `Status: timeout`을 출력했고, 이후 Android에 `Displayed`와 `topResumedActivity`가 기록됐다. 로컬 재생은 앱이 뜬 뒤 URL을 전달하고 ADB 역방향 포트 연결을 사용해 확인했다.
- CI 라디오 호스트 `stream1.rcast.net`은 현재 클라우드 프록시에서 `CONNECT tunnel failed, response 403`을 반환한다. GitHub Actions 스모크는 통과했다. 클라우드 초안에 호스트 추가, 설치 스크립트, AOSP ATD 기동 지침을 저장했다.
- 이 클라우드 인스턴스에서 `/workspace/servestream-toolchain/`의 `build.log`, `build-repeat.log`, `check16k.log`, `emulator.log`와 `hls-check/`의 파서·장치 로그를 확인할 수 있다. 환경 초안은 검토 및 게시 단계가 남아 있다.


## 미완료 및 미검증

- 실제 SBS·EBS·MBC·KBS 방송의 지역별 접속, 토큰 만료·재조회, Wi-Fi와 모바일 네트워크 간 전환을 실서비스 조건에서 확인해야 한다. 이번 로컬 검증은 직접 HLS와 SBS 형태의 HTML API 응답을 사용했다.
- 실제 폴더블 분할 화면·접힘 자세, Android Auto 실차 연결, 16KB 실기기 동작은 별도 기기에서 검증해야 한다. CI에서는 에뮬레이터 동작과 APK 정렬을 검사했다.
- ICY 곡 정보 개선, API 37 대응, Play Console 신고 및 스토어용 폴더블 자료는 로드맵에 남아 있다. [로드맵](docs/ROADMAP.md)
- #135 개별 스텝 원문 로그 URL은 HTTP 404를 반환했다. 위 CI 결과는 워크플로 상태와 실패를 종료 코드로 전달하는 해당 커밋의 스크립트로 확인했다. 로컬 상세 로그는 `hls-check/instrumentation-hls.log`, `http.log`, `pointer-validate.log`, `atd-install-retry.log`, `google-image-watchdog.log`에 있다.
- 환경 설정 초안의 검토·저장 및 게시가 남아 있다. 게시 후 새 인스턴스의 복원은 별도 확인 대상이다.

## 실방송 재생 검증 재개 기록

API 36 AOSP ATD의 부팅 상태를 확인하고 기존 APK에서 `recognisesPointerReplies`와 `hlsIsOneStreamAndM3uStaysAPlaylist`를 다시 실행했다. AndroidJUnitRunner 결과는 `OK (2 tests)`다.

실방송의 시작 주소에 HTTPS GET을 보냈다. 다음 다섯 호스트에서 모두 `curl: (56) CONNECT tunnel failed, response 403`과 `HTTP 000`을 관측했다. 현재 환경의 제한 정책에 의한 프록시 거부이며 방송사 응답, 지역 제한, 앱의 실제 방송 재생은 미검증이다.

| 방송 | 시작 호스트 |
| --- | --- |
| SBS 파워FM | `apis.sbs.co.kr` |
| EBS FM | `ebsonair.ebs.co.kr` |
| MBC 표준FM | `sminiplay.imbc.com` |
| KBS 2FM | `cfpwwwapi.kbs.co.kr` |
| CI 기준 방송 | `stream1.rcast.net` |

환경 설정 초안의 제한 네트워크 목록에 이 다섯 호스트를 저장했다. 현재 인스턴스에 적용하거나 게시하는 단계가 남아 있다.

Claude가 이어서 할 작업은 다음과 같다.

1. 적용된 네트워크 정책을 확인하고 SBS·EBS·MBC·KBS와 RCAST의 시작 주소를 각각 다시 요청한다. SBS 주소는 변경 이력 2.9.7, EBS·MBC·KBS 주소는 `origin/hls-test`의 `StreamPointerTest.java`에 있다. 리디렉션이나 매니페스트에서 추가 CDN이 확인되면 필요한 호스트만 허용 목록에 추가하고 서명 URL 및 토큰을 로그에서 가린다.
2. 앱으로 동일 주소를 열고 미디어 세션이 `PLAYING`에 진입하는지와 HLS가 여러 세그먼트에 걸쳐 지속되는지 확인한다. 외부 접근이 가능한 Android 환경을 사용하고, 클라우드 셸의 접속과 게스트 앱의 접속 결과를 각각 기록한다.
3. API 주소 표시 유지, 다시 열기 및 재연결 시 API 재요청을 확인한다. 지역 제한이나 토큰 만료는 방송사 응답과 실제 재생 로그를 확보한 경우에만 판정한다.

### MBC 재시도 주소

사용자가 제공한 MBC 표준FM(`sfm`)과 FM4U(`mfm`) 주소를 각각 HTTPS GET으로 재확인했다. 두 요청 모두 클라우드 프록시에서 `CONNECT 403, HTTP 000`으로 종료됐다. 두 주소의 시작 호스트인 `sminiplay.imbc.com`은 환경 초안에 있으며 실행 중인 인스턴스에 적용된 사용자 지정 호스트는 0개였다. 정책 적용 후 주소별 API 응답, 후속 CDN 접근, 앱 재생을 확인한다.

- 표준FM: https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=sfm
- FM4U: https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm

### MBC API 접속 복구 및 CDN 확인 (2026-12-01)

방송 시작 호스트 허용이 실행 환경에 적용된 뒤 사용자가 제공한 두 MBC API를 다시 요청했다.

| 채널 | 시작 API 응답 | 응답이 가리킨 HLS 호스트 | HLS 요청 |
| --- | --- | --- | --- |
| 표준FM (`sfm`) | HTTP 200, `text/html; charset=utf-8`, 본문에 HLS 주소 | `minisw.imbc.com` | 프록시 CONNECT 403, 원본 HTTP 응답 없음 |
| FM4U (`mfm`) | HTTP 200, `text/html; charset=utf-8`, 본문에 HLS 주소 | `minimw.imbc.com` | 프록시 CONNECT 403, 원본 HTTP 응답 없음 |

두 호스트를 기존 허용 목록과 함께 환경 초안에 저장했다. 실행 환경에서 두 CDN 호스트의 정책 적용을 확인한 뒤 각 API를 새로 요청하고 그때 받은 HLS 주소로 매니페스트와 오디오 세그먼트를 확인한다. 블로그의 MBC 직접 주소도 같은 두 호스트를 사용한다. 서명된 응답 URL과 토큰은 기록하지 않았다. [사용자 제공 방송 주소 목록](https://blog.bsod.kr/137)

두 채널의 Android 앱 재생과 재연결 시 API 재요청은 미검증이다. 두 채널의 앱 재생 검증이 성공하면 KBS → SBS → EBS 순서로 이어간다. 앞서 실시한 EBS FM 셸 확인에서는 마스터·미디어 매니페스트와 AAC 세그먼트 두 개가 HTTP 200으로 응답했고, FFmpeg가 12초 분량을 디코딩했다. EBS Android 앱 재생 검증은 MBC 이후에 진행한다.

### 실방송 셸 검증 및 Android 재검증 (2026-12-01)

EBS를 먼저 확인했다. 실행 환경의 인터넷 접근은 제한 해제 상태였다. 방송 요청에는 환경이 제공한 프록시와 TLS 검증을 사용했다. 서명 주소와 토큰은 출력하거나 저장소에 기록하지 않았다.

| 방송 | API와 HLS | 오디오 확인 |
| --- | --- | --- |
| EBS FM | 원본 마스터 및 같은 호스트의 미디어 재생목록 HTTP 200 | 연속 MPEG-TS 세그먼트 두 개 HTTP 200, AAC 44.1 kHz 스테레오 디코딩 성공 |
| MBC 표준FM / FM4U | 각 API, 마스터·미디어 재생목록 HTTP 200. 각 API를 다시 호출하면 새 서명 주소 반환 | 채널별 연속 세그먼트 두 개 HTTP 200, AAC 44.1 kHz 스테레오 디코딩 성공 |
| KBS 2FM | JSON API와 앱 파서가 선택한 기본 HLS 주소 HTTP 200. API의 보조 주소는 HTTP 404 | 기본 주소의 연속 세그먼트 두 개 HTTP 200, AAC 48 kHz 디코딩 성공 |
| SBS 파워FM | 변경 이력의 `powerfm/powerfm`은 API HTTP 200, 대상 매니페스트 HTTP 403. 블로그의 `powerpc/powerfm`은 API·마스터·미디어 재생목록 HTTP 200 | 대체 주소의 연속 MPEG-TS 세그먼트 두 개 HTTP 200, AAC 48 kHz 스테레오 약 20초 디코딩 성공 |

Android 앱의 EBS 원본 주소 검증을 먼저 시도했다. 로컬 AOSP API 36 TCG 에뮬레이터에서 Android 시스템 watchdog이 시스템 프로세스를 반복 종료해 `Broken pipe (32)`, `Can't find service: activity`, `DEAD_OBJECT`가 발생했다. KVM GitHub 러너에서 앱에 실제 방송 주소를 전달하고 원래 주소 표시, `PLAYING`, 활성 오디오 트랙을 35초간 확인하는 채널별 선택형 워크플로를 추가했다.

로컬 에뮬레이터의 시스템 재시작 후 앱에서 별도의 시작 크래시도 확인했다. `ImageCache.getDiskCacheDir`에서 사용 불가 상태의 외부 캐시가 null을 반환해 `File.getPath()`가 실패했고 `MiniControllerFragment`의 레이아웃 로드가 중단됐다. 외부 캐시가 없을 때 내부 캐시를 사용하도록 수정했다. 회귀 테스트 `FixesTest#imageCacheUsesInternalStorageWhenExternalCacheUnavailable`를 기존 스모크에 등록했다.

첫 KVM 실행 #136의 GitHub REST 작업 로그에서 다섯 채널 모두 `playing=1`, `audio_started=1`을 확인했다. 이 실행에서 `original_url=0`으로 중단된 것은 검증 스크립트가 MediaSession의 재생 제목을 소스 주소로 해석했기 때문이다. 주소 검사를 재생 서비스의 실제 경로(`mFileToPlay`)를 출력하는 진단 정보로 바꿨다. 최초 실행에서는 35초 지속 검사가 실행되지 않았다. [KVM 실행 #136](https://github.com/whyzner/ServeStreamReborn/actions/runs/46669535287)

수정 APK와 계측 APK를 로컬에서 빌드하고 설치했다. 외부 캐시 회귀 테스트와 HLS/M3U 회귀 테스트는 AndroidJUnitRunner에서 `OK (2 tests)`를 반환했다. 16 KB 정렬과 APK 서명도 확인했다. KVM #137의 기존 스모크 작업은 캐시 회귀를 포함해 43개 검사 통과, 0개 실패였다. 해당 워크플로 전체의 실패는 이전 주소 판정을 사용한 별도 실방송 작업에서 발생했다. [기존 스모크 #137](https://github.com/whyzner/ServeStreamReborn/actions/runs/46670233607/job/142724431242)

로컬 Android에서 EBS 원본 URL은 `UnknownHostException`으로 진행되지 않았다. 관리 프록시와 TLS 검증을 사용하는 루프백 릴레이를 통해 같은 EBS 실방송을 앱에 전달했다. 첫 검사와 36초 뒤 모두 `PLAYING`, 릴레이 주소 유지, 활성 오디오 트랙을 확인했다. 이 로컬 재생 실험에서 릴레이는 4개 세그먼트, 3,123,996바이트를 전달했다. 테스트 뒤 릴레이와 ADB 포트 연결을 종료했고 테스트 AVD의 watchdog 설정을 기본값으로 되돌렸다.

### 최종 실방송 Android 결과

KVM 실행 #139(`0394f37`)에서 다섯 채널의 원본 시작 주소를 Android 앱으로 열었다. 앱의 재생 서비스가 같은 소스 주소를 유지하고, MediaSession이 `PLAYING`이며 앱의 AudioTrack이 활성화된 상태를 35초 이상 확인했다. 서비스가 HTTPS 기본 포트 `:443`을 붙여 저장하는 경우도 같은 주소로 판정했다. 이 비교는 호스트·경로·쿼리와 기본 포트 외의 포트 차이는 그대로 검사한다. 앞선 #138은 기본 포트를 포함한 주소를 입력 문자열과 그대로 비교해 실패했다. [실방송 Android #139](https://github.com/whyzner/ServeStreamReborn/actions/runs/46672797471)

| 방송 | Android API 36 실방송 |
| --- | --- |
| EBS FM | 35초 이상 통과 |
| MBC 표준FM | 35초 이상 통과 |
| MBC FM4U | 35초 이상 통과 |
| KBS 2FM | 35초 이상 통과 |
| SBS 파워FM | 블로그의 `powerpc/powerfm` 주소로 35초 이상 통과 |

SBS에서 실제 재생에 성공한 시작 주소는 `https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y`다. 기존 `powerfm/powerfm` 주소의 매니페스트 403 사유는 확인되지 않았다. 실방송의 토큰 만료 시점까지 장시간 재생, 네트워크 전환에 따른 재연결 및 API 재요청의 실서비스 관찰, 실기기 검증은 남아 있다.

실방송 CI의 작업 브랜치 임시 push 조건은 제거했다. 기존 Android 빌드 워크플로의 수동 입력 `live_radio`로 다섯 채널의 실방송 작업을 선택할 수 있다. 수동 실방송 검사에서는 릴리스 작업이 건너뛰어진다.

## 2026-12-08 QR 스캔 제거

- 일반 ServeStream `4c9980d`와 Classic `9eb152f`에서 메인 메뉴의 스캔 항목, 외부 ZXing 실행과 결과 처리, 전용 아이콘과 번역을 제거했다. 이전 버전이 저장한 설치 안내 화면은 업데이트 후 표시 없이 닫히도록 했다.
- 두 버전 모두 로컬 앱·계측 APK 빌드가 통과했다. 정식 APK와 새 APK의 메뉴 리소스 및 DEX를 비교해 설정 항목 유지와 스캔 항목·ZXing 호출 제거를 확인했다.
- 일반 ServeStream GitHub Actions에서 빌드와 에뮬레이터 검사 44개가 통과했다. [일반 ServeStream 검사](https://github.com/whyzner/ServeStreamReborn/actions/runs/48028026106)
- Classic GitHub Actions에서 빌드, 에뮬레이터 기본 검사 20개, 계측 테스트 4개가 통과했다. [Classic 검사](https://github.com/whyzner/ServeStreamReborn/actions/runs/48028025625)

## 2026-12-09 GitHub Actions 릴리스 업로드

- 기존 Android 빌드 워크플로의 릴리스 작업에서 내장 `GITHUB_TOKEN`과 `contents: write`를 사용하도록 구성했다. 빌드와 기존 검사가 통과하면 버전 태그로 릴리스를 조회하거나 초안을 만들고, GitHub가 반환한 릴리스 ID와 `upload_url`에 APK를 업로드한다. 업로드를 검증한 뒤 초안을 게시한다.
- 수동 실행은 일반판 `master`, Classic `classic`에서 `publish_release`를 선택한다. 동일한 파일을 다시 빌드하면 SHA-256을 확인한다. 버전 태그의 커밋이나 기존 파일의 내용이 다르면 중단한다.
- `actionlint`, Bash 문법, 모의 GitHub API로 APK·ZIP 업로드, 초안 재시도, 중복 파일, 잘못된 업로드 URL, 401, 공개 저장소 차단을 검증했다.
- 원격 `whyzner/ServeStreamReborn`은 GitHub API에서 공개로 확인됐다. 설정은 비공개 저장소에서만 배포하도록 제한했고 로컬 작업 브랜치에 보관했다. 원격 적용과 실제 Actions 릴리스 업로드는 비공개 저장소를 확인한 뒤 검증할 항목이다.
