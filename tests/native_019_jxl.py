import hashlib
import os
from pathlib import Path
import subprocess
import tempfile

from PIL import Image, ImageChops, ImageCms, ImageStat
from native_018_ui import click, expect, save, search, source, start, adb
from android_webview import screen, wait_for_offline


def choose(path, term, label, advanced=False):
    start()
    source(path)
    if advanced:
        click("^More options$")
        click("^Show conversion engines$")
    click("^Choose output format")
    search(term)
    click(label)
    save()


def saved(path):
    return adb("shell", "find", "/sdcard/Download", "-iname", f"'{path.stem}*.jp*g'", "-type", "f").splitlines()


def ordinary(path, want, folder, advanced=False):
    term = "imagemagick" if advanced else "jpg"
    label = r"^(?-i:JPG|JPEG).*ImageMagick" if advanced else r"^(?-i:JPG)(?:$| )"
    choose(path, term, label, advanced)
    try:
        expect("1 file saved")
    except AssertionError:
        click("^Conversion log$")
        print([n.get("text") for n in screen().iter("node") if "\\n" in n.get("text", "")][:2])
        raise
    outputs = saved(path)
    assert len(outputs) == 1, outputs
    copy = folder / "ordinary.jpg"
    adb("pull", outputs[0], str(copy))
    with Image.open(copy) as result:
        assert result.format == "JPEG" and result.size == want.size
        # Block means tolerate expected JPEG/JXL quantization and catch blank or swapped output.
        a = result.convert("RGB").resize((16, 12), Image.Resampling.BOX)
        b = want.convert("RGB").resize((16, 12), Image.Resampling.BOX)
        error = ImageStat.Stat(ImageChops.difference(a, b)).mean
        assert max(error) < 12, error
    print("Ordinary JPEG saved via", "ImageMagick" if advanced else "default JPG",
          path.name, max(error))
    adb("shell", "rm", "-f", outputs[0])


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
    positive, pixels, truncated = [folder / (name + ".jxl") for name in
                                          ("exact", "pixels", "truncated")]
    for inp, out in ((original, positive), (png, pixels)):
        subprocess.run([os.environ["CJXL"], str(inp), str(out), "-e", "3"], check=True)
    raw = positive.read_bytes()
    truncated.write_bytes(raw[:len(raw)//2])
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
    wait_for_offline()
    # Reuse existing filenames after removing the strict positive result.
    adb("shell", "rm", "-f", outputs[0])
    with Image.open(original) as jpeg:
        ordinary(positive, jpeg, folder)
    ordinary(pixels, image, folder)
    ordinary(pixels, image, folder, advanced=True)
    click("^More options$")
    click("^Hide conversion engines$")
    wait_for_offline()
    adb("shell", "rm", "-f", *("/sdcard/Download/" + p.name for p in (positive, pixels, truncated)))
