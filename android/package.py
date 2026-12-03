from pathlib import Path
import zipfile, sys, shutil
build, engine, source, license = map(Path,sys.argv[1:])
wrapper=Path(__file__).resolve().parent
shutil.copyfile(build/'base.apk',build/'raw.apk')
with zipfile.ZipFile(build/'raw.apk','a',compression=zipfile.ZIP_DEFLATED,compresslevel=5) as apk:
    apk.write(build/'dex/classes.dex','classes.dex')
    apk.write(source,'assets/source/upstream-source.tar.gz')
    apk.write(license,'assets/source/LICENSE')
    for path in sorted(engine.rglob('*')):
        if path.is_file(): apk.write(path,'assets/convert/'+path.relative_to(engine).as_posix())
    for path in sorted((wrapper/'web').glob('*')):
        if path.is_file(): apk.write(path,'assets/android/'+path.name)
    for path in sorted(wrapper.rglob('*')):
        if path.is_file() and not any(part in {'node_modules','.git','__pycache__'} for part in path.parts):
            apk.write(path,'assets/source/android/'+path.relative_to(wrapper).as_posix())
