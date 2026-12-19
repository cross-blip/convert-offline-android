"""Download exact locked Termux packages, allowing an alternate distribution mirror."""
import argparse
import concurrent.futures
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

ORIGINS = (
    "https://packages.termux.dev/apt/termux-main/",
    "https://mirror.nju.edu.cn/termux/apt/termux-main/",
)


def library_name(needed):
    # Keep the Termux OpenSSL 4 ABI separate from existing OpenSSL 3 consumers.
    return {"libssl.so.4": "libssl4.so", "libcrypto.so.4": "libcrypto4.so"}.get(
        needed, needed.split(".so")[0] + ".so")


def verify(path, expected):
    with path.open("rb") as stream:
        actual = hashlib.file_digest(stream, "sha256").hexdigest()
    if actual != expected:
        raise ValueError(f"Checksum mismatch for {path.name}: {actual}")


def download(record, cache):
    dest = cache / Path(record["path"]).name
    if dest.exists():
        verify(dest, record["sha256"])
        return dest
    cache.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=cache) as folder:
        candidate = Path(folder) / dest.name
        for origin in ORIGINS:
            url = origin + record["path"]
            result = subprocess.run(["curl", "-fsSL", "--retry", "2", "--max-time", "150",
                "--proto", "=https", "--proto-redir", "=https", url, "-o", candidate])
            if result.returncode == 0:
                verify(candidate, record["sha256"])
                candidate.replace(dest)
                return dest
        raise RuntimeError(f"Locked Termux package unavailable: {record['path']}")


def preflight(engine, site, arch):
    root = Path(__file__).resolve().parent
    groups = (
        (root.parent / "termux-packages.json", engine / "downloads"),
        (root / "media-packages.lock.json", engine / "media-packages" / arch),
        (root / "packages.lock.json", site / "extra" / arch),
        (root / "image-packages.lock.json", site / "images" / arch),
    )
    with concurrent.futures.ThreadPoolExecutor(10) as pool:
        for lock, cache in groups:
            entries = json.loads(lock.read_text())[arch].values()
            fetches = [pool.submit(download, record, cache) for record in entries]
            failures = [str(future.exception()) for future in fetches if future.exception()]
            if failures:
                raise RuntimeError("\n".join(failures))
            print(f"{arch}: {len(fetches)} hashes verified for {lock.name}", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("engine", type=Path)
    parser.add_argument("site", type=Path)
    parser.add_argument("arch", choices=("arm", "aarch64", "x86_64"))
    options = parser.parse_args()
    preflight(options.engine, options.site, options.arch)
