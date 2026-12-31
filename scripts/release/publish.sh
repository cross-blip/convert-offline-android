#!/usr/bin/env bash
set -euo pipefail
tag="native-v0.$VERSION_CODE"
bash scripts/release/check-tested-apks.sh
test "$(gh api "repos/$GITHUB_REPOSITORY/releases/latest" --jq .tag_name)" = "native-v0.$BASELINE_VERSION"
test "$(git ls-remote origin refs/heads/main | cut -f1)" = "$GITHUB_SHA"
signed="$RUNNER_TEMP/signed"
apk="$signed/Convert-Offline-Native-0.$VERSION_CODE.apk"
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
gh auth setup-git
git push --atomic origin HEAD:refs/heads/main "refs/tags/$tag"
if ! gh release view "$tag" >/dev/null 2>&1; then
    changes=""
    if [[ "$VERSION_CODE" == 17 ]]; then
        changes="Preserves NULL rows in single-column SQLite/CSV round trips and distinguishes them from quoted empty strings.

Tek sütunlu SQLite/CSV dönüşümünde NULL satırları korunur ve tırnaklı boş metinden ayrı tutulur.

"
    fi
    gh release create "$tag" --verify-tag --draft --title "Convert Offline Native 0.$VERSION_CODE (Preview / Ön sürüm)" --notes "${changes}Native 0.11 and earlier must be uninstalled before installing this release or a later one because the APK signing certificate changed. Native 0.11 ve önceki sürümler, APK imzası değiştiği için bu veya daha yeni bir sürüm kurulmadan önce kaldırılmalıdır. Android 9+ · The APK without a suffix is universal. Architecture APKs: arm64-v8a (ARM64), armeabi-v7a (ARMv7), and x86_64. Convert to it! revision: $(jq -r .revision android/native/engine.lock.json)."
fi
test "$(gh release view "$tag" --json isDraft -q .isDraft)" = true
sha256sum "$apk" | sed 's|  .*/|  |' > "$apk.sha256"
gh release upload "$tag" "$signed"/*.apk "$apk.sha256" --clobber
gh release view "$tag" --json databaseId --jq .databaseId |
    xargs -I ID gh api --paginate --slurp "repos/$GITHUB_REPOSITORY/releases/ID/assets" |
    python3 scripts/release/verify-uploaded-apks.py
gh release edit "$tag" --draft=false --latest
