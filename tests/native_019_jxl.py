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


with tempfile.TemporaryDirectory() as work:
    folder = Path(work)
    image = Image.new("RGB", (640, 480))
    image.putdata([((i * 3) % 256, (i // 640 * 7) % 256, (i * 11) % 256) for i in range(640 * 480)])
    exif = Image.Exif()
    exif[0x010e] = "Synthetic original JPEG"
    icc = ImageCms.ImageCmsProfile(ImageCms.createProfile("sRGB")).tobytes()
    original = folder / "original.jpg"
    png = folder / "source.png"
    image.save(original, quality=94, exif=exif, icc_profile=icc)
    image.save(png)
    positive, pixels, truncated, normal = [folder / (name + ".jxl") for name in
                                          ("exact", "pixels", "truncated", "normal")]
    for inp, out in ((original, positive), (png, pixels)):
        subprocess.run([os.environ["CJXL"], str(inp), str(out), "-e", "3"], check=True)
    raw = positive.read_bytes()
    truncated.write_bytes(raw[:len(raw)//2])
    normal.write_bytes(pixels.read_bytes())
    wait_for_offline()
    strict = "^Restore original JPEG$"
    choose(positive, "original", strict)
    expect("1 file saved")
    outputs = saved(positive)
    assert len(outputs) == 1, outputs
    copy = folder / "restored.jpg"
    adb("pull", outputs[0], str(copy))
    assert original.read_bytes() == copy.read_bytes()
    print("Original JPEG including EXIF and ICC:", hashlib.sha256(copy.read_bytes()).hexdigest())
    for bad in (pixels, truncated):
        choose(bad, "original", strict)
        expect("Conversion or save failed")
        assert not saved(bad), bad
        print("Strict restoration rejected", bad.name, "without output")
    choose(normal, "jpg", r"^JPG(?:$| )")
    expect("1 file saved")
    outputs = saved(normal)
    assert len(outputs) == 1, outputs
    adb("pull", outputs[0], str(copy))
    with Image.open(copy) as result:
        assert result.format == "JPEG" and result.size == image.size
    print("Normal JPEG conversion from PNG-origin JXL still works")
    wait_for_offline()
