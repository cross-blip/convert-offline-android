#!/usr/bin/env bash
set -euo pipefail
umask 077
apk="$RUNNER_TEMP/signed/Convert-Offline-Native-0.18.apk"
bt="$ANDROID_HOME/build-tools/35.0.0"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir -p "$(dirname "$apk")" "$RUNNER_TEMP/evidence"
: "${APK_KEYSTORE_B64:?The staging job does not have the existing APK keystore secret}"
: "${APK_KEYSTORE_PASSWORD:?The staging job does not have the existing APK password secret}"
printf '%s' "$APK_KEYSTORE_B64" | base64 --decode > "$work/key.p12"
printf '%s' "$APK_KEYSTORE_PASSWORD" > "$work/password"
unset APK_KEYSTORE_B64 APK_KEYSTORE_PASSWORD
"$bt/apksigner" sign --ks "$work/key.p12" --ks-pass "file:$work/password" --v4-signing-enabled false \
    --out "$apk" "$RUNNER_TEMP/unsigned.apk"
expected=0283ec2e8fa68d852e4590e4310cd6f412c7d61ddcaf015f968408c42e42c49f
signer() {
    "$bt/apksigner" verify --print-certs "$1" | sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: //p'
}
test "$(signer "$apk")" = "$expected"
bash scripts/release/make-variants.sh "$apk" "$(dirname "$apk")" "$work/key.p12" "$work/password" 18
test "$(signer "$RUNNER_TEMP/baseline.apk")" = "$expected"
"$bt/aapt" dump badging "$RUNNER_TEMP/baseline.apk" > "$work/baseline"
grep -Fq "package: name='org.offlineconvert.android.nativeapp' versionCode='1703' versionName='0.17'" "$work/baseline"
grep -Eq "^native-code: 'x86_64'[[:space:]]*$" "$work/baseline"
for file in "$RUNNER_TEMP"/signed/*.apk; do
    case "$file" in
        *-arm64-v8a.apk) code=1802; abi=arm64-v8a ;;
        *-armeabi-v7a.apk) code=1801; abi=armeabi-v7a ;;
        *-x86_64.apk) code=1803; abi=x86_64 ;;
        *) code=1800; abi="arm64-v8a armeabi-v7a x86_64" ;;
    esac
    test "$(signer "$file")" = "$expected"
    "$bt/zipalign" -c -P 16 4 "$file"
    "$bt/aapt" dump badging "$file" > "$work/badging"
    grep -Fq "package: name='org.offlineconvert.android.nativeapp' versionCode='$code' versionName='0.18'" "$work/badging"
    for cpu in $abi; do grep '^native-code:' "$work/badging" | grep -Fq "'$cpu'"; done
    if grep -q "uses-permission: name='android.permission.INTERNET'" "$work/badging"; then exit 1; fi
    printf '%s\t%s\t%s\t%s\n' "$(basename "$file")" "$code" "$abi" "$expected"
done | tee "$RUNNER_TEMP/evidence/metadata.tsv"
(cd "$RUNNER_TEMP/signed" && sha256sum ./*.apk) | tee "$RUNNER_TEMP/evidence/SHA256SUMS"
