#!/usr/bin/env bash
set -euo pipefail
ndk="$(realpath "${1:?NDK required}")"
work="$(realpath -m "${2:?Build directory required}")"
src="$(realpath "$(dirname "$0")")"
shift 2
abis=("$@")
if [ "${#abis[@]}" = 0 ]; then abis=(arm64-v8a x86_64); fi
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p "$work"/{sources,archive}
unpack() {
    local name="$1" suffix="$2" url="$3" sha="$4" file="$work/sources/$1.$2"
    if [ ! -f "$file" ]; then
        curl -fLsS --retry 3 "$url" -o "$file.tmp"
        printf '%s  %s\n' "$sha" "$file.tmp" | sha256sum --check
        mv "$file.tmp" "$file"
    fi
    printf '%s  %s\n' "$sha" "$file" | sha256sum --check
    if [ ! -d "$work/archive/$name" ]; then
        local dir
        dir="$(mktemp -d "$work/archive/src.XXXXXXXX")"
        tar xf "$file" -C "$dir" --strip-components=1
        mv "$dir" "$work/archive/$name"
    fi
}
unpack libarchive-3.8.7 tar.xz https://github.com/libarchive/libarchive/releases/download/v3.8.7/libarchive-3.8.7.tar.xz d3a8ba457ae25c27c84fd2830a2efdcc5b1d40bf585d4eb0d35f47e99e5d4774
unpack xz-5.8.1 tar.gz https://github.com/tukaani-project/xz/releases/download/v5.8.1/xz-5.8.1.tar.gz 507825b599356c10dca1cd720c9d0d0c9d5400b9de300af00e4d1ea150795543
unpack bzip2-1.0.8 tar.gz https://sourceware.org/pub/bzip2/bzip2-1.0.8.tar.gz ab5a03176ee106d3f0fa90e381da478ddae405918153cca248e682cd0c4a2269
# Android LP64 uses 64-bit off_t without the old 32-bit compatibility shim.
printf '%s\n' '_Static_assert(sizeof(off_t) == 8, "64-bit off_t required");' > "$work/archive/libarchive-3.8.7/libarchive/android_lf.h"
jobs="${JOBS:-$(nproc)}"
for abi in "${abis[@]}"; do (
    case "$abi" in
        armeabi-v7a) triple=armv7a-linux-androideabi ;;
        arm64-v8a) triple=aarch64-linux-android ;;
        x86_64) triple=x86_64-linux-android ;;
        *) exit 2 ;;
    esac
    build="$work/archive/$abi"
    prefix="$build/prefix"
    export CC="$bin/${triple}28-clang" AR="$bin/llvm-ar" RANLIB="$bin/llvm-ranlib"
    export CPPFLAGS="-I$prefix/include" LDFLAGS="-L$prefix/lib -Wl,-z,max-page-size=16384" CFLAGS="-O2 -fPIC"
    if [[ "$abi" == armeabi-v7a ]]; then CPPFLAGS+=" -D_FILE_OFFSET_BITS=64"; fi
    export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig" PKG_CONFIG_PATH=""
    mkdir -p "$build"/{xz,archive} "$prefix"/{lib,include} "$work/lib/$abi"
    if [ ! -f "$prefix/lib/libbz2.a" ]; then
        cp -r "$work/archive/bzip2-1.0.8" "$build/bzip"
        make -C "$build/bzip" -j "$jobs" CC="$CC" AR="$AR" RANLIB="$RANLIB" CFLAGS="$CFLAGS" libbz2.a
        cp "$build/bzip/libbz2.a" "$prefix/lib/"
        cp "$build/bzip/bzlib.h" "$prefix/include/"
    fi
    cd "$build/xz"
    if [ ! -f "$prefix/lib/liblzma.a" ]; then
        "$work/archive/xz-5.8.1/configure" --host="$triple" --prefix="$prefix" --disable-shared --disable-nls --disable-xz --disable-xzdec --disable-lzmadec --disable-lzmainfo --disable-scripts --disable-doc
        make -j "$jobs" install
    fi
    cd "$build/archive"
    if [ ! -f Makefile ]; then
        "$work/archive/libarchive-3.8.7/configure" --host="$triple" --prefix="$prefix" --disable-shared \
            --without-xml2 --without-expat --without-openssl --without-libb2 --without-zstd --without-lz4 --without-iconv
    fi
    make -j "$jobs" libarchive.la
    "$CC" $CPPFLAGS $LDFLAGS -I"$work/archive/libarchive-3.8.7/libarchive" "$src/archive.c" .libs/libarchive.a -llzma -lbz2 -lz -o "$work/lib/$abi/libconvert_archive.so.tmp"
    "$bin/llvm-strip" --strip-unneeded "$work/lib/$abi/libconvert_archive.so.tmp"
    mv "$work/lib/$abi/libconvert_archive.so.tmp" "$work/lib/$abi/libconvert_archive.so"
); done
