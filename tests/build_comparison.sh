#!/usr/bin/env bash
set -euo pipefail
revision=ea2d70e4111939bf691e8e4950d56e420de66b37
ff_archive=c794f5a8efeadb58688ccaaf1cb7f3147139fd4fc070fff6703c7b599cbe971c
ff_gzip=dfa4fdc2e17c615dffc611f4668df63619bdf6e43db1d35e83ad4eca6d2fb80a
ff_raw=34841fb847ea76a331f8607c2fc206b320a255b6b1e569fbc0a3cac79d8192b6
mu_raw=931bc5fd7bda904582289e4f1428d0c89d95a90d2bba0be99a773cdbb446e027
ff_slot=assets/ffmpeg-core.wasm-BO5iNqY1.gz
mu_slot=assets/mupdf-wasm-Cl33UkGy.wasm
root=$PWD
work=$(mktemp -d "$RUNNER_TEMP/comparison.XXXXXXXX")
check() { printf '%s  %s\n' "$1" "$2" | sha256sum --check; }

bash scripts/prepare-engine.sh
export ENGINE="$root/build/inputs/convert" UPSTREAM_SOURCE="$root/build/inputs/upstream-source.tar.gz" ENGINE_LICENSE="$root/LICENSE"
export BT="$ANDROID_HOME/build-tools/35.0.0" ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export CONVERT_VARIANT=fdroid KEYSTORE="$work/test.p12" STOREPASS_FILE="$work/password"
umask 077
openssl rand -hex 24 > "$STOREPASS_FILE"
keytool -genkeypair -alias test -keyalg RSA -keystore "$KEYSTORE" -storetype PKCS12 -storepass:file "$STOREPASS_FILE" -keypass:file "$STOREPASS_FILE" -dname "CN=Local Android Comparison" -validity 2
bash android/build.sh "$work/control-build" "$RUNNER_TEMP/control.apk"
mkdir "$work/upstream" "$work/mupdf"
tar xzf "$UPSTREAM_SOURCE" --strip-components=1 -C "$work/upstream"
(
  cd "$work/upstream"
  echo "Building FFmpeg from engine $revision"
  bun install --frozen-lockfile --ignore-scripts
  bun run build:prebuild ffmpeg --check
  archive=".cache/convert-build/prebuilts/ffmpeg-$ff_archive.tar.gz"
  check "$ff_archive" "$archive"
  tar xOzf "$archive" out/ffmpeg-core.wasm.gz > "$work/from-source.gz"
)
check "$ff_gzip" "$work/from-source.gz"
gzip -dc "$work/from-source.gz" > "$work/ffmpeg.wasm"
check "$ff_raw" "$work/ffmpeg.wasm"
curl -fsSL --retry 3 https://github.com/ArtifexSoftware/mupdf-downloads/releases/download/1.28.6/mupdf-1.28.6-source.tar.gz -o "$work/mupdf.tar.gz"
check dc85000640a45d90ca9b77b061f6ca67cce0c4d4fbecf8819647baf573eef101 "$work/mupdf.tar.gz"
tar xzf "$work/mupdf.tar.gz" --strip-components=1 -C "$work/mupdf"
export EMSDK="$work/emsdk"
git clone --quiet --depth 1 --branch 4.0.8 https://github.com/emscripten-core/emsdk.git "$EMSDK"
"$EMSDK/emsdk" install 4.0.8
"$EMSDK/emsdk" activate 4.0.8
(
  cd "$work/mupdf/platform/wasm"
  npm install
  npm run prepack
)
mu="$work/mupdf/platform/wasm/dist/mupdf-wasm.wasm"
check "$mu_raw" "$mu"
cp -a "$ENGINE" "$work/experimental-engine"
export ENGINE="$work/experimental-engine"
install -m 644 "$work/from-source.gz" "$ENGINE/$ff_slot"
install -m 644 "$mu" "$ENGINE/$mu_slot"
bash android/build.sh "$work/experiment-build" "$RUNNER_TEMP/experiment.apk"
for name in control experiment; do
  apk="$RUNNER_TEMP/$name.apk"
  for slot in "$ff_slot" "$mu_slot"; do
    unzip -p "$apk" "assets/convert/$slot" > "$work/member"
    if [[ "$slot" == "$ff_slot" ]]; then check "$ff_gzip" "$work/member"; else check "$mu_raw" "$work/member"; fi
  done
  sha256sum "$apk"
done
