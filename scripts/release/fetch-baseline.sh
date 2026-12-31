#!/usr/bin/env bash
set -euo pipefail
release=$(gh api "repos/$GITHUB_REPOSITORY/releases/latest")
test "$(jq -r .tag_name <<< "$release")" = "native-v0.$BASELINE_VERSION"
name="Convert-Offline-Native-0.$BASELINE_VERSION-x86_64.apk"
digest=$(jq -er --arg name "$name" '.assets[] | select(.name == $name) | .digest | select(test("^sha256:[a-f0-9]{64}$"))' <<< "$release")
gh release download "native-v0.$BASELINE_VERSION" -p "$name" -O "$RUNNER_TEMP/baseline.apk"
printf '%s  %s\n' "${digest#sha256:}" "$RUNNER_TEMP/baseline.apk" | sha256sum -c -
