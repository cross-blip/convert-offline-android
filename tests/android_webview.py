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
            print(f"Waiting for {pattern!r} on {packages}. Labels: {labels[-45:]}", flush=True)
            last_screen = packages
        time.sleep(.6)
    raise AssertionError(f"Could not tap {pattern!r}. Visible labels: {labels[-55:]}")


def downloads():
    tap(r"show roots|open navigation drawer|show navigation|navigate up", "documentsui")
    tap(r"^Downloads$", "documentsui")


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
            tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 180)
            downloads()
            # DocumentsUI also exposes a separate "Preview the file <name>" button.
            tap(r"^" + re.escape(source.name) + r"(?:$|[,\n])", "documentsui")
            # Filter the actual format picker so the test is independent of list order.
            search = tap(r"Search ((input|output) )?formats", app, confirm_selection=True)
            if "input" in search.lower():
                tap(r"\.WAV\b", app)
                tap(r"^Next$", app)
                tap(r"Search (output )?formats", app)
            adb("shell", "input", "text", "flac")
            adb("shell", "input", "keyevent", "111")  # hide the keyboard
            tap(r"\.FLAC\b", app)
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
