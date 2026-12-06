import json
from pathlib import Path
import sys

package = "org.offlineconvert.android.nativeapp"
r = json.loads(Path(sys.argv[1]).read_text())
m = {v["manifest"]["versionCode"]: set(v["manifest"]["nativecode"])
     for v in r["packages"][package]["versions"].values()}
arches = {1301: "armeabi-v7a", 1302: "arm64-v8a", 1303: "x86_64"}
assert m == {1300: set(arches.values()), **{key: {abi} for key, abi in arches.items()}}, m
assert r["packages"][package]["metadata"]["preferredSigner"]
for device, winner in [({"armeabi-v7a"}, 1301), ({"arm64-v8a","armeabi-v7a"}, 1302),
                       ({"arm64-v8a"}, 1302), ({"x86_64","arm64-v8a","armeabi-v7a"}, 1303)]:
    assert max(v for v, abis in m.items() if abis & device) == winner
print("Four signed catalog records; compatible highest-code selection passes all device profiles")
