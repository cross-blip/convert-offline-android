"""Copy a real offline conversion log, then paste it in a separate Android Activity."""
import base64
import re
import tempfile
from pathlib import Path
import wave

from android_webview import adb, downloads, screen, start_flac_conversion, tap, wait_for_offline

APP = "org.offlineconvert.android"
NAME = "clipboard-check.wav"
INBOX = "/sdcard/Download/" + NAME


def main():
    with tempfile.TemporaryDirectory() as folder:
        source = Path(folder) / NAME
        with wave.open(str(source), "wb") as audio:
            audio.setparams((1, 2, 8000, 0, "NONE", "PCM"))
            audio.writeframes(bytes(1600))
        adb("push", str(source), INBOX)
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", "file://" + INBOX)
    adb("shell", "wm", "size", "900x1600")
    adb("shell", "wm", "density", "200")
    wait_for_offline()
    adb("shell", "am", "start", "-n", APP + "/.Start")
    tap(r"Select files to convert|Tap to select a file|Click to select a file", APP, 100)
    downloads()
    tap("^" + re.escape(NAME) + r"(?:$|[,\n])", "documentsui")
    start_flac_conversion(APP)
    tap(r"^Converting….*%$", APP, 20)
    tap(r"^Copy log$", APP, 30)
    tap(r"^Log copied$", APP, 20)
    labels = [node.get("text", "") for node in screen().iter("node") if node.get("package") == APP]
    assert any(re.match(r"^Converting….*%$", label) for label in labels), labels
    pasted = adb("shell", "am", "instrument", "-w", "test.clipboard/.PasteCheck", timeout=35)
    match = re.search(r"clipboard_text_b64=([A-Za-z0-9+/=]+)", pasted)
    assert match, pasted
    content = base64.b64decode(match.group(1)).decode()
    normalize = lambda value: re.sub(r"\s+", "", value)
    visible_log = [label for label in labels if re.match(r"^\[[^]]+\].+\d\d:\d\d:\d\d$", label)]
    assert visible_log, labels
    assert all(normalize(label) in normalize(content) for label in visible_log), (visible_log, content)
    lines = content.splitlines()
    assert len(lines) >= 2 and all(re.fullmatch(r"\[[^]]+\] .+ \d\d:\d\d:\d\d", line) for line in lines), content
    assert NAME in content and "Copy log" not in content and "Log copied" not in content, content
    print(f"Android copied and pasted during active conversion: {len(lines)} plain-text conversion lines. Checked {len(visible_log)} visible rows.")


if __name__ == "__main__":
    main()
