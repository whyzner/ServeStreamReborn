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
| SBS LOVE FM | 사용자가 `lovepc/lovefm` 재생을 확인했다. 클라우드에서도 API와 반환된 HLS 재생목록이 모두 HTTP 200이었다. LOVE FM의 Android 자동화 검증은 별도로 남아 있다. |

[Reborn 시험 APK](https://github.com/whyzner/ServeStreamReborn/actions/runs/46672797471/artifacts/15502935204) · [Classic 1.0.8 시험 APK](https://github.com/whyzner/ServeStreamReborn/actions/runs/46741112075/artifacts/15539346526)

## 재현과 남은 확인

1. Classic에서 JDK 17·Gradle 8.11.1·SDK 36·NDK 27.2.12479018을 사용한다. Codex 클라우드의 기존 도구는 `source /workspace/servestream-toolchain/activate.sh`로 활성화한다. 저장소 루트에서 `gradle --no-daemon --max-workers=4 assembleDebug :app:assembleDebugAndroidTest`를 실행한다. 캐시가 준비되면 `--offline`을 추가할 수 있다. 첫 오프라인 빌드에서 누락된 Classic의 ConstraintLayout 2.0.1은 기존 Gradle 저장소를 사용해 해결했다.
2. Android 실방송 확인은 GitHub Actions의 `live_radio` 옵션으로 실행한다. 임시 작업 브랜치 자동 실행 조건은 제거했다. 기본 Classic 검사와 실방송 검사 결과를 구분한다. 작업 브랜치 및 실방송 테스트 모드에서 릴리스 작업은 실행되지 않는다. 공개 작업 로그는 GitHub REST의 `/repos/whyzner/ServeStreamReborn/actions/jobs/<job-id>/logs`에서 확인할 수 있다.
3. LOVE FM 자동화가 필요하면 기존 실방송 스크립트에 표의 주소로 별도 검사를 추가한다. 기존 SBS 파워FM의 `powerfm/powerfm` API는 응답했으나 반환된 매니페스트는 HTTP 403이었다. 확인된 `powerpc/powerfm`을 사용한다. 그 403의 사유는 미확인이다.
4. 실기기 재생, 토큰 만료를 넘는 장시간 재생, Wi-Fi와 모바일 네트워크 전환 시 복구 및 실서비스 API 재요청 관찰은 남아 있다. 기록할 때 셸의 API·세그먼트 확인, Android 앱 재생, 실기기 결과를 각각 구분한다.
