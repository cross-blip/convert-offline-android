from pathlib import Path
import zipfile, sys, shutil
from webview_routes import PATCHED_FILES, adapt
build, engine, source, license = map(Path,sys.argv[1:])
wrapper=Path(__file__).resolve().parent
shutil.copyfile(build/'base.apk',build/'raw.apk')
missing = PATCHED_FILES - {p.relative_to(engine).as_posix() for p in engine.rglob('*.js')}
if missing:
    raise ValueError(f"Pinned Android engine hooks are missing: {sorted(missing)}")
with zipfile.ZipFile(build/'raw.apk','a',compression=zipfile.ZIP_DEFLATED,compresslevel=5) as apk:
    apk.write(build/'dex/classes.dex','classes.dex')
    apk.write(source,'assets/source/upstream-source.tar.gz')
    apk.write(license,'assets/source/LICENSE')
    for path in sorted(engine.rglob('*')):
        if not path.is_file():
            continue
        relative = path.relative_to(engine).as_posix()
        name = 'assets/convert/' + relative
        if relative in PATCHED_FILES:
            apk.writestr(name, adapt(relative, path.read_text(encoding='utf-8')).encode('utf-8'))
        else:
            apk.write(path, name)
    for path in sorted((wrapper/'web').glob('*')):
        if path.is_file(): apk.write(path,'assets/android/'+path.name)
    for path in sorted(wrapper.rglob('*')):
        if path.is_file() and not any(part in {'node_modules','.git','__pycache__'} for part in path.parts):
            apk.write(path,'assets/source/android/'+path.relative_to(wrapper).as_posix())
