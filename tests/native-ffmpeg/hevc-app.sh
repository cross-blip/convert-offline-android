#!/usr/bin/env bash
set -euo pipefail
ndk=${1:?NDK root}
work="$RUNNER_TEMP/hevc-ui"
mkdir -p "$work"
bash scripts/prepare-engine.sh
export ENGINE="$PWD/build/inputs/convert" UPSTREAM_SOURCE="$PWD/build/inputs/upstream-source.tar.gz" ENGINE_LICENSE="$PWD/LICENSE"
export BT="$ANDROID_HOME/build-tools/35.0.0" ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export CONVERT_VARIANT=fdroid KEYSTORE="$work/key.p12" STOREPASS_FILE="$work/password"
openssl rand -hex 24 > "$STOREPASS_FILE"
keytool -genkeypair -alias test -keyalg RSA -keystore "$KEYSTORE" -storetype PKCS12 -storepass:file "$STOREPASS_FILE" -keypass:file "$STOREPASS_FILE" -dname "CN=Android JNI Test" -validity 2
bash android/build.sh "$work/control-build" "$work/control.apk"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
for target in x86_64 arm64-v8a; do
  case "$target" in
    x86_64) triple=x86_64-linux-android; machine='Advanced Micro Devices X86-64' ;;
    arm64-v8a) triple=aarch64-linux-android; machine=AArch64 ;;
  esac
  native="$RUNNER_TEMP/native-$target"
  package="$work/$target"
  mkdir "$package"
  cp -r android "$package/android"
  cp tests/native-ffmpeg/NativePcm.java tests/native-ffmpeg/NativeHevc.java "$package/android/java/"
  ffmpeg="$native/ffmpeg"
  "$toolchain/${triple}28-clang++" -static-libstdc++ -shared -Wl,--no-undefined \
    -x c -I"$ffmpeg" tests/native-ffmpeg/native-pcm.c tests/native-ffmpeg/native-hevc.c -x none \
    -Wl,--start-group "$ffmpeg/libavformat/libavformat.a" "$ffmpeg/libavcodec/libavcodec.a" \
    "$ffmpeg/libavutil/libavutil.a" "$ffmpeg/libswresample/libswresample.a" \
    "$native/prefix/lib/libx265.a" -Wl,--end-group -lm -o "$package/libconvert_pcm.so"
  "$toolchain/llvm-strip" --strip-unneeded "$package/libconvert_pcm.so"
  python3 tests/native-ffmpeg/patch-app.py "$package" "$target"
  # Reuse the same rebuilt JS asset for both ABI packages.
  if [[ "$target" == x86_64 ]]; then
    npm ci --prefix "$package/android/source/ui"
    npm run build --prefix "$package/android/source/ui"
  else
    cp "$work/x86_64/android/web/bridge.js" "$package/android/web/bridge.js"
  fi
  bash "$package/android/build.sh" "$package/build" "$work/$target.apk"
  unzip -p "$work/$target.apk" "lib/$target/libconvert_pcm.so" > "$package/packaged.so"
  cmp "$package/libconvert_pcm.so" "$package/packaged.so"
  "$toolchain/llvm-readelf" -h "$package/packaged.so" | grep -F "$machine"
  "$toolchain/llvm-readelf" -d "$package/packaged.so" | grep NEEDED
  ! "$toolchain/llvm-readelf" -d "$package/packaged.so" | grep NEEDED | grep -Ev '\[lib(c|m|dl|log)\.so\]'
  "$toolchain/llvm-nm" -D --defined-only "$package/packaged.so" | grep 'NativeHevc_encodeHevc'
  "$BT/zipalign" -c -P 16 4 "$work/$target.apk"
  sha256sum "$work/$target.apk" "$package/packaged.so"
done
stat -c '%n: %s bytes' "$work/control.apk" "$work/x86_64.apk" "$work/arm64-v8a.apk"
adb install --no-incremental "$work/x86_64.apk"
bash tests/ffmpeg-worker/picker/install.sh
python3 tests/native-ffmpeg/hevc-ui.py
