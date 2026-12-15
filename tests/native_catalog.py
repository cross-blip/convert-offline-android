"""Exercise the packaged Android engines on deterministic inputs using the supplied Bionic runtimes."""
import argparse
import json
import os
import re
import subprocess
import tempfile
import wave
import zipfile
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--lib", type=Path, required=True)
parser.add_argument("--runtime", type=Path, required=True)
parser.add_argument("--qemu", type=Path)
opts = parser.parse_args()
lib, runtime = opts.lib.resolve(), opts.runtime.resolve()
prefix = ([str(opts.qemu.resolve())] if opts.qemu else []) + [str(runtime / ("linker64" if (runtime / "linker64").exists() else "linker"))]
env = dict(os.environ, LD_LIBRARY_PATH=f"{lib}:{runtime}", LANG="C.UTF-8", RAYON_NUM_THREADS="2")
declarations = (Path(__file__).resolve().parents[1] / "android/native/java/NativeFormat.java").read_text()
counts = {}


def run(engine, *args):
    cmd = [*prefix, lib / f"libconvert_{engine}.so", *map(str, args)]
    run_env = env
    cwd = None
    if engine == "pandoc" and (lib / "libpandoc_ld-linux-armhf_so_3.so").exists():
        cwd = work / "pandoc-runtime"
        if not cwd.exists():
            cwd.mkdir()
            (cwd / ".p-ld").symlink_to(lib / "libpandoc_ld-linux-armhf_so_3.so")
            for binary in lib.glob("libpandoc_*.so"):
                soname = binary.name[len("libpandoc_"):-3].replace("_", ".").replace("libgcc.s", "libgcc_s")
                (cwd / soname).symlink_to(binary)
            with zipfile.ZipFile(lib.parent.parent / "site-assets/pandoc-armhf-data.zip") as data:
                data.extractall(cwd / "data/data")
        writer = args[args.index("-t") + 1]
        cmd = ([opts.qemu.resolve()] if opts.qemu else []) + [lib / "libconvert_pandoc.so", *map(str, args),
            "--data-dir=data/data", "--reference-doc=data/data" if writer.startswith("epub") else "--epub-embed-font=data/data"]
        run_env = dict(env, LD_LIBRARY_PATH=str(cwd), pandoc_datadir=str(cwd / "data"))
    proc = subprocess.run(cmd, cwd=cwd, env=run_env, capture_output=True, timeout=120)
    if proc.returncode:
        raise RuntimeError(f"{engine} {args}: {proc.stderr.decode(errors='replace')[-1200:]}")
    return proc.stdout


def verify(key, action):
    try:
        action()
    except Exception as err:
        print("FAIL", key, str(err), flush=True)
        counts[key] = False
    else:
        counts[key] = True


with tempfile.TemporaryDirectory() as temp:
    work = Path(temp)
    env.update(TMPDIR=temp, HOME=temp, XDG_CACHE_HOME=temp)
    def midi():
        from struct import pack
        track = bytes.fromhex("00903c608360803c0000ff2f00")
        source = work / "tone.mid"
        source.write_bytes(b"MThd" + pack(">IHHH", 6, 0, 1, 480) +
                           b"MTrk" + pack(">I", len(track)) + track)
        dest = work / "tone.wav"
        soundfont = lib.parent.parent / "site-assets/TimGM6mb.sf2"
        run("sound", "midi", source, dest, "22050", soundfont)
        with wave.open(str(dest), "rb") as audio:
            assert (audio.getframerate(), audio.getnchannels(), audio.getsampwidth()) == (22050, 2, 2)
            assert audio.getnframes() > 1000 and any(audio.readframes(audio.getnframes()))
    verify("sound/fluidsynth", midi)
    ppm = work / "image.ppm"
    ppm.write_bytes(b"P6\n32 32\n255\n" + bytes((0, 128, 255)) * 1024)
    archive = work / "original.zip"
    with zipfile.ZipFile(archive, "w") as z:
        z.writestr("nested/çizelge.txt", "İstanbul")
        z.writestr("empty", "")
    for codec in re.findall(r'^    ARCHIVE_\w+\("archive", "([^"]+)"', declarations, re.M):
        def repack():
            out = work / ("converted." + codec)
            run("archive", codec, out, "repack", archive)
            restored = work / "restored.zip"
            run("archive", "zip", restored, "repack", out)
            with zipfile.ZipFile(restored) as z:
                assert z.read("nested/çizelge.txt").decode() == "İstanbul" and z.read("empty") == b""
        verify("archive/" + codec, repack)
    for codec in re.findall(r'^    MAGICK_\w+\("magick", "([^"]+)"', declarations, re.M):
        def image():
            encoded = work / "encoded"
            run("magick", "PPM:" + str(ppm), codec + ":" + str(encoded))
            decoded = work / "decoded.png"
            run("magick", codec + ":" + str(encoded) + "[0]", "PNG:" + str(decoded))
            assert decoded.read_bytes().startswith(b"\x89PNG")
        verify("image/" + codec, image)
    media = work / "media.mkv"
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=size=160x120:rate=25:duration=0.4",
                    "-f", "lavfi", "-i", "sine=frequency=520:sample_rate=48000:duration=0.4",
                    "-threads", "1", "-c:v", "ffv1", "-c:a", "pcm_s16le", media], check=True)
    for line in declarations.splitlines():
        if not line.lstrip().startswith("MEDIA_"):
            continue
        role, codec, ext, mime, label, *options = re.findall(r'"([^"]*)"', line)
        def media_output():
            out = work / ("media-output." + ext)
            if role == "stream-audio":
                streams = ["-map", "0:a:0", "-vn"]
            else:
                streams = ["-map", "0:V:0", "-vf", "pad=ceil(iw/2)*2:ceil(ih/2)*2"]
                streams += ["-map", "0:a:0?"] if role == "stream-av" else ["-an"]
            run("ffmpeg", "-loglevel", "error", "-nostdin", "-y", "-protocol_whitelist", "file", "-threads", "2",
                "-i", media, "-map_metadata", "-1", "-map_chapters", "-1", "-sn", "-dn", *streams,
                *options, "-threads", "2", "-f", codec, out)
            assert out.stat().st_size > 0
        verify("media/" + codec, media_output)
    sample = work / "sample.md"
    sample.write_text("# Deneme\n\nİstanbul ve İzmir.\n")
    for writer, ext in re.findall(r'^    PANDOC_\w+\("pandoc", "([^"]+)", "([^"]+)"', declarations, re.M):
        def document():
            dest = work / ("out." + ext)
            dest.unlink(missing_ok=True)
            run("pandoc", "--sandbox", "--standalone", "-f", "markdown", "-t", writer, "-o", dest, sample)
            assert dest.exists()
            if writer in {"docx", "epub", "odt", "pptx", "chunkedhtml"}:
                with zipfile.ZipFile(dest) as z:
                    assert len(z.namelist()) > 1
        verify("pandoc/" + writer, document)
    def typeset():
        source = work / "doc.typ"
        source.write_text("= One\n#pagebreak()\n= Two")
        pdf = work / "doc.pdf"
        run("typst", "compile", "--root", work, source, pdf)
        run("mupdf", "convert", "-F", "png", "-o", work / "page-%d.png", pdf)
        assert len(list(work.glob("page-*.png"))) == 2
    verify("typeset/two-pages", typeset)
    obj = work / "input.obj"
    obj.write_text("v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n")
    for fmt, ext in [("glb2", "glb"), ("objnomtl", "obj"), ("stlb", "stl"), ("plyb", "ply")]:
        def mesh():
            out = work / ("converted." + ext)
            run("model", obj, out, fmt)
            ppm = work / "preview.ppm"
            run("model", out, ppm, "preview", "48", "48")
            payload = ppm.read_bytes().split(b"255\n", 1)[1]
            assert len(payload) == 48 * 48 * 3 and len(set(payload)) > 1
        verify("mesh/" + fmt, mesh)
print(json.dumps({k: [sum(ok for key, ok in counts.items() if key.startswith(k + "/")),
                       sum(key.startswith(k + "/") for key in counts)] for k in sorted({x.split("/")[0] for x in counts})}))
raise SystemExit(not all(counts.values()))
