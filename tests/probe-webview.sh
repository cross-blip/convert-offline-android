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
  try {
    worker.postMessage(new WebAssembly.Memory({initial:1, maximum:1, shared:true}));
    console.log("FFCAP Wasm shared memory can be posted");
  } catch(e) { console.log("FFCAP Wasm shared memory post rejected: "+e.name); }
  worker.onmessage=e=>{ console.log("FFCAP "+JSON.stringify({page,worker:e.data})); worker.terminate(); };
}
JS
sed -i 's|</head>|<script src="./cap.js"></script></head>|' "$ENGINE/index.html"
bash android/build.sh "$RUNNER_TEMP/probe-build" "$RUNNER_TEMP/probe.apk"
adb install --no-incremental "$RUNNER_TEMP/probe.apk"
adb logcat -c
adb shell am start -n org.offlineconvert.android/.Start
for i in {1..60}; do
  line=$(adb logcat -d -s chromium:I | grep 'INFO:CONSOLE.*FFCAP {' | tail -1 || true)
  if [[ -n "$line" ]]; then adb logcat -d -s chromium:I | grep "INFO:CONSOLE.*FFCAP"; break; fi
  sleep 1
done
test -n "$line"

if [[ "$line" == *'"isolated":false'* ]]; then
  source tests/ffmpeg-worker/run.sh
else
  python3 tests/android_aiff_comparison.py
fi
