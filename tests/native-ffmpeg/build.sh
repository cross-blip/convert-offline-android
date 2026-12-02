#!/usr/bin/env bash
set -euo pipefail
ndk=${1:?Android NDK root required}
work=${2:?build directory required}
triple=${3:-x86_64-linux-android}
case "$triple" in
  x86_64-linux-android) arch=x86_64; abi=x86_64 ;;
  aarch64-linux-android) arch=aarch64; abi=arm64-v8a ;;
  *) exit 2 ;;
esac
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
compiler="$tools/${triple}28"
mkdir -p "$work"
cd "$work"
work=$PWD
fetch() {
  local url=$1 expected=$2 file=$3
  curl --fail --silent --show-error --location --retry 3 "$url" -o "$file"
  printf '%s  %s\n' "$expected" "$file" | sha256sum --check
}
fetch https://bitbucket.org/multicoreware/x265_git/downloads/x265_4.2.tar.gz 40b1ea0453e0309f0eba934e0ddf533f8f6295966679e8894e8f1c1c8d5e1210 x265.tar.gz
fetch https://codeload.github.com/FFmpeg/FFmpeg/tar.gz/refs/tags/n9.0.2 6e374ed621e48faa40639307dff48ba6fe574a509977956d2cce9669b7cc27e9 ffmpeg.tar.gz
mkdir x265 ffmpeg
tar -xf x265.tar.gz -C x265 --strip-components=1
tar -xf ffmpeg.tar.gz -C ffmpeg --strip-components=1
sha256sum x265/COPYING ffmpeg/LICENSE.md ffmpeg/COPYING.GPLv2 ffmpeg/COPYING.GPLv3 ffmpeg/COPYING.LGPLv2.1 ffmpeg/COPYING.LGPLv3
cmake -S x265/source -B x265-build -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON \
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5 -DCMAKE_INSTALL_PREFIX="$work/prefix" \
  -DENABLE_SHARED=OFF -DENABLE_CLI=OFF -DENABLE_ASSEMBLY=OFF -DENABLE_LIBNUMA=OFF
cmake --build x265-build --parallel "$(nproc)"
cmake --install x265-build
cd ffmpeg
export PKG_CONFIG_LIBDIR="$work/prefix/lib/pkgconfig"
# x265 prefixes Clang's already complete -l:libunwind.a token with a second -l.
# The NDK clang++ link driver supplies libc++/libunwind itself in static C++ mode.
sed -i -e 's/ -l-l:libunwind\.a / /g' -e 's/ -l-l:libunwind\.a$//' -e 's/ -lc++ / /g' "$PKG_CONFIG_LIBDIR/x265.pc"
pkg-config --modversion x265
pkg-config --static --libs x265
printf 'FFmpeg native proof ABI=%s Android API=28\n' "$abi"
"${compiler}-clang" --version
if ! ./configure --target-os=android --arch="$arch" --enable-cross-compile \
  --cc="${compiler}-clang" --cxx="${compiler}-clang++" --ld="${compiler}-clang++" \
  --ar="$tools/llvm-ar" --ranlib="$tools/llvm-ranlib" --nm="$tools/llvm-nm" --strip="$tools/llvm-strip" \
  --disable-everything --disable-autodetect --disable-doc --disable-ffprobe --disable-ffplay \
  --disable-asm --enable-pic --enable-pthreads --enable-gpl --enable-version3 --enable-libx265 \
  --pkg-config-flags=--static --extra-ldflags=-static-libstdc++ \
  --enable-protocol=file --enable-demuxer=rawvideo,hevc,wav --enable-muxer=hevc,rawvideo,aiff \
  --enable-parser=hevc --enable-decoder=hevc,rawvideo,pcm_s16le \
  --enable-encoder=libx265,rawvideo,pcm_s16be; then
  tail -120 ffbuild/config.log
  exit 1
fi
grep -E '^#define (HAVE_PTHREADS|CONFIG_LIBX265_ENCODER|CONFIG_HEVC_DECODER) 1$' config.h config_components.h
make -j "$(nproc)" ffmpeg
"$tools/llvm-strip" --strip-unneeded ffmpeg
"$tools/llvm-readelf" -h -d ffmpeg | grep -E 'Machine|Type:|NEEDED'
stat -c 'Native CLI: %s bytes' ffmpeg
sha256sum ffmpeg
