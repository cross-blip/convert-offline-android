#!/usr/bin/env bash
set -euo pipefail
ndk="$(realpath "${1:?NDK required}")"
work="$(realpath -m "${2:?Build directory required}")"
shift 2
abis=("$@")
if [ "${#abis[@]}" = 0 ]; then abis=(arm64-v8a x86_64); fi
bin="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p "$work/sources" "$work/image"
fetch_source() {
    local name="$1" url="$2" digest="$3"
    local file="$work/sources/$name.tar.gz"
    if [ ! -f "$file" ]; then
        curl --fail --location --silent --show-error --retry 3 "$url" -o "$file.tmp"
        printf '%s  %s\n' "$digest" "$file.tmp" | sha256sum --check
        mv "$file.tmp" "$file"
    fi
    printf '%s  %s\n' "$digest" "$file" | sha256sum --check
    if [ ! -d "$work/image/$name" ]; then
        local dir
        dir="$(mktemp -d "$work/image/src.XXXXXXXX")"
        tar xf "$file" -C "$dir" --strip-components=1
        mv "$dir" "$work/image/$name"
    fi
}
fetch_source imagemagick-7.1.2-12 https://codeload.github.com/ImageMagick/ImageMagick/tar.gz/refs/tags/7.1.2-12 521fa7a8c0f664a3f5cf7437cbcc219f12bd6d5fe0c1fb014f212fa145076e60
fetch_source libpng-1.6.50 https://codeload.github.com/pnggroup/libpng/tar.gz/refs/tags/v1.6.50 71158e53cfdf2877bc99bcab33641d78df3f48e6e0daad030afe9cb8c031aa46
jobs="${JOBS:-$(nproc)}"
for abi in "${abis[@]}"; do (
    case "$abi" in
        armeabi-v7a) triple=armv7a-linux-androideabi ;;
        arm64-v8a) triple=aarch64-linux-android ;;
        x86_64) triple=x86_64-linux-android ;;
        *) exit 2 ;;
    esac
    build="$work/image/$abi"
    prefix="$build/prefix"
    export CC="$bin/${triple}28-clang" CXX="$bin/${triple}28-clang++" AR="$bin/llvm-ar" RANLIB="$bin/llvm-ranlib"
    export CFLAGS="-O2 -fPIC" CPPFLAGS="-I$prefix/include" LDFLAGS="-L$prefix/lib -Wl,-z,max-page-size=16384"
    export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig" PKG_CONFIG_PATH=""
    mkdir -p "$build"/{png,jpeg,magick} "$prefix" "$work/lib/$abi"
    mkdir -p "$prefix/lib/pkgconfig"
    cat > "$prefix/lib/pkgconfig/zlib.pc" <<'PC'
Name: zlib
Description: Android NDK system libz
Version: 1.2.11
Libs: -lz
PC
    cd "$build/png"
    if [ ! -f "$prefix/lib/libpng.a" ]; then
        "$work/image/libpng-1.6.50/configure" --host="$triple" --prefix="$prefix" --disable-shared --enable-static
        make -j "$jobs" install
    fi
    cd "$build/jpeg"
    if [ ! -f "$prefix/lib/libjpeg.a" ]; then
        # MuPDF's pinned source archive includes IJG libjpeg.
        "$work/mupdf-1.28.6/thirdparty/libjpeg/configure" --host="$triple" --prefix="$prefix" --disable-shared --enable-static
        make -j "$jobs" install
    fi
    cd "$build/magick"
    if [ ! -f Makefile ]; then
        "$work/image/imagemagick-7.1.2-12/configure" --host="$triple" --prefix="$prefix" \
            --disable-shared --enable-static --with-modules=no --disable-openmp --disable-docs --disable-hdri \
            --with-quantum-depth=16 --without-magick-plus-plus --without-perl --without-x --without-djvu \
            --without-raw --without-freetype --without-fontconfig --without-heic --without-openjp2 \
            --without-webp --without-tiff --without-xml --without-lcms --without-openexr --without-lzma \
            --without-bzlib --without-zstd --with-png --with-jpeg --with-zlib
    fi
    rm -f utilities/magick
    make -j "$jobs" CXXLD="$CXX -static-libstdc++" utilities/magick
    "$bin/llvm-strip" -o "$work/lib/$abi/libconvert_magick.so.tmp" utilities/magick
    mv "$work/lib/$abi/libconvert_magick.so.tmp" "$work/lib/$abi/libconvert_magick.so"
); done
