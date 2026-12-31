#!/usr/bin/env bash
set -euo pipefail
umask 077
apk="$RUNNER_TEMP/signed/Convert-Offline-Native-0.$VERSION_CODE.apk"
bt="$ANDROID_HOME/build-tools/35.0.0"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$(dirname "$apk")"
: "${APK_KEYSTORE_B64:?Configure the existing APK keystore secret}"
: "${APK_KEYSTORE_PASSWORD:?Configure the existing APK password secret}"
printf '%s' "$APK_KEYSTORE_B64" | base64 --decode > "$work/key.p12"
printf '%s' "$APK_KEYSTORE_PASSWORD" > "$work/password"
unset APK_KEYSTORE_B64 APK_KEYSTORE_PASSWORD
"$bt/apksigner" sign --ks "$work/key.p12" --ks-pass "file:$work/password" --v4-signing-enabled false \
    --out "$apk" "unsigned.apk"
bash scripts/release/make-variants.sh "$apk" "$(dirname "$apk")" "$work/key.p12" "$work/password" "$VERSION_CODE"
