import io
import os
import subprocess
import tempfile
from collections import Counter
from pathlib import Path

from PIL import Image
from native_018_ui import click, expect, start, svgz
from android_webview import wait_for_offline


def choose(label):
    click("^More options$")
    click("^Settings$")
    click("^Theme$")
    click("^" + label + "$")
    expect("^Convert Offline$")


def background(name, rgb):
    with Image.open(io.BytesIO(subprocess.check_output(["adb", "exec-out", "screencap", "-p"]))) as image:
        pixels = Counter(image.convert("RGB").getdata())
        assert pixels[rgb] > image.width * image.height // 3, (rgb, pixels.most_common(5))
        image.save(Path(os.environ["RUNNER_TEMP"]) / "theme-evidence" / (name + ".png"))
    print(name, "background", rgb, pixels[rgb], "pixels")


wait_for_offline()
start()
choose("Light")
background("light", (245, 247, 252))
choose("OLED Black")
background("oled", (0, 0, 0))
start()
expect("^Convert Offline$")
background("oled-after-relaunch", (0, 0, 0))
with tempfile.TemporaryDirectory() as folder:
    svgz(Path(folder))
choose("Dark")
background("dark", (16, 21, 33))
choose("System default")
wait_for_offline()
