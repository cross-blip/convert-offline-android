"""Check quoted empty records via the native app and Android DocumentsUI."""
import sqlite3
import subprocess
import tempfile
import time
from pathlib import Path

from android_native import ACTIVITY, PACKAGE, confirm_save
from android_webview import adb, downloads, tap, wait_for_offline


def main():
    wait_for_offline()
    with tempfile.TemporaryDirectory() as temp:
        src = Path(temp) / "records.csv"
        src.write_bytes(b'value\r\nalpha\r\n""\r\n\r\n"comma,quote"""\r\n""')
        inbox = "/sdcard/Download/records.csv"
        adb("push", str(src), inbox)
        adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
            "-d", "file://" + inbox)
        adb("shell", "am", "start", "-n", ACTIVITY)
        tap("^Choose files$", PACKAGE)
        downloads()
        tap(r"^records\.csv(?:$|[,\n])", "documentsui")
        tap("^(Choose output format|Change output format.*|Output · .*)$", PACKAGE, 30)
        tap("^Search formats", PACKAGE, 20)
        adb("shell", "input", "text", "sqlite")
        tap(r"^DB\s+·\s+SQLite$", PACKAGE, 20)
        tap("^Convert$", PACKAGE)
        downloads()
        confirm_save()
        path = Path(temp) / "saved.db"
        for _ in range(30):
            pull = subprocess.run(["adb", "pull", "/sdcard/Download/records.db", str(path)], capture_output=True)
            if not pull.returncode and path.stat().st_size > 0:
                with sqlite3.connect(path) as db:
                    rows = db.execute("SELECT value FROM records ORDER BY rowid").fetchall()
                assert rows == [("alpha",), ("",), ('comma,quote"',), ("",)], rows
                print("DocumentsUI CSV → SQLite: four rows including both quoted empty strings verified")
                return
            time.sleep(1)
        raise AssertionError("No saved SQLite database")


if __name__ == "__main__":
    main()
