"""Exercise Droid-ify over a local signed repo and check which APK it downloads."""
import os
from pathlib import Path
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "org.offlineconvert.android.nativeapp"
CLIENT = "com.looker.droidify"
root = Path(sys.argv[1])
fingerprint = sys.argv[2]
adb = os.environ["ADB"]
server_log = root / "https.log"


def call(*args, check=True):
    return subprocess.run([adb, *args], check=check, text=True, stdout=subprocess.PIPE).stdout


def nodes():
    call("shell", "uiautomator dump /sdcard/abi-smoke.xml >/dev/null", check=False)
    out = call("shell", "cat /sdcard/abi-smoke.xml", check=False)
    try:
        return list(ET.fromstring(out).iter("node"))
    except ET.ParseError:
        return []


def tap(*labels, timeout=50):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        for n in nodes():
            a = n.attrib
            if not any(a.get(k, "").strip().casefold() in labels for k in ("text", "content-desc", "resource-id")):
                continue
            if a.get("enabled") != "true":
                continue
            x1,y1,x2,y2 = map(int, re.findall(r"\d+", a["bounds"]))
            call("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            return
        time.sleep(1)
    print([n.attrib for n in nodes() if n.get("text")])
    raise RuntimeError(f"No enabled control {labels}")


def wait_for(fn, meaning, seconds=180):
    end = time.monotonic() + seconds
    while time.monotonic() < end:
        if fn():
            print(meaning, flush=True)
            return
        time.sleep(2)
    print(server_log.read_text()[-4000:], flush=True)
    print([n.attrib for n in nodes() if n.get("text") or n.get("content-desc")], flush=True)
    print(call("logcat", "-d", "-t", "450")[-6000:], flush=True)
    raise RuntimeError(meaning)


def start(url):
    call("shell", f"am start -a android.intent.action.VIEW -d '{url}' -p {CLIENT}")


call("shell", "cmd", "appops", "set", CLIENT, "REQUEST_INSTALL_PACKAGES", "allow")
start(f"fdroidrepos://10.0.2.2:8443/repo?fingerprint={fingerprint}")
tap("add", "add repository", "save", "add repo")
def fetched():
    log = server_log.read_text()
    return any(f"GET /repo/{name} HTTP" in log for name in ("index-v2.json", "index-v1.jar"))


wait_for(lambda: "HEAD /repo/index-v1.jar HTTP" in server_log.read_text(),
         "Droid-ify accepted the repository address", 45)
for _ in range(20):
    if fetched():
        break
    time.sleep(1)
else:
    # Adding a repo while the initial sync is active may not schedule a second sync.
    call("shell", "am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p " + CLIENT)
    tap("sync repositories", f"{CLIENT}:id/toolbar_sync", timeout=45)
wait_for(fetched, "Droid-ify fetched the signed repo")
time.sleep(3)
start(f"market://details?id={PKG}")
tap("install")
expected = f"GET /repo/{PKG}_1303.apk "
wait_for(lambda: expected in server_log.read_text(), "Droid-ify chose x86_64 on a clean device", 240)
tap("install", "open", "done", timeout=120)
wait_for(lambda: "versionCode=1303 " in call("shell", "dumpsys", "package", PKG), "x86_64 installed through Droid-ify")
call("uninstall", PKG)
call("install", str(root / "old-universal.apk"))
start(f"market://details?id={PKG}")
tap("update", "install")
tap("update", "install", "open", "done", timeout=120)
wait_for(lambda: "versionCode=1303 " in call("shell", "dumpsys", "package", PKG), "Universal code 12 upgraded in place")
