#!/usr/bin/env bash
set -euo pipefail
export LC_ALL=C
cd "$RUNNER_TEMP/signed"
stem="Convert-Offline-Native-0.$VERSION_CODE"
shopt -s nullglob
files=(*.apk)
test "${#files[@]}" -eq 4
sha256sum --check --strict "$RUNNER_TEMP/tested.sha256"
diff -u "$RUNNER_TEMP/tested.sha256" <(sha256sum -- "$stem"-*.apk "$stem.apk")
