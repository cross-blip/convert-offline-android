#!/usr/bin/env bash
set -euo pipefail

tag=native-v0.18
baseline=69f6fc16abadeb66f26a9e1038790fc71d8d479da59c1ca14eb9d13a61dacef0
approved=bb8b295786d8830f057d261b8b7ca757a133ac9cd3d529b758451a46877d5793
test "$GITHUB_REPOSITORY" = cross-blip/convert-offline-android
test "$GITHUB_REF" = refs/heads/promote/native-018
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$baseline"
test -z "$(git ls-remote origin "refs/tags/$tag")"
test "$(gh release view --json tagName --jq .tagName)" = native-v0.17
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/native-release.yml/runs?per_page=50" |
    jq -e 'all(.workflow_runs[]; .status == "completed")' >/dev/null
echo '213e1c288375c5f0d25a85751f6aa0ffbedb279fc1d9b74bfcdd33ea49f7fa57  android/native/engine.lock.json' | sha256sum -c -
grep -F "Signed 1703 → 1803 in-place upgrade preserved advanced conversion settings" "$RUNNER_TEMP/evidence/upgrade.log"
grep -F "DocumentsUI SVG → SVGZ preserved source bytes" "$RUNNER_TEMP/evidence/upgrade.log"
grep -F "DocumentsUI SQLite single-column empty, NULL and text rows preserved" "$RUNNER_TEMP/evidence/upgrade.log"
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
    commit -m 'Release Convert Offline Native 0.18'
git tag "$tag"
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
cat > "$RUNNER_TEMP/release-notes.md" <<'NOTES'
Native 0.18 uses the pinned Convert to it! engine e74a00f3 (99 modules). It adds TAR.GZ, SVGZ, TAR.ZST, ZIP/TAR, JPEG XR decoding, BRUH and additional model and TSV conversions. ZIP extraction preserves zero-byte files. BRUH and JPEG XR output use 8-bit RGB. The signed x86_64 upgrade from 0.17 was tested on Android 15.

Native 0.18, 99 modüllü e74a00f3 motorunu kullanır. TAR.GZ, SVGZ, TAR.ZST, ZIP/TAR, JPEG XR çözme, BRUH, ek 3B model biçimleri ve TSV dönüşümleri eklendi. ZIP çıkarma boş dosyaları korur. BRUH ve JPEG XR çıktısı 8 bit RGB kullanır. Android 15 emülatöründe imzalı x86_64 0.17 üzerine güncelleme sınandı.

Android 9+ · ARM64 (arm64-v8a), ARMv7 (armeabi-v7a), x86_64, Universal
NOTES
gh release create "$tag" --verify-tag --draft \
    --title 'Convert Offline Native 0.18 (Preview / Ön sürüm)' --notes-file "$RUNNER_TEMP/release-notes.md"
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
