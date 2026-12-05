"""Run on an English-language Android emulator with the release APK installed."""
import os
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
    path = "/data/local/tmp/convert-test-ui.xml"
    # A failed dump can leave the previous screen's XML in place.
    xml = adb("shell", f"rm -f {path} && uiautomator dump {path} >/dev/null && cat {path}")
    return ElementTree.fromstring(xml)


def bounds(node):
    coords = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", node.get("bounds", ""))
    return tuple(map(int, coords.groups())) if coords else (0, 0, 0, 0)


def press_node(node, viewport=None):
    x1, y1, x2, y2 = bounds(node)
    if viewport:
        left, top, right, bottom = viewport
        x1, y1, x2, y2 = max(x1, left), max(y1, top), min(x2, right), min(y2, bottom)
    if x2 <= x1 or y2 <= y1 or node.get("enabled") == "false":
        return False
    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
    return True


def tap(pattern, app=None, timeout=100):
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


def start_flac_conversion(app):
    end = time.monotonic() + 120
    previous = None
    labels = []
    while time.monotonic() < end:
        try:
            nodes = list(screen().iter("node"))
        except (ElementTree.ParseError, subprocess.SubprocessError):
            previous = None
            continue
        picker = any("documentsui" in n.get("package", "") for n in nodes)
        package = "documentsui" if picker else app
        controls = {}
        for node in nodes:
            if package in node.get("package", ""):
                for key in ("text", "content-desc", "resource-id"):
                    label = node.get(key, "").casefold()
                    if label:
                        controls.setdefault(label, node)
        labels = list(controls)
        # WAV may be recognized automatically, or the converter can show an
        # input-format step. Only start conversion for the confirmed WAV/FLAC pair.
        if picker:
            pattern = r"open|select|done|ok|.*:id/(?:action_menu_select|button_select)"
        elif "next" in controls:
            pattern = r"next" if "selected input format: wav" in controls else r"\.wav\b.*"
        elif "selected input format: wav" in controls and "selected output format: flac" in controls:
            pattern = r"convert|start conversion"
        else:
            pattern = r"\.flac\b.*"
        label = next((key for key in controls if re.fullmatch(pattern, key)), None)
        node = controls.get(label)
        if node is None or node.get("enabled") == "false":
            previous = None
            time.sleep(.3)
            continue
        # WebView can rearrange cards just after returning from DocumentsUI.
        # Take a second fresh observation before sending a coordinate tap.
        signature = (label, bounds(node))
        if signature == previous and press_node(node):
            print(f"Tapped {label!r} in {package}", flush=True)
            if label in ("convert", "start conversion"):
                return
            previous = None
        else:
            previous = signature
        time.sleep(.3)
    raise AssertionError(f"Could not start WAV to FLAC conversion. Last controls: {labels[:45]}")


def wait_for_offline():
    end = time.monotonic() + 45
    state = "unknown"
    while time.monotonic() < end:
        info = adb("shell", "dumpsys", "connectivity")
        match = re.search(r"^\s*Active default network:\s*([^\r\n]+)", info, re.MULTILINE)
        state = match.group(1).strip() if match else "missing from dumpsys connectivity"
        if state == "none":
            return
        time.sleep(1)
    raise AssertionError(f"Offline test requires a disconnected emulator. Active default network: {state}")


def update_settings(app):
    def setting(label, *, press=False, checked=None, toward_top=False):
        end = time.monotonic() + 60
        last = "no settings screen"
        previous_scroll = None
        while time.monotonic() < end:
            try:
                nodes = [n for n in screen().iter("node") if n.get("package") == app]
            except (ElementTree.ParseError, subprocess.SubprocessError) as error:
                last = str(error)
                time.sleep(.3)
                continue
            labels = [n.get("text") for n in nodes if n.get("text")]
            scroll = next((n for n in nodes if n.get("class") == "android.widget.ScrollView"), None)
            viewport = bounds(scroll) if scroll is not None else None
            match = next((n for n in nodes if n.get("text", "").casefold().startswith(label.casefold())), None)
            last = f"visible text={labels}"
            if match is not None:
                last += f"; enabled={match.get('enabled')}, checked={match.get('checked')}, bounds={bounds(match)}, viewport={viewport}"
                if checked is None or match.get("checked") == checked:
                    if not press or press_node(match, viewport):
                        return match
                if not press or match.get("enabled") == "false":
                    time.sleep(.3)
                    continue
            # The settings dialog scrolls on small screens. Swipe inside it, only
            # when the target is missing/clipped and the viewport has changed.
            if scroll is not None and scroll.get("scrollable") == "true":
                visible = [(n.get("text"), bounds(n)) for n in nodes if n.get("text")]
                left, top, right, bottom = viewport
                if visible != previous_scroll and right > left and bottom - top > 16:
                    previous_scroll = visible
                    x = str((left + right) // 2)
                    near = str(top + (bottom - top) // 4)
                    far = str(bottom - (bottom - top) // 4)
                    start, finish = (near, far) if toward_top else (far, near)
                    adb("shell", "input", "swipe", x, start, x, finish, "300")
            time.sleep(.3)
        raise AssertionError(f"Settings timed out for {label!r} (press={press}, checked={checked}). {last}")

    automatic = "Check for engine updates automatically"
    wifi = "Use Wi-Fi only for updates"
    check = "Check for updates now"
    tap(r"^Offline settings$", app, 180)
    setting(automatic, checked="true", toward_top=True)
    setting(wifi, checked="false", toward_top=True)
    setting(automatic, press=True, toward_top=True)
    setting(wifi, press=True, toward_top=True)
    setting(automatic, checked="false", toward_top=True)
    setting(wifi, checked="true", toward_top=True)
    setting(check, press=True)
    result = setting("No internet connection.").get("text")
    stamp = setting("Last result").get("text")
    tap(r"^Done$", app)
    tap(r"^Offline settings$", app)
    setting(automatic, checked="false", toward_top=True)
    setting(wifi, checked="true", toward_top=True)
    assert setting(result).get("text") == result and setting(stamp).get("text") == stamp
    setting(wifi, press=True, toward_top=True)
    setting(check, press=True)
    assert setting("No internet connection.").get("text") == result
    setting(automatic, press=True, toward_top=True)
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
            wait_for_offline()
            adb("shell", "am", "start", "-n", app + "/.Start")
            if os.environ.get("CONVERT_VARIANT") == "fdroid":
                tap(r"^Offline settings$", app, 180)
                tap(r"The converter engine updates with the app through F-Droid", app)
                tap(r"^Done$", app)
            else:
                update_settings(app)
            tap(r"Select files to convert|Tap to select a file|Click to select a file", app, 180)
            downloads()
            # DocumentsUI also exposes a separate "Preview the file <name>" button.
            tap(r"^" + re.escape(source.name) + r"(?:$|[,\n])", "documentsui")
            start_flac_conversion(app)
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
