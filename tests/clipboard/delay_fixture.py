"""Test-only pause after the pinned Mediabunny worker starts processing the fixture."""
import sys
from pathlib import Path

assets = Path(sys.argv[1])
start = 'r?.log(\x60Processing \x24{l.name}...\x60);'
patched = 0
for path in assets.glob("mediabunny-*.js"):
    source = path.read_text()
    if source.count(start) != 1:
        continue
    pause = 'if(l.name==="clipboard-check.wav")await new Promise(resolve=>setTimeout(resolve,35000));'
    path.write_text(source.replace(start, start + pause))
    patched += 1
assert patched == 2, patched
