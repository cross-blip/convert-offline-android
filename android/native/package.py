"""Package the native executables and the source matching this build."""
import os
import shutil
import sys
import zipfile
from pathlib import Path

from windows_sdk import compact_windows_sdks

work, engine = (Path(arg) for arg in sys.argv[1:])
root = Path(__file__).resolve().parents[2]
android = root / "android"
archives = ("ffmpeg", "lame", "libvpx", "mupdf-1.28.6", "imagemagick-7.1.2-12", "libpng-1.6.50", "xz-5.8.1", "bzip2-1.0.8", "assimp-6.0.2", "opus", "x264", "x265")
libraries = sorted((engine / "lib").glob("*/libconvert_ffmpeg.so"))
if not libraries:
    raise SystemExit("Build at least one Android FFmpeg ABI first")

shutil.copyfile(work / "base.apk", work / "raw.apk")
with (
    zipfile.ZipFile(work / "dex.zip") as dex,
    zipfile.ZipFile(work / "raw.apk", "a", compression=zipfile.ZIP_DEFLATED) as apk,
):
    apk.writestr("classes.dex", dex.read("classes.dex"))
    for ffmpeg in libraries:
        abi = ffmpeg.parent.name
        if abi not in ("armeabi-v7a", "arm64-v8a", "x86_64"):
            raise SystemExit(f"Unexpected ABI: {abi}")
        expected = {"libhermesvmlean.so", "libsass_snapshot.so"}
        for tool in ("ffmpeg", "mupdf", "magick", "imagefull", "archive", "pandoc", "typst", "model", "site", "sound", "flo",
                     "clang", "link", "gojs", "wasi", "wasm2wat", "wat2wasm", "sevenzip", "speech", "woffenc", "woffdec", "dartsass", "jxr", "zstd", "jxl_original"):
            expected.add(f"libconvert_{tool}.so")
        files = sorted(ffmpeg.parent.glob("lib*.so"))
        missing = expected - {f.name for f in files}
        if missing:raise SystemExit(f"Missing native tools for {abi}: {sorted(missing)}")
        machine = {"armeabi-v7a": (1, 40), "arm64-v8a": (2, 183), "x86_64": (2, 62)}[abi]
        for library in files:
            with library.open("rb") as binary:
                header = binary.read(20)
            if (header[:4] != b"\x7fELF" or header[5] != 1 or
                    (header[4], int.from_bytes(header[18:20], "little")) != machine):
                raise ValueError(f"{library.name} does not match {abi}")
            if library.name not in {"libconvert_sass.so", "libsass.so"}:
                apk.write(library, f"lib/{abi}/{library.name}")
    assets=engine / "site-assets"
    if not (assets/"sdk-resources.zip").is_file():raise SystemExit("Missing offline site assets")
    compact = compact_windows_sdks(assets, work / "windows-sdk-assets")
    packaged = {data.name: data for data in assets.iterdir()
                if data.is_file() and data.suffix not in {".tmp", ".part"}}
    packaged.update(compact)
    for name, data in sorted(packaged.items()):
        apk.write(data, f"assets/site/{name}",
                  compress_type=zipfile.ZIP_STORED if data.suffix == ".zip" else zipfile.ZIP_DEFLATED)
    for notice in sorted((engine / "notices").glob("*")):
        apk.write(notice, f"assets/licenses/{notice.name}")
    if os.environ.get("INCLUDE_ENGINE_SOURCES", "1") == "1":
        source = engine / "sources/jxrlib-1.4.9.tar.xz"
        apk.write(source, f"assets/source/engines/{source.name}", compress_type=zipfile.ZIP_STORED)
        source = engine / "sources/libarchive-3.8.7.tar.xz"
        apk.write(source, f"assets/source/engines/{source.name}", compress_type=zipfile.ZIP_STORED)
        for name in archives:
            source = engine / "sources" / f"{name}.tar.gz"
            apk.write(source, f"assets/source/engines/{source.name}", compress_type=zipfile.ZIP_STORED)
    for path in (root / "LICENSE", android / "java/OutputFile.java", android / "java/OciLayer.java"):
        apk.write(path, f"assets/source/{path.relative_to(root)}")
    for folder in (android / "native", android / "res"):
        for path in sorted(folder.rglob("*")):
            if path.is_file() and "__pycache__" not in path.parts:
                apk.write(path, f"assets/source/{path.relative_to(root)}")
