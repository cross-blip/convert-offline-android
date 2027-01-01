#!/usr/bin/env bash
# Package the supplied engine in the network-free Android variant.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
export BT="${BT:-$ANDROID_HOME/build-tools/35.0.0}"
export ANDROID_JAR="${ANDROID_JAR:-$ANDROID_HOME/platforms/android-35/android.jar}"
: "${ENGINE:?Set ENGINE to the web engine distribution directory}"
: "${UPSTREAM_SOURCE:?Set UPSTREAM_SOURCE to the matching upstream source archive}"
test -s "$ENGINE/index.html" && test -s "$ENGINE/cache.json" || exit 1
export ENGINE_LICENSE="$root/LICENSE" CONVERT_VARIANT=fdroid UNSIGNED_APK=1
mkdir -p "$root/build"
work="$(mktemp -d "$root/build/fdroid.XXXXXXXX")"
trap 'rm -rf -- "$work"' EXIT
bash "$root/android/build.sh" "$work" "$root/build/Convert-Offline-fdroid-unsigned.apk"
