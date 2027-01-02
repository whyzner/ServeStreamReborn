# ServeStream Reborn 개발 인수인계

기준은 원격 `master`의 `2d0ee95`과 공개 릴리스 `v2.9.8`이다. 이 작업은 `codex/servestream-hls-handover`에서 진행한다. Git 커밋 수가 APK 버전에 반영되므로 검증 로그에 나온 APK 버전은 빌드 시점의 HEAD를 기준으로 해석한다.

## 2027-01-03 Claude: 키보드(쿼티) 폰 (브랜치 `metro/player-20270102`)
- 내용은 CHANGELOG의 2.26.x(2027-01-03). 사용자 요청(2027-01-02 23:56): "쿼티 스마트폰 기기 해상도 대응 및 물리 조작 지원도 추가하자. 전 테마 공통으로. 실기기가 없으니 스샷으로 보여줘." 실기기가 없어 에뮬레이터로만 확인함
- 기기의 창 크기(dp, 시스템 막대까지). 밀도는 공개된 펌웨어의 설정에서 찾은 것이고, 못 찾은 둘은 추정임

  | 기기 | 점 | dpi | dp | 근거 |
  | --- | --- | --- | --- | --- |
  | Unihertz Titan (Android 9, 10) | 1430x1438 | 480 | 477x479 | github.com/SolidEva/Unihertz-Titan-lineageos-microg |
  | Unihertz Titan 2 (15, 16) | 1440x1440 | 480 | 480x480 | **추정** (Titan과 같다고 봄) |
  | Unihertz Titan Pocket (11) | 716x720 | 220 | 521x524 | github.com/roge-rm/android_device_unihertz_titan_pocket |
  | Unihertz Titan Slim (12) | 768x1280 | 320 | 384x640 | **추정** |
  | Zinwa Q25 (13) | 720x720 | 193 | 597x597 | LineageOS/android_device_xelex_Q25. 280으로 쓰는 사람도 있음(411dp) |
  | Zinwa P26 (14) | 1440x1440 | 416 | 554x554 | LineageOS/android_device_xelex_P26 |
  | Minimal Phone MP01 (14, 전자잉크) | 600x800 | 180 | 533x711 | github.com/patrickjquinn/Marathon-Shell |

- **화면은 기종이 아니라 창의 모양으로 고름.** 메트로가 아닌 재생 화면은 `layout/…_upright.xml`(표지 위, 이름 아래)과 `…_side.xml`(표지 왼쪽, 버튼 한 줄) 두 벌이고, 어느 것을 쓸지는 `values*/layouts.xml`의 별명이 정함. 정사각형에 가까운 창은 `notlong`으로 가려냄. 규칙은 `values/layouts.xml`의 설명에 있음
- **폴더 이름에 `w…dp`와 `h…dp`를 같이 쓸 때 주의**: 안드로이드는 폭과 높이를 따로 비교하지 않고 **둘을 더한 값이 큰 쪽**을 고름(`ResTable_config::isBetterThan`). 처음에 `w460dp-notlong`(합 460)이 `w400dp-h440dp-notlong-port`(합 840)에 져서 배치가 바뀌지 않았음. `w460dp-h600dp`(1060)는 태블릿과 폴더블의 `w600dp-h480dp`(1080)보다 작아야 함
- 메트로는 `MetroNowPlayingPlan`: 두 줄 버튼이 가장 작은 크기(42dp 아래)이면서 표지가 폭의 77%보다 작으면 한 줄로 놓음. `SQUARE`의 버튼은 46dp까지 조금 더 큼. 값은 `MetroNowPlayingPlanUnitTest#keyboardPhones`에 적어 둠
- 가장 낮은 정사각형 창(Titan)의 목록 줄과 작은 재생기는 60dp: `values-w460dp-notlong/dimens.xml`, 되돌리는 것은 `values-w460dp-h490dp-notlong`과 `values-w600dp`
- 키는 `keyboard/` 묶음에 있음
  - `Shortcuts`: 키와 하는 일의 표. 안드로이드를 모르는 계산(`ShortcutsUnitTest`). 키를 바꾸면 `KeyboardHelp`의 표도 바꿀 것
  - `StationFinder`: 친 글자로 방송국 찾기(그대로, 두벌식 자판의 키로, 초성으로, 주소로). `StationFinderUnitTest`. 메트로의 검색 상자도 이것을 씀. 가장 잘 맞는 것이 맨 위에 오고 Enter가 그것을 재생함
  - `Keys`: 화면이 자기 부품보다 먼저 키를 듣는 바탕(`Activity.dispatchKeyEvent`). 내려갈 때 가져간 키는 올라올 때도 가져감. `Keys.Screen`은 `LoadingDialog`("주소를 여는 중" 창)가 키를 넘겨줄 화면
  - `PlayerKeys`: 재생 화면(`MediaPlayerActivity`)과 메트로 now playing(`MetroPanorama`). 버튼이 있는 일은 그 버튼을 대신 누름
  - `KeyboardFocus`: 모든 화면에 설치됨(`ServeStreamApp`). 키보드나 방향키가 있는 기기에서만 켜짐(`hasKeyboard()`, 검사에서는 `sForTest`). 지금 어디에 있는지 테두리를 그리고, 아무것도 선택되지 않았을 때 첫 키가 먹히지 않는 일을 막으려고 1점짜리 보기(`keyboard_rest`)가 초점을 가짐
  - 목록의 키는 `UrlListFragment.onKey()`. 찾는 동안에는 목록의 순서를 끌어서 바꿀 수 없어야 함(끌면 보이는 것만의 순서가 저장됨)
- 이 폰들의 키에서 오는 것: 숫자와 기호는 글자 키에 Alt(Titan 2는 W=1, C=8, Q=0)라서 `KeyEvent.getUnicodeChar()`로 읽음. 터치패드처럼 쓰는 자판(Titan, P26)은 화면을 끄는 것으로 오고, Q25의 트랙패드는 방향키나 마우스로 옴
- **Enter의 두 쪽(누름과 뗌)이 거꾸로 올 수 있음**: 글자 칸에서는 키를 자판 앱이 먼저 듣는데, Android 16의 Gboard는 누름을 잠깐 잡아 두었다가 다른 길로 보내서 뗌이 먼저 도착함(에뮬레이터에서 7번에 한 번쯤). 그래서 `Keys.onUpFirst()`가 먼저 온 뗌을 Enter로 치고, 늦게 온 누름은 0.5초 동안 버림. 명령(Go)으로 바꿔 보내는 자판 앱은 `UrlListFragment.mEnter`가 받음
- 화면 자판(IME)은 찾기 칸에 초점이 있는 동안만 낌. 첫 글자는 IME를 거치지 않고 직접 적음: 한글 상태의 IME라면 "rㅏㄷ"처럼 되지만 `StationFinder`가 키로 바꿔 비교하므로 찾아짐
- 검사에서 `Instrumentation.setInTouchMode()`는 Android 12까지 이미 떠 있는 창에는 아무 말도 하지 않음. 그래서 `QwertyPhoneTest.touched()`는 진짜 손가락처럼 화면을 건드렸다가 취소함. 안 그러면 메뉴를 닫은 다음 목록의 선택이 사라지는, 실제로는 없는 오류가 나옴
- 검사: `only=QwertyPhoneTest`와 `hw_keyboard=true`(에뮬레이터에 키보드를 달고 화면 자판을 숨김). 없으면 에뮬레이터의 화면 자판이 올라와 목록을 가림. Android 14까지의 에뮬레이터는 카메라 구멍이 있으면 정사각형 화면에서 시스템이 오류를 내므로 1점 크게 함(`PhoneStage.screen`)

## 2027-01-02 Claude: 메트로 전체 화면 재생기, 실제 폰 네 대에서 나온 것 (브랜치 `metro/player-20270102`)
- 내용은 CHANGELOG의 2.26.x(2027-01-03). 사용자가 2.26.0을 실제 폰 네 대에서 써 보고 캡처와 버그리포트를 줌. 고칠 것 네 가지는 사용자가 골랐음(전체 화면 재생기를 now playing처럼, 지운 알림 다시 띄우기, MP3 빨리 시작하기, 이 버전까지 GitHub 에뮬레이터 쓰기)
- 사용자의 폰의 창 크기(dp, 시스템 막대까지): vivo X300 Ultra 411x905(1440x3168, 560dpi), 갤럭시 폴드8 접음 555x876(1248x1972, 360)과 펼침 821x1088(1848x2448), 갤럭시 탭S10 FE 960x1536(1440x2304, 240), 갤럭시 XCover5 384x789(720x1480, 300). 시안의 크기와 다르므로 배치를 바꾸면 이 창들을 볼 것: `MetroNowPlayingPlanUnitTest#recordings`와 `#player`, `MetroPageTest#everythingThatPlays…`(목록 `OWNERS`)
- 전체 화면 재생기의 메트로 화면은 한 벌뿐임(`layout/activity_media_player_metro.xml`). `MetroNowPlayingLayout`이 now playing 화면과 재생기를 모두 놓음: 재생기에서 부르는 이름은 `IN_PLAYER`. 이름, 가수, "1 / 1"은 쪽(`MediaPlayerFragment`)이 아니라 `MediaPlayerActivity.sayWhatPlays()`가 씀. 쪽에는 표지만 있음. 큰 제목을 보일지만 창의 높이로 정함(`metro_player_header`: `values-h540dp-port`, 안드로이드 15부터는 `values-h580dp-port-v35`)
- 이름의 크기는 200px로 잰 다음 나눠서 정하고, 그릴 때도 `SUBPIXEL_TEXT_FLAG`를 씀. 없으면 글자의 폭이 정수로 반올림되어 다크(가는 글자)와 라이트에서 크기가 달라짐
- 알림을 지웠을 때(`CARD_GONE`): 재생 중이거나 녹음 중이면 다시 띄우고, 아니면 `letGo()`. 서비스가 살아 있을 때만 들음(동적 리시버)
- 재생기가 죽었을 때 이어 가기: `MultiPlayer`의 `saw()`가 시작, 이동, 시간을 물을 때마다 자리를 적고, `failedAt()`이 지난 시간을 더함. 죽은 재생기에는 묻지 않음(물으면 또 오류가 남). 길이가 있는 것만
- MP3 빨리 시작하기: `ffmpeg_mediaplayer.c`의 `open_address()`(FFmpeg의 `io_open`)가 첫 주소에서만 `look_for_mp3()`를 부름. `max_ts_probe` 80은 소리 2초치: 더 줄이면 짧은 끊김이 들림. PC에서 그대로 돌려 볼 수 있음(`windows` 브랜치의 `tests/phone_player.py`)
- 검사: `only=MetroPageTest|RecorderTest|TimeShiftTest|PlayerErrorTest|QuickStartTest`(45분을 넘으므로 둘로 나눌 것)

## 2027-01-02 Claude: 메트로 now playing 화면 (브랜치 `metro/now-playing-20270102`)
- 내용은 CHANGELOG 2.26.0 (정식판, 2027-01-02. 에뮬레이터 화면을 보고 사용자가 20:50에 "그러자"고 해서 시험판 없이 냄. 그날 밤 실제 폰 네 대에서 확인함). 사용자가 준 시안 40장과 지시서(ServeStream_Metro_40.zip)를 바탕으로 하되, 사용자가 시안을 보고 한 말("방송국 이름이 너무 작게", "여백이 너무 많이")에 맞춰 이름과 표지를 키우고 정사각형에 가까운 창의 배치를 따로 만듦. 시안과 다른 점은 CHANGELOG에 있음
- 배치는 `utils/MetroNowPlayingPlan` 하나가 계산함. 안드로이드를 쓰지 않는 코드라 PC에서 시험할 수 있음(`MetroNowPlayingPlanUnitTest`). `widgets/MetroNowPlayingLayout`은 글자의 크기를 재서 알려 주고 나온 자리에 놓기만 함. 화면 XML에는 크기가 없으므로 자리를 옮기려면 XML이 아니라 Plan을 고칠 것
- 네 가지 모양: `UPRIGHT`(창의 폭/높이 0.80까지), `BESIDE`(넓은 창, 이름과 버튼이 모두 표지 오른쪽), `SQUARE`(정사각형에 가까운 창, 이름은 맨 위에 창 폭만큼), `NO_PICTURE`(작은 폰을 셋으로 나눈 화면). 버튼 여섯 개는 두 줄이 기본이고, 두 줄로 놓아서 이름을 28sp로도 못 쓰면 한 줄
- 공간을 나누는 순서: 글자와 48dp 터치 영역, 표지, 이름의 크기. 이름은 `write()`가 한 줄로 크게 써 보고, 안 되면 두 줄로 줄여 가며 씀
- 이 화면의 색은 `ThemeOverlay.ServeStream.MetroDark.NowPlaying`과 `MetroLight.NowPlaying`(속성 `metroNowPlayingTheme`). 버튼에 파란색을 쓰지 않는 것은 사용자의 최우선 요구라 `MetroPageTest`가 화면의 점을 세어 검사함. 파란색은 막대와 LIVE, 빨간색은 녹음에만
- 녹음과 방송국 버튼은 화면이 직접 가지고 `PlayerExtras`의 두 번째 생성자에 넘김(줄을 끼워 넣지 않음). LIVE는 `ShiftBar`의 네 번째 인자 `ownPlace`로 제자리를 가짐. 메트로의 전체 화면 재생기도 2.26.1부터 같은 길이고, 다른 테마의 재생 화면은 전과 같은 길을 씀
- 검사: `only=MetroPageTest|metroPage` (시안의 10개 크기는 `MetroPageTest#design…`, 작은 창은 `RecorderTest#metroPageOnEveryScreen…`). GitHub 에뮬레이터는 이 작업에 한해 사용자가 허용함(2027-01-02 "이번엔 써보자")
- 막대의 `android:maxHeight`(48dp)를 지우지 말 것: Android 5는 손잡이를 이 높이의 가운데에, 선을 보기의 가운데에 그려서, 없으면 손잡이가 선보다 위로 올라감
- 창이 넓을수록 둥근 버튼의 최소 크기가 커짐(`upright()`의 `fair`, 38~52dp). 표지가 커지면 버튼이 작아지는 관계라 하나를 바꾸면 `MetroNowPlayingPlanUnitTest#design`의 숫자가 달라짐(일부러 적어 둔 것이니 보고 고칠 것)
- 검사에서: Android 8까지는 `wm size`로 바꾼 화면의 사진이 줄어들고 검은 테두리가 생겨 점을 셀 수 없음(자리와 크기만 봄). 글이 막 바뀐 순간에는 `getLayout()`이 null이므로 `look()`으로 기다린 다음 볼 것

## 2026-12-27 Claude: 타임시프트 (브랜치 `feature/timeshift-20261227`)
- 내용은 CHANGELOG 2.20.9 (정식판, 2026-12-27. 사용자가 19:19에 "바로 정식으로 내자"고 해서 시험판 없이 냄. 실제 폰에서는 아직). 처음에는 꺼진 기능이고, 켰을 때만 http·https 방송이 새 재생기(`media/TimeShiftPlayer`)를 거침. 꺼져 있으면 재생은 전과 같음
- 엔진(`app/src/main/jni/timeshift/engine`)은 윈도우 브랜치 `windows`의 `src/engine`을 복사한 것(`output_wasapi.cpp`만 뺌). **여기서 고치지 말고** `windows`에서 고쳐 그쪽 시험(`tests/run.py` 63가지, `tests/unit`)을 돌린 다음 다시 복사할 것. 안드로이드에만 있는 것은 `net_sourceforge_servestream_media_TimeShiftEngine.cpp`(JNI)와 자바의 `TimeShiftEngine`, `TimeShiftPlayer`
- 재생기 고르기는 `MultiPlayer.getTimeShiftPlayer()`. 파일(길이가 있음)과 열리지 않는 방송은 `openWithoutShift()`로 다른 재생기에 넘김. 엔진이 연 뒤에는 끊겨도 엔진이 스스로 다시 열고, 한 시간 동안 안 되면 오류를 냄(그때부터 서비스의 재연결)
- 서비스: `isKeeping()` = 일시정지했고 이어 들을 것이 있음, `mPlayer.isReceiving()` = 아직 받는 중. 새로 재생을 끝내는 길을 만들면 `letGo()`도 부를 것(안 부르면 30분 동안 계속 받음). 30분이 차고 60초 뒤 `RESTING`, 거기서 30분 뒤 `KEPT_LONG`
- 재생 시간(`duration()`)은 전처럼 0이라 생방송으로 다루는 코드는 그대로임. 되감기는 `canShift/shiftBehind/shiftLimit/shiftTo`(AIDL)로만 함
- LIVE의 기준(`usual`)은 처음 30초에 정하고, 그 뒤로는 실시간으로 듣는 사람(`at_live_`)에게만 맞춰 늘림: HLS는 서버마다 목록이 한두 구간 앞서거나 늦어서 방송의 끝이 도중에 앞으로 갈 수 있음 (2.21.0)
- 화면의 막대는 `activity/ShiftBar` 하나가 맡음 (재생 화면 `MediaPlayerActivity`, 메트로 `MetroNowPlayingFragment`). 메트로는 타임시프트가 꺼져 있어도 방송이면 막대와 LIVE를 늘 보여 줌(사용자 결정 2026-12-27, `showLive()`). 움직일 수 없는 막대를 `setEnabled(false)`로 끄면 안드로이드가 줄의 색까지 지우므로 메트로에서는 `setMovable()`을 씀
- 눕힌 폰의 재생 화면은 높이가 360dp뿐이라 줄을 하나 더 만들면 그림과 이름이 잘림(2.18~2.21.1이 그랬음). `layout-land`의 버튼 줄에는 `android:tag="takes_station_buttons"`가 있고, `PlayerExtras`가 그 표시를 보고 녹음·방송국 버튼을 그 줄 안에 넣음. 이 화면에 무엇을 더 넣으면 `RecorderTest#playerOfAPhoneOnItsSide`(다섯 테마, 높이 360·411dp와 320dp·큰 글자, 잘린 것이 없는지)를 돌릴 것. 재생 화면은 `ViewPager`가 같은 쪽을 세 장까지 들고 있으므로 검사에서는 화면에 보이는 쪽(`page()`)에서 찾아야 함. 330dp보다 낮은 창(화면 크기를 가장 크게 한 폰)의 버튼 크기와 여백은 `values/dimens.xml`의 `player_side_*`, 그보다 높으면 `values-h330dp`
- 눕힌 화면의 배치는 둘임: (메트로는 2.26.1부터 한 벌) 높이가 480dp보다 낮으면 `layout-land`(보통 폰), 폭 600dp·높이 480dp 이상이면 `layout-w600dp-h480dp(-land)`(태블릿, 펼친 폴더블, 그리고 갤럭시 폴드8의 바깥 화면 876x555dp). 재생 화면을 고칠 때는 둘 다 볼 것. 둘 다 낮은 창에서는 버튼을 한 줄로 합침(`takes_station_buttons`)
- 메트로 재생 화면은 기종이 아니라 창의 크기로 정함(사용자: "전기종 공통으로 처리해"). 2.26.1부터는 now playing 화면과 같은 배치(맨 위 글). 둥근 버튼 두 줄 사이에 다른 것을 넣지 말 것. 배치를 바꾸면 `RecorderTest#metroPlayerOnEveryScreen`과 `…OnItsSide`(기기 11종), 나머지 세 테마는 `lightPlayerOnEveryScreen`을 돌릴 것(라이트, 다크, 클래식의 낮은 창 크기는 `player_up_*`, `player_side_*`)
- **http 방송은 타임시프트가 꺼져 있으면 설정과 상관없이 FFmpeg 재생기(`jni/player`)가 틂**(`MultiPlayer.onContentTypeObtained`). mms도 늘 FFmpeg, rtsp는 폰의 재생기가 먼저. 이 재생기의 C 코드는 PC에서 그대로 돌려 볼 수 있음: `windows` 브랜치의 `tests/phone_player.py`
- MP3 방송은 2.26.0까지 FFmpeg 재생기에서 소리가 나기까지 4~8초 걸렸음(FFmpeg가 128KB를 읽고서야 MP3라고 확신하기 때문). 2.26.1에서 고침. 대신 쌓이는 소리가 8초치에서 2초치로 줄어, 4초 끊기면 들림. 더 길게 버티려면 타임시프트 엔진처럼 버퍼를 따로 두어야 함
- **창의 높이로 고르는 자원(`-h…dp`)은 안드로이드 15부터 둘씩 필요함**: `screenHeightDp`에 시스템 막대(약 48dp)까지 들어가므로, 같은 자리를 뜻하려면 48dp를 더한 이름이어야 함. 예: `values-h330dp`(14까지)와 짝인 `values-h330dp-v35`(낮은 값), `values-h378dp-v35`(높은 값). `MetroWindow`는 48을 빼서 셈. 이것을 빠뜨려서 2.23.1까지 안드로이드 15 이상의 360dp 폰을 눕히면 그림이 70dp였음
- 재생목록을 읽는 `app/libs/jplaylistparser-0.2.5-public-sort.jar`는 원래 파일에서 메서드 셋을 public으로 바꾼 것(`public_sort.py`). 새 판으로 바꾸면 `AddressTest#listsOfStationsAreRead`를 안드로이드 7~14에서 돌릴 것
- 지금 재생하는 것의 주소(`getMediaUri`)에는 아이디와 비밀번호가 없음. 그 주소로 서버에 연결하는 코드를 새로 만들면 `StationPassword.into()`를 거칠 것
- 기기 검사: `TimeShiftTest`(smoke.sh 목록), 시험이 앱 안에서 돌지 않는 상태의 검사는 smoke.sh의 "Time shift as a listener has it" 부분. `TimeShiftSwitch`는 검사가 아니라 거기서 쓰는 스위치. 실제 방송국 7곳으로 듣는 검사는 `only=realShift`이고, 이름을 적어야만 돔. GitHub 에뮬레이터 검사는 녹음과 타임시프트에 한해 사용자가 허용함
- 다른 안드로이드 버전에서 돌리기: 워크플로 입력 `versions`에 검사 이름의 패턴을 적으면 Android 5.0~17의 에뮬레이터 12개에서 설치·재생·회전·백그라운드와 함께 돔(`compat.sh`). 몇 개만 돌리려면 `apis='[{"api":31}]'`을 같이 줌. Android 5의 에뮬레이터에는 SD 카드를 줘야 녹음이 됨. Android 7 전에는 `cmd`가 없고, 없는 명령을 `executeShellCommand`로 부르면 검사가 통째로 끝나 버림. Android 13~15는 앱의 알림이 둘이면 묶는 알림(번호 `Integer.MAX_VALUE`)을 스스로 만듦
- AudioTrack에 넣는 쪽(`TimeShiftPlayer.Output`)에서 지킬 것: 비운 트랙은 소리를 한꺼번에 가져가므로 `nativeReady()`로 엔진을 기다림. Android 5·6의 `write()`는 일시정지로 깨면 -4를 돌려주는데 오류가 아님. 개발 환경의 AudioTrack 흉내에도 이 두 가지 폰이 있음
- 소리가 정확한지는 에뮬레이터에서 알 수 없음. 개발 환경에서 `TimeShiftPlayer`를 AudioTrack 흉내와 함께 자바에서 돌려, 나온 소리를 원본과 한 표본씩 비교함(결과는 CHANGELOG). 실제 폰의 AudioTrack으로는 귀로만 확인할 수 있음
- 아직 안 한 것: 되감은 자리에서 녹음하기(녹음은 따로 접속해서 지금 방송을 받음), 폰의 시계와 방송국의 시계가 조금씩 어긋나는 것을 맞추기(오래 들으면 뒤처진 정도가 하루 몇 초씩 달라질 수 있음). Android 5에서 메트로 파노라마의 지금 구역 표시가 밑줄이 아니라 파란 네모로 채워짐(전부터 그랬음. 2026-12-27 캡처에서 봄)
- 방송국 주소: 옛 버전이 잘못 저장한 rtsp와 mms 주소는 `transport/AddressRepair`가 고침(데이터베이스 버전 7로 올릴 때, 백업을 읽을 때, 주소가 들어올 때). 주소 코드를 바꾸면 `AddressTest`를 볼 것. 클래식에도 같은 수정이 있음(`classic-v1.0.14`, 2026-12-28)

## 2026-12-25 Claude: 방송 녹음, 방송국 버튼, 새 다크 아이콘 (브랜치 `feature/record-20261225`)
- 내용은 CHANGELOG 2.19.9 (정식판, 2026-12-27). 녹음기는 `app/src/main/jni/recorder`(한 파일을 begin으로 시작하고, 끊기면 open과 copy를 되풀이해 이어 씀), 다시 여는 쪽은 `recorder/Recorder`와 `Retry`, 서비스 쪽은 `MediaPlaybackService`의 recording 부분, 버튼 줄은 `activity/PlayerExtras`(재생 화면과 메트로 재생 창이 함께 씀)
- GitHub 에뮬레이터 검사는 이 기능에 한해 사용자가 허용함 (2026-12-25). 다른 작업은 계속 빌드·게시만
- 녹음기는 재생기와 따로 접속하므로 재생기가 주소를 다루는 방식을 그대로 따라야 함: 등록 주소가 방송 주소를 알려 주기만 하는 방송(SBS 등, `StreamPointer`)에서 빠뜨려 2.18.6까지 녹음이 안 됐음. `Recorder.lookUp()`이 `HTTPRequestTask`를 같이 씀
- FFmpeg 재생기(`ffmpeg_mediaplayer.c`)는 아직 `reconnect_streamed`를 씀. 녹음기에서 확인한 것처럼 길이를 알려 주지 않는 파일을 재생하면 끝에서 처음으로 돌아갈 수 있음(재생기에서는 확인하지 않음)
- 실제 방송국 녹음 확인: `only=realStation` (smoke.sh의 목록. SBS, MBC, KBS, EBS, CBS, 라디오 서울. 앞에 1이 붙은 곳은 도중에 비행기 모드 20초). 이름을 적어야만 돌고 평소 검사에는 들어가지 않음
- 시험판 `apk-test-20261225`: Modern 2.19.4(vivo X300 Ultra 실기기에서 밤샘 녹음 7시간 8분, SBS·CBS, 와이파이 끊김 통과(2026-12-27). 에뮬레이터에서 녹음·재생기 20개 통과, 실제 방송국 7곳은 2.19.3으로 확인. 메트로·클래식 테마 전체 검사는 2.18.1이 마지막), Classic 1.0.12(빌드만, 브랜치 `fix/player-20261225`). "녹음 시험 확인 전까지 빌드하지 않음"은 사용자가 2026-12-25 15:43에 풀었음. 정식 발행은 사용자가 말할 때
- 빌드 전에 할 일: CHANGELOG 제목의 번호를 그 커밋의 실제 버전으로 고치기. 새 기기 검사는 `smoke.sh`의 목록에도 적어야 돌고, 화면은 그 아래 `for n in` 줄에 적어야 받아짐. 검사는 `only=RecorderTest|PlayerErrorTest|ClassicThemeTest|_station|_playFrom|_skipButtons`로 (약 13분)
- 녹음기의 드문 문제 두 가지(끊길 때 반만 온 조각, AAC에서 4초가 두 번)는 2.20.0에서 고침. 녹음기와 엔진의 이어 붙이기 규칙은 같아야 하므로(`sr_doubts`·`sr_join`과 `Timeline`), 한쪽을 고치면 다른 쪽도 볼 것
- 창(대화상자) 버튼: 시스템 `AlertDialog`의 버튼도 앱에서는 MaterialButton이 됨. 새 테마를 만들면 `frameworkDialogButtonStyle`도 정해야 글자가 보임 (`RecorderTest#dialogButtonsCanBeRead`가 검사). 메트로 창은 시스템 창(`ServeStream.MetroDark/MetroLight.FrameworkDialog`)과 Material 창(`ThemeOverlay.ServeStream.MetroDark/MetroLight.Dialog`)을 같은 모양으로 맞춰 둠 (`RecorderTest#metroWindowsAreSquare`). 버튼 줄의 기본 여백이 서로 달라 버튼 스타일도 나뉨(`DialogButton`, `WindowButton`, 시간 창은 `ClockButton`). 버튼에 위아래 여백을 줄 때는 `layout_gravity=top|end`도 같이 줘야 함: 안 주면 여백만큼 위로 밀려 잘림. 캡처는 통과 여부와 별개로 꼭 눈으로 볼 것
- vivo는 화면이 꺼진 채 소리가 없는 앱을 30초 뒤 얼림. 안드로이드의 허용 창(배터리 최적화 예외)은 vivo에서 소용없음: 2026-12-26 밤 시험에서 5시간 54분이 빠짐. 폰의 배터리 설정에서 직접 허용하면 얼지 않음(12-25 15:02~24:05 확인). 그래서 `recorder/BackgroundPermission`이 vivo·iQOO에서는 앱 정보 화면으로 보냄. 앱 정보 → 배터리(`com.iqoo.powersaving/.fuelgauge.PowerUsageSummaryActivity`, "앱별 배터리 사용량 세부 정보") → 맨 아래 "백그라운드 전력 제어"(`.activity.ExcessivePowerDescriptionActivity`) → "백그라운드 전력 사용 허용" 순서이고(다른 선택지는 "스마트 제어", "사용 제한". 영어로는 Background power control → Allow background power usage), 뒤의 둘은 앱에서 바로 여는 길을 확인하지 못함. 목록 화면은 `com.vivo.abe.highpower.search.powermanageractivity`로 열릴 수 있음(시험하지 않음). 문구는 vivo용 `recording_keep_how_vivo`(11개 언어. 따옴표로 인용한 메뉴 이름은 한국어·영어만 화면으로 확인했고, 다른 언어는 이름을 인용하지 않고 풀어서 씀)와 그 밖의 폰용 `recording_keep_how_settings`
- GitHub 저장 한도 (2026-12-25): 한도를 쓴 것은 비공개 저장소의 빌드 파일이었고 이 저장소는 아니었음. 그래도 앞으로 이 저장소는 artifact를 쓰지 않음. 쌓여 있던 빌드 파일은 사용자 승인으로 모두 지움. 배포본은 릴리스에 있음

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

## 2026-12-22~23 Claude: 테마 정리, 새 클래식 테마, GitHub 사용 규칙 (Liquid 테마는 만들었다가 뺌)

사용자 요청 순서 (2026-12-22): 17:56 "Modern 테마를 라이트, 다크, 메트로 다크, 메트로 라이트만 남기고 다 빼자" → 18:02 "Classic 테마는 Classic 버전에서 따오는걸로 바꾸자" → 18:03 Classic 앱과 Modern 클래식 테마 아이콘 그림 → 18:53 "iOS 26 Liquid Glass 스타일의 라이트/다크 테마도 만들자 … Liquid Light / Liquid Dark" (아이콘 2장) → 18:58 예제 스크린샷 요청 → 19:24 **"테스트할때 github 한도는 쓰지 마! github는 빌드나 포스트할때만 써!"** → 19:48 "올리자"(시험판 `apk-test-20261222`) → 12-23 05:40 실기기(vivo X300 Ultra) 확인 "Liquid가 전혀 안 느껴져" → 2차 수정(2.16.4) → 05:53 **"Liquid 테마는 둘 다 빼자"**. 자세한 변경은 CHANGELOG "다음 버전" 절.

### 반드시 지킬 것: GitHub는 빌드와 게시에만

- 워크플로(`android-build.yml`, 일반판·Classic 모두)는 기본으로 **APK 빌드만** 한다. 테스트 APK 빌드·단위 테스트·에뮬레이터 검사(smoke/check, compat, screens, live radio)는 입력 `tests`를 켤 때만 돈다. 사용자가 허락하기 전에는 `tests`·`audit`·`live_radio`를 켜지 말 것.
- 게시(`prerelease_tag`, `publish_release`)는 빌드만 성공하면 진행된다 (검사를 요청한 실행에서는 검사 통과도 필요).
- 이 작업 환경에는 Android SDK·에뮬레이터가 없다(다운로드 주소 차단). 그래서 **실행 검사와 화면 캡처는 사용자 기기에서만 가능**하다. 검사하지 못한 것은 CHANGELOG·보고에 "미실행"으로 적는다.
- 빌드만: `gh workflow run android-build.yml -R whyzner/ServeStreamReborn --ref <브랜치>`. APK는 실행의 아티팩트(`gh api repos/whyzner/ServeStreamReborn/actions/runs/<id>/artifacts` → `.../artifacts/<id>/zip`).

### 브랜치와 발행 (2026-12-23 12:03 "둘다 발행해" → 일반판 `v2.16.7`, Classic `classic-v1.0.11`)

| 앱 | 브랜치 | 내용 | 검사 |
| --- | --- | --- | --- |
| 일반판 | `themes/four-20261222` (`8721f48`) | 테마 5개로 정리, 새 클래식 테마, 클래식 아이콘 | smoke 63 통과·건너뜀 1 (지시 전 실행) |
| 일반판 | `themes/liquid-20261222` (위 브랜치에서 이어짐) | Liquid Light / Liquid Dark 구현 보관용(시험판 2.16.3·2.16.4). **합치지 말 것** | 빌드만 |
| 일반판 | `themes/five-20261223` → `master`에 합쳐 **`v2.16.7`로 발행** | 위 브랜치에서 Liquid를 뺀 것: `8721f48`의 앱 소스 + 시험판 사용 기기용 변환 + 워크플로 빌드 전용 | 빌드만. 실행 검사 미실행 |
| Classic | `icon/classic-20261222` → `classic`에 합쳐 **`classic-v1.0.11`로 발행** | 새 앱 아이콘(적응형 포함), 서랍 로고, 워크플로 빌드 전용 | check 통과 (지시 전 실행, 아이콘 커밋 `7b1a381`) |

### 테마 구조 (일반판)

- 값: `light`, `dark`, `classic`, `metro_dark`, `metro_light`, `eink`, `eink_color` (`AppearanceSettings.THEMES` = `arrays.xml`의 `ui_theme_values`). 옛 값 `system`·`platinum`·`real`과 시험판의 `liquid_light`·`liquid_dark`는 `normalize`가 바꾸고 `storedTheme`이 저장한다.
- 오버레이: 클래식 `ThemeOverlay.ServeStream.Classic`(classic_theme.xml), 메트로 2개(metro_theme.xml), 전자잉크 `ThemeOverlay.ServeStream.Eink`(eink_theme.xml).
- 전자잉크(흑백) 테마(2026-12-29, 사용자 "테마는 Modern의 테마를 기반으로 하자"): 라이트의 화면에 검정과 흰색만 입힌 것. 스타일로 못 하는 것(움직임, 사진을 회색으로, 창의 테두리)은 `utils/Eink`. 색으로만 구분하는 것을 새로 만들면 이 테마에서는 구분되지 않으니 뒤집은 모양(검은 바탕에 흰 그림)도 만들 것. 새 애니메이션은 `Eink.isOn()`이면 끌 것
- 홈 아이콘 별칭: Default, Dark, Classic, Metro, MetroDark, Eink. Platinum·Real·LiquidLight·LiquidDark 별칭은 기본 아이콘으로 남겨 둠(지우면 그 아이콘을 켜 둔 기기에서 앱이 홈 화면에서 사라짐. Liquid 둘은 시험판 2.16.3·2.16.4를 깐 기기뿐).
- 테마가 바꿀 수 있는 부분은 `attrs.xml`의 속성(재생 화면 글꼴·버튼, 목록 글꼴, 서랍 머리글, 미니 플레이어 바탕, 끌기 손잡이 등)으로 뺐다. 기본값은 원래 모양.
- 설정 화면: 클래식 테마만 체크박스와 일반 줄(Classic 앱과 같게), 다른 테마는 스위치와 상자 (`SettingsFragment.metroWidgets`). 클래식 제목 줄 크기는 AppCompat의 dimen(`abc_action_bar_default_height_material` 등)을 그대로 씀.
- 애플리케이션 컨텍스트로 만드는 줄(재생 목록 `list_item_now_playing`)에는 `?attr` 그림을 쓰면 안 된다(튕김). 코드에서 넣는다.
- Liquid 테마를 다시 만들게 되면 `themes/liquid-20261222`를 참고: 유리 패널은 GlassTarget이 내용을 RenderNode에 기록하고 패널이 그것을 RenderEffect 흐림으로 한 번 더 그리는 방식(Android 12+, vivo X300 Ultra에서 튕김 없이 동작). 단색 바탕에서는 유리 느낌이 나지 않았다는 것이 사용자 평가.
- 아이콘 원본과 만드는 도구는 저장소에 없다(작업 환경 `/home/claude/icon/make_icons.py`: 둥근 네모 그림 → 구형 아이콘, 앱 안 로고, 적응형 바탕). 다시 만들려면 사용자가 보낸 그림이 필요하다.

### 남은 일

1. 시험판 `apk-test-20261222`(Liquid를 뺀 빌드로 바꿔 올림)를 사용자가 확인: 테마 목록 5개, 시험판에서 Liquid를 골랐던 폰이 라이트/다크로 바뀌는지, 홈 아이콘이 남아 있는지, 새 클래식 테마.
2. 발행은 끝남(일반판 `v2.16.7`, Classic `classic-v1.0.11`). 발행 커밋에는 `[skip ci]`를 넣어 push로 인한 빌드가 따로 돌지 않게 하고, `publish_release`로 한 번만 빌드함. 시험판 `apk-test-20261222`는 사용자가 GitHub에서 직접 지운다(이 작업 환경에서는 삭제 불가).
3. Android 5.1 에뮬레이터의 표본률 재생 시간 검사가 12-22에 두 앱 모두 실패(어제는 같은 코드로 통과). 원인 미확인. 검사를 다시 돌릴 수 있게 되면 먼저 확인.

