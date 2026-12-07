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
    call("shell", "rm -f /sdcard/abi-smoke.xml; uiautomator dump /sdcard/abi-smoke.xml >/dev/null", check=False)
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
    for line in call("shell", "dumpsys", "package", "installer").splitlines():
        if re.search(r"session|offlineconvert|sealed|committed|permission", line, re.I):
            print(line, flush=True)
    log = call("logcat", "-d", "-t", "18000")
    for line in log.splitlines():
        if any(key.casefold() in line.casefold() for key in ("PackageInstallerSession", "INSTALL_FAILED", "Droidify", "FileNotFoundException", "Background activity", "START u0", "SessionInstallerReceiver")) and "AccessibilityNodeInfoDumper" not in line:
            print(line, flush=True)
    raise RuntimeError(meaning)


def start(url):
    call("shell", f"am start -a android.intent.action.VIEW -d '{url}' -p {CLIENT}")


def configure_client():
    start_log = len(server_log.read_text()) if server_log.exists() else 0
    call("shell", "cmd", "appops", "set", CLIENT, "REQUEST_INSTALL_PACKAGES", "allow")
    start(f"fdroidrepos://10.0.2.2:8443/repo?fingerprint={fingerprint}")
    tap("add", "add repository", "save", "add repo")
    def fetched():
        log = server_log.read_text()[start_log:]
        return any(f"GET /repo/{name} HTTP" in log for name in ("index-v2.json", "index-v1.jar"))


    wait_for(lambda: "HEAD /repo/index-v1.jar HTTP" in server_log.read_text()[start_log:],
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

expected = f"GET /repo/{PKG}_1303.apk "

def package_state():
    return call("shell", "dumpsys", "package", PKG)


def finish_install(meaning):
    # Never tap Droid-ify's action while its download is active. It then
    # cancels the transfer. Confirm only in Android's own installer.
    started = time.monotonic()
    opened_notification = False

    def installed_or_confirm():
        nonlocal opened_notification
        if "versionCode=1303 " in package_state():
            return True
        for n in nodes():
            if n.get("package") not in (
                "com.google.android.packageinstaller", "com.android.packageinstaller"
            ):
                continue
            if n.get("enabled") != "true" or n.get("text", "").casefold() not in ("install", "update"):
                continue
            x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds", "")))
            call("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
            return False
        if legacy and not opened_notification and time.monotonic() - started > 80:
            opened_notification = True
            call("shell", "cmd", "statusbar", "expand-notifications")
            try:
                tap("tap to install", "downloaded convert offline native", timeout=15)
            except RuntimeError:
                call("shell", "cmd", "statusbar", "collapse")
        return False

    wait_for(installed_or_confirm, meaning, 240)


# Both APKs use the same disposable key. Attribute the baseline to
# Droid-ify, as on a device that originally installed from this repo.
call("install", "-i", CLIENT, str(root / "old-universal.apk"))
assert f"installerPackageName={CLIENT}" in package_state()
old_state = package_state()
assert "versionCode=12 " in old_state, old_state
first_install = re.search(r"firstInstallTime=(.+)", old_state).group(1)
marker = f"/data/data/{PKG}/abi-migration-marker"
call("shell", f"echo migration-fixture > {marker}")
# Model an independent device that already has 0.12 and adds the repo.
# Clear only the client; app under test and its marker stay installed.
call("shell", "pm", "clear", CLIENT)
configure_client()

legacy = os.environ.get("TEST_LEGACY_INSTALLER") == "1"
if legacy:
    # Exercise the documented user-visible, no-root Legacy installer selection.
    try:
        tap("more options", timeout=8)
    except RuntimeError:
        call("shell", "input", "keyevent", "KEYCODE_MENU")
    tap("settings", timeout=20)
    for _ in range(8):
        try:
            tap("session installer", "installer", timeout=5)
            break
        except RuntimeError:
            call("shell", "input", "swipe", "150", "520", "150", "240", "330")
    else:
        raise RuntimeError("Droid-ify installer settings were not reachable")
    tap("legacy installer", timeout=30)
    call("shell", "input", "keyevent", "KEYCODE_BACK")
update_log = len(server_log.read_text())
start(f"market://details?id={PKG}")
tap("update", "install")
wait_for(lambda: expected in server_log.read_text()[update_log:],
         "Droid-ify chose x86_64 for the Universal upgrade", 90)
def verify_retained_data():
    assert "versionCode=1303 " in package_state()
    assert f"firstInstallTime={first_install}" in package_state()
    assert call("shell", f"cat {marker}").strip() == "migration-fixture"
    print("Verified the original installation timestamp and retained app data.", flush=True)


try:
    finish_install(f"Droid-ify {'Legacy' if legacy else 'default'} installer upgraded Universal code 12 in place")
except RuntimeError:
    # Separate Android package compatibility from the Droid-ify install path.
    # A successful ADB update is diagnostic only and must not pass the smoke test.
    call("shell", "am", "force-stop", CLIENT)
    apk = root / "repo" / f"{PKG}_1303.apk"
    print(call("install", "-r", str(apk)).strip(), flush=True)
    verify_retained_data()
    print("Android direct replacement passed; Droid-ify update path remains unverified.", flush=True)
    raise
verify_retained_data()
