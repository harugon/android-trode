#!/usr/bin/env bash
# 起動しているエミュレーターで画面を撮り、渡したフォルダに置く（app/src/androidTest の StoreScreenshots）
#   .github/ci/capture.sh <保存先> <ja-JP か en-US>
# 先に ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest で作っておく
set -euo pipefail

out="$1"
language="$2"
adb="${ANDROID_HOME:+$ANDROID_HOME/platform-tools/}adb"
app=com.harugon.trode
device="/sdcard/Android/media/$app/store"

"$adb" install -r -g app/build/outputs/apk/debug/app-debug.apk
"$adb" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
"$adb" shell pm grant "$app" android.permission.ACCESS_BACKGROUND_LOCATION
"$adb" shell cmd locale set-app-locales "$app" --locales "$language"
"$adb" shell dumpsys deviceidle whitelist "+$app" > /dev/null

# ステータスバーの時刻とアイコンは毎回変わるので消しておき、枠を付けるときに描く（tools/store-screenshots）
"$adb" shell cmd statusbar send-disable-flag clock system-icons notification-icons

mkdir -p "$out"
# am instrument はテストが失敗しても 0 で終わるので、出力で確かめる
"$adb" shell am instrument -w -e additionalTestOutputDir "$device" \
  "$app.test/$app.screenshots.ScreenshotRunner" | tee "$out/instrument.txt"
"$adb" logcat -d > "$out/logcat.txt"
"$adb" pull "$device/." "$out/"
grep -q '^OK (' "$out/instrument.txt"
