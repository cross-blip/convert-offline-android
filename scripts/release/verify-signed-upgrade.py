"""Test a signed upgrade without clearing app data, then save two offline conversions."""
import shutil
import math
import struct
import subprocess
import sys
import tempfile
import wave
import zipfile
import zlib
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
    docx = document(tmp, "native026-pandoc.md", "# Native 023 document\n", "docx",
                    r"^DOCX\s+·\s+WordprocessingML Document\s+·\s+pandoc$")
    with zipfile.ZipFile(docx) as archive:
        assert b"Native 023 document" in archive.read("word/document.xml")
    print("DocumentsUI Pandoc Markdown → DOCX preserved document text")
    pdf = document(tmp, "native026-typst.typ", "= Native 023 document\n", "pdf",
                   r"^PDF\s+·\s+Portable Document Format\s+·\s+typst$")
    data = pdf.read_bytes()
    assert data.startswith(b"%PDF-") and data.rstrip().endswith(b"%%EOF") and len(data) > 1000
    print("DocumentsUI Typst → PDF produced a complete PDF")

def presentation(tmp, version):
    fixture = Path(__file__).resolve().parents[2] / "tests/native026-chart.pptx"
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


def plain_presentation(tmp):
    fixture = Path(__file__).resolve().parents[2] / "tests/native026-plain.pptx"
    shutil.copyfile(fixture, tmp / fixture.name)
    pdf = document(tmp, fixture.name, None, "pdf",
                   r"^PDF\s+·\s+Portable Document Format\s+·\s+pptxRenderer$")
    raster = tmp / "plain"
    subprocess.run(["pdftoppm", "-r", "72", "-f", "1", "-l", "1", "-singlefile",
                    str(pdf), str(raster)], check=True)
    pixels = raster.with_suffix(".ppm").read_bytes().split(b"\n", 3)[3]
    green = sum(abs(r-51)<20 and abs(g-153)<20 and abs(b-85)<20
                for r,g,b in zip(pixels[0::3],pixels[1::3],pixels[2::3]))
    assert green > 100
    print("DocumentsUI plain PPTX → PDF preserved the slide shape")


def goldsrc(tmp):
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    path = tmp / "native026-texture.png"
    opaque = bytes((0, 0, 255, 255))
    rows = b"\0" + bytes(4) + 15 * opaque + (b"\0" + 16 * opaque) * 15
    header = struct.pack(">IIBBBBB", 16, 16, 8, 6, 0, 0, 0)
    path.write_bytes(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header)
                     + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b""))
    file = document(tmp, path.name, None, "bmp", r"^BMP.*GoldSrc texture.*goldsrcBmp$")
    bmp = file.read_bytes()
    assert bmp[:2] == b"BM" and struct.unpack_from("<ii", bmp, 18) == (16, 16)
    assert struct.unpack_from("<H", bmp, 28)[0] == 8
    offset, = struct.unpack_from("<I", bmp, 10)
    assert bmp[54 + 255*4:54 + 256*4] == bytes((255, 0, 0, 0))
    assert bmp[offset + 15*16] == 255 and bmp[offset + 15*16 + 1] != 255
    print("DocumentsUI PNG → GoldSrc BMP preserved the reserved transparency index")


def spectrogram(tmp):
    wav = tmp / "native026-spectrum.wav"
    with wave.open(str(wav), "wb") as out:
        out.setparams((1, 2, 34000, 0, "NONE", "not compressed"))
        for frequency in (440, 0, 1760):
            out.writeframes(b"".join(struct.pack("<h", int(12000 * math.sin(2 * math.pi * frequency * i / 34000)))
                                     for i in range(4096)))
    png = document(tmp, wav.name, None, "png",
                   r"^PNG\s+·\s+Portable Network Graphics\s+·\s+meyda$")
    data = png.read_bytes()
    assert data[:8] == b"\x89PNG\r\n\x1a\n"
    width, height = struct.unpack_from(">II", data, 16)
    assert (width, height) == (11, 1024)
    rgba = subprocess.check_output(["ffmpeg", "-v", "error", "-i", str(png), "-f",
                                    "rawvideo", "-pix_fmt", "rgba", "-"])
    assert len(rgba) == width * height * 4
    def magnitude(column, bin_index):
        off = ((height - 1 - bin_index) * width + column) * 4
        return rgba[off] + (rgba[off + 1] << 8)
    def peak(column):
        return max(range(height), key=lambda index: magnitude(column, index))
    assert abs(peak(1) - 26) <= 2 and abs(peak(9) - 106) <= 2
    assert magnitude(5, peak(5)) == 0
    path = tmp / "native026-synthesis.png"
    shutil.copyfile(png, path)
    out = document(tmp, path.name, None, "wav",
                   r"^WAV\s+·\s+Waveform Audio File Format\s+·\s+meyda$")
    raw = out.read_bytes()
    assert raw[:4] == b"RIFF" and raw[8:12] == b"WAVE"
    cursor = 12
    chunks = {}
    while cursor + 8 <= len(raw):
        name, length = struct.unpack_from("<4sI", raw, cursor)
        cursor += 8
        chunks[name] = raw[cursor:cursor+length]
        cursor += length + length % 2
    assert struct.unpack_from("<HHI", chunks[b"fmt "]) == (3, 1, 34000)
    samples = [sample for (sample,) in struct.iter_unpack("<f", chunks[b"data"])]
    assert len(samples) == 13312 and all(map(math.isfinite, samples)) and 0.99 <= max(map(abs, samples)) <= 1.0001
    print("DocumentsUI spectrogram round trip produced a normalized offline WAV")


def audiobook(tmp):
    fixture = tmp / "native026-audiobook.m4b"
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


def png_presentation(tmp, kind, colors):
    fixture = Path(__file__).resolve().parents[2] / f"tests/native026-{kind}.pptx"
    path = tmp / f"native027-{kind}-slide-export.pptx"
    shutil.copyfile(fixture, path)
    start()
    source(path)
    click("^Choose output format")
    search("png")
    click(r"^PNG\s+·\s+Portable Network Graphics\s+·\s+pptxRenderer$")
    click("^Convert$")
    click("^Save as ZIP$")
    from native_018_ui import open_downloads
    from android_native import confirm_save
    open_downloads()
    confirm_save()
    expect("1 file saved")
    remote, = adb("shell", "find", "/storage/emulated/0/Download", "-name",
                  "converted*.zip", "-type", "f").splitlines()
    local = tmp / f"{kind}-slides.zip"
    adb("pull", remote, str(local))
    adb("shell", "rm", remote)
    with zipfile.ZipFile(local) as archive:
        member, = archive.namelist()
        assert member.endswith("_0.png")
        png = archive.read(member)
    assert png.startswith(bytes.fromhex("89504e470d0a1a0a"))
    width, height = struct.unpack_from(">II", png, 16)
    pixels = subprocess.check_output(["ffmpeg", "-v", "error", "-f", "png_pipe",
                                      "-i", "pipe:0", "-f", "rawvideo", "-pix_fmt",
                                      "rgb24", "pipe:1"], input=png)
    assert width > 0 and height > 0 and len(pixels) == width * height * 3
    for color in colors:
        count = sum(abs(r-color[0]) < 20 and abs(g-color[1]) < 20 and abs(b-color[2]) < 20
                    for r, g, b in zip(pixels[0::3], pixels[1::3], pixels[2::3]))
        assert count >= 30, (kind, color, count)
    print(f"DocumentsUI {kind} PPTX → PNG preserved expected slide colors")


def lrc(tmp):
    body = "[00:00.00]Synthetic fixture\n[00:01.25]İkinci satır\n"
    txt = document(tmp, "native027-lyrics.lrc", body, "txt",
                   r"^TXT\s+·\s+Plain Text\s+·\s+lrc$")
    assert txt.read_bytes() == body.encode()
    print("DocumentsUI LRC → TXT preserved exact UTF-8 bytes")


def video_pdf(tmp):
    import re
    for ext, codec in (("mp4", "libx264"), ("webm", "libvpx-vp9")):
        media = tmp / f"native-video-{ext}.{ext}"
        subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", "color=c=red:s=120x80:r=4",
                        "-t", "1", "-an", "-c:v", codec, str(media)], check=True)
        pdf = document(tmp, media.name, None, "pdf",
                       r"^PDF\s+·\s+Portable Document Format\s+·\s+videoToPdf$")
        data = pdf.read_bytes()
        assert b"/Subtype /RichMedia" in data
        assert b"/RichMediaContent" in data and b"/RichMediaSettings" in data
        match = re.search(rb"/Type /EmbeddedFile /Subtype /video#2F" + ext.encode() +
                          rb" /Params << /Size (\d+) >> /Length (\d+) >>\nstream\n", data)
        assert match and int(match[1]) == int(match[2]) == media.stat().st_size
        assert data[match.end():match.end()+int(match[2])] == media.read_bytes()
        raster = tmp / f"video-{ext}"
        subprocess.run(["pdftoppm", "-r", "72", "-singlefile", str(pdf), str(raster)], check=True)
        magic, size, depth, pixels = raster.with_suffix(".ppm").read_bytes().split(b"\n", 3)
        assert (magic, size, depth) == (b"P6", b"600 400", b"255")
        r, g, b = pixels[3*(200*600+300):][:3]
        assert r > 200 and g < 40 and b < 40
        print(f"DocumentsUI {ext} to RichMedia PDF preserved exact video and poster")


def epub(tmp):
    fixture = tmp / "native-epub-regression.epub"
    with zipfile.ZipFile(fixture, "w") as z:
        z.writestr("mimetype", "application/epub+zip")
        z.writestr("META-INF/container.xml", '<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="book.opf"/></rootfiles></container>')
        z.writestr("book.opf", '<package xmlns="http://www.idpf.org/2007/opf"><manifest><item id="ch" href="chapter.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="ch"/></spine></package>')
        z.writestr("chapter.xhtml", '<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Offline EPUB fixture</p></body></html>')
    # Choose the specific site worker through the per-file route editor.
    start()
    source(fixture)
    click(r"^File options\s+·\s+native-epub-regression\.epub$")
    click("^Change input format$")
    search("epub")
    click(r"^epub\s+·\s+\.epub\s+·\s+application/epub\+zip$")
    click(r"^File options\s+·\s+native-epub-regression\.epub$")
    click("^Choose conversion steps$")
    search("epub")
    click(r"^Hypertext Markup Language\s+·\s+epub\s+·\s+\.html$")
    click("(?i)^Use these steps$")
    save()
    expect("1 file saved", timeout=30)
    remote, = adb("shell", "find", "/storage/emulated/0/Download", "-name",
                  "native-epub-regression*.html", "-type", "f").splitlines()
    html = tmp / "saved-epub.html"
    adb("pull", remote, str(html))
    assert b"Offline EPUB fixture" in html.read_bytes()
    print("DocumentsUI explicit EPUB worker to HTML preserved the chapter text")


def main(baseline, baseline_code, candidate, candidate_code):
    wait_for_offline()
    assert adb("shell", "settings", "get", "global", "airplane_mode_on") == "1"
    adb("install", "--no-incremental", baseline, timeout=120)
    version(int(baseline_code))
    start()
    click("^More options$")
    click("^Show conversion engines$")
    click("^More options$")
    expect("^Hide conversion engines$")
    adb("shell", "input", "keyevent", "BACK")
    with tempfile.TemporaryDirectory() as directory:
        presentation(Path(directory), "baseline")
        print("Baseline chart conversion passed")
    adb("shell", "am", "force-stop", PACKAGE)
    print(adb("install", "-r", "--no-incremental", candidate, timeout=120))
    version(int(candidate_code))
    start()
    click("^More options$")
    expect("^Hide conversion engines$")
    print(f"Signed {baseline_code} → {candidate_code} in-place upgrade preserved advanced conversion settings")
    adb("shell", "input", "keyevent", "BACK")
    with tempfile.TemporaryDirectory() as directory:
        documents(Path(directory))
        video_pdf(Path(directory))
        epub(Path(directory))
        audiobook(Path(directory))
        presentation(Path(directory), "candidate")
        plain_presentation(Path(directory))
        png_presentation(Path(directory), "plain", ((51, 153, 85),))
        png_presentation(Path(directory), "chart", ((70, 114, 166), (169, 70, 68)))
        lrc(Path(directory))
        goldsrc(Path(directory))
        spectrogram(Path(directory))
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
