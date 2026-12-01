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
