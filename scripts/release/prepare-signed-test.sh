#!/usr/bin/env bash
set -euo pipefail
sudo apt-get update -qq
sudo apt-get install -y ffmpeg poppler-utils
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" 'build-tools;35.0.0' platform-tools emulator 'system-images;android-35;google_apis;x86_64'
