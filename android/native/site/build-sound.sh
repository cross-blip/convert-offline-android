#!/usr/bin/env bash
set -euo pipefail
native="$(realpath "$(dirname "$0")")"
work="$(realpath "${1:?Package cache}")";engine="$(realpath "${2:?Engine directory}")"
: "${ANDROID_NDK:?Set the Android NDK path}"
for abi in "${@:3}"; do
    case "$abi" in armeabi-v7a) arch=arm;; arm64-v8a) arch=aarch64;; x86_64) arch=x86_64;; *) exit 2;; esac
    prefix=data/data/com.termux/files/usr/include
    tools="$ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
    triple="$arch-linux-android"
    if [[ "$abi" == armeabi-v7a ]]; then triple=armv7a-linux-androideabi; fi
    "$tools/${triple}28-clang" -Os -g0 -fPIE -pie -Wl,-z,max-page-size=16384,-rpath,'$ORIGIN' -Wl,--allow-shlib-undefined \
        -I"$work/$arch/fluidsynth/$prefix" -I"$work/$arch/libopenmpt/$prefix" "$native/sound.c" \
        -L"$engine/lib/$abi" -lfluidsynth -lopenmpt -o "$engine/lib/$abi/libconvert_sound.so"
done
