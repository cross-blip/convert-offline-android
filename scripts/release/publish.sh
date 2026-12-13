#!/usr/bin/env bash
set -euo pipefail
tag="native-v0.$VERSION_CODE"
apk="Convert-Offline-Native-0.$VERSION_CODE.apk"
bt="$ANDROID_HOME/build-tools/35.0.0"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
umask 077
: "${APK_KEYSTORE_B64:?Configure APK_KEYSTORE_B64 in repository settings}"
: "${APK_KEYSTORE_PASSWORD:?Configure APK_KEYSTORE_PASSWORD in repository settings}"
printf '%s' "$APK_KEYSTORE_B64" | base64 --decode > "$work/key.p12"
printf '%s' "$APK_KEYSTORE_PASSWORD" > "$work/password"
unset APK_KEYSTORE_B64 APK_KEYSTORE_PASSWORD
"$bt/apksigner" sign --ks "$work/key.p12" --ks-pass "file:$work/password" --v4-signing-enabled false --out "$apk" unsigned.apk
signer=$("$bt/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')
test "$signer" = 0283ec2e8fa68d852e4590e4310cd6f412c7d61ddcaf015f968408c42e42c49f
"$bt/aapt" dump badging "$apk" > "$work/badging"
grep -Fq "package: name='org.offlineconvert.android.nativeapp' versionCode='$((VERSION_CODE * 100))' versionName='0.$VERSION_CODE'" "$work/badging"
for abi in armeabi-v7a arm64-v8a x86_64; do grep '^native-code:' "$work/badging" | grep -Fq "'$abi'"; done
sha256sum "$apk" > "$apk.sha256"
bash scripts/release/make-variants.sh "$apk" "$work/variants" "$work/key.p12" "$work/password" "$VERSION_CODE"
git config user.name 'github-actions[bot]'
git config user.email '41898282+github-actions[bot]@users.noreply.github.com'
git add android/native/AndroidManifest.xml android/native/engine.lock.json android/native/java/{NativeFormat,NativeSiteIndex}.java
if ! git diff --cached --quiet; then git commit -m "Release Convert Offline Native 0.$VERSION_CODE"; fi
if git show-ref --verify --quiet "refs/tags/$tag"; then
    test "$(git rev-list -1 "$tag")" = "$(git rev-parse HEAD)"
else
    git tag "$tag"
fi
# A concurrent source push must cause a retry on the newer main.
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
if ! gh release view "$tag" >/dev/null 2>&1; then
    changes=""
    if [[ "$VERSION_CODE" == 16 && "$(jq -r .revision android/native/engine.lock.json)" == a88d379a82cca0d967f556c3b58d1dd2cf7e37bc ]]; then
        changes="Redesigned Native UI. SQLite/CSV preserves user tables, quoted empty strings and NULL. Uses the verified 0.15 engine snapshot (92 modules).

Yenilenen Native arayüzü. SQLite/CSV dönüşümünde kullanıcı tabloları, boş metin ve NULL korunur. Doğrulanmış 0.15 motorunu kullanır (92 modül).

"
    fi
    gh release create "$tag" --verify-tag --draft --title "Convert Offline Native 0.$VERSION_CODE (Preview / Ön sürüm)" --notes "${changes}Native 0.11 and earlier must be uninstalled before installing this release or a later one because the APK signing certificate changed. Native 0.11 ve önceki sürümler, APK imzası değiştiği için bu veya daha yeni bir sürüm kurulmadan önce kaldırılmalıdır. Android 9+ · The APK without a suffix is universal. Architecture APKs: arm64-v8a (ARM64), armeabi-v7a (ARMv7), and x86_64. Convert to it! revision: $(jq -r .revision android/native/engine.lock.json)."
fi
test "$(gh release view "$tag" --json isDraft -q .isDraft)" = true
gh release upload "$tag" "$apk" "$apk.sha256" "$work"/variants/* --clobber
gh release edit "$tag" --draft=false --latest
