"""Fingerprint binary assets in an extracted Convert to it! distribution."""
import hashlib
import sys
from pathlib import Path

root = Path(sys.argv[1])
if not (root / "index.html").is_file():
    sys.exit("Pass the extracted web engine directory")
for path in sorted(root.rglob("*")):
    if path.suffix in {".wasm", ".gz", ".elf", ".exe", ".zip", ".data"}:
        with path.open("rb") as src:
            print(hashlib.file_digest(src, "sha256").hexdigest(), path.relative_to(root))
