#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
bt="$ANDROID_HOME/build-tools/35.0.0"
expected=0283ec2e8fa68d852e4590e4310cd6f412c7d61ddcaf015f968408c42e42c49f

verify() {
    local file=$1 version=$2 variant=$3 expected_abis=$4 signer badging abis
    signer=$("$bt/apksigner" verify --print-certs "$file" | sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: //p')
    test "$signer" = "$expected"
    "$bt/zipalign" -c -P 16 4 "$file"
    badging=$("$bt/aapt" dump badging "$file")
    grep -Fq "package: name='org.offlineconvert.android.nativeapp' versionCode='$((version * 100 + variant))' versionName='0.$version'" <<< "$badging"
    abis=$(sed -n "s/^native-code: //p" <<< "$badging" | tr -d "'" | xargs -n1 | LC_ALL=C sort | paste -sd' ')
    test "$abis" = "$expected_abis"
    if grep -q "uses-permission: name='android.permission.INTERNET'" <<< "$badging"; then return 1; fi
    printf '%s\t%s\t%s\t%s\n' "$(basename "$file")" "$((version * 100 + variant))" "$abis" "$signer"
}

verify "$RUNNER_TEMP/baseline.apk" "$BASELINE_VERSION" 3 x86_64
cd "$RUNNER_TEMP/signed"
shopt -s nullglob
files=(*.apk)
test "${#files[@]}" -eq 4
stem="Convert-Offline-Native-0.$VERSION_CODE"
verify "$stem.apk" "$VERSION_CODE" 0 'arm64-v8a armeabi-v7a x86_64'
verify "$stem-armeabi-v7a.apk" "$VERSION_CODE" 1 armeabi-v7a
verify "$stem-arm64-v8a.apk" "$VERSION_CODE" 2 arm64-v8a
verify "$stem-x86_64.apk" "$VERSION_CODE" 3 x86_64
sha256sum -- "${files[@]}" > "$RUNNER_TEMP/signed.sha256"
