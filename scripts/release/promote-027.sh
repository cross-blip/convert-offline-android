#!/usr/bin/env bash
set -euo pipefail

tag=native-v0.27
baseline=bc362bc2e65a25b865abffd6c95153633e792a9e3bf47bbbb40c7eeef651e4f1
approved=55acddb183095ebd56744b8072d8494a86370a475bb6e3641ecf69e61eec82c3
test "$GITHUB_REPOSITORY" = cross-blip/convert-offline-android
test "$GITHUB_REF" = refs/heads/promote/native-027
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$baseline"
test -z "$(git ls-remote origin "refs/tags/$tag")"
test "$(gh release view --json tagName --jq .tagName)" = native-v0.26
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/native-release.yml/runs?per_page=50" |
    jq -e 'all(.workflow_runs[]; .status == "completed")' >/dev/null
echo '989cc5e39c125457a34f0a5b32c2b288d373bb2778c5644639f10cb632688d2d  android/native/engine.lock.json' | sha256sum -c -
grep -F 'Signed 2603 → 2703 in-place upgrade preserved advanced conversion settings' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI SQLite single-column empty, NULL and text rows preserved' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI SVG → SVGZ preserved source bytes' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI Pandoc Markdown → DOCX preserved document text' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI Typst → PDF produced a complete PDF' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI FFmpeg M4B → WAV produced audible samples at the expected duration' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI chart-bearing PPTX → PDF preserved both chart colors' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI plain PPTX → PDF preserved the slide shape' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI PNG → GoldSrc BMP preserved the reserved transparency index' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI spectrogram round trip produced a normalized offline WAV' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI plain PPTX → PNG preserved expected slide colors' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI chart PPTX → PNG preserved expected slide colors' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI LRC → TXT preserved exact UTF-8 bytes' "$RUNNER_TEMP/evidence/upgrade.log"
(cd "$RUNNER_TEMP/signed" && sha256sum -c "$RUNNER_TEMP/evidence/SHA256SUMS")
test "$(find "$RUNNER_TEMP/signed" -maxdepth 1 -name '*.apk' -type f | wc -l)" -eq 4

# Carry only the generated release files onto main.
release_files=(android/native/AndroidManifest.xml android/native/engine.lock.json android/native/java/NativeFormat.java android/native/java/NativeSiteIndex.java android/native/site/bundle.cjs android/native/site/modules.json tests/site_native.py android/native/site/pandoc-armhf.py scripts/release/test-engine.sh .github/workflows/native-release.yml android/native/java/SiteDocuments.java android/native/site/catalog.py android/native/site/package.json android/native/site/package-lock.json android/native/site/platform.cjs android/native/site/ssh-hmac.cjs)
tar -cf "$RUNNER_TEMP/release-files.tar" "${release_files[@]}"
git diff --exit-code "$approved" HEAD -- android tests README.md README.tr.md ':!tests/native026-chart.pptx' ':!tests/native026-plain.pptx'
git switch --detach "$baseline"
tar -xf "$RUNNER_TEMP/release-files.tar"
git add -- "${release_files[@]}"
git diff --cached --check
git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit -m 'Release Convert Offline Native 0.27'
git tag "$tag"
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
cat > "$RUNNER_TEMP/release-notes.md" <<'NOTES'
Native 0.27 updates to c401afd6, retains offline PPTX rendering, and adds LRC to TXT.

Native 0.27 motoru c401afd6 revizyonuna günceller, çevrimdışı PPTX dönüşümünü korur ve LRC → TXT desteğini ekler.

Android 9+ · ARM64 (arm64-v8a), ARMv7 (armeabi-v7a), x86_64, Universal
NOTES
gh release create "$tag" --verify-tag --draft \
    --title 'Convert Offline Native 0.27 (Preview / Ön sürüm)' --notes-file "$RUNNER_TEMP/release-notes.md"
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
