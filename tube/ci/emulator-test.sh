#!/usr/bin/env bash
# 깃튜브 에뮬레이터 시험
#  1) 소리 길: 오토 흉내(미디어 소리를 REMOTE_SUBMIX로 가로챔)가 켜진 채로
#     앱이 고른 기기(이어폰 대신 폰 스피커)로 소리가 빠져나오는지 — 깃튜브 이어폰 우선의 바탕
#  2) 화면: 홈(유튜브 웹) · 영상 보기 · 작은 플레이어 · 구독 · 내 페이지 · 설정 캡처
#  3) 재생: 유튜브 링크를 열어 깃튜브 플레이어가 실제로 재생되는지 (GitHub 서버 IP는 유튜브가 막을 수 있음)
API="$1"
OUT=tube/ci/out
mkdir -p "$OUT"
set -x

adb wait-for-device
adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 1; done'
adb shell settings put global package_verifier_enable 0 || true
APP=com.featherx.tube

# ── 0) 앱 여는 시간(첫 화면까지)·메모리·APK 크기: 지난 판 ↔ 이번 판 (같은 에뮬레이터, 빈 상태에서 5번씩) ──
measure() {
  local f="$OUT/startup_$1.txt"
  echo "## $1 APK $(stat -c %s "$2") bytes" > "$f"
  adb install -r -g "$2" >/dev/null
  adb shell am start -W -n $APP/.MainActivity >/dev/null
  # 처음 켤 때 자동 업데이트 '설치 허용' 안내 (이번 판만 캡처)
  if [ "$1" = new ]; then sleep 4; timeout 20 adb exec-out screencap -p > "$OUT/00_update_allow_prompt.png"; sleep 8; else sleep 12; fi
  for i in 1 2 3 4 5; do
    adb shell am force-stop $APP; sleep 3
    adb shell am start -W -n $APP/.MainActivity | grep -E "TotalTime" | tr -d '\r' >> "$f"
    sleep 8
  done
  sleep 6
  adb shell dumpsys meminfo $APP | grep -E "TOTAL PSS|TOTAL RSS|TOTAL:" | head -2 | tr -s ' ' >> "$f"
  adb shell am force-stop $APP
  adb uninstall $APP >/dev/null || true
}
if [ -s out/prev.apk ]; then measure prev out/prev.apk; fi
measure new out/gittube.apk

adb install -r -g out/gittube.apk
adb shell appops set $APP REQUEST_INSTALL_PACKAGES allow || true
adb install -r -g out/tubeprobe.apk
PROBE_APK=$(adb shell pm path com.featherx.tubeprobe | head -n1 | cut -d: -f2 | tr -d '\r')
adb shell getprop ro.build.version.release > "$OUT/android_version.txt"
echo "$(date +%T) start" > "$OUT/progress.txt"
adb shell cmd deviceidle whitelist +$APP || true
adb shell pm grant $APP android.permission.POST_NOTIFICATIONS || true
adb logcat -c

shot() { timeout 20 adb exec-out screencap -p > "$OUT/$1.png"; echo "$(date +%T) $1" >> "$OUT/progress.txt"; }
ui() { timeout 25 adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; timeout 15 adb pull /sdcard/ui.xml "$OUT/ui_$1.xml" >/dev/null 2>&1; }
tap_text() {
  ui "$2"
  XY=$(python3 tube/ci/find.py "$OUT/ui_$2.xml" "$1" $3)
  if [ -n "$XY" ]; then adb shell input tap $XY; else echo "못 찾음: $1"; fi
}

# ── 1) 소리 길 ──
timeout 30 adb shell "CLASSPATH=$PROBE_APK app_process /system/bin com.featherx.tubeprobe.RouteProbe" | tee "$OUT/probe_noaa.txt"
timeout 15 adb shell "CLASSPATH=$PROBE_APK nohup app_process /system/bin --nice-name=fakeaa com.featherx.tubeprobe.FakeAndroidAuto > /data/local/tmp/fakeaa.log 2>&1 &" || true
for i in $(seq 1 30); do adb shell cat /data/local/tmp/fakeaa.log 2>/dev/null | grep -q "FAKEAA sink" && break; sleep 1; done
adb shell cat /data/local/tmp/fakeaa.log | tee "$OUT/fakeaa.txt"
sleep 2
timeout 30 adb shell "CLASSPATH=$PROBE_APK app_process /system/bin com.featherx.tubeprobe.RouteProbe" | tee "$OUT/probe_aa.txt"
timeout 10 adb shell pkill -f fakeaa || true
sleep 1

# ── 2·3) 화면·재생 ──
# 화면 크기에 맞춘 좌표
WH=$(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+')
W=${WH%x*}; H=${WH#*x}
CX=$((W/2)); Y_LOW=$((H*85/100)); Y_MID=$((H*45/100)); Y_HI=$((H*35/100))
echo "screen $W x $H" >> "$OUT/progress.txt"
adb shell am start -n $APP/.MainActivity
sleep 20
shot 01_home
adb shell am start -a android.intent.action.VIEW -d "https://youtu.be/jNQXAC9IVRw" $APP
sleep 30
shot 02_watch
# 댓글 (로그인 없이 읽기)
tap_text "댓글" cmt
sleep 10
shot 02b_comments
adb shell input swipe $CX $Y_LOW $CX $Y_HI 300
sleep 5
shot 02c_comments_more
adb shell input keyevent KEYCODE_BACK
sleep 2
# 공유 판 (링크 · 지금 시간부터 · 복사)
tap_text "공유" share
sleep 2
shot 02d_share_sheet
adb shell input keyevent KEYCODE_BACK
sleep 1
timeout 20 adb shell dumpsys media_session > "$OUT/media_session.txt" 2>&1
grep -E "state=PlaybackState|metadata" "$OUT/media_session.txt" | head -20 > "$OUT/playback_state.txt" || true
adb shell input swipe $CX $Y_LOW $CX $Y_MID 300
sleep 2
shot 03_watch_scrolled
adb shell input keyevent KEYCODE_BACK
sleep 3
shot 04_mini
tap_text "구독" subs
sleep 3
shot 05_subs
tap_text "내 페이지" me
sleep 3
shot 06_me
tap_text "설정" settings
sleep 3
shot 07_settings
adb shell input keyevent KEYCODE_BACK
sleep 1
tap_text "홈" home
sleep 2
tap_text "검색" search
sleep 1
adb shell input text "lofi"
sleep 4
shot 08_search
adb shell input keyevent KEYCODE_ENTER
sleep 12
shot 09_results
tap_text "쇼츠" shorts
sleep 12
shot 11_shorts
ui shorts
# 쇼츠를 가로로 돌렸다가 다시 세로로 (화면이 따라 도는지·세로로 돌아오면 쇼츠 화면이 돌아오는지)
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 8
shot 11b_shorts_land
ui shorts_land
adb shell settings put system user_rotation 0
sleep 8
shot 11c_shorts_port
ui shorts_port
adb shell input swipe 160 450 160 150 300
sleep 6
shot 11d_shorts_next
# 쇼츠 '가로로 크게' → 가로 전체 화면 → 뒤로 → 쇼츠로 돌아옴 (폰은 세로로 둔 채)
tap_text "가로로 크게" shorts_wide
sleep 8
shot 11e_shorts_wide
adb shell dumpsys window | grep -E "mCurrentRotation|mRotation=" | head -2 > "$OUT/shorts_rotation.txt" || true
# 에뮬레이터가 처음 전체 화면일 때 띄우는 안내(Viewing full screen)를 닫고 뒤로
tap_text "Got it" gotit_wide
sleep 2
adb shell input keyevent KEYCODE_BACK
sleep 6
shot 11f_shorts_wide_back
adb shell dumpsys window | grep -E "mCurrentRotation|mRotation=" | head -2 >> "$OUT/shorts_rotation.txt" || true
timeout 20 adb logcat -d -s tube-web >> "$OUT/shorts_rotation.txt" 2>&1 || true
tap_text "홈" home2
sleep 3
shot 12_home_again
# 채널 링크 공유 → 구독 묻기
adb shell am start -a android.intent.action.VIEW -d "https://www.youtube.com/@YouTube" $APP
sleep 8
shot 16_channel_share
tap_text "구독" dlg
sleep 8
tap_text "구독" subs2
sleep 12
shot 17_subs_after
tap_text "전체 최근 영상" subs_all
sleep 3
shot 18_subs_all
tap_text "홈" home3
sleep 2
# 동승자 모드 (오토 연결 흉내)
adb shell am broadcast -a com.featherx.tube.TEST_CAR -n $APP/.TestReceiver --ez on true
sleep 3
shot 13_passenger_home
adb shell am start -a android.intent.action.VIEW -d "https://youtu.be/jNQXAC9IVRw" $APP
sleep 10
shot 14_passenger_watch
adb shell input keyevent KEYCODE_BACK
sleep 2
adb shell input keyevent KEYCODE_BACK
sleep 2
shot 15_passenger_back
adb shell am broadcast -a com.featherx.tube.TEST_CAR -n $APP/.TestReceiver --ez on false
sleep 2
# 가로 (오토·태블릿 배치 확인용)
adb shell settings put system accelerometer_rotation 0
adb shell am start -a android.intent.action.VIEW -d "https://youtu.be/jNQXAC9IVRw" $APP
sleep 6
adb shell settings put system user_rotation 1
sleep 6
shot 10_landscape
adb shell settings put system user_rotation 0

# 건너뛰기·많이 다시 본 구간·소리 다듬기 실제로 받아 보기 (기록만)
adb shell am broadcast -a com.featherx.tube.TEST_CAR -n $APP/.TestReceiver --es probe dQw4w9WgXcQ
sleep 12
timeout 20 adb logcat -d -s tube-probe > "$OUT/probe_features.txt" 2>&1 || true
# 떠 있는 작은 플레이어 (영상 화면에서 뒤로)
adb shell am start -a android.intent.action.VIEW -d "https://youtu.be/jNQXAC9IVRw" $APP
sleep 8
adb shell input keyevent KEYCODE_BACK
sleep 3
shot 22_float_mini
adb shell input swipe $((W*80/100)) $((H*70/100)) $((W*25/100)) $((H*40/100)) 400
sleep 2
shot 23_float_moved

# ── 4) 카튜브 (오토 게임 칸 앱) ──
CAR=com.featherx.tube.car
adb install -r -g out/cartube.apk
adb shell appops set $CAR REQUEST_INSTALL_PACKAGES allow || true
{
  echo "## 오토 게임 칸(CAR_LAUNCHER)에 뜨는 화면"
  adb shell cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.CAR_LAUNCHER
  echo "## 오토 미디어 앱(MediaBrowserService)"
  adb shell cmd package query-services --brief -a android.media.browse.MediaBrowserService
  echo "## 카튜브"
  adb shell dumpsys package $CAR | grep -iE "versionName|appCategory|category=" | head
  echo "## 깃튜브"
  adb shell dumpsys package $APP | grep -iE "versionName|appCategory|category=" | head
} > "$OUT/cartube_manifest.txt" 2>&1
adb shell pm grant $CAR android.permission.POST_NOTIFICATIONS || true
# 카튜브를 처음 열면 깃튜브의 구독·기록을 받아 오는지
adb shell am start -n $CAR/com.featherx.tube.MainActivity
sleep 12
shot 19_cartube_home
tap_text "구독" csubs
sleep 6
shot 20_cartube_subs
timeout 15 adb shell content call --uri content://$APP.sync --method get > "$OUT/sync_phone.txt" 2>&1
timeout 15 adb shell content call --uri content://$CAR.sync --method get > "$OUT/sync_car.txt" 2>&1
# 오토 화면용 카튜브 (CarActivity)
adb shell am start -n $CAR/com.featherx.tube.CarActivity
sleep 8
shot 21_cartube_car
adb shell run-as $CAR cat files/crash.txt > "$OUT/crash_car.txt" 2>/dev/null || true

# ── 5) 깃털뮤직 (소리만 듣는 음악 앱) ──
MUS=com.featherx.music
if [ -s out/feathermusic.apk ]; then
  adb install -r -g out/feathermusic.apk
  adb shell appops set $MUS REQUEST_INSTALL_PACKAGES allow || true
  {
    echo "## 깃털뮤직"
    adb shell dumpsys package $MUS | grep -iE "versionName|appCategory" | head
    echo "## 오토 미디어 앱(MediaBrowserService)"
    adb shell cmd package query-services --brief -a android.media.browse.MediaBrowserService
  } > "$OUT/music_manifest.txt" 2>&1
  adb shell cmd deviceidle whitelist +$MUS || true
  adb shell am start -W -n $MUS/com.featherx.tube.MusicActivity > "$OUT/music_start.txt" 2>&1
  sleep 12
  shot 30_music_home
  tap_text "검색" m1
  sleep 2
  adb shell input text "IU"
  adb shell input keyevent 66
  sleep 12
  shot 31_music_search
  # 첫 노래 → 지금 재생 중
  ui m2
  XY=$(python3 tube/ci/find.py "$OUT/ui_m2.xml" "더 보기" first)
  if [ -n "$XY" ]; then adb shell input tap $((W/3)) ${XY#* }; else echo "못 찾음: 첫 노래" >> "$OUT/progress.txt"; fi
  sleep 12
  shot 32_music_now
  tap_text "셔플" m3
  sleep 1
  tap_text "반복" m4
  sleep 2
  shot 33_music_now_modes
  tap_text "다음 곡" m5
  sleep 3
  shot 34_music_queue
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # 이 곡으로 믹스 (지금 재생 중 ⋮)
  tap_text "더 보기" m5a first
  sleep 2
  shot 34a_music_menu
  tap_text "이 곡으로 믹스" m5b
  sleep 12
  tap_text "다음 곡" m5c
  sleep 3
  shot 34b_music_mix_queue
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # 가사 (재생이 막혀도 가사 찾기는 됨)
  tap_text "가사" m5d
  sleep 10
  shot 34c_music_lyrics
  tap_text "앨범아트" m5e
  sleep 1
  # 좋아요 + 새 플레이리스트에 담기
  tap_text "좋아요" m6
  sleep 2
  tap_text "플레이리스트에 담기" m7
  sleep 2
  adb shell input text "Drive"
  sleep 1
  tap_text "만들기" m8
  sleep 2
  shot 35_music_now_liked
  adb shell input keyevent KEYCODE_BACK
  sleep 2
  shot 36_music_mini
  tap_text "보관함" m9
  sleep 3
  shot 37_music_library
  tap_text "Drive" m10
  sleep 3
  shot 38_music_playlist
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  tap_text "홈" m11
  sleep 4
  shot 39_music_home_after
  # 음질 설정 (높음)
  tap_text "설정" m10s
  sleep 2
  shot 39_0_music_settings
  tap_text "음질" m10q
  sleep 2
  shot 39_1_music_quality
  tap_text "높음" m10h
  sleep 2
  # 차트 새로 받기 설정 (자동 · 데이터에서는 3시간에 한 번)
  tap_text "설정" m10s2
  sleep 2
  tap_text "차트 새로 받기" m10r
  sleep 2
  shot 39_2_music_chart_refresh_menu
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # 인기 차트: 깃털 종합 (7개 차트 모아 다시 매김)
  tap_text "깃털 종합 TOP100" m11a
  sleep 40
  shot 39a_music_chart_all
  # ↻ 새로 받기 (방금 받았으면 인터넷 안 씀 → '아직 새 순위가 없어요')
  tap_text "차트 새로 받기" m11r
  sleep 3
  shot 39a0_music_chart_refresh
  tap_text "순위 매기는 법" m11a1
  sleep 2
  shot 39a1_music_chart_how
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  ui m11b
  XY=$(python3 tube/ci/find.py "$OUT/ui_m11b.xml" "더 보기" first)
  if [ -n "$XY" ]; then adb shell input tap $((W/3)) ${XY#* }; fi
  sleep 15
  shot 39b_music_chart_play
  # 차트 곡 가사 (지니 곡 번호로 바로)
  tap_text "가사" m11g
  sleep 10
  shot 39b1_music_chart_lyrics
  # 가사 닫기 (가사를 열면 단추가 '앨범아트'로 바뀜)
  tap_text "앨범아트" m11h
  sleep 1
  # 다음 곡을 빠르게 세 번 → 마지막 곡만 받음
  for k in 1 2 3; do
    XY=$(python3 tube/ci/find.py "$OUT/ui_m11h.xml" "다음 곡으로 넘기기" first)
    if [ -n "$XY" ]; then adb shell input tap $XY; fi
    sleep 0.3
  done
  sleep 10
  shot 39b1a_music_rapid_skip
  # 지금 재생 중: 아래로 끌어내려 닫기
  adb shell input swipe $((W/2)) $((H/6)) $((W/2)) $((H*4/5)) 350
  sleep 2
  shot 39b2_music_np_dragged
  # 작은 플레이어: 왼쪽으로 밀어 다음 곡
  ui m11b2
  XY=$(python3 tube/ci/find.py "$OUT/ui_m11b2.xml" "다음 곡으로 넘기기" first)
  if [ -n "$XY" ]; then adb shell input swipe $((W*2/3)) ${XY#* } $((W/10)) ${XY#* } 250; fi
  sleep 6
  shot 39b3_music_mini_swiped
  # 차트마다 (칩을 눌러 바꿈)
  for k in 멜론:melon 지니:genie 벅스:bugs FLO:flo 스포티파이:spotify 애플\ 뮤직:apple 유튜브\ 뮤직:youtube; do
    name="${k%%:*}"; key="${k##*:}"
    tap_text "$name 차트" "mc_$key" first
    sleep 12
    shot "39c_music_chart_$key"
  done
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  tap_text "보관함" m11d
  sleep 2
  tap_text "내 음악 결산" m11e
  sleep 4
  shot 39d_music_stats
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  tap_text "홈" m11f
  sleep 2
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/5)) 400
  sleep 2
  shot 39e_music_home_scrolled
  adb shell input swipe $((W/2)) $((H*3/4)) $((W/2)) $((H/5)) 400
  sleep 2
  shot 39f_music_home_scrolled2
  # 가로로 지금 재생 중
  adb shell settings put system accelerometer_rotation 0
  adb shell settings put system user_rotation 1
  sleep 4
  ui m12
  XY=$(python3 tube/ci/find.py "$OUT/ui_m12.xml" "다음 곡으로 넘기기" first)
  if [ -n "$XY" ]; then adb shell input tap $((W/4)) ${XY#* }; fi
  sleep 4
  shot 40_music_now_land
  adb shell settings put system user_rotation 0
  sleep 3
  shot 40b_music_now_port
  timeout 15 adb shell dumpsys media_session > "$OUT/music_session.txt" 2>&1
  # 껐다 켜면 마지막 곡이 작은 플레이어에 (재생은 ▶를 누를 때)
  adb shell am force-stop $MUS
  sleep 1
  adb shell am start -W -n $MUS/com.featherx.tube.MusicActivity >> "$OUT/music_start.txt" 2>&1
  sleep 8
  shot 41_music_restored
  timeout 15 adb shell dumpsys meminfo $MUS | grep -E "TOTAL PSS|TOTAL:" > "$OUT/music_mem.txt" 2>&1
  # ── 안드로이드 오토 목록 (탭 4개·차트·장르·믹스) — 오토 화면 대신 목록을 열어 로그로 ──
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest
  sleep 40
  adb logcat -d | grep "tube-auto" > "$OUT/music_auto_tree.txt" || true
  # ── 키즈 모드: 오른쪽 위 '키즈' → 동요 차트·동요 추천 (지금 홈과 같은 짜임) ──
  tap_text "키즈" mk1
  sleep 30
  shot 43_music_kids_home
  # 아래 작은 플레이어(끌어 올리면 재생 화면)를 피해 화면 가운데에서 밀어 올림
  for n in b c d e; do
    adb shell input swipe $((W/2)) $((H*3/5)) $((W/2)) $((H/5)) 500
    sleep 3
    shot 43${n}_music_kids_scroll
  done
  tap_text "홈" mk2
  sleep 2
  tap_text "동요 종합 TOP100" mk3
  sleep 5
  shot 43f_music_kids_chart_all
  tap_text "1위부터 재생" mk4
  sleep 12
  shot 43g_music_kids_play
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # 검색도 동요만
  tap_text "검색" mk5
  sleep 1
  adb shell input text "baby%sshark"
  adb shell input keyevent KEYCODE_ENTER
  sleep 8
  shot 43h_music_kids_search
  tap_text "홈" mk5b
  sleep 2
  # 짧게 누르면 안 꺼짐 → 길게 눌러 끔
  tap_text "키즈 모드" mk6
  sleep 1
  shot 43i_music_kids_tap
  XY=$(python3 tube/ci/find.py "$OUT/ui_mk6.xml" "키즈 모드")
  [ -n "$XY" ] && adb shell input swipe $XY $XY 1500
  sleep 3
  shot 43j_music_kids_off
  # 키즈 모드 오토 목록 (켰다가 다시 끔)
  tap_text "키즈" mk7
  sleep 3
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest
  sleep 25
  adb logcat -d | grep "tube-auto" > "$OUT/music_auto_tree_kids.txt" || true
  # 오토 재생 화면 '키즈 모드' 버튼: 오토 연결 흉내 → 미디어 세션 버튼(custom actions)에 보이는지, 끊으면 사라지는지
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car true
  sleep 3
  { echo "[오토 연결]"; adb shell dumpsys media_session; } > "$OUT/music_aa_button.txt" 2>&1 || true
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car false
  sleep 3
  { echo "[오토 끊김]"; adb shell dumpsys media_session | grep -E "package=|custom actions"; } >> "$OUT/music_aa_button.txt" 2>&1 || true
  XY=$(python3 tube/ci/find.py "$OUT/ui_mk7.xml" "키즈")
  sleep 1
  tap_text "키즈 모드" mk8
  XY=$(python3 tube/ci/find.py "$OUT/ui_mk8.xml" "키즈 모드")
  [ -n "$XY" ] && adb shell input swipe $XY $XY 1500
  sleep 2
  # 폰 라디오 탭: 길게 눌러 즐겨찾기(TBN 대구) · 별(☆)로 즐겨찾기(TBN 경북) → 맨 위 즐겨찾기 칸 → 재생 → 지금 재생 화면(실시간)
  tap_text "라디오" mr1
  sleep 3
  shot 44a_music_radio_tab
  ui mr1b
  XY=$(python3 tube/ci/find.py "$OUT/ui_mr1b.xml" "TBN 대구 교통방송 듣기")
  [ -n "$XY" ] && adb shell input swipe $XY $XY 900
  sleep 2
  shot 44d_music_radio_menu
  tap_text "즐겨찾기에 넣기" mr2
  sleep 2
  tap_text "TBN 경북 교통방송 즐겨찾기 추가" mr3
  sleep 2
  shot 44e_music_radio_favs
  tap_text "TBN 대구 교통방송 듣기" mr4 first
  sleep 12
  shot 44b_music_radio_playing
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity --ez expand true
  sleep 3
  shot 44c_music_radio_np
  adb shell input keyevent KEYCODE_MEDIA_PAUSE
  sleep 1
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb logcat -d | grep -E "tube-log" | grep -E "라디오|알림" | tail -30 > "$OUT/music_radio_phone.txt" || true
  # 오토 흉내: 맨 끝 '키즈 모드' 탭 → 타일 누름 → 탭이 동요로 다시 오는지 → 다시 눌러 원래대로
  # (이어서 라디오: 라디오 탭(⭐ 즐겨찾기 맨 위) → 방송사 묶음 → KBS 1라디오 → 다음 방송 → 말로 찾기 → 즐겨찾기 칸끼리 ⏭)
  # 오토 연결 흉내 중에 (재생 화면 버튼: 좋아요·싫어요·가사·즐겨찾기)
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car true
  sleep 1
  # 1분쯤에서 막히는 재생 주소 흉내(처음 주소는 0.5MB 뒤로 403) → 새 주소로 이어 받아 안 멈추는지 + 오토 한 줄 가사
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car true
  sleep 1
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --es play dQw4w9WgXcQ --es t Never_Gonna_Give_You_Up --es a Rick_Astley,SG워너비,브라운아이드걸스·멜론98위·지니100위·스포티파이87위 --el cap 500000
  # 차가 받는 글자(미디어 세션)도 함께
  : > "$OUT/music_slide_session.txt"
  for k in $(seq 1 24); do adb shell dumpsys media_session | grep -A25 "$MUS" | grep -m1 "description=" >> "$OUT/music_slide_session.txt" || true; sleep 1; done
  sleep 88
  adb logcat -d | grep -E "tube-cap|tube-log|tube-lyrics" | tail -60 > "$OUT/music_cap.txt" || true
  adb logcat -d | grep "tube-slide" > "$OUT/music_slide.txt" || true
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car false
  adb shell am start -n com.featherx.tubeprobe/.BrowseProbe
  sleep 346
  adb shell am broadcast -a com.featherx.tube.TEST_AUTO -n $MUS/com.featherx.tube.AutoTest --ez car false
  adb logcat -d | grep -E "tube-browse|tube-resolve|tube-log" | grep -vE "WifiThroughput" | tail -300 > "$OUT/music_aa_browse.txt" || true
  adb shell am force-stop com.featherx.tubeprobe
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity
  sleep 2
  # 폰: 지금 나오는 곡 — 최근 들은 방송 칸의 SBS 파워FM → 지금 재생(♪ 곡 · 가수) → '나온 곡' 목록 → 라디오 탭 '라디오에서 나온 곡'
  tap_text "라디오" mr5
  sleep 2
  tap_text "SBS 파워FM 듣기" mr6 first
  sleep 15
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity --ez expand true
  sleep 3
  shot 44f_music_radio_song_np
  tap_text "나온 곡" mr7
  sleep 2
  shot 44g_music_onair_list
  adb shell input keyevent KEYCODE_BACK
  sleep 2
  shot 44h_music_radio_tab_heard
  adb shell input keyevent KEYCODE_MEDIA_PAUSE
  sleep 1
  # 곡 찾기: CBS 음악FM(최근 들은 방송) → 곡 찾기 버튼
  tap_text "CBS 음악FM 듣기" mr8 first
  sleep 14
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity --ez expand true
  sleep 3
  tap_text "지금 나오는 곡 찾기" mr9
  sleep 1
  shot 44i_music_find_busy
  sleep 13
  shot 44j_music_find_done
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb shell input keyevent KEYCODE_MEDIA_PAUSE
  sleep 1
  # 이 음악 뭐지? — 마이크 허락 창 → 듣는 화면 → 결과(에뮬레이터는 소리가 없어 못 찾음 안내)
  adb shell am force-stop $MUS
  adb shell pm revoke $MUS android.permission.RECORD_AUDIO
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity
  sleep 6
  shot 45a_music_home_find
  tap_text "이 음악 뭐지?" mf1
  sleep 3
  shot 45b_music_mic_perm
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb shell input keyevent KEYCODE_BACK
  adb shell pm grant $MUS android.permission.RECORD_AUDIO
  adb shell am start -n $MUS/com.featherx.tube.MusicActivity
  sleep 5
  tap_text "이 음악 뭐지?" mf2
  sleep 2
  shot 45c_music_mic_listen
  sleep 32
  shot 45d_music_mic_end
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  adb logcat -d | grep -E "tube-log" | grep -E "지금 곡|지금 방송|곡 찾|곡 못|주변|버림" | tail -40 > "$OUT/music_radio_song.txt" || true
  # 설정 → 업데이트 화면
  tap_text "설정" m13s
  sleep 2
  # '업데이트'는 설정 맨 아래 → 밀어 올린 뒤
  adb shell input swipe $((W/2)) $((H*4/5)) $((W/2)) $((H/4)) 300
  sleep 1
  tap_text "업데이트" m13u
  sleep 2
  shot 41b_music_update_menu
  adb shell input keyevent KEYCODE_BACK
  sleep 1
  # ── 자동 업데이트: 빌드 번호 +1 판을 폰 안 주소(127.0.0.1)로 내주고 확인 창 없이 바뀌는지 ──
  if [ -s out/feathermusic_next.apk ]; then
    U=/tmp/upd; rm -rf "$U"; mkdir -p "$U"
    cp out/feathermusic_next.apk "$U/next.apk"
    AAPT=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
    BADGE=$("$AAPT" dump badging "$U/next.apk" 2>/dev/null | head -1)
    NCODE=$(echo "$BADGE" | sed -E "s/.*versionCode='([0-9]+)'.*/\1/")
    NVER=$(echo "$BADGE" | sed -E "s/.*versionName='([^']+)'.*/\1/")
    SHA=$(sha256sum "$U/next.apk" | cut -d' ' -f1)
    SIZE=$(stat -c %s "$U/next.apk")
    printf '{"apps":{"%s":{"ver":"%s","code":%s,"size":%s,"sha256":"%s","url":"http://127.0.0.1:8765/next.apk","notes":["시험 판"]}}}' "$MUS" "$NVER" "$NCODE" "$SIZE" "$SHA" > "$U/update.json"
    python3 -m http.server 8765 --bind 127.0.0.1 --directory "$U" > /tmp/upd_http.txt 2>&1 < /dev/null &
    HTTPPID=$!
    sleep 2
    adb reverse tcp:8765 tcp:8765
    BEFORE=$(adb shell dumpsys package $MUS | grep -m1 -o "versionCode=[0-9]*" | tr -d '\r')
    # (로그를 지우지 않음 — 앞 시험의 차트·키즈 기록이 남게)
    # 재생 멈춤 → 화면 내림 → 시험 확인 (쉬는 시간 2초)
    adb shell input keyevent KEYCODE_MEDIA_PAUSE
    sleep 1
    adb shell input keyevent KEYCODE_HOME
    sleep 2
    adb shell am broadcast -a com.featherx.tube.TEST_UPDATE -n $MUS/com.featherx.tube.UpdateTest --es manifest http://127.0.0.1:8765/update.json --el idle 2000
    NOW=$BEFORE
    for i in $(seq 1 45); do
      sleep 2
      NOW=$(adb shell dumpsys package $MUS | grep -m1 -o "versionCode=[0-9]*" | tr -d '\r')
      [ "$NOW" != "$BEFORE" ] && break
    done
    {
      echo "before: $BEFORE"
      echo "after:  $NOW"
      echo "expected: versionCode=$NCODE ($NVER)"
      if [ "$NOW" = "versionCode=$NCODE" ]; then echo "RESULT: OK (확인 창 없이 바뀜)"; else echo "RESULT: FAIL"; fi
      adb shell dumpsys package $MUS | grep -E "installerPackageName|installInitiatingPackageName|lastUpdateTime|versionName" | head -6
      echo "## http"
      cat /tmp/upd_http.txt
      echo "## log"
      adb logcat -d | grep -E "tube-update|PackageInstaller|InstallPackageHelper" | tail -40
    } > "$OUT/update_test.txt" 2>&1
    # 바뀐 앱을 열면 '새 판으로 바꿨어요'
    adb shell am start -W -n $MUS/com.featherx.tube.MusicActivity > /dev/null 2>&1
    sleep 3.5
    shot 42_music_updated
    adb reverse --remove tcp:8765 || true
    # 시험용 서버를 꼭 끔 (남아 있으면 시험이 끝나지 않음)
    kill $HTTPPID 2>/dev/null || true
  fi
  adb shell run-as $MUS cat files/crash.txt > "$OUT/crash_music.txt" 2>/dev/null || true
  adb shell run-as $MUS cat shared_prefs/tube.xml > "$OUT/music_prefs.xml" 2>/dev/null || true
fi

timeout 30 adb logcat -d > "$OUT/logcat_full.txt"
grep -E "AndroidRuntime|FATAL|com.featherx.tube|com.featherx.music|ExoPlayer|MediaCodec.*error|tube-" "$OUT/logcat_full.txt" | tail -300 > "$OUT/logcat.txt" || true
grep -E "tube-(chart|resolve|lyrics|kids|auto)" "$OUT/logcat_full.txt" > "$OUT/music_charts_log.txt" || true
grep -E " tube-log" "$OUT/logcat_full.txt" | tail -200 > "$OUT/playlog.txt" || true
adb shell run-as $APP cat files/crash.txt > "$OUT/crash.txt" 2>/dev/null || true
exit 0
