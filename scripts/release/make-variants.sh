#!/usr/bin/env bash
set -euo pipefail
universal=${1:?Universal APK required}
out=${2:?Output directory required}
key=${3:?Existing release keystore required}
password=${4:?Keystore password file required}
release=${5:-}
bt="$ANDROID_HOME/build-tools/35.0.0"
script="$(dirname -- "${BASH_SOURCE[0]}")/apk-variants.py"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
expected=0283ec2e8fa68d852e4590e4310cd6f412c7d61ddcaf015f968408c42e42c49f
signer() {
    "$bt/apksigner" verify --print-certs "$1" | sed -nE 's/^Signer #[0-9]+ certificate SHA-256 digest: //p'
}
test "$(signer "$universal")" = "$expected"
mkdir -p "$out"
base=$(basename "$universal" .apk)
for abi in arm64-v8a armeabi-v7a x86_64; do
    target="$out/$base-$abi.apk"
    test ! -e "$target"
    codes=()
    if [[ -n "$release" ]]; then
        case "$abi" in armeabi-v7a) offset=1;; arm64-v8a) offset=2;; x86_64) offset=3;; esac
        base_code=$((release * 100))
        code=$((base_code + offset))
        codes=("$base_code" "$code")
    fi
    python3 "$script" make "$universal" "$work/raw.apk" "$abi" "${codes[@]}"
    "$bt/zipalign" -P 16 -f 4 "$work/raw.apk" "$work/aligned.apk"
    "$bt/apksigner" sign --ks "$key" --ks-pass "file:$password" --v4-signing-enabled false \
        --out "$target" "$work/aligned.apk"
    test "$(signer "$target")" = "$expected"
    "$bt/zipalign" -c -P 16 4 "$target"
    python3 "$script" check "$universal" "$target" "$abi" "${codes[@]}"
    if [[ -n "$release" ]]; then
        "$bt/aapt" dump badging "$target" > "$work/badging"
        grep -Fq "package: name='org.offlineconvert.android.nativeapp' versionCode='$code' versionName='0.$release'" "$work/badging"
        grep -Eq "^native-code: '$abi'[[:space:]]*$" "$work/badging"
    fi
    (cd "$out" && sha256sum "$(basename "$target")" > "$(basename "$target").sha256")
    rm "$work/raw.apk" "$work/aligned.apk"
done
