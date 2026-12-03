#!/usr/bin/env bash
set -euo pipefail
ndk="$(realpath "${1:?NDK required}")"
work="$(realpath -m "${2:?Engine directory required}")"
native="$(realpath "$(dirname "$0")")"
shift 2
abis=("$@")
if [ "${#abis[@]}" = 0 ]; then abis=(arm64-v8a x86_64); fi
src="$work/assimp-6.0.2"
tarball="$work/sources/assimp-6.0.2.tar.gz"
digest=d1822d9a19c9205d6e8bc533bf897174ddb360ce504680f294170cc1d6319751
mkdir -p "$work"/{sources,lib,notices}
if [ ! -f "$tarball" ]; then
    curl -fsSL --retry 3 https://codeload.github.com/assimp/assimp/tar.gz/refs/tags/v6.0.2 -o "$tarball.tmp"
    printf '%s  %s\n' "$digest" "$tarball.tmp" | sha256sum --check
    mv "$tarball.tmp" "$tarball"
fi
printf '%s  %s\n' "$digest" "$tarball" | sha256sum --check
if [ ! -d "$src" ]; then
    dir="$(mktemp -d "$work/model.XXXXXXXX")"
    tar xf "$tarball" -C "$dir" --strip-components=1 --exclude='*/test' --exclude='*/doc'
    mv "$dir" "$src"
fi
cp "$src/LICENSE" "$work/notices/assimp-LICENSE"
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
for abi in "${abis[@]}"; do
    case "$abi" in
        armeabi-v7a) triple=armv7a-linux-androideabi ;;
        arm64-v8a) triple=aarch64-linux-android ;;
        x86_64) triple=x86_64-linux-android ;;
        *) exit 2 ;;
    esac
    out="$work/model/$abi"
    types=()
    for name in OBJ PLY STL GLTF FBX COLLADA 3MF; do types+=("-DASSIMP_BUILD_${name}_IMPORTER=ON"); done
    for name in OBJ PLY STL GLTF; do types+=("-DASSIMP_BUILD_${name}_EXPORTER=ON"); done
    cmake -S "$src" -B "$out" -G Ninja -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_STL=c++_static -DANDROID_PLATFORM=android-28 -DCMAKE_BUILD_TYPE=Release \
        -DBUILD_SHARED_LIBS=OFF -DASSIMP_BUILD_TESTS=OFF -DASSIMP_BUILD_ASSIMP_TOOLS=OFF \
        -DASSIMP_BUILD_ZLIB=OFF -DASSIMP_BUILD_ALL_IMPORTERS_BY_DEFAULT=OFF -DASSIMP_BUILD_ALL_EXPORTERS_BY_DEFAULT=OFF \
        -DASSIMP_WARNINGS_AS_ERRORS=OFF "${types[@]}"
    cmake --build "$out" --target assimp --parallel "${JOBS:-$(nproc)}"
    mkdir -p "$work/lib/$abi"
    "$bin/${triple}28-clang++" -std=c++17 -O2 -static-libstdc++ -Wl,-z,max-page-size=16384 \
        -I"$src/include" -I"$out/include" "$native/model.cpp" "$out/lib/libassimp.a" -lz -lm -llog -o "$work/lib/$abi/libconvert_model.so.tmp"
    "$bin/llvm-strip" --strip-unneeded "$work/lib/$abi/libconvert_model.so.tmp"
    mv "$work/lib/$abi/libconvert_model.so.tmp" "$work/lib/$abi/libconvert_model.so"
done
