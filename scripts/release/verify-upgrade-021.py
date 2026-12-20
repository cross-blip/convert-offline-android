"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import shutil
import subprocess
import sys
import tempfile
import wave
import zipfile
from pathlib import Path

from native_018_ui import PACKAGE, adb, click, expect, save, search, source, start, svgz
from native_018_upgrade import sqlite_case
from android_webview import screen, wait_for_offline


def version(code):
    state = adb("shell", "dumpsys", "package", PACKAGE)
    assert f"versionCode={code} " in state, f"Expected version code {code}"


def confirm_simple_mode():
    click("^More options$")
    expect("^Show conversion engines$")
    adb("shell", "input", "keyevent", "BACK")


def document(tmp, fixture, text, extension, label):
    start()
    path = tmp / fixture
    if text is not None:
        path.write_text(text, encoding="utf-8")
    source(path)
    click("^Choose output format")
    search(extension)
    click(label)
    save()
    try:
        expect("1 file saved", timeout=25)
    except AssertionError:
        print("Conversion UI error for", fixture)
        click("^Conversion log$")
        for node in screen().iter("node"):
            text = node.get("text", "")
            if node.get("package") == PACKAGE and text:
                print(text[:8000])
        raise
    out, = adb("shell", "find", "/storage/emulated/0/Download", "-name",
               f"{path.stem}*.{extension}", "-type", "f").splitlines()
    result = tmp / f"saved-{path.stem}.{extension}"
    adb("pull", out, str(result))
    return result


def documents(tmp):
    docx = document(tmp, "native021-pandoc.md", "# Native 021 document\n", "docx",
                    r"^DOCX\s+·\s+WordprocessingML Document\s+·\s+pandoc$")
    with zipfile.ZipFile(docx) as archive:
        assert b"Native 021 document" in archive.read("word/document.xml")
    print("DocumentsUI Pandoc Markdown → DOCX preserved document text")
    pdf = document(tmp, "native021-typst.typ", "= Native 021 document\n", "pdf",
                   r"^PDF\s+·\s+Portable Document Format\s+·\s+typst$")
    data = pdf.read_bytes()
    assert data.startswith(b"%PDF-") and data.rstrip().endswith(b"%%EOF") and len(data) > 1000
    print("DocumentsUI Typst → PDF produced a complete PDF")

def presentation(tmp, version):
    fixture = Path(__file__).resolve().parents[2] / "tests/native021-chart.pptx"
    name = f"native{version}-chart.pptx"
    shutil.copyfile(fixture, tmp / name)
    slides = document(tmp, name, None, "pdf",
                      r"^PDF\s+·\s+Portable Document Format\s+·\s+pptxRenderer$")
    slide_pdf = slides.read_bytes()
    assert slide_pdf.startswith(b"%PDF-") and slide_pdf.rstrip().endswith(b"%%EOF") and len(slide_pdf) > 1000
    raster = tmp / f"pptx-{version}"
    subprocess.run(["pdftoppm", "-r", "72", "-f", "1", "-l", "1", "-singlefile",
                    str(slides), str(raster)], check=True)
    header, dimensions, depth, pixels = raster.with_suffix(".ppm").read_bytes().split(b"\n", 3)
    assert header == b"P6" and depth == b"255"
    width, height = map(int, dimensions.split())
    assert width > 0 and height > 0 and len(pixels) == width * height * 3
    for color in ((70, 114, 166), (169, 70, 68)):
        matches = sum(
            abs(red - color[0]) < 20 and abs(green - color[1]) < 20 and abs(blue - color[2]) < 20
            for red, green, blue in zip(pixels[0::3], pixels[1::3], pixels[2::3])
        )
        assert matches >= 30, (color, matches)
    print("DocumentsUI chart-bearing PPTX → PDF preserved both chart colors")


def audiobook(tmp):
    fixture = tmp / "native021-audiobook.m4b"
    subprocess.run(["ffmpeg", "-nostdin", "-loglevel", "error", "-f", "lavfi", "-i",
                    "sine=frequency=440:sample_rate=16000:duration=0.5", "-c:a", "aac",
                    "-f", "mp4", str(fixture)], check=True)
    result = document(tmp, fixture.name, None, "wav",
                      r"^WAV\s+·\s+Waveform Audio File Format\s+·\s+FFmpeg$")
    with wave.open(str(result), "rb") as audio:
        assert audio.getnchannels() == 1
        assert 0.4 <= audio.getnframes() / audio.getframerate() <= 0.7
        assert any(audio.readframes(audio.getnframes()))
    print("DocumentsUI FFmpeg M4B → WAV produced audible samples at the expected duration")


def main(baseline, candidate):
    wait_for_offline()
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    adb("install", "--no-incremental", baseline, timeout=120)
    version(2003)
    start()
    click("^More options$")
    click("^Show conversion engines$")
    click("^More options$")
    expect("^Hide conversion engines$")
    adb("shell", "input", "keyevent", "BACK")
    with tempfile.TemporaryDirectory() as directory:
        try:
            presentation(Path(directory), "020")
            print("0.20 baseline chart conversion passed")
        except (AssertionError, subprocess.SubprocessError) as error:
            print("0.20 baseline chart conversion failed:", error)
    adb("shell", "am", "force-stop", PACKAGE)
    print(adb("install", "-r", "--no-incremental", candidate, timeout=120))
    version(2103)
    start()
    click("^More options$")
    expect("^Hide conversion engines$")
    print("Signed 2003 → 2103 in-place upgrade preserved advanced conversion settings")
    adb("shell", "input", "keyevent", "BACK")
    with tempfile.TemporaryDirectory() as directory:
        documents(Path(directory))
        audiobook(Path(directory))
        presentation(Path(directory), "021")
    start()
    click("^More options$")
    click("^Hide conversion engines$")
    confirm_simple_mode()
    with tempfile.TemporaryDirectory() as directory:
        svgz(Path(directory))
        sqlite_case(Path(directory))
    wait_for_offline()


if __name__ == "__main__":
    main(*sys.argv[1:])
