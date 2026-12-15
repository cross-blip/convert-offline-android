#!/usr/bin/env bash
set -euo pipefail
ndk="${1:?Android NDK required}"
work="${2:?Engine directory required}"
shift 2
abis=("$@")
if [[ ${#abis[@]} == 0 ]]; then abis=(armeabi-v7a arm64-v8a x86_64); fi
bash "$(dirname "$0")/build-media-engine.sh" "$ndk" "$work" "${abis[@]}"
bash "$(dirname "$0")/build-document-engine.sh" "$ndk" "$work" "${abis[@]}"
bash "$(dirname "$0")/build-image-engine.sh" "$ndk" "$work" "${abis[@]}"
bash "$(dirname "$0")/build-jxr-engine.sh" "$ndk" "$work" "${abis[@]}"
bash "$(dirname "$0")/build-archive-engine.sh" "$ndk" "$work" "${abis[@]}"
python3 "$(dirname "$0")/prepare-typesetters.py" "$work" "${abis[@]}"
bash "$(dirname "$0")/build-model-engine.sh" "$ndk" "$work" "${abis[@]}"
python3 "$(dirname "$0")/collect-notices.py" "$work"
bash "$(dirname "$0")/build-site-engine.sh" "$ndk" "$work" "${abis[@]}"
