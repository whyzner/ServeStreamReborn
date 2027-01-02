#!/bin/bash
# Emulator test: launches the app, plays a real radio stream with the FFmpeg
# player, checks that playback survives going to the background, rotation and
# foldable-like screen sizes, and prints screenshots (base64) and logs.
APK=$(find apk -name '*.apk' | head -1)
PKG=net.sourceforge.servestream
STREAM="https://stream1.rcast.net/73730"
T="timeout 60"
# Crashes of the app itself: a Java crash ("FATAL EXCEPTION" then "Process: <pkg>,"),
# an ANR, or a native crash (libc "Fatal signal" naming the app's process, or the
# crash dump header ">>> <pkg> <<<"). A crash of another process, such as the
# uiautomator tool, is not the app's.
app_crashes() {
  ${T:-} adb logcat -d 2>/dev/null | awk -v pkg="$PKG" '
    BEGIN { comm = "(" substr(pkg, length(pkg) - 14) ")" }
    /FATAL EXCEPTION/ { fe = NR }
    fe && NR <= fe + 2 && index($0, "Process: " pkg ",") { n++; fe = 0 }
    index($0, "ANR in " pkg " ") || index($0, "ANR in " pkg "\r") { n++ }
    /Fatal signal/ && index($0, comm) { n++ }
    index($0, ">>> " pkg " <<<") { n++ }
    END { print n + 0 }'
}
RESULTS=""

shot() {
  sleep "${2:-5}"
  $T adb exec-out screencap -p > "/tmp/$1.png"
  echo "=====SHOT $1 BEGIN====="
  # split into short lines: very long log lines get cut off by GitHub
  base64 -w 3000 "/tmp/$1.png"
  echo "=====SHOT $1 END====="
}

# keep enough log for the StrictMode reports of all tests (summarised at the end)
$T adb logcat -G 16M >/dev/null 2>&1

# (the name to the end: once they are installed, the tests are a package of their own, $PKG.test)
uid_of_app() { $T adb shell cmd package list packages -U $PKG | tr -d '\r' | sed -n "s/^package:$PKG uid:\([0-9]*\).*/\1/p" | head -1; }

# 1 = our app has an AudioTrack in "started" state, 0 otherwise
audio_playing() {
  local uid; uid=$(uid_of_app)
  $T adb shell dumpsys audio | grep -E "u/pid:$uid/" | grep -q "state:started" && echo 1 || echo 0
}

# 1 = the player screen shows a non-empty station/track name (or no player on screen)
info_shown() {
  $T adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  local xml; xml=$($T adb shell cat /sdcard/ui.xml)
  if ! echo "$xml" | grep -q 'id/trackname'; then echo 1; return; fi
  echo "$xml" | grep -oE 'text="[^"]*" resource-id="net.sourceforge.servestream:id/trackname"' | grep -qv 'text=""' && echo 1 || echo 0
}

check() {
  local name="$1"
  local alive=0; $T adb shell pidof $PKG >/dev/null && alive=1
  local playing; playing=$(audio_playing)
  local info; info=$(info_shown)
  local res="FAIL"; [ "$alive" = 1 ] && [ "$playing" = 1 ] && [ "$info" = 1 ] && res="PASS"
  echo "CHECK $name: alive=$alive audio_started=$playing info_shown=$info -> $res"
  RESULTS="$RESULTS\n$res  $name"
}

echo "boot done: $($T adb shell getprop sys.boot_completed), sdk $($T adb shell getprop ro.build.version.sdk)"
$T adb shell wm size; $T adb shell wm density
$T adb install -r -g "$APK" || exit 1
$T adb shell appops set $PKG POST_NOTIFICATION allow
$T adb logcat -c

# SMOKE_ONLY (a pattern): only the device tests whose name matches ("basics": the checks from outside, here and at the end)
if [ -z "$SMOKE_ONLY" ] || grep -qE "$SMOKE_ONLY" <<< "basics"; then
# --- phone portrait, station list
$T adb shell am start -n $PKG/.activity.MainActivity
shot phone_main 8

# --- play a real stream (FFmpeg + TLS)
$T adb shell am start -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n $PKG/.activity.MainActivity
sleep 25
shot phone_player 2
check "stream plays"

# --- background: go home, wait
$T adb shell input keyevent KEYCODE_HOME
sleep 30
check "keeps playing in background (30 s)"

# --- rotation
$T adb shell am start -n $PKG/.activity.MainActivity
$T adb shell settings put system accelerometer_rotation 0
$T adb shell settings put system user_rotation 1
shot phone_landscape 6
check "keeps playing after rotation"
$T adb shell settings put system user_rotation 0

# --- foldable-like sizes (density 420)
$T adb shell wm density 420
for size in "1840x1840 fold_open_1x1 1" "1800x2400 fold_open_4x3 1" "1080x1728 fold_closed_10x16 0"; do
  set -- $size
  $T adb shell wm size "$1"
  shot "$2" 7
  check "keeps playing at $2 ($1)"
  pane=0
  $T adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $T adb shell cat /sdcard/ui.xml | grep -q 'id/station_list_pane' && pane=1
  res="FAIL"; [ "$pane" = "$3" ] && res="PASS"
  echo "CHECK two-pane layout at $2: station_list_pane=$pane expected=$3 -> $res"
  RESULTS="$RESULTS\n$res  two-pane layout at $2"
done
$T adb shell wm size reset
$T adb shell wm density reset

# --- Tier 3: multi-window support (a phone emulator cannot be forced into split screen,
# so check the system treats the app as resizeable, i.e. allowed in multi-window)
rm=$($T adb shell dumpsys activity activities | grep -A60 "$PKG/" | grep -o "resizeMode=[A-Z_]*" | head -1)
echo "multi-window: $rm"
res="FAIL"; case "$rm" in *UNRESIZEABLE*|"") ;; *RESIZEABLE*) res="PASS" ;; esac
echo "CHECK multi-window support ($rm): -> $res"
RESULTS="$RESULTS\n$res  multi-window support ($rm)"

fi # SMOKE_ONLY

# --- Android Auto: connect like the car does (media browser), list stations, play
TESTAPK=$(find testapk -name '*.apk' | head -1)
$T adb install -r -g "$TESTAPK"
# a virtual SD card, put in right before the test that needs it (mounting a card can close running apps)
sd_card() {
  $T adb shell sm set-virtual-disk true; sleep 8
  local disk; disk=$($T adb shell sm list-disks | tr -d '\r' | head -1)
  echo "virtual disk: $disk"
  [ -n "$disk" ] || return
  $T adb shell sm partition "$disk" public; sleep 8
  local k v
  for k in 1 2 3 4 5 6; do
    v=$($T adb shell sm list-volumes public | tr -d '\r' | head -1)
    echo "volume: $v"
    case "$v" in *" mounted "*) break ;; public*) $T adb shell sm mount "${v%% *}" ;; esac
    sleep 5
  done
  sleep 10
}
for t in "a_stationListShowsSavedStationsWithImages Android Auto: station list with images" \
         "b_playFromStationList Android Auto: play a station from the list" \
         "c_playFromVoiceSearch Android Auto: play by voice search" \
         "d_skipButtonsSwitchStations Skip buttons: saved stations in Android Auto, tracks elsewhere" \
         "RecorderTest#recordsPlaysAndDeletes Recording: internal storage, goes on while paused, plays back, deleted" \
         "RecorderTest#recordsToTheSdCard Recording: SD card" \
         "RecorderTest#recordingShowsItsStation Recording: shows the picture of its station (notification, player in every theme)" \
         "RecorderTest#einkPlayer Player: e-ink look (no colour, the time does not blink)" \
         "RecorderTest#buttonsInEveryTheme Player: station and record icons of every theme" \
         "RecorderTest#playerOfAPhoneOnItsSide Player: nothing is cut off when the phone lies on its side, in every theme" \
         "RecorderTest#metroPlayerOnEveryScreen Metro player on every kind of screen, upright" \
         "RecorderTest#metroPlayerOnEveryScreenOnItsSide Metro player on every kind of screen, on its side" \
         "RecorderTest#metroPageOnEveryScreen Metro now playing page on every kind of screen, upright" \
         "RecorderTest#metroPageOnEveryScreenOnItsSide Metro now playing page on every kind of screen, on its side" \
         "MetroPageTest#designUpright Metro now playing page: the ten windows of its design upright, dark and light (places, colours, whole outlines and pictures)" \
         "MetroPageTest#designOnItsSide Metro now playing page: the same ten on their side" \
         "MetroPageTest#playerUpright Metro player: the ten windows of the design upright, dark and light" \
         "MetroPageTest#playerOnItsSide Metro player: the same ten on their side" \
         "MetroPageTest#everythingThatPlays Metro now playing page: long names, files, a queue, no picture, on the owner's devices" \
         "MetroPageTest#everythingThatPlaysInThePlayer Metro player: the same" \
         "MetroPageTest#largeLetters Metro now playing page and player: large letters" \
         "MetroPageTest#buttonsHaveNoBlueAndWork Metro now playing page: no blue on a button that is held or switched on, and what the buttons do" \
         "MetroPageTest#buttonsOfThePlayer Metro player: the same" \
         "MetroPageTest#turningTouchesNothing Metro now playing page: turning, unfolding and another theme while it records change nothing" \
         "MetroPageTest#turningThePlayerTouchesNothing Metro player: the same" \
         "MetroPageTest#screenReader Metro now playing page: what a screen reader finds" \
         "MetroPageTest#screenReaderInThePlayer Metro player: the same" \
         "MetroPageTest#swipingThePicture Metro player: swiping the picture to what comes next, and beside it back to the list" \
         "QwertyPhoneTest#picturesTitan Phones with a keyboard: every theme on the Unihertz Titan and Titan 2" \
         "QwertyPhoneTest#picturesPocketAndSlim Phones with a keyboard: every theme on the Titan Pocket and the Titan Slim" \
         "QwertyPhoneTest#picturesZinwa Phones with a keyboard: every theme on the Zinwa Q25 and P26" \
         "QwertyPhoneTest#picturesMinimalAndLargest Phones with a keyboard: every theme on the Minimal Phone, and on a Q25 with everything as large as it gets" \
         "QwertyPhoneTest#picturesOfOtherScreens Phones with a keyboard: adding a station, alarm, queue, about" \
         "QwertyPhoneTest#keysInLightAndDark Keyboard: list, player and arrows in Light and Dark" \
         "QwertyPhoneTest#keysInClassic Keyboard: the same in Classic" \
         "QwertyPhoneTest#keysOnPaper Keyboard: the same in both e-ink themes" \
         "QwertyPhoneTest#enterInTheWrongOrder Keyboard: Enter in the search box when the keyboard app sends its two halves in the wrong order" \
         "QwertyPhoneTest#keysMoveInTime Keyboard: ten seconds back and on, in a file and in a kept broadcast" \
         "QwertyPhoneTest#keysInMetro Keyboard: the same in Metro Dark and Metro Light, and from section to section" \
         "RecorderTest#lightPlayerOnEveryScreen Player (Light) on every kind of screen, upright" \
         "RecorderTest#lightPlayerOnEveryScreenOnItsSide Player (Light) on every kind of screen, on its side" \
         "RecorderTest#missingUsbDriveFallsBack Recording: USB drive not plugged in (not offered, saved to the internal storage)" \
         "RecorderTest#openingSomethingElseEndsTheRecording Recording: another station ends it and keeps the file" \
         "RecorderTest#recordingOutlivesALongPause Recording: goes on when the player stays paused (Android 15+ ends a paused player's service)" \
         "RecorderTest#windowsMediaIsHeardAndRecorded Windows Media station (mms): heard, its time counts from when the listener came, recorded" \
         "RecorderTest#farIntoALongFile Long file on a server: any place in it, beyond 35:47, too" \
         "RecorderTest#stationThatNamesItsStream Recording: address that names the stream (SBS), goes on after a break without a frame missing" \
         "RecorderTest#saysWhatIsMissingAfterABreak Recording: goes on in the same file after a longer break and says what is missing" \
         "RecorderTest#failuresAreNotToldLater Recording: messages about failed tries do not come up over the next recording" \
         "RecorderTest#asksToRunInTheBackground Recording: asks to keep running with the screen off, in every theme and language" \
         "RecorderTest#backgroundQuestionLeadsToWhatHelps Recording: the question leads to the settings of the phone and checks them" \
         "RecorderTest#dialogButtonsCanBeRead Dialogs: buttons can be read and are not cut off in every theme (question, time picker)" \
         "RecorderTest#metroWindowsAreSquare Metro: windows are flat square panels (question, sleep timer, opening, list, text field)" \
         "RecorderTest#playerRestsBetweenTheSeconds Player: the counter of a broadcast goes second by second, and the screen rests in between" \
         "RecorderTest#volumeBarOnlyFollows Player: the volume bar follows the phone's volume and does not write it back" \
         "TimeShiftTest#barGoesBackAndToLive Time shift: dragging the bar and tapping LIVE in the player of every theme" \
         "TimeShiftTest#barOfTheMetroPanorama Time shift: the same on the now playing page of Metro" \
         "TimeShiftTest#metroShowsTheBarWithoutTimeShift Metro: the bar and LIVE of a station are there with the time shift off, too" \
         "TimeShiftTest#pauseGoesOnWhereItWas Time shift: goes on after a pause where it was (card with a stop button, foreground service)" \
         "TimeShiftTest#cardThatIsSwipedAway Player card: comes back when it is swiped away while something plays; a paused station is let go" \
         "TimeShiftTest#longPauseLetsTheStationGo Time shift: a long pause lets the station go and still goes on where it was" \
         "TimeShiftTest#breakWhileBehindIsNotHeard Time shift: a break of the connection while behind is not heard" \
         "TimeShiftTest#wifiStaysOnWhileItIsReceived Setting: Wi-Fi is kept on while something is received, and only then" \
         "TimeShiftTest#filesAndTroubleGoToTheOtherPlayers Time shift: files and stations that do not open go to the other players" \
         "TimeShiftTest#recordsWhileBehind Time shift: recording while behind and while paused" \
         "TimeShiftTest#settingCountsAtOnce Time shift: switching it on and off while a station plays" \
         "TimeShiftTest#switchInTheSettings Time shift: the switch in every theme, and the question on phones that stop silent apps" \
         "AddressTest#whatIsMadeOfWhatIsTyped Addresses: what is made of what is typed; wrong ones do not end the app" \
         "AddressTest#playedStationIsNotAddedAgain Addresses: a station that is played is not added to the list again (rtsp, mms, files)" \
         "AddressTest#stationsOfAnOlderVersionArePutRight Addresses: rtsp and mms stations of an older version are put right" \
         "AddressTest#backupOfAnOlderVersionIsPutRight Addresses: the same in the backup of an older version" \
         "AddressTest#listWithAPortThatIsNoneOpens Addresses: a port that is none does not keep the list from opening" \
         "AddressTest#listsOfStationsAreRead Addresses: lists of stations are read (ASX, XSPF, M3U, PLS), on Android 7 to 14, too" \
         "AddressTest#rtspIsHeard Addresses: rtsp is heard, with the player of the system and with FFmpeg" \
         "AddressTest#stationWithAPasswordIsHeard Addresses: a station with user name and password is heard and recorded; no other server is told them" \
         "BackupImageTest#imageComesBackAfterRemovingIt Backup: image restored after removing it" \
         "BackupImageTest#imageComesBackWithDeletedStation Backup: deleted station restored with image" \
         "BackupImageTest#imageComesBackWhenALeftoverFileExists Backup: image restored over a leftover file" \
         "BackupImageTest#leftoverPicturesAreCleanedUp Backup: leftover pictures cleaned up" \
         "BackupImageTest#tenStationsAllImagesComeBack Backup: ten stations, all images restored" \
         "ClassicThemeTest#classicThemeIsApplied Theme: classic look applied (ServeStream Classic bars, button, drawer header, player)" \
         "ClassicThemeTest#einkThemeIsBlackAndWhite Theme: e-ink look (no colour on the list, drawer, settings and windows)" \
         "ClassicThemeTest#einkPicturesCanBeRead Theme: e-ink pictures (colours on black and white, big pictures drawn small)" \
         "ClassicThemeTest#einkColourTheme Theme: colour e-ink look (pictures keep their colours, red and blue marks)" \
         "ClassicThemeTest#switchingBackRestoresTheNormalLook Theme: switching back from classic" \
         "ClassicThemeTest#homeScreenIconFollowsTheTheme Theme: home screen icon follows the theme" \
         "ClassicThemeTest#iconOfARemovedThemeStaysUntilAnotherThemeIsChosen Theme: home screen icon of a removed theme (platinum, real) kept after the update" \
         "ClassicThemeTest#oldThemeValuesAreReplaced Theme: removed themes (system, platinum, real) replaced and saved, seven in the list" \
         "ClassicThemeTest#oldSystemChoiceTakesThePhoneSetting Theme: old system default becomes dark or light as the phone is set" \
         "ClassicThemeTest#metroDarkThemeIsApplied Theme: metro dark look applied (colours, switches, drop-downs)" \
         "ClassicThemeTest#metroLightThemeIsApplied Theme: metro light look applied (colours, switches, drop-downs)" \
         "ClassicThemeTest#metroPanorama Metro: panorama (title, 5 sections, back to stations then close)" \
         "ClassicThemeTest#metroNowPlaying Metro: playing shows now playing (LIVE, pause, queue)" \
         "ClassicThemeTest#metroWideLikePhone Metro: foldable and tablet (both ways) one section like the phone, now playing fills the screen, phone landscape buttons not cut off" \
         "ClassicThemeTest#metroSwipeAndFold Metro: swipe between sections, tab kept when unfolding" \
         "ClassicThemeTest#metroNowPlayingAfterStateSaved Metro: a station finishing to open while the app is in the background (no crash, now playing on return)" \
         "ClassicThemeTest#settingsWidgetsInEveryTheme Settings: switches and drop-down boxes in every theme" \
         "ClassicThemeTest#metroStationTabsAndFavorites Metro: all / favourites / recent tabs, star, backup keeps it" \
         "FixesTest#themeChangeDoesNotCloseTheApp Theme change keeps the app open (icon switched after leaving)" \
         "FixesTest#bluetoothOptionsWithoutPermission Bluetooth options without permission: no crash" \
         "FixesTest#openingUrlFinishesInTheBackground Opening URL that finishes after leaving the app does not crash" \
         "PlayerErrorTest#failedOpenSendsPlaybackErrorMessage Player errors reach the playback service (live stream retry)" \
         "PlayerErrorTest#idlePlayerIsNotOpenedAgain Player: one that dies while paused is not opened again on its own" \
         "PlayerErrorTest#pausedPlayerComesBackWhereItWas Player: stays silent when it dies while paused, play goes on where it was" \
         "PlayerErrorTest#playingPlayerGoesOnWhereItWas Player: a file goes on where it was when the player of the phone dies" \
         "QuickStartTest#mp3StationBeginsSoon Player: a station in MP3 begins soon" \
         "QuickStartTest#saysThatThereIsNoInternet Player: says that there is no internet" \
         "FixesTest#imageCacheUsesInternalStorageWhenExternalCacheUnavailable Image cache falls back to internal storage" \
         "Tier3Test#listScrollPositionSurvivesRecreation Tier 3: list scroll position kept" \
         "Tier3Test#typedTextSurvivesRecreation Tier 3: typed text kept" \
         "StreamPointerTest#recognisesPointerReplies API address: text / JSON replies recognised, playlists left alone" \
         "StreamPointerTest#playsTheStreamAnApiPointsTo API address: plays the stream it names, asks again each time" \
         "StreamPointerTest#hlsIsOneStreamAndM3uStaysAPlaylist HLS: one stream, ordinary M3U stays a playlist" \
         "LeakTest#screensAreReleasedAfterClosing Memory: every screen released after closing (recreated twice)" \
         "SecurityTest#untrustedCertificateIsRejected Security: self-signed certificate refused, process TLS settings untouched" \
         "SecurityTest#stationPasswordStillWorksOnItsOwnServer Security: station password still works on its own server" \
         "SecurityTest#stationPasswordIsNotSentToAnotherServer Security: station password not sent to another server" \
         "SecurityTest#redirectToNonWebAddressFailsCleanly Security: redirect to a file address refused without a crash" \
         "SecurityTest#trustedHttpsStationStillConnects Security: normal https station still connects" \
         "SecurityTest#xmlPlaylistCannotReadLocalFiles Security: XML playlist with an external entity refused before parsing" \
         "DevicesTest#alarmsComeBackAfterRestartAndForceStop Devices: alarm back after restart, time zone change and force stop (app opened)" \
         "DevicesTest#alarmWhoseStationIsGoneStillRings Devices: alarm whose station was deleted rings with the alarm sound (no crash)" \
         "DevicesTest#equalizerAppIsFound Devices: equalizer app visible to the app (Android 11+ package visibility)" \
         "DevicesTest#missingPickerOrShareAppDoesNotCrash Devices: no file picker / share app: message instead of a crash" \
         "DevicesTest#aboutPageWithoutWebView Devices: About page without WebView shown as text" \
         "DevicesTest#playerStartsOnDevicesWithoutWifi Devices: player starts on a device without Wi-Fi" \
         "DevicesTest#oldCodePagesOnThisAndroid Text: old code pages (EUC-KR, CP949, Shift_JIS, GBK, Big5, 1251, 1252) on this Android" \
         "DevicesTest#tagsInOldCodePagesAndEmojiAreRead Text: EUC-KR and emoji tags read by the tag reader and the player" \
         "DevicesTest#unusualSampleRatesPlayAtTheRightSpeed Audio: 384 / 96 / 48 / 44.1 / 22.05 / 3 kHz files play at the right speed" \
         "DevicesTest#releaseWhilePlayingDoesNotCrash Audio: closing or switching the player while it decodes (no crash)" \
         "DevicesTest#letsEncryptSitesOpen HTTPS: Let's Encrypt sites open, expired certificate refused"; do
  if [ -n "$SMOKE_ONLY" ] && ! grep -qE "$SMOKE_ONLY" <<< "$t"; then continue; fi
  set -- $t; m=$1; shift
  case "$m" in *recordsToTheSdCard*) sd_card ;; esac
  case "$m" in *#*) ;; *) m="AutoBrowseTest#$m" ;; esac
  case "$m" in *bluetoothOptions*) $T adb shell pm revoke $PKG android.permission.BLUETOOTH_CONNECT ;; esac
  $T adb logcat -c
  out=$(timeout 420 adb shell am instrument -w -r -e class net.sourceforge.servestream.$m \
        $PKG.test/net.sourceforge.servestream.AuditTestRunner 2>&1 | tr -d '\r')
  echo "$out" | grep -vE "^INSTRUMENTATION_STATUS: (class|current|id|numtests)=" | tail -n 30
  res="FAIL"; echo "$out" | grep -q "^OK (1 test)" && res="PASS"
  # a test that could not run here (JUnit assumption) is reported as such, not as passed
  echo "$out" | grep -q "^INSTRUMENTATION_STATUS_CODE: -4" && res="SKIP"
  # the WebView test turns WebView off for a moment; make sure it is back
  case "$m" in *WebView*) $T adb shell pm enable com.google.android.webview >/dev/null 2>&1; $T adb shell pm enable com.android.webview >/dev/null 2>&1 ;; esac
  # the leak verdict comes from the heap dump the test leaves behind
  case "$m" in LeakTest*) bash .github/scripts/leak_trace.sh || res="FAIL" ;; esac
  echo "CHECK $*: -> $res"
  RESULTS="$RESULTS\n$res  $*"
  if [ "$res" = FAIL ]; then
    $T adb logcat -d -v brief | grep -E "DevicesTest|RecorderTest|/Recorder|TimeShift|AndroidRuntime|FATAL|Fatal signal|ActivityManager.*(Killing|Force|has died|Crash)|CrashReporter|AuditTestRunner|TestRunner|Vold|vold|WebView|FFmpeg|MultiPlayer|MediaPlaybackService|/MediaPlayer|TAG  " | grep -v "D/AndroidRuntime\|I/AndroidRuntime\|getCurrentPosition\|[[:space:]]at org\.junit\|[[:space:]]at androidx\.test\|handleMessage" | tail -120
    $T adb shell dumpsys activity exit-info $PKG | grep -m3 -A6 "ApplicationExitInfo #"
  fi
  $T adb logcat -d -v brief -s StrictMode:D >> /tmp/strictmode.txt 2>/dev/null
done

# Time shift as a listener has it, without a test running in the app: paused with a media key while the app is in
# the background, the screen off for a minute, and then it goes on where it was
if [ -z "$SMOKE_ONLY" ] || grep -qE "$SMOKE_ONLY" <<< "TimeShiftTest#background"; then
  flip() { $T adb shell am instrument -w -e class "net.sourceforge.servestream.TimeShiftSwitch#$1" $PKG.test/net.sourceforge.servestream.AuditTestRunner >/dev/null 2>&1; }
  flip on
  $T adb shell am start -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n $PKG/.activity.MainActivity
  sleep 25
  shot shift_real 1
  $T adb shell input keyevent KEYCODE_HOME; sleep 3
  $T adb logcat -c
  $T adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 3
  fg=$($T adb shell dumpsys activity services $PKG/.service.MediaPlaybackService | grep -m1 "isForeground=" | tr -d '\r')
  $T adb shell input keyevent KEYCODE_SLEEP; sleep 60
  $T adb shell input keyevent KEYCODE_WAKEUP; $T adb shell wm dismiss-keyguard; sleep 2
  $T adb shell input keyevent KEYCODE_MEDIA_PLAY; sleep 5
  said=$($T adb logcat -d -v brief -s TimeShift:I TimeShiftPlayer:I MediaPlaybackService:W | grep -v "^-----" | tr -d '\r')
  echo "$said" | cut -c1-200; echo "paused:$fg"
  playing=$(audio_playing); res=FAIL
  echo "$said" | grep -qE "goes on, (6[0-9]|7[0-9]) s behind" && ! echo "$said" | grep -q "opens" \
    && [ "$playing" = 1 ] && [[ "$fg" == *isForeground=true* ]] && res=PASS
  echo "CHECK Time shift in the background: audio_started=$playing -> $res"
  RESULTS="$RESULTS\n$res  Time shift: paused with a media key in the background, screen off for a minute, goes on where it was"
  $T adb shell input keyevent KEYCODE_MEDIA_STOP; sleep 2
  flip off
  $T adb shell am force-stop $PKG
fi

# Real stations, only when asked for by name (realStation: recording, realShift: time shift): they are not ours to
# depend on. 1 = the network goes away meanwhile.
real_stations() {
  local class=$1 key=$2 what=$3 cut name url out res said
  while read -r cut name url; do
    $T adb logcat -c < /dev/null
    out=$(timeout 420 adb shell "am instrument -w -r -e class net.sourceforge.servestream.$class#realStation -e cut $cut \
          -e station '$url' $PKG.test/net.sourceforge.servestream.AuditTestRunner" 2>&1 < /dev/null | tr -d '\r')
    res="FAIL"; echo "$out" | grep -q "^OK (1 test)" && res="PASS"
    said=$(echo "$out" | sed -n "s/^INSTRUMENTATION_STATUS: $key=//p" | tail -1)
    [ "$res" = PASS ] || echo "$out" | grep -vE "^INSTRUMENTATION_STATUS: (class|current|id|numtests)=" | sed -E 's/\?[^ ]*//g' | head -30
    $T adb logcat -d -v time < /dev/null | grep -E "[VDIWE]/(Recorder|StreamPointer|TimeShift|TimeShiftPlayer) *\(" | sed -E 's/\?[^ ]*//g' | cut -c1-220 | tail -24
    [ "$cut" = 1 ] && name="$name, network away for a while"
    echo "CHECK $what, real station $name: $said -> $res"
    RESULTS="$RESULTS\n$res  $what, real station $name: $said"
  done <<'STATIONS'
1 SBS_PowerFM https://apis.sbs.co.kr/play-api/1.0/livestream/powerpc/powerfm?protocol=hls&ssl=Y
0 SBS_LoveFM https://apis.sbs.co.kr/play-api/1.0/livestream/lovepc/lovefm?protocol=hls&ssl=Y
0 MBC_FM4U https://sminiplay.imbc.com/aacplay.ashx?agent=webapp&channel=mfm
0 KBS_1FM https://cfpwwwapi.kbs.co.kr/api/v1/landing/live/channel_code/24
0 EBS_FM https://ebsonair.ebs.co.kr/fmradiofamilypc/familypc1m/playlist.m3u8
1 CBS_FM https://m-aac.cbs.co.kr/mweb_cbs981/_definst_/cbs981.stream/playlist.m3u8
1 Radio_Seoul http://onair1.radioseoul1650.com:8000/radioseoul.mp3
STATIONS
}
case "$SMOKE_ONLY" in *realStation*) real_stations RecorderTest recorded Recording ;; esac
case "$SMOKE_ONLY" in *realShift*) real_stations TimeShiftTest heard "Time shift" ;; esac

$T adb shell pm grant $PKG android.permission.BLUETOOTH_CONNECT
for n in eink_main eink_drawer eink_settings eink_window eink_player eink_player_paused eink_list eink_menu eink_picture einkcolor_drawer einkcolor_settings buttons_eink_color shift_eink_color shift_eink_color_live settings_eink_color eink_question dialog_eink time_eink shift_eink shift_eink_live settings_eink side_light_360 side_dark_360 side_classic_360 side_metro_dark_360 side_metro_light_360 side_light_360_rec side_metro_dark_360_rec side_light_411 side_dark_411 side_classic_411 side_metro_dark_411 side_metro_light_411 side_light_320 side_dark_320 side_classic_320 side_metro_dark_320 side_metro_light_320 side_light_320_rec side_metro_dark_320_rec live_metro_dark_pano live_metro_dark live_metro_light_pano live_metro_light live_metro_dark_side_pano live_metro_dark_side live_metro_light_side_pano live_metro_light_side live_metro_dark_fold_side_pano live_metro_dark_fold_side live_metro_dark_fold_pano live_metro_dark_fold live_metro_dark_open_side_pano live_metro_dark_open_side live_metro_dark_open_pano live_metro_dark_open shift_light shift_light_live shift_dark shift_dark_live shift_classic shift_classic_live shift_metro_dark shift_metro_dark_live shift_metro_light shift_metro_light_live shift_pano_metro_dark shift_pano_metro_dark_live shift_pano_metro_light shift_pano_metro_light_live shift_card shift_settings_light shift_settings_dark shift_settings_classic shift_settings_metro_dark shift_settings_metro_light shift_question recording_player recording_picture_light recording_picture_dark recording_picture_classic recording_picture_metro_dark recording_picture_metro_light recording_break background_light background_dark background_classic background_metro_dark background_metro_light background_question background_ko-KR background_ko-KP background_ja-JP background_zh-CN background_zh-TW background_de-DE background_es-ES background_fr-FR background_pl-PL background_ru-RU background_settings background_not_done background_done dialog_light dialog_dark dialog_classic dialog_metro_dark dialog_metro_light time_light time_dark time_classic time_metro_dark time_metro_light window_metro_dark_question window_metro_dark_timer window_metro_dark_opening window_metro_dark_list window_metro_dark_text window_metro_light_question window_metro_light_timer window_metro_light_opening window_metro_light_list window_metro_light_text buttons_light buttons_dark buttons_classic buttons_metro_dark buttons_metro_light recordings_list recordings_sd classic_main classic_drawer classic_settings classic_player metro_dark_main metro_dark_settings metro_light_main metro_light_settings metro_dark_list metro_dark_favorites metro_light_list metro_light_favorites metro_dark_wide_main metro_dark_wide_now metro_dark_tablet_land_main metro_dark_tablet_land_now metro_dark_tablet_port_main metro_dark_tablet_port_now metro_dark_phone_land_now metro_dark_phone_land_low_now metro_dark_pano_stations metro_dark_pano_now metro_dark_pano_explore metro_dark_pano_alarms metro_dark_pano_settings metro_dark_pano_playing metro_light_pano_stations metro_light_pano_now metro_light_pano_explore metro_light_pano_alarms metro_light_pano_settings metro_light_pano_playing settings_light settings_dark settings_classic settings_metro_dark settings_metro_light every_small every_small_side every_narrow every_narrow_side every_cover every_cover_side every_tablet7 every_tablet7_side every_tablet10 every_tablet10_side every_zoomed every_zoomed_side every_letters every_letters_side every_half every_half_side every_flip every_flip_side every_fold every_fold_side every_split every_split_side page_fold page_fold_side page_split page_split_side every_light_fold every_light_fold_side every_light_split every_light_split_side every_tiny every_zoomedhalf page_tiny page_zoomedhalf every_light_tiny every_light_zoomedhalf page_small page_small_side every_light_small every_light_small_side page_narrow page_narrow_side every_light_narrow every_light_narrow_side page_cover page_cover_side every_light_cover every_light_cover_side page_tablet7 page_tablet7_side every_light_tablet7 every_light_tablet7_side page_tablet10 page_tablet10_side every_light_tablet10 every_light_tablet10_side page_zoomed page_zoomed_side every_light_zoomed every_light_zoomed_side page_letters page_letters_side every_light_letters every_light_letters_side page_half page_half_side every_light_half every_light_half_side page_flip page_flip_side every_light_flip every_light_flip_side side_light_555 side_dark_555 side_classic_555 side_metro_dark_555 side_metro_light_555 side_metro_dark_555_rec upright_metro_dark_411 upright_metro_dark_555 upright_metro_light_555 upright_metro_dark_821 side_metro_dark_821 side_metro_light_821 side_metro_dark_821_rec side_light_821 metro_dark_fold8_land_now metro_dark_fold8_now; do
  $T adb shell ls /sdcard/Download/$n.png >/dev/null 2>&1 || continue
  $T adb exec-out cat /sdcard/Download/$n.png > /tmp/$n.png 2>/dev/null
  echo "=====SHOT $n BEGIN====="; base64 -w 3000 /tmp/$n.png; echo "=====SHOT $n END====="
done
# the pictures of MetroPageTest, which are smaller (one and a half dots for a dp)
for n in $($T adb shell ls /sdcard/Download/ 2>/dev/null | tr -d '\r' | grep -E '^(design|plays|player|in_player|turned|on_metro|on_player|swiped|qwerty)_?.*\.png$' | sed 's/\.png$//'); do
  $T adb exec-out cat /sdcard/Download/$n.png > /tmp/$n.png 2>/dev/null
  echo "=====SHOT $n BEGIN====="; base64 -w 3000 /tmp/$n.png; echo "=====SHOT $n END====="
done
if [ -z "$SMOKE_ONLY" ] || grep -qE "$SMOKE_ONLY" <<< "basics"; then
# home screen icon of the classic theme as the launcher draws it (list of all apps)
$T adb shell pm enable $PKG/$PKG.LauncherClassic >/dev/null 2>&1
for a in Default Dark Metro MetroDark Platinum Real; do $T adb shell pm disable $PKG/$PKG.Launcher$a >/dev/null 2>&1; done
$T adb shell input keyevent KEYCODE_HOME; sleep 3
size=$($T adb shell wm size | tr -d '\r' | awk '{print $NF}' | tail -1); w=${size%x*}; h=${size#*x}
$T adb shell input swipe $((w/2)) $((h*85/100)) $((w/2)) $((h*20/100)) 300
shot launcher_classic_icon 4
$T adb shell input keyevent KEYCODE_HOME
$T adb shell pm enable $PKG/$PKG.LauncherDefault >/dev/null 2>&1
$T adb shell pm disable $PKG/$PKG.LauncherClassic >/dev/null 2>&1

# --- app language: 조선말 (ko-KP) shows its own wording ("차림표 열기" = open menu)
$T adb shell cmd locale set-app-locales $PKG --locales ko-KP
$T adb shell am force-stop $PKG
$T adb shell am start -n $PKG/.activity.MainActivity
sleep 6
$T adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
kp=0; $T adb shell cat /sdcard/ui.xml | grep -q '차림표 열기' && kp=1
shot language_ko_kp 1
res="FAIL"; [ "$kp" = 1 ] && res="PASS"
echo "CHECK language ko-KP: -> $res"
RESULTS="$RESULTS\n$res  language: 조선말 (ko-KP) strings shown"
$T adb shell cmd locale set-app-locales $PKG --locales ""

# --- media button after the playback service has shut down (crash in 2.6.4 and earlier)
$T adb shell input keyevent KEYCODE_MEDIA_PAUSE
sleep 2
$T adb shell am start -n $PKG/.activity.MainActivity
sleep 3
for k in 1 2 3 4; do $T adb shell input keyevent KEYCODE_BACK; sleep 1; done
$T adb shell am stopservice -n $PKG/.service.MediaPlaybackService
sleep 6
svc=$($T adb shell dumpsys activity services $PKG | grep -c "MediaPlaybackService")
echo "playback service records after stop: $svc"
$T adb logcat -c
$T adb shell input keyevent KEYCODE_MEDIA_PLAY
sleep 6
crash=$(app_crashes)
$T adb logcat -d | grep -A12 "FATAL EXCEPTION" | head -30
res="FAIL"; [ "$crash" = 0 ] && res="PASS"
echo "CHECK late media button: crashes=$crash -> $res"
RESULTS="$RESULTS\n$res  media button after service shutdown: no crash"
$T adb shell input keyevent KEYCODE_MEDIA_PAUSE

# --- media button while the app is idle (player stopped, app in the background long
# enough for Android's background limits): does the button still start the player?
$T adb shell am start -a android.intent.action.VIEW -d "$STREAM" -t audio/mpeg -n $PKG/.activity.MainActivity
sleep 20
$T adb shell input keyevent KEYCODE_MEDIA_PAUSE; sleep 3
$T adb shell input keyevent KEYCODE_HOME; sleep 3
$T adb shell am stopservice -n $PKG/.service.MediaPlaybackService; sleep 6
$T adb shell am make-uid-idle $PKG; sleep 2
$T adb logcat -c
$T adb shell input keyevent KEYCODE_MEDIA_PLAY
sleep 20
idle_play=$(audio_playing)
refused=$($T adb logcat -d | grep -c "Service start not allowed\|Not allowed to start service\|Unable to send startService\|ForegroundServiceStartNotAllowed")
svc=$($T adb shell dumpsys activity services $PKG | grep -c "MediaPlaybackService")
$T adb logcat -d | grep -iE "ServiceStarter|not allowed|MediaButton|startForeground" | head -20
echo "CHECK media button while idle: audio_started=$idle_play service_records=$svc refused=$refused"
RESULTS="$RESULTS\nINFO  media button while the app is idle: playing=$idle_play, service records=$svc, refused starts in log=$refused"
$T adb shell input keyevent KEYCODE_MEDIA_PAUSE

fi # SMOKE_ONLY

$T adb logcat -d -v brief -s StrictMode:D >> /tmp/strictmode.txt 2>/dev/null
echo "=====STRICTMODE BEGIN====="
python3 .github/scripts/strictmode_summary.py /tmp/strictmode.txt
echo "=====STRICTMODE END====="

echo "=====LOGCAT BEGIN====="
$T adb logcat -d -v brief | grep -iE "servestream|FFmpeg|AndroidRuntime|FATAL|TAG  |MediaPlayer" | grep -viE "ApkAssets|PackageConfigPersister" | tail -n 200
echo "=====LOGCAT END====="

summary=$(printf '%b' "$RESULTS")
echo "=====RESULTS BEGIN====="
printf '%s\n' "$summary"
echo "=====RESULTS END====="
if grep -q '^FAIL  ' <<< "$summary"; then
  exit 1
fi
