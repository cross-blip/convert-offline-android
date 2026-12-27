#!/usr/bin/env bash
set -euo pipefail
sdk="$ANDROID_HOME/cmdline-tools/latest/bin"
image='system-images;android-35;google_apis;x86_64'
"$sdk/sdkmanager" emulator platform-tools "$image"
export ANDROID_USER_HOME="$RUNNER_TEMP/native-android"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/avdmanager" create avd -n native-release -k "$image"
test -s "$ANDROID_AVD_HOME/native-release.ini"
"$ANDROID_HOME/emulator/emulator" -list-avds | grep -Fx native-release
sudo chmod a+rw /dev/kvm
export PATH="$ANDROID_HOME/platform-tools:$PATH"
adb="$ANDROID_HOME/platform-tools/adb"
"$adb" start-server
log="$RUNNER_TEMP/emulator.log"
"$ANDROID_HOME/emulator/emulator" -avd native-release -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -feature -Vulkan -accel on > "$log" 2>&1 &
emulator_pid=$!
trap 'kill "$emulator_pid" 2>/dev/null || true' EXIT
if ! timeout 420 bash -c '
    until [[ $("$1" shell getprop sys.boot_completed 2>/dev/null | tr -d "\r") == 1 ]]; do
        kill -0 "$2" 2>/dev/null || exit 1
        sleep 2
    done' _ "$adb" "$emulator_pid"; then
    "$adb" devices -l || true
    tail -120 "$log"
    exit 1
fi
"$adb" wait-for-device
runtime="$RUNNER_TEMP/bionic"
mkdir "$runtime"
"$adb" pull /apex/com.android.runtime/bin/linker64 "$runtime/linker64"
chmod +x "$runtime/linker64"
for library in libc.so libm.so libdl.so; do
    "$adb" pull "/apex/com.android.runtime/lib64/bionic/$library" "$runtime/$library"
done
for library in liblog.so libz.so libc++.so; do
    "$adb" pull "/system/lib64/$library" "$runtime/$library"
done
python3 tests/site_native.py --lib engine/lib/x86_64 --runtime "$runtime" --assets engine/site-assets
python3 tests/native_catalog.py --lib engine/lib/x86_64 --runtime "$runtime"
