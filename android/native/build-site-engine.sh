#!/usr/bin/env bash
# Build file conversion workers ahead of time and link them for Android.
set -euo pipefail
native="$(realpath "$(dirname "$0")")"
repo="$(realpath "$native/../..")"
export ANDROID_NDK="$(realpath "${1:?Android NDK required}")"
engine="$(realpath -m "${2:?Native engine directory required}")";shift 2
abis=("$@");if [[ ${#abis[@]} == 0 ]];then abis=(arm64-v8a x86_64);fi
work="${SITE_NATIVE_WORK:-$repo/build/site-native}"
site="$repo/build/inputs/convert"
jobs="${JOBS:-4}"
src="$native/site"
mkdir -p "$work"/{tools/image,npm,gen} "$engine"/{lib,notices,site-assets}
bash "$repo/scripts/prepare-engine.sh" --native
if [[ "$(sha256sum "$site/cache.json" | cut -d' ' -f1)" != "$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["catalog"])' "$native/engine.lock.json")" ]];then exit 1;fi
fetch(){
    local file="$1" digest="$2" url="$3"
    if [[ ! -f "$file" ]];then curl -fsSL --retry 3 --proto '=https' "$url" -o "$file.part";mv "$file.part" "$file";fi
    echo "$digest  $file" | sha256sum --check --status
}
host="$work/tools/host"
hermes="$work/tools/hermes"
webp="$work/tools/image"
fetch "$work/tools/hermes.tar.gz" 6a8c2b5a868255aaaae27e52205d1669d13db9626a3135fdeb9a25b32c27efdb https://codeload.github.com/facebook/hermes/tar.gz/d29121c17a44b8cc24db753dbf7f89576b18179a
if [[ ! -d "$hermes" ]];then mkdir -p "$hermes";tar -xf "$work/tools/hermes.tar.gz" --strip-components=1 -C "$hermes";fi
fetch "$webp/webp.tar.gz" 7d6fab70cf844bf6769077bd5d7a74893f8ffd4dfb42861745750c63c2a5c92c https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-1.5.0.tar.gz
if [[ ! -d "$webp/libwebp-1.5.0" ]];then tar -xf "$webp/webp.tar.gz" -C "$webp";fi
stb=https://raw.githubusercontent.com/nothings/stb/f0569113c93ad095470c54bf34a17b36646bbbb5
fetch "$webp/stb_image.h" 594c2fe35d49488b4382dbfaec8f98366defca819d916ac95becf3e75f4200b3 "$stb/stb_image.h"
fetch "$webp/stb_image_write.h" cbd5f0ad7a9cf4468affb36354a1d2338034f2c12473cf1a8e32053cb6914a05 "$stb/stb_image_write.h"
cmake -S "$hermes" -B "$host" -G Ninja -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
    -DHERMES_ENABLE_DEBUGGER=OFF -DHERMES_ENABLE_INTL=OFF
cmake --build "$host" --target shermes hermesc -j "$jobs"
cp "$src/package.json" "$src/package-lock.json" "$work/npm"
(cd "$work/npm";npm ci)
cd "$repo"
node "$src/bundle.cjs" "$site/assets" "$work/gen" "$work/npm/node_modules"
mapfile -t units < <(python3 -c 'import json,sys;print("\n".join(["platform",*json.load(open(sys.argv[1]))]))' "$src/modules.json")
for unit in "${units[@]}"; do
    "$host/bin/shermes" -O -g0 -w -emit-c -exported-unit="site_$unit" -o="$work/gen/$unit.c" "$work/gen/$unit.js"
done
for abi in "${abis[@]}";do
    case "$abi" in armeabi-v7a) arch=arm;;arm64-v8a) arch=aarch64;;x86_64) arch=x86_64;;*)exit 2;;esac
    tc=(-DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28
        -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DCMAKE_POLICY_VERSION_MINIMUM=3.5)
    cmake -S "$hermes" -B "$work/tools/$abi" -G Ninja "${tc[@]}" -DHERMES_UNICODE_LITE=ON -DHERMES_ENABLE_DEBUGGER=OFF \
        -DHERMES_ENABLE_INTL=OFF -DHERMES_ENABLE_NAPI=OFF -DHERMES_BUILD_LEAN_LIBHERMES=ON -DIMPORT_HOST_COMPILERS="$host/ImportHostCompilers.cmake"
    cmake --build "$work/tools/$abi" --target hermesvmlean -j "$jobs"
    cmake -S "$webp/libwebp-1.5.0" -B "$webp/$abi" -G Ninja "${tc[@]}" -DBUILD_SHARED_LIBS=OFF \
        -DWEBP_BUILD_CWEBP=OFF -DWEBP_BUILD_DWEBP=OFF -DWEBP_BUILD_EXTRAS=OFF
    cmake --build "$webp/$abi" --target webp -j "$jobs"
    python3 "$src/link.py" "$work" "$ANDROID_NDK" "$abi" "$engine/lib/$abi"
    python3 "$src/extra_tools.py" "$work/extra" "$engine" "$arch"
    python3 "$src/image_tools.py" "$work" "$engine" "$abi"
    bash "$native/build-jxl-original.sh" "$ANDROID_NDK" "$work/jxl-original" "$engine/lib/$abi" "$abi"
done
bash "$src/build-sound.sh" "$work/extra" "$engine" "${abis[@]}"
python3 "$src/binaries.py" "$work/extra" "$engine" "${abis[@]}"
: "${GO120:?Set GO120 to the absolute path of the Go 1.20.14 host executable}"
python3 "$src/build-go.py" "$work/tools/go-compiler" "$engine" "$site" "$GO120" "${abis[@]}"
export CARGO_PROFILE_DEV_DEBUG=0 CARGO_PROFILE_DEV_INCREMENTAL=false CARGO_PROFILE_DEV_OPT_LEVEL=1
python3 "$src/build-flo.py" "$work/tools/flo" "$engine" "${abis[@]}"
python3 "$src/assets.py" "$site" "$engine"
python3 "$src/compiler_elf.py" headers "$engine/site-assets/sdk-resources.zip" "$work/extra/x86_64"
python3 "$src/notices.py" "$work" "$site" "$engine"
python3 "$src/catalog.py" "$site/cache.json"
