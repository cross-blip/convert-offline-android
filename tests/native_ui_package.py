"""Use a verified Native 0.15 engine in a separate UI preview. No release signing."""
from pathlib import Path
import shutil
import sys
import zipfile

root = Path(__file__).resolve().parents[1]
work = Path(sys.argv[1])
abi = sys.argv[2]
apk = work / f"{abi}.apk"
shutil.copyfile(work / "base.apk", apk)
with zipfile.ZipFile(work / f"engine-{abi}.apk") as source, zipfile.ZipFile(
        apk, "a", compression=zipfile.ZIP_DEFLATED, compresslevel=1) as target:
    target.write(work / "classes.dex", "classes.dex")
    for entry in source.infolist():
        name = entry.filename
        if name.startswith(("assets/", f"lib/{abi}/")) and not name.startswith("assets/source/android/"):
            with source.open(entry) as src, target.open(entry, "w") as dest:
                shutil.copyfileobj(src, dest, 1024**2)
    for path in [root / "android/java/OutputFile.java", root / "android/java/OciLayer.java",
                 *sorted((root / "android/native").rglob("*")), *sorted((root / "android/res").rglob("*"))]:
        if path.is_file():
            target.write(path, f"assets/source/{path.relative_to(root)}")
    assert f"lib/{abi}/libconvert_ffmpeg.so" in target.namelist()
    assert "assets/site/sdk-resources.zip" in target.namelist()
