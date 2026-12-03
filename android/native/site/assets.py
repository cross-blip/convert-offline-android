"""Package the published converter's fonts, compiler headers and SDKs as offline assets."""
import argparse
from pathlib import Path, PurePosixPath
import shutil
import tarfile
import zipfile

parser=argparse.ArgumentParser()
parser.add_argument("site", type=Path)
parser.add_argument("engine", type=Path)
args=parser.parse_args()
source=args.site/"assets"
dst=args.engine/"site-assets"
dst.mkdir(exist_ok=True,parents=True)
for mask in ["stub-*.elf","stub-*.exe","bravura-*.woff2","academico-*.woff2","scaffolding-*.js","addons-*.js"]:
    for file in source.glob(mask):shutil.copyfile(file,dst/file.name)
shutil.copyfile(next(source.glob("TimGM6mb-*.sf2")),dst/"TimGM6mb.sf2")
# The native score renderer uses uncompressed outlines in addition to the original WOFF2 font.
from fontTools.ttLib import TTFont
for family in ("Bravura","Academico"):
    out=dst/("font-"+family+".ttf")
    if not out.is_file():
        with TTFont(next(source.glob(family.lower()+"-*.woff2"))) as font:
            font.flavor=None
            font.save(out)
for archive in sorted(source.glob("*.tar-*.gz")):
    target=archive.name.split(".tar-")[0]
    out=dst/("sdk-"+target+".zip")
    if out.is_file() and out.stat().st_mtime >= archive.stat().st_mtime:continue
    tmp=out.with_suffix(".part")
    with tarfile.open(archive,"r|gz") as tar,zipfile.ZipFile(tmp,"w",zipfile.ZIP_DEFLATED,compresslevel=5) as bundle:
        for entry in tar:
            name=PurePosixPath(entry.name)
            if name.is_absolute() or ".." in name.parts:raise ValueError(name)
            if not entry.isfile():continue
            if target=="resources":name=PurePosixPath("resource")/name
            with tar.extractfile(entry) as src, bundle.open(str(name),"w") as dest:shutil.copyfileobj(src,dest)
    tmp.replace(out)
