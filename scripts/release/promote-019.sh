#!/usr/bin/env bash
set -euo pipefail

tag=native-v0.19
baseline=e646422e5774198c443f03ed9d6a08787f9f5deb620344b7b96563cc6e73a5b3
approved=14d419b2d063429cc3fd6138a3d0d96e31421b9b021461a8b1edb6485d2b45c5
test "$GITHUB_REPOSITORY" = cross-blip/convert-offline-android
test "$GITHUB_REF" = refs/heads/promote/native-019
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$baseline"
test -z "$(git ls-remote origin "refs/tags/$tag")"
test "$(gh release view --json tagName --jq .tagName)" = native-v0.18
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/native-release.yml/runs?per_page=50" |
    jq -e 'all(.workflow_runs[]; .status == "completed")' >/dev/null
echo '213e1c288375c5f0d25a85751f6aa0ffbedb279fc1d9b74bfcdd33ea49f7fa57  android/native/engine.lock.json' | sha256sum -c -
grep -F "Signed 1803 → 1903 in-place upgrade preserved advanced conversion settings" "$RUNNER_TEMP/evidence/upgrade.log"
test "$(grep -Fc 'Saved linked PE on Android' "$RUNNER_TEMP/evidence/upgrade.log")" -eq 4
grep -F 'Original JPEG including EXIF and ICC' "$RUNNER_TEMP/evidence/jxl.log"
grep -F 'Strict restoration rejected pixels.jxl without output' "$RUNNER_TEMP/evidence/jxl.log"
grep -F 'Strict restoration rejected truncated.jxl without output' "$RUNNER_TEMP/evidence/jxl.log"
grep -F 'Ordinary JPEG saved via default JPG pixels.jxl' "$RUNNER_TEMP/evidence/jxl.log"
grep -F 'Ordinary JPEG saved via ImageMagick pixels.jxl' "$RUNNER_TEMP/evidence/jxl.log"
test "$(stat -c %s "$RUNNER_TEMP/signed/Convert-Offline-Native-0.19-arm64-v8a.apk")" -lt 430000000
(cd "$RUNNER_TEMP/signed" && sha256sum -c "$RUNNER_TEMP/evidence/SHA256SUMS")
test "$(find "$RUNNER_TEMP/signed" -maxdepth 1 -name '*.apk' -type f | wc -l)" -eq 4

# Promote the reviewed app and tests. The one-off workflows remain on their own refs.
cp android/native/AndroidManifest.xml "$RUNNER_TEMP/release-manifest.xml"
git diff --exit-code "$approved" -- android ':!android/native/AndroidManifest.xml' tests README.md README.tr.md
git switch --detach "$baseline"
git restore --source="$approved" --staged --worktree -- android tests README.md README.tr.md
cp "$RUNNER_TEMP/release-manifest.xml" android/native/AndroidManifest.xml
git add android/native/AndroidManifest.xml
git diff --cached --check
git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit -m 'Release Convert Offline Native 0.19'
git tag "$tag"
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
cat > "$RUNNER_TEMP/release-notes.md" <<'NOTES'
Native 0.19 adds byte-for-byte original JPEG recovery from compatible JPEG XL files, fixes ordinary JPEG XL to JPG conversion and repairs the offline Clang/LLVM toolchain. The ARM64 APK is about 38 MB smaller through shared Windows SDK files. Engine snapshot: e74a00f3 (99 modules). The signed 0.18 upgrade and offline JXL and four Windows EXE outputs were tested on Android 15 x86_64.

Native 0.19, uyumlu JPEG XL dosyalarından orijinal JPEG’i birebir geri alır. Normal JPEG XL → JPG dönüşümü ve çevrimdışı Clang/LLVM derleyicisi düzeltildi. Ortak Windows SDK dosyaları sayesinde ARM64 APK yaklaşık 38 MB küçüldü. Motor: e74a00f3 (99 modül). İmzalı 0.18 üzerine güncelleme, JXL ve dört Windows EXE hedefi Android 15 x86_64 emülatöründe çevrimdışı sınandı.

Android 9+ · ARM64 (arm64-v8a), ARMv7 (armeabi-v7a), x86_64, Universal
NOTES
gh release create "$tag" --verify-tag --draft \
    --title 'Convert Offline Native 0.19 (Preview / Ön sürüm)' --notes-file "$RUNNER_TEMP/release-notes.md"
gh release upload "$tag" "$RUNNER_TEMP/signed/"*.apk "$RUNNER_TEMP/evidence/SHA256SUMS"
# Verify the bytes reported by GitHub before exposing the release.
gh api --paginate --slurp "repos/$GITHUB_REPOSITORY/releases/$(gh release view "$tag" --json databaseId -q .databaseId)/assets" \
    > "$RUNNER_TEMP/uploaded.json"
python3 - <<'PY'
import json
import os
from pathlib import Path
root = Path(os.environ["RUNNER_TEMP"])
assets = {a["name"]: a for page in json.loads((root/"uploaded.json").read_text()) for a in page}
for line in (root/"evidence/SHA256SUMS").read_text().splitlines():
    digest, name = line.split()
    name = Path(name).name
    assert assets[name]["digest"] == "sha256:" + digest, name
    assert assets[name]["size"] == (root/"signed"/name).stat().st_size, name
assert len([name for name in assets if name.endswith(".apk")]) == 4
PY
gh release edit "$tag" --draft=false --latest
git rev-parse HEAD | tee "$RUNNER_TEMP/evidence/release-commit.txt"
