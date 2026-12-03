#!/usr/bin/env bash
set -euo pipefail

ndk="$(realpath "${1:?Android NDK root required}")"
work="$(realpath -m "${2:?Build directory required}")"
shift 2
abis=("$@")
if [ "${#abis[@]}" -eq 0 ]; then abis=(arm64-v8a x86_64); fi
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
jobs="${JOBS:-$(nproc)}"
version=1.28.6
name="mupdf-$version"
mkdir -p "$work/sources" "$work/lib"
archive="$work/sources/$name.tar.gz"
digest=dc85000640a45d90ca9b77b061f6ca67cce0c4d4fbecf8819647baf573eef101

if [ ! -f "$archive" ]; then
    curl --fail --silent --show-error --location --retry 3 --proto '=https' --proto-redir '=https' \
        "https://github.com/ArtifexSoftware/mupdf-downloads/releases/download/$version/$name-source.tar.gz" \
        -o "$archive.tmp"
    printf '%s  %s\n' "$digest" "$archive.tmp" | sha256sum --check
    mv "$archive.tmp" "$archive"
fi
printf '%s  %s\n' "$digest" "$archive" | sha256sum --check
source="$work/$name"
if [ ! -d "$source" ]; then
    staging="$(mktemp -d "$work/$name.XXXXXXXX")"
    tar -xf "$archive" -C "$staging" --strip-components=1
    mv "$staging" "$source"
fi

for abi in "${abis[@]}"; do
    case "$abi" in
        armeabi-v7a) triple=armv7a-linux-androideabi; emulation=armelf_linux_eabi ;;
        arm64-v8a) triple=aarch64-linux-android; emulation=aarch64linux ;;
        x86_64) triple=x86_64-linux-android; emulation=elf_x86_64 ;;
        *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
    esac
    compiler="$tools/${triple}28"
    out="$work/document/$abi"
    mkdir -p "$out" "$work/lib/$abi"
    make -C "$source" -j "$jobs" "$out/mutool" OUT="$out" OS=Linux build=release \
        CC="$compiler-clang" CXX="$compiler-clang++" AR="$tools/llvm-ar" RANLIB="$tools/llvm-ranlib" \
        LD="$tools/ld.lld -m $emulation" \
        HAVE_GLUT=no HAVE_X11=no HAVE_CURL=no HAVE_LIBCRYPTO=no USE_SYSTEM_LIBS=no PTHREAD_LIBS=-lc \
        XCFLAGS=-fPIE XLIBS=-llog XLDFLAGS="-pie -Wl,-z,max-page-size=16384"
    "$tools/llvm-strip" --strip-unneeded -o "$work/lib/$abi/libconvert_mupdf.so.tmp" "$out/mutool"
    mv "$work/lib/$abi/libconvert_mupdf.so.tmp" "$work/lib/$abi/libconvert_mupdf.so"
done
