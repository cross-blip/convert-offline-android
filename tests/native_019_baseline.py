import hashlib
import json
from pathlib import Path
import struct
import subprocess
import tempfile
import time
import wave
import zipfile
from collections import Counter

from native_018_ui import adb, click, expect, save, search, source, start
from android_webview import wait_for_offline


def ffmpeg(*args):
    return subprocess.check_output(["ffmpeg", "-v", "error", *map(str, args)])


def make_wav(path, repeats):
    samples = struct.pack("<800h", *(100 * (i % 101 - 50) for i in range(800)))
    with wave.open(str(path), "wb") as wav:
        wav.setparams((1, 2, 8000, 0, "NONE", ""))
        for _ in range(repeats):
            wav.writeframesraw(samples)


def convert(path, term, label, extension, folder):
    start()
    source(path)
    click("^Choose output format")
    search(term)
    click(label)
    before = time.monotonic()
    save()
    expect("1 file saved", timeout=180)
    elapsed = time.monotonic() - before
    out = adb("shell", "find", "/sdcard/Download", "-iname", f"'{path.stem}*.{extension}'", "-type", "f").splitlines()
    assert len(out) == 1, out
    result = folder / ("saved-" + path.stem + Path(out[0]).suffix)
    adb("pull", out[0], str(result), timeout=120)
    print(f"{path.name} {path.stat().st_size} bytes -> {result.stat().st_size} bytes; convert/save UI {elapsed:.2f}s")
    return result


def apk_sizes(paths):
    for path in paths:
        categories = Counter()
        with zipfile.ZipFile(path) as apk:
            entries = sorted(apk.infolist(), key=lambda e: e.compress_size, reverse=True)
            for e in entries:
                p = e.filename.split("/")
                group = "/".join(p[:2]) if p[0] in ("lib", "assets") else p[0]
                categories[group] += e.compress_size
        print(path.name, path.stat().st_size, dict(categories))
        for e in entries[:15]:
            print(e.filename, e.compress_size, e.file_size, e.compress_type)


if __name__ == "__main__":
    import sys
    if sys.argv[1] == "sizes":
        apk_sizes(map(Path, sys.argv[2:]))
        raise SystemExit
    with tempfile.TemporaryDirectory() as directory:
        folder = Path(directory)
        wait_for_offline()
        for name, n in (("pcm-small", 1), ("pcm-large", 40000)):
            wav = folder / (name + ".wav")
            make_wav(wav, n)
            out = convert(wav, "aiff", r"^(?-i:AIFF|AIF)(?:$| )", "aif*", folder)
            assert out.read_bytes()[:4] == b"FORM"
            def pcm(path):
                return hashlib.sha256(ffmpeg("-i", path, "-f", "s16le", "-")).hexdigest()
            assert pcm(wav) == pcm(out)
            print("All PCM samples match:", n * 800, "duration seconds:", n / 10, "SHA-256:", pcm(out))
        video = folder / "tiny-video.mp4"
        ffmpeg("-f", "lavfi", "-i", "testsrc2=size=192x128:rate=10", "-t", "1", "-c:v", "libx264", video)
        out = convert(video, "hevc", r"^(?-i:HEVC)(?:$| )", "hevc", folder)
        probe = json.loads(subprocess.check_output(["ffprobe", "-v", "error", "-count_frames", "-show_streams", "-of", "json", str(out)]))
        stream = probe["streams"][0]
        assert (stream["codec_name"], stream["width"], stream["height"], stream["nb_read_frames"]) == ("hevc", 192, 128, "10"), stream
        print("HEVC verified, 192×128, 10 decoded frames")
        wait_for_offline()
