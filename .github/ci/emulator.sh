#!/usr/bin/env bash
# スクリーンショット用のエミュレーターを、毎回同じ状態で起動する（GitHub Actions の ubuntu-latest で動かす）
set -euo pipefail

image='system-images;android-36;google_apis;x86_64'
sdk="$ANDROID_HOME/cmdline-tools/latest/bin"
adb="$ANDROID_HOME/platform-tools/adb"
# 作る側（avdmanager）と起動する側（emulator）で既定の置き場所が違うので、そろえる
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"

# KVM を使えるようにする（使えないと、起動だけで何十分もかかる）
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-kvm.rules > /dev/null
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm

(yes || true) | "$sdk/sdkmanager" --licenses > /dev/null
"$sdk/sdkmanager" --install emulator "$image" > /dev/null
echo no | "$sdk/avdmanager" create avd --force --name store --package "$image" --device pixel_6 > /dev/null

nohup "$ANDROID_HOME/emulator/emulator" -avd store -no-window -no-audio -no-boot-anim -no-snapshot -no-metrics \
  -gpu swiftshader_indirect -memory 4096 -cores 4 -timezone Asia/Tokyo > emulator.log 2>&1 &
emulator=$!

deadline=$((SECONDS + 300))
until [ "$("$adb" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; do
  if ! kill -0 "$emulator" 2> /dev/null || [ "$SECONDS" -gt "$deadline" ]; then
    echo 'エミュレーターが起動しませんでした' >&2
    tail -30 emulator.log >&2
    exit 1
  fi
  sleep 2
done

"$adb" shell wm size 1080x2424
"$adb" shell wm density 420
"$adb" shell cmd overlay enable com.android.internal.systemui.navbar.gestural || true
"$adb" shell settings put system screen_off_timeout 1800000
"$adb" shell settings put secure show_ime_with_hard_keyboard 0

# ステータスバーの表示を固定する（時刻・電波・電池。通知のアイコンは出さない）
"$adb" shell settings put global sysui_demo_allowed 1
demo() { "$adb" shell am broadcast -a com.android.systemui.demo -e command "$@" > /dev/null; }
demo enter
demo clock -e hhmm 1000
demo network -e wifi show -e level 4 -e fully true
demo network -e mobile show -e level 4 -e datatype none -e fully true
demo battery -e level 100 -e plugged false
demo notifications -e visible false
