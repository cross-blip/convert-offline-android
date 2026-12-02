#!/usr/bin/env bash
set -euo pipefail
bash scripts/prepare-engine.sh
export ENGINE="$PWD/build/inputs/convert" UPSTREAM_SOURCE="$PWD/build/inputs/upstream-source.tar.gz" ENGINE_LICENSE="$PWD/LICENSE"
export BT="$ANDROID_HOME/build-tools/35.0.0" ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export CONVERT_VARIANT=fdroid KEYSTORE="$RUNNER_TEMP/test.p12" STOREPASS_FILE="$RUNNER_TEMP/password"
openssl rand -hex 24 > "$STOREPASS_FILE"
keytool -genkeypair -alias test -keyalg RSA -keystore "$KEYSTORE" -storepass:file "$STOREPASS_FILE" -dname "CN=Emulator Test" -validity 2
cat > "$ENGINE/cap.js" <<'JS'
function measure() {
  let wasmShared;
  try { wasmShared = new WebAssembly.Memory({initial:1, maximum:1, shared:true}).buffer.constructor.name; }
  catch(e) { wasmShared=e.name; }
  return {isolated:self.crossOriginIsolated, sab:typeof SharedArrayBuffer, wasmShared};
}
if (typeof document === "undefined") postMessage(measure());
else {
  const page=measure();
  const worker=new Worker("cap.js");
  worker.onmessage=e=>{ console.log("FFCAP "+JSON.stringify({page,worker:e.data})); worker.terminate(); };
}
JS
cp "$ENGINE/index.html" "$RUNNER_TEMP/original-index.html"
sed -i 's|</head>|<script src="./cap.js"></script></head>|' "$ENGINE/index.html"
bash android/build.sh "$RUNNER_TEMP/probe-build" "$RUNNER_TEMP/probe.apk"
adb install --no-incremental "$RUNNER_TEMP/probe.apk"
adb logcat -c
adb shell am start -n org.offlineconvert.android/.Start
for i in {1..60}; do
  line=$(adb logcat -d -s chromium:I | grep 'INFO:CONSOLE.*FFCAP {' | tail -1 || true)
  if [[ -n "$line" ]]; then echo "$line"; break; fi
  sleep 1
done
test -n "$line"


mv "$RUNNER_TEMP/original-index.html" "$ENGINE/index.html"
rm "$ENGINE/cap.js"
printf '%s  %s\n' dfa4fdc2e17c615dffc611f4668df63619bdf6e43db1d35e83ad4eca6d2fb80a "$ENGINE/assets/ffmpeg-core.wasm-BO5iNqY1.gz" | sha256sum --check
bash android/build.sh "$RUNNER_TEMP/unchanged-build" "$RUNNER_TEMP/unchanged.apk"
sha256sum "$RUNNER_TEMP/unchanged.apk"
adb uninstall org.offlineconvert.android
adb install --no-incremental "$RUNNER_TEMP/unchanged.apk"
bash tests/ffmpeg-worker/picker/install.sh
python3 tests/android_aiff_comparison.py
