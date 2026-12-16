#!/usr/bin/env bash
# Compile a small decoder client using the libjxl already packaged for ImageMagick.
set -euo pipefail
native="$(cd "$(dirname "$0")" && pwd)"
ndk="$1"; work="$2"; libraries="$3"; abi="$4"
case "$abi" in
    arm64-v8a) target=aarch64-linux-android;;
    armeabi-v7a) target=armv7a-linux-androideabi;;
    x86_64) target=x86_64-linux-android;;
    *) exit 2;;
esac
mkdir -p "$work"
archive="$work/libjxl-0.13.0.tar.gz"
if [[ ! -f "$archive" ]]; then
    curl -fsSL --retry 2 --proto '=https' https://codeload.github.com/libjxl/libjxl/tar.gz/refs/tags/v0.13.0 -o "$archive.part"
    mv "$archive.part" "$archive"
fi
echo "24d18c9af2d1f5a17730b3f8d3f70a5c16e5ac303f5d9d5fe9dc00cf7ca82af2  $archive" | sha256sum -c -
tar -xf "$archive" -C "$work" libjxl-0.13.0/lib/include libjxl-0.13.0/lib/jxl/version.h.in
inc="$work/libjxl-0.13.0/lib/include"
# The CMake build normally generates these client-side headers.
printf '#pragma once\n#define JXL_EXPORT\n#define JXL_DEPRECATED __attribute__((deprecated))\n' > "$inc/jxl/jxl_export.h"
printf '#pragma once\n#define JXL_CMS_EXPORT\n' > "$inc/jxl/jxl_cms_export.h"
sed -e 's/@JPEGXL_MAJOR_VERSION@/0/g' -e 's/@JPEGXL_MINOR_VERSION@/13/g' \
    -e 's/@JPEGXL_PATCH_VERSION@/0/g' "$work/libjxl-0.13.0/lib/jxl/version.h.in" > "$inc/jxl/version.h"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
"$tools/${target}28-clang" -std=c11 -Os -fPIE -pie -Wall -Wextra -Werror -Wl,-z,max-page-size=16384 \
    -Wl,--allow-shlib-undefined -I "$inc" "$native/jxl-reconstruct.c" \
    "$libraries/libjxl.so" "$libraries/libjxl_cms.so" -o "$libraries/libconvert_jxl_original.so"
"$tools/llvm-strip" --strip-unneeded "$libraries/libconvert_jxl_original.so"
