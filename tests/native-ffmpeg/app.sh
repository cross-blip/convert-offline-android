#!/usr/bin/env bash
set -euo pipefail
ndk=${1:?NDK root}
native=${2:?native build}
work="$RUNNER_TEMP/jni-app"
mkdir -p "$work"
bash scripts/prepare-engine.sh
cp -r android "$work/android"
cp tests/native-ffmpeg/NativePcm.java "$work/android/java/"
export ENGINE="$PWD/build/inputs/convert" UPSTREAM_SOURCE="$PWD/build/inputs/upstream-source.tar.gz" ENGINE_LICENSE="$PWD/LICENSE"
export BT="$ANDROID_HOME/build-tools/35.0.0" ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export CONVERT_VARIANT=fdroid KEYSTORE="$work/key.p12" STOREPASS_FILE="$work/password"
openssl rand -hex 24 > "$STOREPASS_FILE"
keytool -genkeypair -alias test -keyalg RSA -keystore "$KEYSTORE" -storetype PKCS12 -storepass:file "$STOREPASS_FILE" -keypass:file "$STOREPASS_FILE" -dname "CN=Android JNI Test" -validity 2
bash android/build.sh "$work/control-build" "$work/control.apk"
ffmpeg="$native/ffmpeg"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
"$toolchain/x86_64-linux-android28-clang++" -static-libstdc++ -shared -Wl,--no-undefined \
  -x c -I"$ffmpeg" tests/native-ffmpeg/native-pcm.c -x none \
  -Wl,--start-group "$ffmpeg/libavformat/libavformat.a" "$ffmpeg/libavcodec/libavcodec.a" \
  "$ffmpeg/libavutil/libavutil.a" "$ffmpeg/libswresample/libswresample.a" \
  "$native/prefix/lib/libx265.a" -Wl,--end-group -lm -o "$work/libconvert_pcm.so"
"$toolchain/llvm-strip" --strip-unneeded "$work/libconvert_pcm.so"
stat -c 'JNI library: %s bytes' "$work/libconvert_pcm.so"
python3 tests/native-ffmpeg/patch-app.py "$work"
npm ci --prefix "$work/android/source/ui"
npm run build --prefix "$work/android/source/ui"
bash "$work/android/build.sh" "$work/native-build" "$work/native.apk"
stat -c '%n: %s bytes' "$work/control.apk" "$work/native.apk"
adb install --no-incremental "$work/native.apk"
bash tests/ffmpeg-worker/picker/install.sh
python3 - <<'PY'
import sys
import time
sys.path.insert(0, "tests")
import android_aiff_comparison as test

def native_log(stem, app):
    for _ in range(20):
        logs = test.ui.adb("logcat", "-d", "-s", "NativeFFmpeg:I")
        for line in logs.splitlines():
            if "PCM WAV to AIFF saved " in line:
                print(line, flush=True)
                return True
        time.sleep(.5)
    return False

test.conversion_log = native_log
test.main()
PY
