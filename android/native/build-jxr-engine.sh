#!/usr/bin/env bash
set -euo pipefail
ndk="$(realpath "$1")"
work="$(realpath -m "$2")"
shift 2
version=1.4.9
archive="$work/sources/jxrlib-$version.tar.xz"
digest=4799b1904c462f02af75571674af4feaeedadfc687d48280ca942a35c02d93dc
mkdir -p "$work"/{sources,notices}
if [[ ! -f "$archive" ]]; then
    curl -fsSL --retry 3 --proto '=https' --proto-redir '=https' \
        "https://deb.debian.org/debian/pool/main/j/jxrlib/jxrlib_$version.orig.tar.xz" -o "$archive.tmp"
    printf '%s  %s\n' "$digest" "$archive.tmp" | sha256sum -c -
    mv "$archive.tmp" "$archive"
fi
printf '%s  %s\n' "$digest" "$archive" | sha256sum -c -
stage="$(mktemp -d "$work/jxr.XXXXXXXX")"
trap 'rm -rf -- "$stage"' EXIT
tar -xf "$archive" --strip-components=1 -C "$stage"
cp "$stage/LICENSE" "$work/notices/jxrlib-LICENSE"
python3 - "$stage" <<'PY'
from pathlib import Path
import sys
root = Path(sys.argv[1])
app = root / "jxrencoderdecoder/JxrDecApp.c"
text = app.read_text()
anchor = "    Call(pCodecFactory->CreateDecoderFromFile(args.szInputFile, &pDecoder));"
if text.count(anchor) != 1:
    raise ValueError("Unexpected jxrlib decoder")
app.write_text('#include "memory_lim.h"\n' + text.replace(anchor, '''
    alloc_set_lim(128U * 1024U * 1024U);
''' + anchor + '''
    {
        I32 width, height;
        Call(pDecoder->GetSize(pDecoder, &width, &height));
        FailIf(width < 1 || height < 1 || width > 8192 || height > 8192 ||
                width * height > 16 * 1024 * 1024, WMP_errInvalidParameter);
    }'''))
PY
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
mkdir -p "$stage/tool-bin"
ln -s "$tools/llvm-ar" "$stage/tool-bin/ar"
ln -s "$tools/llvm-ranlib" "$stage/tool-bin/ranlib"
for abi in "$@"; do
    case "$abi" in
        armeabi-v7a) target=armv7a-linux-androideabi ;;
        arm64-v8a) target=aarch64-linux-android ;;
        x86_64) target=x86_64-linux-android ;;
        *) exit 2 ;;
    esac
    out="$stage/$abi"
    PATH="$stage/tool-bin:$PATH" make -C "$stage" -j "${JOBS:-$(nproc)}" \
        CC="$tools/${target}28-clang -fPIE -Wl,-z,max-page-size=16384" DIR_BUILD="$out" "$out/JxrDecApp"
    mkdir -p "$work/lib/$abi"
    "$tools/llvm-strip" --strip-unneeded -o "$work/lib/$abi/libconvert_jxr.so.tmp" "$out/JxrDecApp"
    mv "$work/lib/$abi/libconvert_jxr.so.tmp" "$work/lib/$abi/libconvert_jxr.so"
done
