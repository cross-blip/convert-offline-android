#!/bin/bash
set -euo pipefail
src="$(cd "$(dirname "$0")" && pwd)"
b="$1"; out="$2"
manifest="$src/AndroidManifest.xml"
mkdir -p "$b/classes" "$b/dex"
case "${CONVERT_VARIANT:-standard}" in
  fdroid)
    manifest="$b/AndroidManifest.xml"
    python3 "$src/fdroid-manifest.py" "$src/AndroidManifest.xml" "$manifest"
    ;;
  standard) ;;
  *) echo "Unknown CONVERT_VARIANT" >&2; exit 1 ;;
esac
if [ -n "${ECJ:-}" ]; then
  java -jar "$ECJ" -nowarn -source 1.8 -target 1.8 -classpath "$ANDROID_JAR" -d "$b/classes" "$src"/java/*.java
else
  javac --release 8 -classpath "$ANDROID_JAR" -d "$b/classes" "$src"/java/*.java
fi
mapfile -t classes < <(find "$b/classes" -name '*.class')
"$BT/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$b/dex" "${classes[@]}"
"$BT/aapt2" compile --dir "$src/res" -o "$b/res.zip"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$manifest" -o "$b/base.apk" "$b/res.zip"
python3 "$src/package.py" "$b" "$ENGINE" "$UPSTREAM_SOURCE" "$ENGINE_LICENSE"
"$BT/zipalign" -f 4 "$b/raw.apk" "$b/aligned.apk"
if [[ "${UNSIGNED_APK:-0}" == 1 ]]; then
  cp "$b/aligned.apk" "$out"
  exit 0
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$STOREPASS_FILE" --v4-signing-enabled true --out "$out" "$b/aligned.apk"
"$BT/apksigner" verify --verbose --print-certs "$out"
