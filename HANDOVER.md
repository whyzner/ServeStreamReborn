# Claude 인수인계 — ServeStream Reborn 및 Classic

## 이어받을 브랜치

저장소는 [whyzner/ServeStreamReborn](https://github.com/whyzner/ServeStreamReborn)이다. Classic 작업은 이 문서가 있는 브랜치에서 이어간다.

| 대상 | 작업 브랜치 | 확인한 커밋과 상태 |
| --- | --- | --- |
| Reborn | `codex/servestream-hls-handover` | `f9d44ca`에 재생 수정과 검증 기록이 있다. [Reborn 상세 인수인계](https://github.com/whyzner/ServeStreamReborn/blob/codex/servestream-hls-handover/HANDOVER.md) |
| Classic | `codex/classic-live-radio` | `9a42ff8`은 검증한 1.0.8 APK의 소스 커밋이다. `f0a89ec`까지 CI 조건 정리와 검증 기록을 반영했고 `2cf7d2e`에서 LOVE FM 확인을 기록했다. [Classic 작업 브랜치](https://github.com/whyzner/ServeStreamReborn/tree/codex/classic-live-radio) |

기존 `master`는 `2d0ee95`, `classic`은 `181682e`(Classic 1.0.7)이다. 위 작업 브랜치에서 변경 사항을 검증했다. 병합과 정식 발행은 별도 단계다. Classic 1.0.8 시험 빌드는 버전 코드 9, 앱 ID `net.sourceforge.servestream.classic`이며 Java 네임스페이스는 `net.sourceforge.servestream`이다. 기존 Classic 서명을 사용한다.

## 적용한 변경

- HLS를 하나의 방송으로 열고 저장한다. 일반 M3U는 여러 트랙으로 처리하고, 실제 HTML 페이지는 웹 탐색에 사용한다.
- 방송 API가 일반 텍스트, `text/html` MIME의 URL 본문 또는 JSON으로 실제 스트림 주소를 반환하면 해당 주소로 재생한다. 큐에는 원래 API 주소를 보관하고 재생을 열 때마다 다시 조회한다.
- 외부 이미지 캐시를 사용할 수 없을 때 내부 캐시를 사용한다. 외부 캐시 경로가 null일 때 시작 화면이 크래시하는 문제를 수정했다.
- 실방송 CI는 앱의 `PLAYING`, 활성 `AudioTrack`, 재생 서비스가 보관하는 원래 방송 주소를 35초 이상 관찰한다. MediaSession의 표시 제목과 방송 주소를 혼동하지 않는다. 앱에 저장된 HTTPS 기본 포트 `:443`은 생략한 주소와 동등하게 비교한다.

## 최종 방송국 추가 주소

| 방송사 | 채널 | 앱에 저장할 URL |
| --- | --- | --- |
| EBS | EBS FM | `https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8` |
| MBC | 표준FM | `https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=sfm` |
| MBC | FM4U | `https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm` |
| KBS | 2FM 쿨FM | `https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/24` |
| SBS | 파워FM | `https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y` |
| SBS | LOVE FM | `https://apis.sbs.co.kr/play-api/1.0/livestream/lovepc/lovefm?protocol=hls&ssl=Y` |

MBC·KBS·SBS는 표의 시작 API 주소를 저장한다. 응답에 포함된 만료 가능한 URL과 토큰은 저장소와 진단 로그에서 가린다. [사용자 제공 방송 주소 목록](https://blog.bsod.kr/137)

## 검증 결과

| 범위 | 확인한 결과 |
| --- | --- |
| Reborn | EBS FM, MBC 표준FM·FM4U, KBS 2FM, SBS 파워FM의 Android API 36 실방송 재생이 각각 35초 이상 통과했다. 캐시 회귀를 포함한 일반 스모크 검사 43개와 로컬 계측 2개도 통과했다. [실방송 #139](https://github.com/whyzner/ServeStreamReborn/actions/runs/46672797471) · [일반 스모크 #137](https://github.com/whyzner/ServeStreamReborn/actions/runs/46670233607/job/142724431242) |
| Classic | 같은 5개 채널의 Android API 36 실방송 재생이 각각 35초 이상 통과했다. 기존 Classic 화면·동작 스모크 검사, 계측 3개, JVM 파서 검사 10개, APK 서명 및 3개 ABI의 라이브러리 21개와 APK의 16KB 정렬도 통과했다. [Classic CI #140](https://github.com/whyzner/ServeStreamReborn/actions/runs/46741112075) |
| SBS LOVE FM | 사용자가 `lovepc/lovefm` 재생을 직접 확인했다(실기기). 클라우드에서도 API와 반환된 HLS 재생목록이 모두 HTTP 200이었다. 2026-12-02에 Classic Android 자동 검사(`sbs-love`)도 2회 통과했다(아래 추가 확인). |

[Reborn 시험 APK](https://github.com/whyzner/ServeStreamReborn/actions/runs/46672797471/artifacts/15502935204) · [Classic 1.0.8 시험 APK](https://github.com/whyzner/ServeStreamReborn/actions/runs/46741112075/artifacts/15539346526)

## 재현과 남은 확인

1. Classic에서 JDK 17·Gradle 8.11.1·SDK 36·NDK 27.2.12479018을 사용한다. Codex 클라우드의 기존 도구는 `source /workspace/servestream-toolchain/activate.sh`로 활성화한다. 저장소 루트에서 `gradle --no-daemon --max-workers=4 assembleDebug :app:assembleDebugAndroidTest`를 실행한다. 캐시가 준비되면 `--offline`을 추가할 수 있다. 첫 오프라인 빌드에서 누락된 Classic의 ConstraintLayout 2.0.1은 기존 Gradle 저장소를 사용해 해결했다.
2. Android 실방송 확인은 GitHub Actions의 `live_radio` 옵션으로 실행한다. 임시 작업 브랜치 자동 실행 조건은 제거했다. 기본 Classic 검사와 실방송 검사 결과를 구분한다. 작업 브랜치 및 실방송 테스트 모드에서 릴리스 작업은 실행되지 않는다. 공개 작업 로그는 GitHub REST의 `/repos/whyzner/ServeStreamReborn/actions/jobs/<job-id>/logs`에서 확인할 수 있다.
3. ~~LOVE FM 자동화가 필요하면 기존 실방송 스크립트에 표의 주소로 별도 검사를 추가한다.~~ 2026-12-02 추가 완료(`sbs-love`). 기존 SBS 파워FM의 `powerfm/powerfm` API는 응답했으나 반환된 매니페스트는 HTTP 403이었다. 확인된 `powerpc/powerfm`을 사용한다. 그 403의 사유는 미확인이다.
4. 실기기 재생, 토큰 만료를 넘는 장시간 재생, Wi-Fi와 모바일 네트워크 전환 시 복구 및 실서비스 API 재요청 관찰은 남아 있다. 기록할 때 셸의 API·세그먼트 확인, Android 앱 재생, 실기기 결과를 각각 구분한다.

## 검증 범위 구분 (2026-12-02 정리)

| 채널 | Android CI 자동 검사 (에뮬레이터 API 36, 미국 GitHub 러너) | 실기기 (사용자) |
| --- | --- | --- |
| EBS FM | 통과 | 미확인 |
| MBC 표준FM | 통과 | 미확인 |
| MBC FM4U | 통과 | 미확인 |
| KBS 2FM | 통과 | 미확인 |
| SBS 파워FM (`powerpc/powerfm`) | 통과 | 미확인 |
| SBS LOVE FM (`lovepc/lovefm`) | 2026-12-02부터 통과 | **재생 확인** (사용자) |

- 위 5개 채널은 CI에서만 검증했다. 사용자가 직접 확인한 것은 LOVE FM뿐이다.
- LOVE FM의 CI 통과는 "API와 HLS가 해외에서도 열리고 앱이 재생한다"는 확인이고, 사용자 확인은 "한국의 실제 기기·망에서 들린다"는 확인이다. 서로 대신하지 않는다.

## 2026-12-02 Claude 추가 확인 (Classic, 브랜치 `codex/classic-live-radio`)

### 바꾼 것
- 실방송 검사에 `sbs-love`(LOVE FM) 추가: 스크립트 `.github/scripts/live-radio-smoke.sh`, 워크플로 matrix.
- 실방송 검사 뒤에 **네트워크 끊김·복구 검사** 추가: 35초 재생 확인 후 비행기 모드 20초 → 해제 → 120초 안에 다시 `PLAYING` + 원래 주소 유지 + AudioTrack 시작, 그 상태로 20초 유지.
- 앱: 방송 API를 조회할 때마다 logcat에 `StreamPointer: API resolved: <API 호스트> -> <방송 호스트>`를 남김(호스트만, 토큰·경로 없음). 복구 뒤 API를 다시 불렀는지 세는 데 사용. CHANGELOG 1.0.8에 기록.
- 복구 실패 시 앱 로그(주소의 `?` 뒤는 지움)를 작업 로그에 남김.

### 결과 (Android CI, `live_radio=true`)

| 실행 | EBS | MBC 표준 | MBC FM4U | KBS 2FM | SBS 파워 | SBS LOVE |
| --- | --- | --- | --- | --- | --- | --- |
| [#46783825436](https://github.com/whyzner/ServeStreamReborn/actions/runs/46783825436) 재생 35초 | 통과 | 통과 | 통과 | 통과 | 통과 | 통과 |
| 같은 실행, 네트워크 복구 | **실패** (120초 안에 복구 안 됨: playing=0, 원래 주소 유지=1, audio=0) | 13초, API 1→1 | 16초, 1→1 | 20초, 1→3 | 22초, 1→1 | 21초, 1→1 |
| [#46785075603](https://github.com/whyzner/ServeStreamReborn/actions/runs/46785075603) 재생 35초 | 통과 | 통과 | 통과 | 통과 | 통과 | 통과 |
| 같은 실행, 네트워크 복구 | 9초, API 0→0 | 1초, 1→3 | 12초, 1→1 | 14초, 1→1 | 29초, 1→2 | 17초, 1→1 |

기본 Classic 검사(`check`)는 두 실행 모두 통과.

### 해석과 남은 오류
- **EBS 복구 1회 실패(2회 중 1회)**: 고정 HLS 주소라 API 조회와 무관하다. 첫 실행에는 로그 수집이 없어 원인 미확인. 두 번째 실행부터 실패 시 앱 로그를 남기게 했으나 그 실행은 통과해서 로그가 없다. 간헐적 문제로 보고 다음 실행에서 재현되면 로그로 원인을 본다.
- **API 재요청**: 복구 대부분은 API를 다시 부르지 않았다(1→1). FFmpeg가 이미 받은 토큰 주소로 다시 연결해 이어 갔다는 뜻이고, 토큰이 살아 있는 동안은 정상이다. 앱이 재연결(트랙 종료 → 다시 열기)까지 간 경우에만 API를 다시 불렀다(MBC 1→3, KBS 1→3, SBS 1→2).
- 따라서 **토큰이 만료된 뒤 끊겼을 때 API를 다시 불러 새 토큰으로 복구되는지**는 아직 직접 확인하지 못했다. CI 작업 시간 한도(6시간)로 12시간 토큰 만료를 넘길 수 없다.

### 아직 남은 확인
1. 실기기: 5개 CI 채널의 한국 실기기 재생 (LOVE FM만 확인됨).
2. 토큰 만료(약 12시간)를 넘는 장시간 재생과, 만료 뒤 끊겼을 때의 API 재요청·복구.
3. 실기기 Wi-Fi ↔ 모바일 데이터 전환(에뮬레이터는 비행기 모드 켜고 끄기만 확인).
4. EBS 복구 간헐 실패 재현 시 로그 분석.
5. `powerfm/powerfm`(모바일용) 403: 2026-11-27 미국 GitHub 러너에서 User-Agent 3종 × Referer 3종 모두 403(LG U+ CDN)이었고 `powerpc`는 같은 곳에서 200이다. 모바일 경로만 해외(또는 비앱) 접근을 막는 것으로 보이나 국내망에서는 미확인.

## 2026-12-02 Reborn: Metro 넓은 화면 (브랜치 `codex/servestream-hls-handover`)
- 사용자 요청: 태블릿 가로·펼친 폴더블에서도 Metro Dark/Light를 바형과 똑같이(2분할 없음).
- 파노라마는 모든 화면에서 한 섹션씩, 알림에서 여는 Metro 재생 화면도 넓은 화면 1단(다른 테마의 2분할은 그대로), now playing 버튼 줄을 그림 바로 옆에 붙임.
- [일반 스모크 #46784121357](https://github.com/whyzner/ServeStreamReborn/actions/runs/46784121357) 43개 통과. 새 검사 "펼친 폴더블(1840×1840)·태블릿 가로(2560×1600)에서 한 섹션씩, 버튼이 그림 옆" 통과, 캡처 `metro_dark_wide_*`, `metro_dark_tablet_land_*` 확인.
- 실기기: **Galaxy Z Fold8에서 화면 정상 확인(사용자, 2026-12-02)**.
- 2026-12-03 사용자 보고: **탭 S10 FE 5G에서 now playing이 허전함**(그림이 480dp 상한에 걸려 작고, 가로에서는 오른쪽 절반이 빔).
  - 수정: 세로는 그림 크기 상한 제거(화면 너비만큼). 너비가 높이의 80% 이상인 창(가로, 거의 정사각형인 펼친 폴더블)은 옆 배치: 그림은 높이만큼, 오른쪽 위에 큰 제목, 오른쪽 아래에 진행 줄·재생 버튼. 알림에서 여는 Metro 재생 화면도 넓은 화면 크기 상한 제거, 태블릿 가로는 가로 배치.
  - 시행착오: 첫 시도에서 정사각형(1840×1840)은 세로 배치로 남아 그림이 화면의 38%뿐이라 자동 검사 실패 → 비율로 고르게 바꿈. 두 번째는 버튼 줄이 그림에서 떨어지고 재생 버튼이 화면 밖으로 넘침 → 버튼 줄을 그림에 붙이고 간격을 줄임.
  - [일반 스모크 #47129048240](https://github.com/whyzner/ServeStreamReborn/actions/runs/47129048240) 43개 통과(펼친 폴더블·태블릿 가로·태블릿 세로에서 "화면을 채우는지" 검사 포함). 캡처는 Metro Dark만 자동 확인, Metro Light는 같은 레이아웃.
  - 시험판 APK: [test-metro-fill-20261203](https://github.com/whyzner/ServeStreamReborn/releases/tag/test-metro-fill-20261203) (프리릴리스, 최신 표시는 v2.9.8 유지)
  - **실기기 (사용자, 2026-12-04): 탭 S10 FE 5G 세로·가로, Metro Dark·Light, 재생 전·재생 중 모두 정상.**
  - **실기기 (사용자, 2026-12-04): vivo X300 Ultra 가로에서 문제** — 높이가 낮아 재생 버튼이 그림 아래쪽에서 잘리고, 오른쪽 제목(32sp)이 휴대폰 가로에는 너무 큼. 사용자 요청에 따라 Fold8 결과까지 본 뒤 함께 수정 예정.
  - **실기기 (사용자, 2026-12-04): Galaxy Z Fold8 접은 화면(세로)·펼친 화면, Metro Dark·Light, 재생 전·재생 중 모두 정상.**
  - 다음 수정(바형폰 가로, Dark·Light 둘 다)은 **사용자가 X커버5 결과를 본 뒤** 빌드한다(사용자 지시).
  - **실기기 (사용자, 2026-12-04): X커버5 가로도 X300 Ultra와 같은 문제** → 바형폰 전체 문제로 보고 수정.
  - 주의(오류 기록): 사용자 지시 전에 바형폰 가로 수정 커밋 `d101a58`을 먼저 올린 적이 있다(빌드·배포는 하지 않음). 사용자가 "결과 보고 시작하자"고 지적함. 이후 작업은 X커버5 결과를 받은 뒤 진행했다.
  - 수정: 높이 480dp 미만 가로 화면 전용 촘촘한 배치(`layout/fragment_metro_now_playing_side.xml` + `values/metro_np_side.xml`), 태블릿·폴더블용은 `layout-h480dp`·`values-h480dp`로 분리해 사용자 확인 받은 모양 그대로 유지. 같은 낮은 화면에서는 파노라마 머리글도 작게(46→30sp, 섹션 제목 26→20sp).
  - 시행착오: (1) 그림이 화면의 32%뿐·제목 잘림 → 머리글 축소, (2) 정사각형 기준 검사 오판 → 검사 보정, (3) 셔플·반복·재생목록 열 중 재생목록 버튼이 3dp 잘림 → 전용 배치로 버튼 36dp, "1 / 1"을 진행 줄 끝으로.
  - [일반 스모크 #47214572065](https://github.com/whyzner/ServeStreamReborn/actions/runs/47214572065) 43개 통과. 바형폰 가로 2종(1480×720@320 = 높이 360dp, 2576×1171@560 = 약 335dp)에서 재생 버튼·재생목록 버튼·제목·부제가 잘리지 않는지 검사, 캡처로 휴대폰 세로·태블릿 가로가 그대로인지 확인.
  - 시험판 APK: [test-metro-phone-land-20261204](https://github.com/whyzner/ServeStreamReborn/releases/tag/test-metro-phone-land-20261204). 실기기(X300 Ultra, X커버5 가로) 확인은 남음.
  - **실기기 (사용자, 2026-12-04 08:11): vivo X300 Ultra 가로, Metro Dark·Light 정상** — 재생 버튼·셔플/반복/재생목록·제목·부제 모두 잘림 없음. X커버5 가로는 사용자가 퇴근 후 확인 예정.
  - **실기기 (사용자, 2026-12-06): Galaxy XCover5 가로, Metro 정상.** 바형폰 가로 수정은 X300 Ultra·X커버5 모두 확인 완료.
  - **실기기 (사용자, 2026-12-04 08:00): Galaxy Z Fold8 커버 화면 가로, Metro Dark·Light 정상** (높이 480dp 이상으로 판정돼 태블릿과 같은 큰 배치, 잘림 없음).

## 2026-12-05 튕김 보고 (Reborn)
- 사용자 보고: `IllegalStateException: Can not perform this action after onSaveInstanceState` — `UrlListFragment.dismissDialog` ← `onMusicRetrieverPrepared` ← `DetermineActionTask.onPostExecute`. 줄 번호로 Reborn(master·작업 브랜치) 코드로 확인.
- 원인: URL 확인(DetermineActionTask)이 끝나기 전에 앱을 나가 화면 상태가 저장된 뒤, "Opening URL" 상자를 `dismiss()`로 닫음.
- 수정(Reborn `codex/servestream-hls-handover`, Classic `codex/classic-live-radio` 둘 다, Classic은 같은 코드라 예방): 상자 열기·닫기를 `dismissAllowingStateLoss`/`commitAllowingStateLoss`로(방송국 목록·폴더 탐색·URL 추가·재생 화면). 화면이 사라진 뒤에도 재생은 앱 컨텍스트로 시작, 웹 폴더 탐색은 상태 저장 뒤면 건너뜀.
- 테스트: Reborn 스모크에 `FixesTest#openingUrlFinishesInTheBackground` 추가(상자 띄우고 홈 → 상태 저장 확인 → 확인 완료 호출). [#47515569485](https://github.com/whyzner/ServeStreamReborn/actions/runs/47515569485) 44개 통과. Classic 기본 검사 [#47515604429](https://github.com/whyzner/ServeStreamReborn/actions/runs/47515604429) 통과(Classic에는 이 경우의 자동 테스트 없음).
- 한계: 수정 전 코드에서 새 테스트가 실패하는지는 따로 돌려 보지 않았다.
- 시험판 APK: [test-crash-fix-20261205](https://github.com/whyzner/ServeStreamReborn/releases/tag/test-crash-fix-20261205) (Metro 바형폰 가로 수정 포함). 실기기 재현 확인 남음.

## 2026-12-06 정식 발행
- **Classic 1.0.8** (`classic` 브랜치 = 이 작업 브랜치, 08:33 커밋 f850edc, [배포 실행 #47583118390](https://github.com/whyzner/ServeStreamReborn/actions/runs/47583118390) build·check·release 통과). 방송 API·HLS 재생과 "Opening URL" 튕김 수정 포함.
  - **실기기 (사용자, 2026-12-06 08:49): SBS `powerpc/powerfm` 재생 정상.**
  - 1.0.8 실방송 자동 검사(#47583799234)는 진행 중에 확인을 멈춰 결과 미확인.
- **Reborn 2.12.6**: `codex/servestream-hls-handover`를 master로 정식 발행(커밋 9f8fc11, 수정 횟수 126 → 2.12.6). Metro 넓은 화면·가로 배치, 방송 API·HLS, "Opening URL" 튕김 수정 포함.

## 2026-12-06 저녁 실기기 확인과 남은 일 (Codex에게 넘김)

### 사용자 확인
- **실기기 (사용자, 2026-12-06 18:57): 나머지 방송(EBS FM, MBC 표준FM·FM4U, KBS 2FM, SBS 파워FM) 모두 재생 정상.** 이로써 CI 6개 채널 전부 실기기 확인 완료.
- **"Opening URL" 중 앱을 나가는 튕김: 실기기에서 재발 없음** (사용자).

### Classic 1.0.8 실방송 검사 결과 ([#47583799234](https://github.com/whyzner/ServeStreamReborn/actions/runs/47583799234))
- 6개 채널 모두 35초 재생 통과.
- 네트워크 끊김(비행기 모드 20초) 뒤: KBS·LOVE·MBC 2종·EBS 통과, **SBS 파워FM 실패** — `playing=1 original_url=1 audio_started=0` (재생 상태로는 돌아왔지만 소리가 다시 나지 않음). 2026-12-02 EBS의 1회 실패와 같은 유형의 간헐 실패로 보임. 원인 미확인.

### Codex에게 부탁할 테스트 (사용자 지시)
1. **오래 듣기 (토큰 만료 넘기기)**
   - 대상: SBS 파워FM `https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y` (토큰 약 12시간), 가능하면 MBC·KBS도.
   - 앱: Reborn 2.12.6, Classic 1.0.8.
   - 13시간 이상 연속 재생해 끊김 여부를 기록. 끊겼다면 다시 연결될 때 logcat `StreamPointer: API resolved` 줄(Classic)이 늘었는지, 새 토큰으로 이어졌는지 확인. Reborn에는 이 로그가 아직 없으니 필요하면 같은 로그를 추가.
   - GitHub Actions 한 작업은 6시간 한도라 CI로는 불가. 실기기나 오래 켜 둘 수 있는 에뮬레이터 필요.
2. **망 전환 (Wi-Fi ↔ 모바일 데이터)**
   - 실기기에서 재생 중 Wi-Fi 끄기/켜기, 모바일 데이터로 넘어가기, 다시 Wi-Fi로 돌아오기. 각 경우 소리가 다시 나는지와 걸린 시간을 기록.
   - 에뮬레이터 검사는 비행기 모드 켜고 끄기만 했다(`.github/scripts/live-radio-smoke.sh` 끝부분).
3. **네트워크 복구 뒤 소리가 안 나는 간헐 실패 원인**
   - `playing=1`인데 AudioTrack이 시작되지 않는 경우. 실패 시 앱 로그가 작업 로그에 남도록 이미 해 둠(주소의 `?` 뒤는 지움). 재현될 때 그 로그로 FFmpeg 재연결·HLS 재요청 흐름을 볼 것.

### 정리 (사용자가 삭제 결정, 2026-12-06 19:02) — **Codex가 지울 것**
Claude 세션은 GitHub 삭제 권한이 막혀 있어(릴리스·태그·브랜치 삭제 모두 HTTP 403) 지우지 못했다. 아래를 지워 달라.
- 시험판 릴리스와 같은 이름의 태그: `test-metro-fill-20261203`, `test-metro-phone-land-20261204`, `test-crash-fix-20261205`, `radio-test-reborn-2.11.0-classic-1.0.8`
- 임시 브랜치: `diag-sbs`(SBS 조사·시험판 올리기용 워크플로), `hls-test`(HLS 시험 빌드)
- 지운 뒤 확인: 최신 릴리스는 `v2.12.6`, Classic은 `classic-v1.0.8` 그대로인지.

## 2026-12-06 Codex 검증과 저장소 정리

- GitHub에서 위 시험판 릴리스 4개, 같은 이름의 태그 4개, `diag-sbs`와 `hls-test` 브랜치를 삭제했다. 릴리스 목록과 원격 Git 참조로 삭제를 확인했다. 최신 정식 Reborn은 `v2.12.6`(`9f8fc11`), 정식 Classic은 `classic-v1.0.8`(`f850edc`)이다.
- 기존 Classic 실패 로그의 SBS 파워FM은 네트워크가 돌아온 뒤 일단 복구 조건을 충족했고, 이후 20초 유지 검사에서 `playing=1 original_url=1 audio_started=0`으로 실패했다. EBS의 이전 실패는 첫 복구 조건을 충족하지 못한 `playing=0 original_url=1 audio_started=0`이어서 공통 원인은 확인되지 않았다.
- Classic CI에서 초기 복구 시간 초과와 복구 후 유지 실패에 같은 진단 로그를 남기도록 보완했다(`eb91c5f`). URL은 호스트까지만 남기며 오디오 트랙은 앱 UID로 걸러 낸다. 앱의 재생 코드와 UI는 변경하지 않았다.
- [Classic CI #47638276688](https://github.com/whyzner/ServeStreamReborn/actions/runs/47638276688) 빌드·기본 검사·실방송 6채널 통과. 모두 35초 재생 후 비행기 모드 20초, 복구 후 20초 유지를 통과했다. SBS 파워FM 무음과 EBS 복구 실패는 이 실행에서 재현되지 않았다.

| Classic 채널 | 연결 복구까지 | 방송 API 조회 수 |
| --- | ---: | ---: |
| EBS FM | 약 13초 | 0 → 0 |
| MBC 표준FM | 약 14초 | 1 → 1 |
| MBC FM4U | 약 26초 | 1 → 2 |
| KBS 2FM | 약 15초 | 1 → 1 |
| SBS 파워FM | 약 10초 | 1 → 1 |
| SBS LOVE FM | 약 14초 | 1 → 1 |

- SBS 파워FM 실방송 API에서 받은 JWT 표본의 `exp - iat`는 `43200`초였다. 표본의 발급 시각은 2026-12-06 19:29:17 KST, 만료 시각은 2026-12-07 07:29:17 KST였다. 만료 시점의 CDN 응답·앱 재생·재발급 여부는 별도 확인이 필요하다.
- 실기기 Wi-Fi와 이동통신 전환은 검증 대기 중이다. Cloud ADB에 실제 Android 기기가 연결되지 않았다. 현재까지의 CI 결과는 에뮬레이터 비행기 모드 검사다.
- [Reborn CI #47638730662](https://github.com/whyzner/ServeStreamReborn/actions/runs/47638730662) 정식판 소스 `9f8fc11`의 디버그 빌드에서 EBS, MBC 표준FM·FM4U, KBS 2FM, SBS 파워FM 모두 35초 재생을 통과했다. 이 Reborn 워크플로에는 비행기 모드 복구 검사가 없다.
- [두 번째 Classic CI #47638920455](https://github.com/whyzner/ServeStreamReborn/actions/runs/47638920455) 빌드·기본 검사, 6채널 초기 35초 재생, SBS 파워FM을 제외한 5채널 복구가 통과했다. SBS 파워FM은 비행기 모드를 해제한 뒤 120초 안에 복구되지 않았다(`playing=0 original_url=1 audio_started=0`). 앱 UID의 오디오 구성은 `state:stopped`였다. `onError`로 찍힌 시스템 로그는 Google 앱 PID에서 발생했다. Classic 앱 오류와 API 재요청을 확인하기 위해 실패 로그를 UID로 제한하고 API 조회 건수를 항상 남기도록 보완했다.

### Classic 오류 처리 수정

- `MultiPlayer`가 준비·재생 오류 메시지에 `what=ERROR`를 지정하지 않아 재생 서비스가 무시하던 경로를 수정했다(`1a2ec92`). 재생 중이던 라이브 스트림에서 최종 오류가 발생하면 현재 방송 주소를 다시 여는 기존 재연결 절차를 사용한다. 사용자가 멈추거나 다른 주소를 열면 대기 중인 재연결을 취소한다.
- 위 메시지 유형을 확인하는 Android 회귀 테스트를 추가했다. 로컬 `:app:assembleDebug :app:assembleDebugAndroidTest` 빌드는 통과했다. SBS 파워FM의 모든 간헐 실패가 이 오류 전달 문제에서 비롯됐는지는 아직 확인되지 않았다.

## 2026-12-08 QR 스캔 제거

- Classic `9eb152f`와 일반 ServeStream `4c9980d`에서 메인 메뉴의 스캔 항목, 외부 ZXing 실행과 결과 처리, 전용 아이콘과 번역을 제거했다. 이전 버전이 저장한 설치 안내 화면은 업데이트 후 표시 없이 닫히도록 했다.
- 두 버전 모두 로컬 앱·계측 APK 빌드가 통과했다. 정식 APK와 새 APK의 메뉴 리소스 및 DEX를 비교해 설정 항목 유지와 스캔 항목·ZXing 호출 제거를 확인했다.
- Classic GitHub Actions에서 빌드, 에뮬레이터 기본 검사 20개, 계측 테스트 4개가 통과했다. [Classic 검사](https://github.com/whyzner/ServeStreamReborn/actions/runs/48028025625)
- 일반 ServeStream GitHub Actions에서 빌드와 에뮬레이터 검사 44개가 통과했다. [일반 ServeStream 검사](https://github.com/whyzner/ServeStreamReborn/actions/runs/48028026106)

## 2026-12-09 GitHub Actions 릴리스 업로드

- 기존 Android 빌드 워크플로의 릴리스 작업에서 내장 `GITHUB_TOKEN`과 `contents: write`를 사용하도록 구성했다. 빌드와 기존 검사가 통과하면 버전 태그로 릴리스를 조회하거나 초안을 만들고, GitHub가 반환한 릴리스 ID와 `upload_url`에 APK를 업로드한다. 업로드를 검증한 뒤 초안을 게시한다.
- 수동 실행은 일반판 `master`, Classic `classic`에서 `publish_release`를 선택한다. 동일한 파일을 다시 빌드하면 SHA-256을 확인한다. 버전 태그의 커밋이나 기존 파일의 내용이 다르면 중단한다.
- `actionlint`, Bash 문법, 모의 GitHub API로 APK·ZIP 업로드, 초안 재시도, 중복 파일, 잘못된 업로드 URL, 401, 공개 저장소 차단을 검증했다.
- 원격 `whyzner/ServeStreamReborn`은 GitHub API에서 공개로 확인됐다. 설정은 비공개 저장소에서만 배포하도록 제한했고 로컬 작업 브랜치에 보관했다. 원격 적용과 실제 Actions 릴리스 업로드는 비공개 저장소를 확인한 뒤 검증할 항목이다.

## 2026-12-12 APK 빌드와 인수인계

| APK | 빌드 커밋 | SHA-256 |
| --- | --- | --- |
| `ServeStream-2.12.9-b91e513.apk` | `b91e5138b902aa5735089ac9ccbb4a08633077a5` | `64cc7a36bf788d553a084573f20b679c24392a7f2121713cfb2951465fa8271a` |
| `ServeStreamClassic-1.0.8-ca873ca.apk` | `ca873ca23ccb3aebaae684b8a9ac5ae1175c120d` | `843b2234c329a361ede6d78f5a4f7aaa94afb7f91febf3d6206742a28dc21a13` |

- Cloud의 `/workspace/servestream-apks-2026-12-12`에 두 APK를 보관했다. `:app:assembleDebug`, 16KB 정렬, 기존 정식 APK와 서명 인증서 일치, APK에 설정 메뉴가 있고 스캔 메뉴가 빠진 것을 각각 확인했다. 이번 APK의 설치와 재생은 아직 확인하지 않았다.
- GitHub API에서 `whyzner/ServeStreamReborn`의 현재 공개 범위가 `public`임을 다시 확인했다. 비공개 조건에 맞는 업로드 대상이 확정될 때까지 실제 업로드를 보류했다. 기존 Releases에는 일반 `v2.12.6`, Classic `classic-v1.0.8`이 있다. 현재 Classic APK의 소스 커밋은 기존 `classic-v1.0.8` 태그의 커밋과 다르므로, 정식 게시에는 새 Classic 버전 태그가 필요하다.
- Classic 1.0.8 정식 APK의 SBS 파워FM 원본 주소 장시간 검사는 Cloud API 30에서 8시간 4분 25초 지점까지 기록됐다. 1,019번 표본 중 확인 가능한 939번에서 `PLAYING`, 원본 주소, 활성 AudioTrack을 확인했고, 나머지 80번은 ADB 응답이 없었다. 13시간 연속 재생, 12시간 토큰 만료 후 재발급, Reborn 장시간 재생과 실기기 Wi-Fi ↔ 모바일 데이터 전환은 확인이 필요하다. 원본 기록은 `/workspace/radio-endurance/classic-api30.log`에 있다.
- 사용자는 FM4U 재생을 확인했다. [Classic CI #47639973538](https://github.com/whyzner/ServeStreamReborn/actions/runs/47639973538)에서 FM4U는 초기 35초 재생을 통과했고 비행기 모드 해제 뒤 120초 복구 검사에서 실패했다. [후속 CI #47640303240](https://github.com/whyzner/ServeStreamReborn/actions/runs/47640303240)에서는 FM4U와 SBS 파워FM을 포함한 5채널이 복구 검사를 통과했고 KBS 작업이 실패했다. KBS 실패 세부 로그는 확인이 필요하다.

## 2026-12-12 GitHub 시험 릴리스 게시 완료

- 사용자 승인 후 두 APK를 공개 GitHub 시험 릴리스 `apk-test-20261212`에 게시했다. Release ID는 `479145784`이며 배포는 GitHub Actions의 내장 `GITHUB_TOKEN`으로 수행했다. 정식 릴리스 목록의 최신판은 `v2.12.6`이고 정식 Classic은 `classic-v1.0.8`이다. [시험 릴리스](https://github.com/whyzner/ServeStreamReborn/releases/tag/apk-test-20261212) · [게시 실행](https://github.com/whyzner/ServeStreamReborn/actions/runs/48928896745)
- 공개 APK는 위 로컬 APK와 동일한 소스 커밋을 Actions에서 다시 빌드한 파일이다. 아래 SHA-256은 공개 링크로 두 APK를 각각 다시 내려받아 확인했다.

| APK | GitHub Actions 검증 | 공개 파일 SHA-256 |
| --- | --- | --- |
| [일반 ServeStream 2.12.9 APK](https://github.com/whyzner/ServeStreamReborn/releases/download/apk-test-20261212/ServeStream-2.12.9-b91e513.apk) | 빌드·16KB 정렬·Android 검사 44개 통과. [실행](https://github.com/whyzner/ServeStreamReborn/actions/runs/48927452630) | `e01d4b8a9e5a9411ce308c947812a57a66b3ff5dcbd4dc18334f231b88762dce` |
| [ServeStream Classic 1.0.8 APK](https://github.com/whyzner/ServeStreamReborn/releases/download/apk-test-20261212/ServeStreamClassic-1.0.8-ca873ca.apk) | 빌드·16KB 정렬·기본 검사 20개·계측 테스트 4개 통과. [실행](https://github.com/whyzner/ServeStreamReborn/actions/runs/48927452215) | `cb74d920500d7715c4bcc8cd12d4660ab0816ee1a8909f1557a50b1cfc9dad98` |

- 첫 게시 작업은 러너에 설치된 Build Tools 37.0.0을 선택한 뒤 서명 확인 단계에서 중단됐다. 빌드 작업과 같은 Build Tools 35.0.0 및 Java 17을 사용해 재실행했고 두 APK 게시에 성공했다. [첫 게시 실행](https://github.com/whyzner/ServeStreamReborn/actions/runs/48928794577)

## 2026-12-12 Claude: KBS 복구 실패 분석, 토큰 만료 검사, 신버전 반영

### KBS 복구 실패 원인 ([#47640303240](https://github.com/whyzner/ServeStreamReborn/actions/runs/47640303240) KBS 작업 로그)
1. 비행기 모드가 켜지는 순간 앱이 재연결 중이었다. 방송 API 조회(`HTTPRequestTask`)가 `SocketTimeoutException`(Socket closed)으로 실패했다.
2. 조회 실패 시의 기존 대비책은 "주소를 그대로 재생기에 넘기기"(예전 Shoutcast용)라서, KBS **API 주소(JSON)**가 시스템 재생기 → FFmpeg 순으로 열렸다. 둘 다 실패했다(`avformat_open_input failed: -1094995529` = 데이터 형식 아님).
3. 그 사이 재연결 대기·일시정지 상태가 꼬여 `handleError` → "Failed to open file for playback"로 멈췄고, 네트워크가 돌아온 뒤에도 다시 열지 않았다. API 조회 수 1 → 1.
- 같은 날 새 수정의 첫 실행에서도 SBS·EBS가 `playing=1 audio=0`으로 실패했다. 로그상 네트워크 오류 뒤 재생기가 늦게 낸 오류(-38) 때문에 MultiPlayer가 API 주소를 "다른 재생기로 다시 시도"해서 준비 상태로 멈춰 있었다.

### 수정 (Classic `c198610`과 그 다음 커밋, Reborn 같은 내용)
- `HTTPRequestTask`: 시간 초과·호스트 없음·연결 거부/끊김(`SocketException` 계열)은 "네트워크 탓"으로 구분해 `onHTTPRequestNetworkError`로 알림. `ProtocolException`(예전 Shoutcast "ICY 200 OK")은 예전처럼 주소를 그대로 시도.
- `MultiPlayer`: 네트워크 오류면 재생기에 주소를 넘기지 않고 서비스에 오류 전달, 이후 다른 재생기로 재시도도 막음.
- `MediaPlaybackService.scheduleLiveReconnect`: 네트워크가 없으면 재연결 횟수(최대 10)를 쓰지 않고 3초마다 다시 확인. 다시 열 때 API도 새로 조회.
- Reborn에는 Codex의 Classic 수정 `1a2ec92`(재생기 오류를 서비스에 전달해 라이브 재연결)와 `1df3a55`(다른 주소를 열면 대기 중 재연결 취소)도 함께 가져왔다. Reborn에도 `StreamPointer: API resolved` 로그 추가.

### 토큰 만료 검사 (새 자동 검사 `token-expiry`)
- 13시간 실재생은 CI 6시간 한도로 불가 → `.github/scripts/token_expiry_proxy.py`: GitHub 러너에서 도는 가짜 방송 API. SBS처럼 주소 한 줄(text/html)을 돌려주되 주소의 토큰이 **60초 뒤 만료**(403). 실제 소리는 EBS FM 공개 HLS를 중계. 에뮬레이터에서는 `http://10.0.2.2:8765/api/live`.
- 판정: 270초 동안 토큰 발급 수(앱이 API를 다시 불렀는지), 만료로 거절된 요청 수, 오디오 조각 사이 최대 간격(60초 넘으면 실패), 마지막에 재생 중인지.

### 결과
| 실행 | 결과 |
| --- | --- |
| [Classic #48955675837](https://github.com/whyzner/ServeStreamReborn/actions/runs/48955675837) (최종 수정) | 기본 검사 통과, 실방송 6채널 35초 재생·비행기 모드 복구 모두 통과, `token-expiry` 통과: 토큰 6개 발급(만료 5번 넘김), 조각 22개, 최대 간격 31초 → 다음 실행 19초 |
| [Reborn 실방송 #48955734911](https://github.com/whyzner/ServeStreamReborn/actions/runs/48955734911) | 7개 중 6개 통과(`token-expiry` 토큰 6개, 최대 간격 19초). **MBC 표준FM 실패**: 복구 뒤 API를 새로 불러(1→2) FFmpeg가 HLS를 열기 시작했지만 20초 안에 소리가 나지 않음(`playing=1 audio=0`), 로그는 "Preparing media player"에서 멈춤 |
| [Reborn 일반 #48955737049](https://github.com/whyzner/ServeStreamReborn/actions/runs/48955737049) | 45개 통과 (가져온 `PlayerErrorTest` 포함) |
| [Classic #48954638436](https://github.com/whyzner/ServeStreamReborn/actions/runs/48954638436) (중간 수정) | SBS·EBS 복구 실패(위 -38 재시도 문제) → 수정함. 같은 실행에서 기본 검사도 3개 실패했으나 다음 두 실행에서는 통과(에뮬레이터 간헐) |

### 남은 일
1. **FFmpeg HLS 준비가 멈추는 경우** (Reborn MBC 표준FM 1회): 준비 단계에 시간 제한이 없어 무한 대기. 준비 감시(예: 25초 안에 PREPARED가 없으면 재연결) 후보. 단, 준비 중인 FFmpeg를 `reset()`하면 메인 스레드가 막힐 수 있어 FFmpeg 쪽 중단 콜백(interrupt callback)과 같이 봐야 함.
2. **SBS 실제 13시간 재생**: 가짜 API로 만료·재발급 흐름은 확인했지만, 실제 SBS CDN이 만료 시점에 어떻게 응답하는지(403인지, 연결 유지 중인 HLS를 끊는지)는 미확인. 실기기나 장시간 켤 수 있는 에뮬레이터 필요.
3. **실기기 Wi-Fi ↔ 모바일 데이터 전환**: 사용자 실기기 확인 대기. 새 시험 APK가 나오면 진행.
4. 이번 수정은 아직 시험 APK·정식판으로 내지 않았다(작업 브랜치만).


## 2026-12-15 Claude: 상용 배포 감사 (Classic·Modern)

정식 상용 배포를 전제로 두 앱 전체를 감사하고 실제 수정·빌드·테스트까지 했다. 확정된 UI와 기존 기능은 바꾸지 않았다. 상세 보고서는 사용자에게 전달한 Claude 문서 "ServeStream Classic·Modern 정밀 감사 보고서"에 있고, 모든 수정은 두 앱 CHANGELOG의 '다음 버전 → 상용 배포 감사' 절에 적었다.

### 브랜치

| 앱 | 감사 시작 커밋 | 백업 브랜치 | 감사 브랜치 |
| --- | --- | --- | --- |
| Modern | `65ba771` (`codex/servestream-hls-handover`) | `backup/modern-20261215` | `audit/modern-20261215` |
| Classic | `921d970` (`codex/classic-live-radio`) | `backup/classic-20261215` | `audit/classic-20261215` |

- 시험판 APK는 `c7876a3`(Modern)·`209b59c`(Classic)에서 빌드했다. 그 뒤 커밋은 이 인수인계 기록과 호환성 검사 스크립트(웹 서버를 웹 페이지 단계에서만 띄움)뿐이다. Modern 버전 이름은 커밋 수로 정해져 이 브랜치를 다시 빌드하면 2.14.5가 된다.
- `master`, `classic`, 기존 작업 브랜치에는 합치지 않았다. 합칠지는 사용자가 정한다.
- 이 세션에서는 GitHub 릴리스·태그·브랜치 삭제가 막혀 있다(HTTP 403). 백업·감사 브랜치와 시험판은 남겨 두었다.

### 고친 것 (요약)

- 보안: 모든 인증서를 믿던 TLS 설정 제거(Android 기본 확인 + 사용자 인증서 + ISRG 루트), 방송 비밀번호는 같은 서버에만, file:// 리다이렉트 거부, XML 재생목록 XXE 차단, jsoup 1.8.1 제거(자체 링크 찾기 HtmlLinks), OpenSSL 3.0.15 → 3.5.10, FFmpeg 7.1.1 → 7.1.5, 로그·충돌 보고서에서 주소의 비밀번호·토큰 가림. 기기 보안 테스트로 수정 전 취약점 3개를 재현한 뒤 수정 후 통과 확인. OSV 취약점 4 → 0.
- 재생: 늦게 끝난 확인 결과가 다른 방송을 틀던 경쟁 상태, FFmpeg 준비 멈춤 45초 감시, 재생 중 부분 절전 잠금, 생방송 재연결 판단을 시작 시점 길이로(-38 오류), 네트워크가 끊겨도 생방송은 일시정지하지 않고 기다렸다 재연결(이전에는 Classic MBC 비행기 모드 복구에서 멈춤), 네트워크 복구 신호는 끊김으로 멈춘 것만 재개.
- 누수·튕김: 대화상자의 화면 정적 참조(재생 화면 누수), 재생 대기열 커서 닫기(super.close 누락), 재생목록 잘못된 항목·잘못된 % 주소·삭제된 방송 편집 화면 튕김, 리소스 없음 위험(Lint 치명) 등. Lint 치명 Modern 19 → 0, Classic 9 → 0.
- 정리: Lint가 쓰지 않는다고 확인한 리소스, 죽은 클래스, IDE 설정 추적 해제, 번역 오류(러시아어 복수형 등).

### 최종 검사 (GitHub Actions)

| 검사 | Modern (`c7876a3`) | Classic (`209b59c`) |
| --- | --- | --- |
| 빌드·JVM 단위 테스트 | 25/25 | 25/25 |
| Lint 치명, 치명+오류 | 0, 113 (감사 전 19, 206) | 0, 77 (감사 전 9, 162) |
| 의존성 취약점(OSV, 라이브러리 63개) | 0 (감사 전 4) | 0 (감사 전 4) |
| 기기 테스트 | 스모크 52/52, 화면 누수 0(화면 9개 모두 해제) | 기본 검사 20/20, 계측 11/11, 화면 누수 0 |
| Android 5.0~15 호환성(11개 버전 × 11개 항목) | 121/121 | 121/121 |
| 화면 12가지(바형·태블릿·폴더블) | 12/12 | 12/12 |
| 생방송 7개(35초 재생, 비행기 모드 20초 뒤 복구, 토큰 만료 5번) | 7/7 | 7/7 |
| StrictMode 닫지 않은 커서 | 14 → 0 | 2 → 0 |
| 실행 | [감사 #49456398279](https://github.com/whyzner/ServeStreamReborn/actions/runs/49456398279), [생방송 #49456388840](https://github.com/whyzner/ServeStreamReborn/actions/runs/49456388840) | [감사 #49456417663](https://github.com/whyzner/ServeStreamReborn/actions/runs/49456417663), [생방송 #49456408186](https://github.com/whyzner/ServeStreamReborn/actions/runs/49456408186) |

- 감사 전 기준선: Modern [#49400569982](https://github.com/whyzner/ServeStreamReborn/actions/runs/49400569982)(스모크 47/51: 보안 3개·화면 누수 실패), Classic [#49400575650](https://github.com/whyzner/ServeStreamReborn/actions/runs/49400575650)(계측 6/10: 같은 4개 실패).
- 생방송 복구(최종): 네트워크가 돌아온 뒤 16~32초 안에 다시 재생되어 20초 이상 유지. API 방송은 복구 때 방송 API를 다시 불러 새 주소를 받음(1 → 2~3번). 토큰 만료 검사는 60초 만료 토큰 6개를 거치며 끊김 최대 5초.

- Android 6.0(API 23) 에뮬레이터는 부팅 직후 스스로 프레임워크를 재시작할 때가 있다(앱 설치 전, system_server 번호 변경으로 확인. 최종 Classic 실행에서도 1575 → 2438). 감사 초반 17번 중 12번 실패의 원인이었고 감사 전에도 같았다. 호환성 검사는 이제 시스템이 30초 안정된 뒤 시작하고, 검사 중 Android 자체가 재시작되면 한 번 더 돌린다(첫 결과는 로그에 남김). API 29에서도 system_server가 자기 메모리 부족(ConfigUpdateInstallReceiver)으로 한 번 죽었다.

### 시험판 `apk-test-20261215` (최신 릴리스로 표시하지 않음)

| APK | 빌드 커밋 | 크기 | SHA-256 |
| --- | --- | --- | --- |
| [ServeStream-2.14.4.apk](https://github.com/whyzner/ServeStreamReborn/releases/download/apk-test-20261215/ServeStream-2.14.4.apk) (코드 344) | `c7876a3` | 58,025,215 | `ee965f1a501090d60253fe354ff3f6f2526673185dd83857a708dbbf567c9fe1` |
| [ServeStreamClassic-1.0.9.apk](https://github.com/whyzner/ServeStreamReborn/releases/download/apk-test-20261215/ServeStreamClassic-1.0.9.apk) (코드 10) | `209b59c` | 56,050,761 | `1966b1911cecf8bf733be70aa77b5fb87e2b557ba54f1d6a3d18f1f2350a5be1` |

- 게시된 파일을 GitHub API로 다시 내려받아 SHA-256을 확인했다. 서명은 v1+v2, 인증서 SHA-256 `c9e9fe1dee014483a38fc109f860e444cac984534ac6f4306647d629d8cbf5c8`로 기존 정식판(`v2.12.6`, `classic-v1.0.8`)과 같아 덮어 설치된다. debuggable=false, 네이티브 라이브러리 21개 모두 16KB 정렬, FFmpeg 7.1.5·OpenSSL 3.5.10 포함 확인.

### 남은 일 (Codex에게)

1. 실기기 확인(Fold8, X300 Ultra, 탭 S10 FE, X커버5): 시험판을 기존판 위에 설치해 재생, 메트로 화면, 알람, 백업·복원. 특히 생방송 중 Wi-Fi ↔ 모바일 데이터 전환과 지하철·엘리베이터 같은 짧은 끊김. 이번 수정으로 끊긴 동안 일시정지로 바뀌지 않고 재생 상태로 남은 채 다시 연결된다(의도한 변경).
2. 장시간 재생: SBS 13시간 재생과 실제 토큰 만료 뒤 복구(CI는 60초 만료 가짜 API로만 확인).
3. Android Auto(DHU), 블루투스 자동 재생(Android 8 이상 백그라운드 시작 제한, 기존 동작), 알람의 도즈 모드.
4. 배포 결정(사용자): 저장소에 공개된 서명 키를 비공개 키로 바꿀지(바꾸면 재설치 필요), release 빌드·R8·AAB 전환, 감사 브랜치를 `master`·`classic`에 합칠지.
5. 다음 개선 후보: FFmpeg 8.1 계열, 메인 스레드 DB·파일 작업(StrictMode 기록), 일본어·중국어 번역, 재생 대기열 목록의 앱 Context 사용(바꾸면 모양이 달라질 수 있어 보류).

## 2026-12-15 정식 발행 (사용자 요청)

- 사용자가 감사 결과를 보고 정식 릴리스를 요청했다(2026-12-15 18:14). 일반판 `v2.14.6`, Classic `classic-v1.0.9`로 발행한다. 앱 코드는 위 감사의 최종 시험판(2.14.4 `c7876a3`, 1.0.9 `209b59c`)과 같고, 발행 커밋은 버전 절·릴리스 조건·인수인계만 바꾼다. 일반판 버전 이름은 커밋 수로 정해져 2.14.6이 된다.
- `master`·`classic`을 감사 브랜치로 빨리 감기(fast-forward)했다. 다음 작업은 `master`·`classic`에서 갈라 시작하면 된다.
- 릴리스 게시 조건: 12-09에 넣은 '비공개 저장소에서만 게시'를 바꿔, 공개 저장소에서는 수동 실행에서 `publish_release`를 켠 경우에만 게시한다. push만으로는 공개 릴리스를 만들지 않는다.
- 릴리스 노트는 CHANGELOG의 해당 버전 절이다(맨 위에 사용자용 '주요 개선사항' 요약). 게시 실행과 APK SHA-256은 GitHub 릴리스 페이지에 있다.
- 시험판 `apk-test-20261215`, 감사·백업 브랜치는 남아 있다(이 세션에서는 GitHub 삭제가 막힘).

## 2026-12-21 Claude: 제조사·기기·Android 버전 호환 점검과 정식 발행 (일반판 2.15.8, Classic 1.0.10)

사용자 요청(2026-12-21 18:13): 삼성·LG·구글·모토로라·오포·비보·샤오미·아너·화웨이 등 모든 제조사, 휴대폰·태블릿 구분 없이, HarmonyOS 같은 호환 계층에서도 제대로 돌게 깊게 점검. 결과를 보고 정식 릴리스를 요청했다(20:40). 모든 수정과 검사 결과는 두 앱 CHANGELOG의 2.15.8 / 1.0.10 절에 있다.

### 브랜치와 발행

| 앱 | 시작 커밋 | 작업 브랜치 | 검사한 앱 코드 | 발행 |
| --- | --- | --- | --- | --- |
| 일반판 | `734efb2` (`master`, 2.14.9) | `compat/devices-20261221` | `647b8fc` | `v2.15.8` (버전 이름은 커밋 수) |
| Classic | `a97f413` (`classic`, 1.0.9) | `compat/classic-devices-20261221` | `cd499eb` | `classic-v1.0.10` (코드 11) |

- 검사한 커밋 뒤에는 CHANGELOG·HANDOVER와 Classic 버전 숫자만 바꿨다. `master`·`classic`은 작업 브랜치로 빨리 감기(fast-forward)했고, 게시 실행은 다시 빌드·기기 검사를 통과해야 게시된다.

### 고친 것 (요약, 두 앱 같음)

- 알람: `AlarmInitReceiver`(부팅·시간·시간대·업데이트 뒤 다음 알람 다시 예약), 앱을 열 때 한 번 다시 예약(`Alarms.restoreOnce`, 강제 종료로 지워진 알람), Android 5~6에서 알람을 바꾸거나 지울 때 예약에 쓴 PendingIntent로 취소, 방송이 지워진 알람은 기본 알람 소리로(전에는 `DetermineActionTask` NullPointerException으로 튕김).
- 없는 앱·기능: 파일 선택기·공유·브라우저·정확한 알람 설정 화면(`SafeIntents`), WebView 없는 정보 화면(글자로 표시), WifiManager 없는 기기, 블루투스 없는 기기 설치(`uses-feature required=false`), Android 11+ 이퀄라이저 앱 찾기(`<queries>`).
- 글자: FFmpeg 태그·ICY 제목을 `TextDecoder`로(UTF-8, 아니면 기기 언어의 옛 코드). JNI `NewStringUTF`에 잘못된 UTF-8·이모지를 넘겨 CheckJNI 기기에서 멈추던 것.
- 재생기: 네이티브 release가 JNI 리스너를 먼저 지우고 디코더 스레드를 나중에 멈춰 마지막 오디오 쓰기가 지워진 참조를 쓰던 것(Android 5.1 검사에서 "JNI ERROR (app bug)"로 발견) → 스레드를 먼저 멈춤. AudioTrack 4~48 kHz만(그 밖은 리샘플), 생성 실패는 오류로 알림, 버퍼 최소 0.25초(프레임 배수), 소리를 약 40 ms씩 모아 씀.
- Android 5~6의 Java https 연결에 ISRG Root X1/X2(`LegacyTrust`). 2026-05부터 기본인 Let's Encrypt "Y" 체인도 X1·X2 교차 서명으로 확인된다.
- Classic만: 글자 130% 이상에서 미니 플레이어 두 줄이 겹치던 것(둘째 줄을 첫째 줄 아래로).

### 검사 (GitHub Actions)

| 검사 | 일반판 | Classic |
| --- | --- | --- |
| Android 5.0~17 (API 21~37, 18개: 8.1은 기본 이미지, Android 16 16KB 페이지) × 11항목 | 모두 통과 | 모두 통과 |
| 기기 테스트 DevicesTest 11개 × 18개 버전 | 실패 0 (건너뜀은 아래) | 실패 0 |
| smoke / 기기 시험 (Android 16) | 63 통과, 건너뜀 1 | 기존 11 + DevicesTest 10 통과, 건너뜀 1 |
| 화면 17가지 (글자 130%·200%, 가장 큰 화면 크기 포함) | 17/17 | 17/17 |
| 실방송 7개 | 7/7 | 7/7 |
| 실행 | [전체 #50787894282](https://github.com/whyzner/ServeStreamReborn/actions/runs/50787894282), [실방송 #50787903558](https://github.com/whyzner/ServeStreamReborn/actions/runs/50787903558) | [전체 #50787915309](https://github.com/whyzner/ServeStreamReborn/actions/runs/50787915309), [실방송 #50787925440](https://github.com/whyzner/ServeStreamReborn/actions/runs/50787925440) |

- 건너뜀(에뮬레이터 한계): WebView 끄기는 Android 8.1, 10~14에서만 가능(5.0~7.1은 방법 없음, 8.0·9는 다른 WebView가 켜짐, 15~17은 시스템이 막음). 이퀄라이저 앱(MusicFX)은 Android 9~17 이미지에만 있음.
- 일시 실패 후 재실행 통과: 일반판 Android 7.0 설치 시간 초과, Classic MBC FM4U 90초 안에 시작 안 됨(같은 실행의 일반판은 통과).
- Android 5.1 에뮬레이터는 96·384 kHz 리샘플 재생이 다른 버전보다 느리다(3초 파일 4.6~5.2초, 기준 안). 다른 17개 버전과 Android 5.0은 2.6~2.9초.
- 새 검사 도구: `.github/scripts/device_tests.sh`(DevicesTest를 테스트마다 새 프로세스로, PASS/FAIL/SKIP과 메모), 호환성 행렬 18개, `screens.sh`의 글자 크기 행, Classic `instrument_summary.sh`(테스트별 결과). smoke의 "media button while idle"은 정보용이다.

### 남은 일

1. 실기기: 제조사별 실제 기기, HarmonyOS의 Android 호환 앱(卓易通 등), Android TV(홈 화면 아이콘 없음, D-패드 미확인).
2. 확인만 하고 고치지 않음: 재생 서비스가 꺼진 뒤 이어폰 재생 버튼으로 다시 켜지지 않음(Android 16 에뮬레이터에서 버튼이 앱에 전달되지 않음), 홈 화면 위젯 버튼이 Android 8+에서 앱이 오래 쉰 뒤 동작하는지(`PendingIntent.getService`), 일반판 재생 화면은 작은 휴대폰 가로 + 글자 200%에서 제목 줄이 잘림(디자인 변경 필요).
3. 앱에서 못 하는 것: 샤오미 등에서 '자동 시작'이 꺼져 있으면 재부팅 뒤 알람 예약이 앱을 열 때까지 미뤄질 수 있음. 잠금 해제 전 알람(direct boot) 미지원.
4. FFmpeg 재생기는 로컬 파일을 파일 설명자(pipe)로 열어 길이·탐색이 없다(다운로드 재생용 기존 설계, 바꾸지 않음).

## 2026-12-22 Claude: 새 앱 아이콘, GitHub 사용 규칙

- 사용자 요청(18:03): Classic 앱과 일반판 클래식 테마의 아이콘을 보내 준 그림(파란 바탕 흰 S)으로. 브랜치 `icon/classic-20261222` (버전 1.0.11 / 12. 12-23에 시험판 `apk-test-20261222`에 올린 뒤 사용자 지시 "둘다 발행해"로 `classic`에 합쳐 `classic-v1.0.11`로 발행. 발행 커밋에는 `[skip ci]`를 넣어 push 빌드가 따로 돌지 않게 함). 변경·검사 결과는 CHANGELOG "다음 버전" 절.
- **GitHub는 빌드와 게시에만 쓴다** (사용자 지시 19:24 "테스트할때 github 한도는 쓰지 마! github는 빌드나 포스트할때만 써!"). 워크플로는 기본으로 APK 빌드만 하고, 입력 `tests`를 켤 때만 테스트 APK·단위 테스트·에뮬레이터 검사가 돈다. 사용자가 허락하기 전에는 `tests`·`audit`·`live_radio`를 켜지 말 것. 이 작업 환경에는 에뮬레이터가 없어 실행 검사는 사용자 기기에서만 가능하다.
- 아이콘 원본과 만드는 도구는 저장소에 없다(일반판 HANDOVER 같은 날짜 절 참고).

## 2026-12-27 Claude: 1.0.13 정식 발행

- 브랜치 `fix/player-20261225`(1.0.12 시험판과 1.0.13)를 사용자 지시(19:19 "바로 정식으로 내자")로 `classic`에 합쳐 `classic-v1.0.13`으로 발행. 내용은 CHANGELOG. 수정은 모두 Modern에서 먼저 하고 옮긴 것이라, 이 앱을 직접 돌린 검사는 없음(GitHub는 빌드와 게시만)
- Modern의 녹음과 타임시프트는 이 앱에 없음 (버그만 고치는 버전)

## 2026-12-28 Claude: 1.0.14 정식 발행

- 브랜치 `fix/addresses-20261228`을 사용자 지시(11:05 "둘 다 하자")로 `classic`에 합쳐 `classic-v1.0.14`로 발행. 내용은 CHANGELOG. 주소(`transport/Address`, `AddressRepair`), 비밀번호(`utils/StationPassword`), 재생목록(`utils/PlaylistGuard`, `app/libs/public_sort.py`) 코드는 Modern과 같은 것이라 Modern의 `AddressTest`(안드로이드 5.0~17)가 대신 본 셈임. 이 앱을 직접 돌린 검사는 없음
- 데이터베이스 버전 6: 옛 버전이 잘못 저장한 rtsp와 mms 주소를 한 번 고침

## 2026-12-29 Claude: 1.0.15 정식 발행

- 브랜치 `fix/player-time-20261228`(재생기 C 파일 두 개, Modern과 같은 파일)을 사용자 지시("둘 다 올려.")로 `classic`에 합쳐 `classic-v1.0.15`로 발행. 이 앱을 직접 돌리는 검사는 하지 않음

## 2026-12-30 Claude: 1.0.16 정식 발행

- 브랜치 `remove/lastfm-classic-20261229`(Last.fm 제거)를 사용자 지시("그러자.")로 `classic`에 합쳐 `classic-v1.0.16`으로 발행. 이 앱을 직접 돌리는 검사는 하지 않음
