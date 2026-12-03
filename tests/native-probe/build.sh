#!/usr/bin/env bash
set -euo pipefail
src="$(realpath "$(dirname "$0")")"
work="$(realpath -m "${1:?Probe build directory required}")"
mkdir -p "$work/classes"
if [[ -n "${ECJ:-}" ]]; then
    java -jar "$ECJ" -nowarn -source 1.8 -target 1.8 -classpath "$ANDROID_JAR" -d "$work/classes" "$src/ParityProbe.java"
else
    javac --release 8 -classpath "$ANDROID_JAR" -d "$work/classes" "$src/ParityProbe.java"
fi
"$BT/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$work/dex.zip" "$work/classes/org/offlineconvert/android/ParityProbe.class"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$src/AndroidManifest.xml" -o "$work/base.apk"
python3 - "$work" <<'PY'
import os, sys, zipfile
from pathlib import Path
d = Path(sys.argv[1])
with zipfile.ZipFile(d/'base.apk','a') as apk, zipfile.ZipFile(d/'dex.zip') as dex:
    apk.writestr('classes.dex', dex.read('classes.dex'))
    for key,name in [('SITE_PPTX_FIXTURE','chart-slide.pptx'),('SITE_TS_FIXTURE','transport.ts'),('SITE_XCF_FIXTURE','four-layers.xcf')]:
        if os.environ.get(key):apk.write(os.environ[key],'assets/'+name)
    if os.environ.get('SITE_COMPARISON_FIXTURES'):
        root=Path(os.environ['SITE_COMPARISON_FIXTURES'])
        for name in ('03-turkce-veri.csv','04-css-yerlesimi.html','05-grafikli-sunum.pptx','06-asimetrik-model.obj'):
            apk.write(root/name,'assets/'+name)
PY
"$BT/zipalign" -f 4 "$work/base.apk" "$work/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$STOREPASS_FILE" --out "$work/probe.apk" "$work/aligned.apk"
