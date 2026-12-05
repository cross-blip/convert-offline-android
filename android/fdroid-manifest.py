"""Derive the F-Droid manifest from the same release manifest as the regular APK."""
from pathlib import Path
import sys
from xml.etree import ElementTree as ET

android = "http://schemas.android.com/apk/res/android"
ET.register_namespace("android", android)
manifest = ET.parse(sys.argv[1])
for permission in manifest.findall("uses-permission"):
    if permission.get(f"{{{android}}}name") in {
        "android.permission.INTERNET", "android.permission.ACCESS_NETWORK_STATE",
    }:
        manifest.getroot().remove(permission)
manifest.write(Path(sys.argv[2]), encoding="utf-8", xml_declaration=True)
