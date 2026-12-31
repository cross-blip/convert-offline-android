#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export ANDROID_USER_HOME="$RUNNER_TEMP/convert-android"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME" ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
sudo chmod a+rw /dev/kvm
avd_path="$ANDROID_AVD_HOME/convert-test.avd"
echo no | avdmanager create avd -n convert-test -p "$avd_path" -k "system-images;android-35;google_apis;x86_64" --force
test -s "$avd_path/config.ini"
if [ ! -s "$ANDROID_AVD_HOME/convert-test.ini" ]; then
  printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-35\n' "$avd_path" > "$ANDROID_AVD_HOME/convert-test.ini"
fi
emulator -list-avds | grep -Fx convert-test
adb start-server
emulator -avd convert-test -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -feature -Vulkan -partition-size 6144 > "$RUNNER_TEMP/emulator.log" 2>&1 &
emulator_pid=$!
finish() {
  if [ "$1" -ne 0 ]; then
    tail -n 70 "$RUNNER_TEMP/emulator.log"
    timeout 10 adb logcat -d -s chromium AndroidRuntime ActivityTaskManager | tail -n 60 || true
  fi
  timeout 8 adb emu kill >/dev/null 2>&1 || true
}
trap 'finish $?' EXIT
deadline=$((SECONDS + 360))
until [ "$(timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
  if ! kill -0 "$emulator_pid" 2>/dev/null || [ "$SECONDS" -ge "$deadline" ]; then
    echo "Android emulator did not finish booting" >&2
    exit 1
  fi
  sleep 2
done
for attempt in 1 2 3 4 5 6; do
  timeout 15 adb wait-for-device || continue
  if [ "$(timeout 5 adb shell id -u 2>/dev/null | tr -d '\r')" = 0 ]; then break; fi
  timeout 10 adb root || true
  sleep 2
done
timeout 30 adb wait-for-device
test "$(timeout 5 adb shell id -u | tr -d '\r')" = 0
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell cmd connectivity airplane-mode enable
adb shell svc data disable
adb shell svc wifi disable
adb shell 'if [ -d /sys/class/net/eth0 ]; then ip link set dev eth0 down; fi'
adb shell wm size 1080x2220
adb shell wm density 440
PYTHONPATH=tests python3 -u scripts/release/verify-signed-upgrade.py "$RUNNER_TEMP/baseline.apk" "$((BASELINE_VERSION * 100 + 3))" "$RUNNER_TEMP/signed/Convert-Offline-Native-0.$VERSION_CODE-x86_64.apk" "$((VERSION_CODE * 100 + 3))"
