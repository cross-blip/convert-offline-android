#!/usr/bin/env bash
set -euo pipefail

tag=native-v0.20
baseline=0bbadb4cad64b2fe80266750f0e205fb4d7a4557e6d49d3b445cc983af112ba4
approved=842438187224459038c6eb5f625b72e0e109cfce5e2bf99afdb757f6252dbf60
test "$GITHUB_REPOSITORY" = cross-blip/convert-offline-android
test "$GITHUB_REF" = refs/heads/promote/native-020
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$baseline"
test -z "$(git ls-remote origin "refs/tags/$tag")"
test "$(gh release view --json tagName --jq .tagName)" = native-v0.19
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/native-release.yml/runs?per_page=50" |
    jq -e 'all(.workflow_runs[]; .status == "completed")' >/dev/null
echo '213e1c288375c5f0d25a85751f6aa0ffbedb279fc1d9b74bfcdd33ea49f7fa57  android/native/engine.lock.json' | sha256sum -c -
grep -F 'Signed 1903 → 2003 in-place upgrade preserved advanced conversion settings' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'oled-after-relaunch background (0, 0, 0)' "$RUNNER_TEMP/evidence/oled.log"
grep -F 'dark background (16, 21, 33)' "$RUNNER_TEMP/evidence/oled.log"
grep -F 'DocumentsUI SVG → SVGZ preserved source bytes' "$RUNNER_TEMP/evidence/oled.log"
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
    commit -m 'Release Convert Offline Native 0.20'
git tag "$tag"
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
cat > "$RUNNER_TEMP/release-notes.md" <<'NOTES'
Native 0.20 adds OLED Black in Settings → Theme. The app also offers System default, Light and Dark. The theme persists across restarts. The pinned offline engine remains e74a00f3.

Native 0.20, Ayarlar → Tema menüsüne OLED Siyah seçeneğini ekler. Sistem varsayılanı, Açık ve Koyu seçenekleri de kullanılabilir. Tema yeniden açılışta korunur. Çevrimdışı motor e74a00f3 sürümünde sabit kalır.

Android 9+ · ARM64 (arm64-v8a), ARMv7 (armeabi-v7a), x86_64, Universal
NOTES
gh release create "$tag" --verify-tag --draft \
    --title 'Convert Offline Native 0.20 (Preview / Ön sürüm)' --notes-file "$RUNNER_TEMP/release-notes.md"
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
