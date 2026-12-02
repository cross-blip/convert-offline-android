set -euo pipefail
src="$RUNNER_TEMP/single-source"
mkdir "$src"
tar xzf "$UPSTREAM_SOURCE" --strip-components=1 -C "$src"
cp tests/ffmpeg-worker/audio.c "$src/recipe/ffmpeg/"
python3 tests/ffmpeg-worker/build.py "$src/recipe/ffmpeg/build.sh"
(cd "$src" && bun install --frozen-lockfile --ignore-scripts && bun run build:prebuild ffmpeg --force)
archive=$(python3 - "$src" <<'PYARCH'
import json, sys
from pathlib import Path
src=Path(sys.argv[1]); pointer=json.loads((src/'prebuilt/ffmpeg.json').read_text())
print(src/'.cache/convert-build/prebuilts'/pointer['url'].split('/')[-1] if 'url' in pointer else src/'prebuilt/ffmpeg.tar.gz')
PYARCH
)
mkdir "$ENGINE/assets/single"
tar xzf "$archive" --strip-components=1 -C "$ENGINE/assets/single"
touch -d 1980-01-02 "$ENGINE/assets/single/pcm-core.js" "$ENGINE/assets/single/pcm-core.wasm"
cp tests/ffmpeg-worker/adapter.js "$ENGINE/assets/single/"
sha256sum "$ENGINE/assets/single/pcm-core.wasm"
python3 tests/ffmpeg-worker/prune.py "$ENGINE"
python3 - "$ENGINE" <<'PY'
from pathlib import Path
import sys
for p in (Path(sys.argv[1])/'assets').glob('FFmpeg-*.js'):
    s=p.read_text()
    guard="if(!globalThis.crossOriginIsolated)throw Error(`can't run without multithreading!`);"
    entry="async doConvert(e,t,n,r){"
    assert s.count(guard)==s.count(entry)==1
    p.write_text(s.replace(guard,'if(!globalThis.crossOriginIsolated){await import("./single/adapter.js");this.ready=true;return;}').replace(entry,entry+'if(!globalThis.crossOriginIsolated)return (await import("./single/adapter.js")).convert(e,t,n,r);'))
PY
printf '{"type":"module"}' > "$ENGINE/assets/single/package.json"
ffmpeg -v error -f lavfi -i sine=frequency=440:duration=0.1:sample_rate=8000 -c:a pcm_s16le "$RUNNER_TEMP/input.wav"
node tests/ffmpeg-worker/check.mjs "$ENGINE/assets/single/pcm-core.js" "$RUNNER_TEMP/input.wav" "$RUNNER_TEMP/roundtrip.wav"
for f in input roundtrip; do ffmpeg -v error -i "$RUNNER_TEMP/$f.wav" -f s16le "$RUNNER_TEMP/$f.pcm"; done
cmp "$RUNNER_TEMP/input.pcm" "$RUNNER_TEMP/roundtrip.pcm"
stat -c 'Original probe APK: %s bytes' "$RUNNER_TEMP/probe.apk"
bash android/build.sh "$RUNNER_TEMP/single-build" "$RUNNER_TEMP/single.apk"
stat -c 'Pruned-route PCM prototype APK: %s bytes' "$RUNNER_TEMP/single.apk"
adb uninstall org.offlineconvert.android
adb install --no-incremental "$RUNNER_TEMP/single.apk"
bash tests/ffmpeg-worker/picker/install.sh
python3 tests/android_aiff_comparison.py

adb shell am force-stop org.offlineconvert.android
adb shell pm clear org.offlineconvert.android | grep -Fx Success
adb shell pm clear com.google.android.documentsui | grep -Fx Success
adb logcat -c
CONVERT_VARIANT=fdroid python3 - <<'PYFLAC'
import sys
import time
sys.path.insert(0, "tests")
import android_webview as test

tap = test.tap
def tap_with_native_save(pattern, app=None, timeout=100):
    if pattern == r"^SAVE$|:id/button_save$" and app == "documentsui":
        time.sleep(1)
        result = test.adb("shell", "am", "instrument", "-w", "test.picker/.Save")
        assert "system_save=true" in result, result
        return "SAVE"
    return tap(pattern, app, timeout)

test.tap = tap_with_native_save
test.main()
PYFLAC
adb logcat -d -s chromium:I | grep -E 'Chose converter .*mediabunny|Converting wav .* flac using .*mediabunny' | tail -5
