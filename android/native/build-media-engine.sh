#!/usr/bin/env bash
set -euo pipefail

ndk="$(realpath "${1:?Android NDK root required}")"
work="$(realpath -m "${2:?Build directory required}")"
shift 2
abis=("$@")
if [ "${#abis[@]}" -eq 0 ]; then abis=(arm64-v8a x86_64); fi
native="$(realpath "$(dirname "$0")")"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
jobs="${JOBS:-$(nproc)}"
mkdir -p "$work/sources" "$work/lib"

fetch() {
    local name=$1 expected=$2 url=$3
    local file="$work/sources/$name.tar.gz"
    if [ ! -f "$file" ]; then
        curl --fail --silent --show-error --location --retry 3 --proto '=https' \
            --proto-redir '=https' "$url" -o "$file.tmp"
        mv "$file.tmp" "$file"
    fi
    printf '%s  %s\n' "$expected" "$file" | sha256sum --check
}
fetch ffmpeg 6e374ed621e48faa40639307dff48ba6fe574a509977956d2cce9669b7cc27e9 \
    https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/refs/tags/n9.0.2
fetch x264 d053c9d86988d6bc78237ca5205865c5ddf99c98ef4cd9927eec8f6d388f6dd9 \
    https://codeload.github.com/mirror/x264/tar.gz/31e19f92f00c7003fa115047ce50978bc98c3a0d
fetch x265 40b1ea0453e0309f0eba934e0ddf533f8f6295966679e8894e8f1c1c8d5e1210 \
    https://bitbucket.org/multicoreware/x265_git/downloads/x265_4.2.tar.gz
fetch libvpx e5c2c9d881b62094384757892929634cce8e59c81dffe420a49bfbc818eb6aba \
    https://codeload.github.com/webmproject/libvpx/tar.gz/16fc99a350efdcf12e795e89cf237118c424e3af
fetch lame ddfe36cab873794038ae2c1210557ad34857a4b6bdc515785d1da9e175b1da1e \
    https://deb.debian.org/debian/pool/main/l/lame/lame_3.100.orig.tar.gz
fetch opus 65c1d2f78b9f2fb20082c38cbe47c951ad5839345876e46941612ee87f9a7ce1 \
    https://downloads.xiph.org/releases/opus/opus-1.5.2.tar.gz

build_abi() (
    local abi=$1 arch triple
    case "$abi" in
        armeabi-v7a) arch=arm; triple=armv7a-linux-androideabi ;;
        arm64-v8a) arch=aarch64; triple=aarch64-linux-android ;;
        x86_64) arch=x86_64; triple=x86_64-linux-android ;;
        *) echo "Unsupported ABI: $abi" >&2; exit 2 ;;
    esac
    local build="$work/$abi"
    local prefix="$build/prefix"
    mkdir -p "$build" "$work/lib/$abi"
    cd "$build"
    for name in ffmpeg x264 x265 libvpx lame opus; do
        if [ ! -d "$name" ]; then
            local extracted
            extracted="$(mktemp -d "$name.XXXXXXXX")"
            tar -xf "$work/sources/$name.tar.gz" -C "$extracted" --strip-components=1
            mv "$extracted" "$name"
        fi
    done
    export CC="$tools/${triple}28-clang" CXX="$tools/${triple}28-clang++"
    export AR="$tools/llvm-ar" RANLIB="$tools/llvm-ranlib" NM="$tools/llvm-nm" STRIP="$tools/llvm-strip"
    export CFLAGS="-O2 -fPIC"
    export PKG_CONFIG_LIBDIR="$prefix/lib/pkgconfig"
    unset PKG_CONFIG_PATH

    if [ ! -f "$prefix/lib/libx264.a" ]; then (
        cd x264
        ./configure --host="$triple" --prefix="$prefix" --enable-static --enable-pic \
            --disable-asm --disable-cli --disable-opencl
        make -j "$jobs" && make install
    ); fi

    if [ ! -f "$prefix/lib/libx265.a" ]; then
        cmake -S x265/source -B x265-build -G Ninja \
            -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
            -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
            -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
            -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_INSTALL_PREFIX="$prefix" \
            -DENABLE_SHARED=OFF -DENABLE_CLI=OFF -DENABLE_ASSEMBLY=OFF -DENABLE_LIBNUMA=OFF
        cmake --build x265-build --parallel "$jobs"
        cmake --install x265-build
    fi
    # Clang++ supplies the NDK C++ runtime and unwinder for the final static library link.
    sed -i -E 's/ -l-l:libunwind\.a( |$)/ /g; s/ -lc\+\+( |$)/ /g' "$PKG_CONFIG_LIBDIR/x265.pc"

    if [ ! -f "$prefix/lib/libvpx.a" ]; then (
        cd libvpx
        # Android's pthread implementation is part of bionic libc.
        sed -i -e 's/check_lib -lpthread/check_lib -lc/g' -e 's/add_extralibs -lpthread/add_extralibs -lc/g' \
            configure build/make/configure.sh
        ./configure --target=generic-gnu --prefix="$prefix" --enable-pic \
            --disable-vp8 --disable-vp9-decoder --disable-examples --disable-tools \
            --disable-docs --disable-unit-tests --disable-shared --disable-runtime-cpu-detect
        make -j "$jobs" && make install
    ); fi

    if [ ! -f "$prefix/lib/libmp3lame.a" ]; then (
        cd lame
        ./configure --host="$triple" --prefix="$prefix" --disable-shared \
            --enable-static --disable-frontend --disable-decoder --disable-gtktest
        make -j "$jobs" && make install
    ); fi

    if [ ! -f "$prefix/lib/libopus.a" ]; then (
        cd opus
        ./configure --host="$triple" --prefix="$prefix" --disable-shared \
            --enable-static --disable-extra-programs --disable-doc
        make -j "$jobs" && make install
    ); fi

    PATH="$PATH" python3 "$native/site/media_deps.py" "$work" "$prefix" "$arch" "$abi"
    cd ffmpeg
    # Keep FFmpeg version detection independent of the enclosing Git checkout.
    cp RELEASE VERSION
    unset CFLAGS
    if ! ./configure --target-os=android --arch="$arch" --enable-cross-compile \
        --cc="$CC" --cxx="$CXX" --ld="$CXX" --ar="$AR" --ranlib="$RANLIB" --nm="$NM" --strip="$STRIP" \
        --disable-everything --disable-debug --disable-autodetect --disable-doc --disable-ffprobe --disable-ffplay \
        --disable-network --disable-asm --enable-pic --enable-pthreads --enable-gpl --enable-version3 \
        --enable-libx264 --enable-libx265 --enable-libvpx --enable-libmp3lame --enable-libopus --enable-zlib \
        --enable-libaom --enable-libdav1d --enable-libwebp --enable-libtheora --enable-libvorbis --enable-libspeex \
        --enable-libopencore-amrnb --enable-libopencore-amrwb --enable-libvo-amrwbenc \
        --pkg-config-flags=--static --extra-cflags="-I$prefix/include" \
        --extra-ldflags="-L$prefix/lib -Wl,-rpath-link,$work/lib/$abi -static-libstdc++ -Wl,-z,max-page-size=16384" \
        --enable-protocol=file,pipe,data --enable-demuxers \
        --enable-decoders --enable-encoders --enable-parsers --enable-muxers \
        --enable-bsf=aac_adtstoasc,av1_frame_merge,extract_extradata,h264_mp4toannexb,hevc_mp4toannexb,vp9_superframe \
        --enable-indev=lavfi --enable-filters; then
        tail -100 ffbuild/config.log
        exit 1
    fi
    rm -f ffmpeg ffmpeg_g
    make -j "$jobs" ffmpeg
    "$STRIP" --strip-unneeded -o "$work/lib/$abi/libconvert_ffmpeg.so.tmp" ffmpeg
    mv "$work/lib/$abi/libconvert_ffmpeg.so.tmp" "$work/lib/$abi/libconvert_ffmpeg.so"
)

for abi in "${abis[@]}"; do build_abi "$abi"; done
