"""Run the Android MuPDF executable (directly, or through an Android linker)."""
import argparse
import subprocess
import tempfile
from pathlib import Path
from zipfile import ZipFile


def pdf_fixture(path):
    def content(label):
        data = f"BT /F1 18 Tf 24 130 Td ({label}) Tj ET".encode("ascii")
        return b"<< /Length " + str(len(data)).encode("ascii") + b" >>\nstream\n" + data + b"\nendstream"

    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Count 2 /Kids [3 0 R 4 0 R] >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 256 192] /Resources << /Font << /F1 5 0 R >> >> /Contents 6 0 R >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 256 192] /Resources << /Font << /F1 5 0 R >> >> /Contents 7 0 R >>",
        b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        content("Native page one"),
        content("Native page two"),
    ]
    pdf = bytearray(b"%PDF-1.4\n")
    offsets = []
    for index, obj in enumerate(objects, 1):
        offsets.append(len(pdf))
        pdf.extend(f"{index} 0 obj\n".encode("ascii") + obj + b"\nendobj\n")
    xref = len(pdf)
    pdf.extend(f"xref\n0 {len(objects)+1}\n0000000000 65535 f \n".encode("ascii"))
    for offset in offsets:
        pdf.extend(f"{offset:010d} 00000 n \n".encode("ascii"))
    pdf.extend(f"trailer\n<< /Size {len(objects)+1} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode("ascii"))
    path.write_bytes(pdf)


def convert(engine, source, writer, target, options=()):
    command = [*engine, "convert", "-F", writer, "-o", str(target), *options, str(source)]
    result = subprocess.run(command, capture_output=True, timeout=90)
    if result.returncode:
        raise AssertionError(result.stderr.decode("utf-8", "replace"))


def test_pdf(engine, root):
    source = root / "fixture.pdf"
    pdf_fixture(source)
    page_targets = {
        "png": ("png", b"\x89PNG\r\n\x1a\n"),
        "jpeg": ("jpg", b"\xff\xd8\xff"),
        "svg": ("svg", b"<svg"),
        "pnm": ("pnm", b"P6"),
        "pgm": ("pgm", b"P5"),
        "ppm": ("ppm", b"P6"),
        "pam": ("pam", b"P7"),
        "pbm": ("pbm", b"P4"),
        "pkm": ("pkm", b"P7"),
    }
    for writer, (suffix, magic) in page_targets.items():
        folder = root / writer
        folder.mkdir()
        options = ["-O", "text=text"] if writer == "svg" else []
        convert(engine, source, writer, folder / f"page-%08d.{suffix}", options)
        paths = sorted(folder.glob(f"*.{suffix}"))
        assert len(paths) == 2, (writer, paths)
        assert all(path.read_bytes().startswith(magic) for path in paths), writer
        print(f"PDF → {writer}: two pages", flush=True)
    for writer in ("pdf", "text", "xhtml", "cbz", "ps", "pcl", "pclm", "pwg"):
        target = root / f"converted.{writer}"
        convert(engine, source, writer, target)
        assert target.stat().st_size > 32, writer
        if writer == "text":
            assert "Native page one\n\nNative page two" in target.read_text()
        elif writer == "cbz":
            with ZipFile(target) as comic:
                assert len(comic.namelist()) == 2
        elif writer in ("pdf", "pclm"):
            assert target.read_bytes().startswith(b"%PDF")
        print(f"PDF → {writer}: single document", flush=True)


def main():
    arg = argparse.ArgumentParser(description=__doc__)
    arg.add_argument("--input", action="append", type=Path, default=[],
                     help="Optional document fixture to convert to PDF")
    arg.add_argument("engine", nargs="+", help="Executable and any leading arguments")
    args = arg.parse_args()
    with tempfile.TemporaryDirectory() as temp:
        root = Path(temp)
        test_pdf(args.engine, root)
        for i, path in enumerate(args.input):
            target = root / f"sample-{i}.pdf"
            convert(args.engine, path.resolve(), "pdf", target)
            assert target.read_bytes().startswith(b"%PDF"), path
            print(f"{path.suffix} → PDF: verified", flush=True)


if __name__ == "__main__":
    main()
