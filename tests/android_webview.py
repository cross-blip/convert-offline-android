"""Run on an English-language Android emulator with the release APK installed."""
import re
import subprocess
import tempfile
import time
import uuid
import wave
from pathlib import Path
from xml.etree import ElementTree


def adb(*args, timeout=45):
    return subprocess.check_output(["adb", *args], text=True, timeout=timeout).strip()


def screen():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/convert-test-ui.xml")
    return ElementTree.fromstring(adb("shell", "cat", "/data/local/tmp/convert-test-ui.xml"))


def press_node(node):
    x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", node.get("bounds", "")))
    if x2 <= x1 or y2 <= y1 or node.get("enabled") == "false":
        return False
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
    return True


def tap(pattern, app=None, timeout=100, confirm_selection=False):
    end = time.monotonic() + timeout
    labels = []
    last_screen = None
    while time.monotonic() < end:
        try:
            nodes = list(screen().iter("node"))
        except (ElementTree.ParseError, subprocess.SubprocessError):
            time.sleep(1)
            continue
        labels = []
        for node in nodes:
            package = node.get("package", "")
            values = [node.get(k, "") for k in ("text", "content-desc", "resource-id")]
            label = next((v for v in values if v), "")
            if label:
                labels.append(label)
            if confirm_selection and "documentsui" in package:
                if any(re.fullmatch(r"open|select|done|ok|.*:id/action_menu_select|.*:id/button_select", v, re.I) for v in values):
                    if press_node(node):
                        print("Confirmed the selected document", flush=True)
                        confirm_selection = False
                        break
            if app and app not in package:
                continue
            match = next((v for v in values if re.search(pattern, v, re.I)), None)
            if match and press_node(node):
                print(f"Tapped {match!r} in {package}", flush=True)
                return match
        packages = tuple(sorted({n.get("package", "") for n in nodes}))
        if packages != last_screen:
            print(f"Waiting for {pattern!r} on {packages}. First labels: {labels[:26]}", flush=True)
            last_screen = packages
        time.sleep(.6)
    raise AssertionError(f"Could not tap {pattern!r}. First labels: {labels[:35]}. Last labels: {labels[-8:]}")


def downloads():
    tap(r"show roots|open navigation drawer|show navigation|navigate up", "documentsui")
    tap(r"^Downloads$", "documentsui")


def update_settings(app):
    def find(label):
        end = time.monotonic() + 25
        while time.monotonic() < end:
            for node in screen().iter("node"):
                if node.get("package") == app and node.get("text", "").lower().startswith(label.lower()):
                    return node
            time.sleep(.3)
        raise AssertionError(f"Update settings did not show {label!r}")

    automatic = "Check for engine updates automatically"
    wifi = "Use Wi-Fi only for updates"
    check = "Check for updates now"
    tap(r"^Offline settings$", app, 180)
    assert find(automatic).get("checked") == "true"
    assert find(wifi).get("checked") == "false"
    assert press_node(find(automatic))
    assert press_node(find(wifi))
    assert find(automatic).get("checked") == "false"
    assert find(wifi).get("checked") == "true"
    assert press_node(find(check))
    result = find("No internet connection.").get("text")
    stamp = find("Last result").get("text")
    tap(r"^Done$", app)
    tap(r"^Offline settings$", app)
    assert find(automatic).get("checked") == "false"
    assert find(wifi).get("checked") == "true"
    assert find(result).get("text") == result and find(stamp).get("text") == stamp
    assert press_node(find(wifi))
    assert press_node(find(check))
    assert find("No internet connection.").get("text") == result
    assert press_node(find(automatic))
    tap(r"^Done$", app)
    print("Manual check, persistent offline result and independent Wi-Fi preference OK", flush=True)


def main():
    stem = "convert-test-" + uuid.uuid4().hex[:10]
    inbox = "/sdcard/Download/" + stem + ".wav"
    output = "/sdcard/Download/" + stem + ".flac"
    app = "org.offlineconvert.android"
    with tempfile.TemporaryDirectory() as temp:
        source = Path(temp) / (stem + ".wav")
        with wave.open(str(source), "wb") as audio:
            audio.setparams((1, 2, 8000, 0, "NONE", "PCM"))
            audio.writeframes(bytes(1600))
        adb("push", str(source), inbox)
        try:
            adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
                "-d", "file://" + inbox)
            adb("shell", "am", "start", "-n", app + "/.Start")
            update_settings(app)
            tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 180)
            downloads()
            # DocumentsUI also exposes a separate "Preview the file <name>" button.
            tap(r"^" + re.escape(source.name) + r"(?:$|[,\n])", "documentsui")
            # WAV has FLAC among the suggested output formats on the first screen.
            tap(r"^\.FLAC\b", app, confirm_selection=True)
            tap(r"^Convert$|^Start conversion$", app)
            tap(r"^Save file$", app, 180)
            downloads()
            tap(r"^SAVE$|:id/button_save$", "documentsui")
            target = Path(temp) / "result.flac"
            for _ in range(60):
                result = subprocess.run(["adb", "pull", output, str(target)], capture_output=True)
                if result.returncode == 0:
                    data = target.read_bytes()
                    # The first mandatory FLAC metadata block is STREAMINFO, 34 bytes.
                    if len(data) > 42 and data[:4] == b"fLaC" and data[4] & 0x7f == 0 and data[5:8] == b"\0\0\x22":
                        print(f"Android WebView WAV → FLAC, picker and saved file OK ({len(data)} bytes)")
                        return
                time.sleep(1)
            raise AssertionError("The system picker did not save a valid FLAC file")
        finally:
            adb("shell", "rm", "-f", inbox, output)


if __name__ == "__main__":
    main()
