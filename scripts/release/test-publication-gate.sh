#!/usr/bin/env bash
set -euo pipefail
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
export RUNNER_TEMP="$work" VERSION_CODE=27 BASELINE_VERSION=26
mkdir "$work/signed" "$work/bin"
for cmd in gh git; do
    printf '#!/bin/sh\ntouch "$RUNNER_TEMP/remote-called"\nexit 99\n' > "$work/bin/$cmd"
    chmod +x "$work/bin/$cmd"
done
export PATH="$work/bin:$PATH"
for suffix in '' -arm64-v8a -armeabi-v7a -x86_64; do
    printf '%s\n' "$suffix" > "$work/signed/Convert-Offline-Native-0.27$suffix.apk"
done
reject() {
    if bash scripts/release/publish.sh >/dev/null 2>&1; then
        echo 'Publication unexpectedly passed its guard' >&2
        return 1
    fi
    test ! -e "$work/remote-called"
}
reject
(cd "$work/signed" && LC_ALL=C sha256sum ./*.apk | sed 's|  ./|  |') > "$work/tested.sha256"
bash scripts/release/check-tested-apks.sh
printf 'changed' >> "$work/signed/Convert-Offline-Native-0.27-x86_64.apk"
reject
rm "$work/signed/Convert-Offline-Native-0.27-x86_64.apk"
reject
echo 'Publication without a test receipt, with changed bytes, or with missing APKs was rejected before any remote command.'
