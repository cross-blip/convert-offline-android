import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

from PIL import Image, ImageCms
from native_018_ui import click, expect, save, search, source, start, adb
from android_webview import wait_for_offline


def choose(path, term, label):
    start()
    source(path)
    click("^Choose output format")
    search(term)
    click(label)
    save()


def saved(path):
    return adb("shell", "find", "/sdcard/Download", "-iname", f"'{path.stem}*.jp*g'", "-type", "f").splitlines()


import sys
from android_webview import screen


def inspect(path, term, label):
    choose(path, term, label)
    expect("1 file saved|Conversion or save failed")
    outputs = saved(path)
    if not outputs:
        click("^Conversion log$")
        labels = [node.get("text", "") for node in screen().iter("node")]
        print("No output:", [label for label in labels if label and (" → " in label or "\n" in label)][:4])
        return False
    assert len(outputs) == 1, outputs
    copy = path.with_suffix(".jpg")
    adb("pull", outputs[0], str(copy))
    with Image.open(copy) as result:
        assert result.format == "JPEG" and result.size == (120, 80)
    print("Ordinary JPEG saved", path.name)
    return True


with tempfile.TemporaryDirectory() as work:
    folder = Path(work)
    image = Image.new("RGB", (120, 80), (8, 130, 220))
    png = folder / "source.png"
    image.save(png)
    simple = folder / (sys.argv[1] + "-simple.jxl")
    explicit = folder / (sys.argv[1] + "-im.jxl")
    subprocess.run([os.environ["CJXL"], str(png), str(simple), "-e", "3"], check=True)
    explicit.write_bytes(simple.read_bytes())
    wait_for_offline()
    basic = inspect(simple, "jpg", r"^(?-i:JPG)(?:$| )")
    start()
    click("^More options$")
    click("^Show conversion engines$")
    advanced = inspect(explicit, "jpeg", r"^(?-i:JPEG).*ImageMagick")
    for path in (simple, explicit):
        adb("shell", "rm", "-f", "/sdcard/Download/" + path.name, *saved(path))
    wait_for_offline()
    Path(os.environ["RUNNER_TEMP"], sys.argv[1]+".jpeg-result").write_text(str((basic, advanced)))
