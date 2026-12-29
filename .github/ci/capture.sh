#!/usr/bin/env bash
# 起動しているエミュレーターで画面を撮り、渡したフォルダに置く（app/src/androidTest の StoreScreenshots）
#   .github/ci/capture.sh <保存先>
# 先に ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest で作っておく
set -euo pipefail

out="$1"
adb="${ANDROID_HOME:+$ANDROID_HOME/platform-tools/}adb"
app=com.harugon.trode
device="/sdcard/Android/media/$app/store"

"$adb" install -r -g app/build/outputs/apk/debug/app-debug.apk
"$adb" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb" shell pm grant "$app" android.permission.ACCESS_BACKGROUND_LOCATION
"$adb" shell cmd locale set-app-locales "$app" --locales ja-JP
"$adb" shell dumpsys deviceidle whitelist "+$app" > /dev/null

# ステータスバーの表示を固定する（時刻・電波・電池。通知のアイコンは出さない）
"$adb" shell settings put global sysui_demo_allowed 1
sleep 3 # 許可したことが伝わる前に始めると、無視される
demo() { "$adb" shell am broadcast -a com.android.systemui.demo -e command "$@"; }
demo enter
demo clock -e hhmm 1000
demo network -e wifi show -e level 4 -e fully true
demo network -e mobile show -e level 4 -e datatype none -e fully true
demo battery -e level 100 -e plugged false
demo notifications -e visible false

mkdir -p "$out"
# am instrument はテストが失敗しても 0 で終わるので、出力で確かめる
"$adb" shell am instrument -w -e additionalTestOutputDir "$device" \
  "$app.test/$app.screenshots.ScreenshotRunner" | tee "$out/instrument.txt"
"$adb" logcat -d > "$out/logcat.txt"
"$adb" pull "$device/." "$out/"
grep -q '^OK (' "$out/instrument.txt"
