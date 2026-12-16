"""Sample working storage and RSS during an offline Android conversion."""
from pathlib import Path
import subprocess
import tempfile
import threading
import time

from native_018_ui import adb, click, expect, save, search, source, start
from native_019_baseline import make_wav, convert, ffmpeg

probe = """
for p in $(pidof org.offlineconvert.android.nativeapp) $(ps -A -o PID,NAME | awk '$2 ~ /libconvert_ffm/ {print $1}'); do
    awk '/^VmRSS:/ {print $2}' /proc/$p/status 2>/dev/null
done
printf 'cache '
du -sk /data/user/0/org.offlineconvert.android.nativeapp/cache/native-conversions 2>/dev/null | cut -f1
"""

with tempfile.TemporaryDirectory() as working:
    tmp = Path(working)
    wav = tmp / "sampled-64mb.wav"
    make_wav(wav, 40000)
    samples = []
    finished = threading.Event()

    def sample():
        while not finished.is_set():
            try:
                rows = adb("shell", probe, timeout=4).splitlines()
                rss = sum(int(row) for row in rows if row.isdecimal())
                cache = max((int(row.split()[1]) for row in rows if
                             row.startswith("cache ") and len(row.split()) == 2), default=0)
                samples.append((rss, cache))
            except (ValueError, subprocess.SubprocessError):
                pass
            finished.wait(.15)

    thread = threading.Thread(target=sample)
    thread.start()
    try:
        result = convert(wav, "aiff", r"^(?-i:AIFF|AIF)(?:$| )", "aif*", tmp)
        assert ffmpeg("-i", wav, "-f", "s16le", "-") == ffmpeg("-i", result, "-f", "s16le", "-")
    finally:
        finished.set()
        thread.join()
    assert samples and max(rss for rss, _ in samples) > 0 and max(cache for _, cache in samples) > 0
    print("64 MB WAV, sampled RSS and job-directory KiB peaks",
          max(rss for rss, _ in samples), max(cache for _, cache in samples), len(samples))

    wav = tmp / "cancel-192mb.wav"
    make_wav(wav, 120000)
    start()
    source(wav)
    click("^Choose output format")
    search("flac")
    click(r"^(?-i:FLAC)(?:$| )")
    save()
    try:
        click("^Cancel conversion$")
    except AssertionError:
        print("Cancel button was not captured before conversion completed.")
    else:
        expect("Conversion cancelled")
        outputs = adb("shell", "find /sdcard/Download -iname 'cancel-192mb*.flac' -type f")
        assert not outputs, outputs
        print("Cancelled 192 MB WAV conversion without an output")
