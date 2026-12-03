"""Collect licensing notices next to the Android libraries even for compact builds."""
import shutil
import sys
from pathlib import Path

work = Path(sys.argv[1]).resolve()
notices = work / "notices"
notices.mkdir(exist_ok=True)
build = next((abi for abi in ("arm64-v8a", "x86_64", "armeabi-v7a") if (work / abi / "ffmpeg").is_dir()))
components = {
    "FFmpeg": (f"{build}/ffmpeg", ["LICENSE.md", "COPYING.GPLv3", "COPYING.LGPLv2.1"]),
    "x264": (f"{build}/x264", ["COPYING"]), "x265": (f"{build}/x265", ["COPYING"]),
    "opus": (f"{build}/opus", ["COPYING"]), "LAME": (f"{build}/lame", ["LICENSE", "COPYING"]),
    "libvpx": (f"{build}/libvpx", ["LICENSE", "PATENTS"]),
    "MuPDF": ("mupdf-1.28.6", ["COPYING"]),
    "libjpeg": ("mupdf-1.28.6/thirdparty/libjpeg", ["README"]),
    "ImageMagick": ("image/imagemagick-7.1.2-12", ["LICENSE"]),
    "libpng": ("image/libpng-1.6.50", ["LICENSE"]),
    "libarchive": ("archive/libarchive-3.8.7", ["COPYING"]),
    "bzip2": ("archive/bzip2-1.0.8", ["LICENSE"]),
    "xz": ("archive/xz-5.8.1", ["COPYING", "COPYING.0BSD", "COPYING.LGPLv2.1"]),
    "Assimp": ("assimp-6.0.2", ["LICENSE"]),
}
for name, (folder, files) in components.items():
    for filename in files:
        shutil.copyfile(work / folder / filename, notices / f"{name}-{filename}")
