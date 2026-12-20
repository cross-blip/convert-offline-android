#!/usr/bin/env bash
set -euo pipefail

tag=native-v0.21
baseline=413c9518dcf950bd637024ca105e9fc4387f3f36037db965b4855211ad8b6ae0
approved=bfc3f8e6869939b8da39796f619b9509caaf958eb86faa27a30c5bdca5e61ffa
test "$GITHUB_REPOSITORY" = cross-blip/convert-offline-android
test "$GITHUB_REF" = refs/heads/promote/native-021
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$baseline"
test -z "$(git ls-remote origin "refs/tags/$tag")"
test "$(gh release view --json tagName --jq .tagName)" = native-v0.20
gh api "repos/$GITHUB_REPOSITORY/actions/workflows/native-release.yml/runs?per_page=50" |
    jq -e 'all(.workflow_runs[]; .status == "completed")' >/dev/null
echo '56824933dfd40a7f1816d5c360ef068a7e9032cf1fa560d2b87ae86b78e349e6  android/native/engine.lock.json' | sha256sum -c -
grep -F 'Signed 2003 → 2103 in-place upgrade preserved advanced conversion settings' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI SQLite single-column empty, NULL and text rows preserved' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI SVG → SVGZ preserved source bytes' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI Pandoc Markdown → DOCX preserved document text' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI Typst → PDF produced a complete PDF' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI FFmpeg M4B → WAV produced audible samples at the expected duration' "$RUNNER_TEMP/evidence/upgrade.log"
grep -F 'DocumentsUI chart-bearing PPTX → PDF preserved both chart colors' "$RUNNER_TEMP/evidence/upgrade.log"
(cd "$RUNNER_TEMP/signed" && sha256sum -c "$RUNNER_TEMP/evidence/SHA256SUMS")
test "$(find "$RUNNER_TEMP/signed" -maxdepth 1 -name '*.apk' -type f | wc -l)" -eq 4

# Carry only the generated release files onto main.
release_files=(android/native/AndroidManifest.xml android/native/engine.lock.json android/native/java/NativeFormat.java android/native/java/NativeSiteIndex.java android/native/site/bundle.cjs)
tar -cf "$RUNNER_TEMP/release-files.tar" "${release_files[@]}"
git diff --exit-code "$approved" HEAD -- android tests README.md README.tr.md ':!tests/native021-chart.pptx'
git switch --detach "$baseline"
tar -xf "$RUNNER_TEMP/release-files.tar"
git add -- "${release_files[@]}"
git diff --cached --check
git -c user.name='github-actions[bot]' -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
    commit -m 'Release Convert Offline Native 0.21'
git tag "$tag"
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
cat > "$RUNNER_TEMP/release-notes.md" <<'NOTES'
Native 0.21 updates the offline engine to Convert to it! revision 15462552 adds M4B audio input, repairs rendering of PowerPoint charts with Roboto, and refreshes the verified Termux GLib and Python dependencies. The signed x86_64 APK was tested as an in-place upgrade from 0.20 on Android 15.

Native 0.21, çevrimdışı motoru Convert to it! 15462552 revizyonuna günceller, M4B ses girdisini ekler, Roboto ile PowerPoint grafiklerinin çizimini düzeltir ve doğrulanmış Termux GLib ve Python bağımlılıklarını yeniler. İmzalı x86_64 APK, Android 15’te 0.20 üzerine yerinde güncellemeyle sınandı.

Android 9+ · ARM64 (arm64-v8a), ARMv7 (armeabi-v7a), x86_64, Universal
NOTES
gh release create "$tag" --verify-tag --draft \
    --title 'Convert Offline Native 0.21 (Preview / Ön sürüm)' --notes-file "$RUNNER_TEMP/release-notes.md"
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
