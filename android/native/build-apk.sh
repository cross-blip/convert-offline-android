#!/usr/bin/env bash
set -euo pipefail

native="$(cd "$(dirname "$0")" && pwd)"
android="$(dirname "$native")"
work="$(realpath -m "${1:?Build directory required}")"
out="$(realpath -m "${2:?APK output path required}")"
engine="$(realpath "${3:?Engine directory required}")"
: "${BT:?Path to SDK Build Tools required}"
: "${ANDROID_JAR:?Path to platform android.jar required}"

mkdir -p "$work" "$(dirname "$out")"
classes="$(mktemp -d "$work/classes.XXXXXXXX")"
trap 'rm -rf -- "$classes"' EXIT
mkdir -p "$work/generated"
"$BT/aapt2" compile --dir "$android/res" -o "$work/resources.zip"
"$BT/aapt2" compile --dir "$native/res" -o "$work/native-resources.zip"
"$BT/aapt2" link --java "$work/generated" -I "$ANDROID_JAR" --manifest "$native/AndroidManifest.xml" -o "$work/base.apk" "$work/resources.zip" "$work/native-resources.zip"
src=("$work/generated/org/offlineconvert/android/nativeapp/R.java" "$native"/java/*.java "$android"/java/{OutputFile,OciLayer}.java)
if [[ -n "${ECJ:-}" ]]; then
    java -jar "$ECJ" -nowarn -source 1.8 -target 1.8 -classpath "$ANDROID_JAR" -d "$classes" "${src[@]}"
else
    javac --release 8 -classpath "$ANDROID_JAR" -d "$classes" "${src[@]}"
fi
mapfile -t bytecode < <(find "$classes" -name '*.class' | sort)
"$BT/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$work/dex.zip" "${bytecode[@]}"
python3 "$native/package.py" "$work" "$engine"
"$BT/zipalign" -P 16 -f 4 "$work/raw.apk" "$work/aligned.apk"
if [[ ${UNSIGNED_APK:-0} == 1 ]]; then
    mv "$work/aligned.apk" "$out"
    exit 0
fi
: "${KEYSTORE:?Signing keystore required}"
: "${STOREPASS_FILE:?Signing password file required}"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$STOREPASS_FILE" --v4-signing-enabled false --out "$out" "$work/aligned.apk"
"$BT/apksigner" verify --verbose "$out"
