"""Test-only adapter for the two pinned Rollup graph bundles."""
import json
import re
import sys
from pathlib import Path

engine = Path(sys.argv[1])
definitions = json.loads((engine / "cache.json").read_text())
full = next(h for h in definitions if h["name"] == "FFmpeg")["supportedFormats"]
companion = {"wav": "wav", "aiff": "aiff"}
pcm = [f for f in full if companion.get(f["format"]) == f.get("internal")]
print("FFmpeg catalog entries: complete", len(full), "PCM companion", len(pcm))
print("PCM companion directions:", sorted({(f["format"], f["from"], f["to"]) for f in pcm}))
assert {f["format"] for f in pcm} == set(companion)
bundles = sorted((engine / "assets").glob("TraversionGraph-*.js"))
assert len(bundles) == 2
edge = re.compile(r"(if\((\w+)\.index===(\w+)\.index&&\w+\(\2\.format\)===\w+\)return;)(let \w+=this\.costFunction\(\2,\3,\w+,(\w+)\.name,\w+\);)")
for bundle in bundles:
    original = bundle.read_text()
    def patch(match):
        first, source, target, cost, handler = match.groups()
        conditions = (
            f'({source}.format.internal==="wav"&&{target}.format.internal==="aiff")',
            f'({source}.format.internal==="aiff"&&{target}.format.internal==="wav")',
        )
        usable = 'globalThis.crossOriginIsolated&&typeof globalThis.SharedArrayBuffer==="function"'
        return first + f'if({handler}.name==="FFmpeg"&&!({usable})&&!({"||".join(conditions)}))return;' + cost
    code, count = edge.subn(patch, original)
    assert count == 1, bundle
    bundle.write_text(code)
