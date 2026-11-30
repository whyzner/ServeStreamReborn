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

## 현재 검증 상태

| 검사 | 실제 관측 결과 |
| --- | --- |
| 디버그 및 계측 APK 빌드 | JDK 17 + Gradle 8.11.1 + SDK 36 + NDK 27.2.12479018에서 성공. 첫 빌드 8분 42초, Gradle 오프라인 재실행 18초. |
| 16KB 정렬 | ELF 라이브러리 21개(3 ABI), APK ZIP 정렬 모두 통과. |
| 파서 회귀 | JVM 재현 스크립트 10개 통과. HLS 헤더·태그, BOM/CRLF, HTML MIME, 일반 M3U/PLS와 웹페이지, SBS 방식 API 주소, KBS 형태 JSON, 본문 탐색 한도를 검사했다. |
| 스모크 종료 코드 | `bash -n` 통과. PASS만 있는 입력은 0, FAIL이 섞인 입력은 1을 반환했다. |
| API 36 앱 실행과 계측 | 진행 중. TCG 에뮬레이터가 ADB에 연결되어 API 36을 보고했다. 첫 APK 설치는 `Error: device is still booting.`으로 종료됐다. Google APIs 이미지에서는 두 차례, AOSP ATD 이미지에서는 한 차례 Android 시스템 watchdog 재시작이 발생했다. KVM을 사용하는 GitHub Actions에서 앱 실행과 계측 테스트를 검증한다. |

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
- Google APIs API 36 이미지의 부팅 실패 로그 핵심은 다음과 같다. 앱 설치 전 Android 기본 역할 초기화에서 재현됐다. Android 설정 서비스를 통한 제한 시간 변경 시도도 `Broken pipe (32)`로 끝났다. 이후 AOSP ATD API 36 이미지(`servestream-api36-atd`)에서도 앱 설치 전 main 스레드가 61초간 막혀 watchdog이 시스템을 재시작했다.

  ```text
  Watchdog: *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 67s
      at com.android.role.RoleService.maybeGrantDefaultRolesSync(RoleService.java:335)
      at com.android.role.RoleService.onUserStarting(RoleService.java:297)
  Watchdog: *** WATCHDOG KILLING SYSTEM PROCESS: Blocked in handler on main thread (main) for 70s
  ```

- KVM을 사용할 수 있는 GitHub Actions에서 재검증하기 위해 작업 브랜치에 한시적으로 기존 Android 빌드 워크플로의 push 트리거를 추가했다. 배포 조건은 `refs/heads/master`다.
- CI 라디오 호스트 `stream1.rcast.net`은 현재 프록시에서 `CONNECT tunnel failed, response 403`을 반환한다. 초안에 호스트 추가를 저장했다. 실제 SBS·EBS·MBC·KBS 방송, 네트워크 전환 및 실기기·차량 연동은 별도로 검증해야 한다.
- 이 클라우드 인스턴스에서 `/workspace/servestream-toolchain/`의 `build.log`, `build-repeat.log`, `check16k.log`, `emulator.log`와 `hls-check/`의 파서·장치 로그를 확인할 수 있다. 환경 초안은 검토 및 게시 단계가 남아 있다.
