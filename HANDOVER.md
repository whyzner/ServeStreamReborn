# ServeStream Classic 실방송 인수인계

작업 브랜치는 `codex/classic-live-radio`다. 기준은 `origin/classic`의 `181682e` (Classic 1.0.7)이고, 이식의 기준은 Reborn 작업 브랜치의 `f9d44ca`와 그 브랜치의 실방송 Android 검사 #139다. Classic 앱 ID는 `net.sourceforge.servestream.classic`, Java 컴포넌트의 네임스페이스는 `net.sourceforge.servestream`이다. 시험 빌드는 기존 서명으로 업데이트 설치가 가능하도록 Classic 1.0.8, 버전 코드 9를 사용한다.

## 구현

- HLS 주소를 단일 항목으로 열고 저장한다. 일반 M3U의 여러 트랙과 실제 웹페이지 탐색을 유지한다.
- 시작 API가 텍스트, HTML MIME의 URL 본문 또는 JSON으로 응답하면 재생 시 실제 주소를 찾는다. 재생 큐에는 원래 API 주소가 남으며, 플레이어가 다시 열 때 API를 조회한다.
- 시작 화면은 외부 이미지 캐시 디렉터리를 사용할 수 없을 때 내부 캐시를 사용한다.
- 기존 Classic 검사에 HTML/JSON 판별, HLS/M3U 구분과 캐시 대체 계측 테스트를 추가했다. KVM CI 실방송 검사에서는 EBS, MBC 표준FM·FM4U, KBS 2FM, SBS 파워FM을 원본 시작 주소로 열고 원래 주소, `PLAYING`, 활성 AudioTrack을 35초간 확인한다. SBS는 앞서 통과한 `powerpc/powerfm` 주소를 사용한다.

## 검증과 이어받기

- 로컬 빌드는 `source /workspace/servestream-toolchain/activate.sh` 후 저장소 루트에서 `gradle --offline --no-daemon --max-workers=4 assembleDebug :app:assembleDebugAndroidTest`를 실행한다.
- 브랜치의 첫 검증 푸시로 Classic 기본 검사와 실방송 다섯 작업을 실행한다. 결과를 확인한 뒤 임시 브랜치 push 조건을 제거한다. 릴리스 작업은 `classic` 브랜치로 제한돼 있다.
- CI가 실패하면 GitHub Actions의 빌드와 각 채널 작업을 구분해서 검사한다. 공개 REST 작업 로그는 `/repos/whyzner/ServeStreamReborn/actions/jobs/<job-id>/logs`에서 확인할 수 있다. 앱 로그를 조사할 때 방송사가 발급한 서명 주소와 토큰은 가린다.

### 결과

- Classic APK와 계측 APK 로컬 빌드, APK 서명 검증, 3개 ABI의 라이브러리 21개와 APK ZIP의 16 KB 정렬 검사 통과. 첫 오프라인 빌드에는 Classic이 사용하는 ConstraintLayout 2.0.1 캐시가 없었고, 기존 Gradle 저장소에서 의존성을 받자 빌드가 성공했다.
- JVM 파서 검사 10개와 로컬 Android API 36 계측 테스트 3개 통과.
- GitHub Actions #140의 빌드와 EBS FM, MBC 표준FM·FM4U, KBS 2FM, SBS 파워FM 다섯 채널의 KVM/API 36 실방송 작업이 성공했다. 각 작업에서 원래 방송 주소 유지와 활성 AudioTrack, `PLAYING` 상태를 35초 이상 확인했다. 같은 실행의 기본 Classic 화면·동작과 계측 검사 작업도 성공했다. [실방송 실행 #140](https://github.com/whyzner/ServeStreamReborn/actions/runs/46741112075)
- 임시 작업 브랜치 push 조건은 제거했다. 실방송 검사는 워크플로의 수동 옵션 `live_radio`로 선택할 수 있다. 실방송 테스트 모드와 작업 브랜치에서는 릴리스가 생성되지 않는다. [Classic 1.0.8 시험 APK](https://github.com/whyzner/ServeStreamReborn/actions/runs/46741112075/artifacts/15539346526)

실기기 및 토큰 만료·네트워크 전환에 따른 장시간 재연결 검증은 별도 항목이다.

### SBS LOVE FM

사용자가 `lovepc/lovefm` 경로에서 재생을 확인했다. 클라우드에서도 시작 API가 HTTP 200 `text/html`로 `radiolive.sbs.co.kr`의 주소를 반환했고, 해당 주소에서 HTTP 200과 HLS 헤더 `#EXTM3U`를 확인했다. LOVE FM은 #140의 다섯 채널 Android CI 대상과 별개다.

시작 주소는 https://apis.sbs.co.kr/play-api/1.0/livestream/lovepc/lovefm?protocol=hls&ssl=Y 이다.
