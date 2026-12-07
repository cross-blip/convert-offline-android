import importlib.util
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest
import zipfile

spec = importlib.util.spec_from_file_location("variants", Path(__file__).with_name("apk-variants.py"))
variants = importlib.util.module_from_spec(spec)
spec.loader.exec_module(variants)


def axml(code):
    resource = struct.pack("<HHII", 0x180, 8, 12, 0x0101021b)
    node = struct.pack("<HHIII", 0x102, 16, 56, 1, 0xffffffff)
    extension = struct.pack("<IIHHHHHH", 0xffffffff, 1, 20, 20, 1, 0, 0, 0)
    attribute = struct.pack("<IIIHBBI", 0, 0, 0xffffffff, 8, 0, 0x10, code)
    return struct.pack("<HHI", 3, 8, 8 + len(resource + node + extension + attribute)) + resource + node + extension + attribute


class APKVariants(unittest.TestCase):
    def test_version_patch_and_payload(self):
        with TemporaryDirectory() as d:
            d = Path(d)
            uni = d / "universal.apk"
            manifest = axml(1300)
            with zipfile.ZipFile(uni, "w") as apk:
                apk.writestr("AndroidManifest.xml", manifest)
                apk.writestr("assets/engine.dat", b"same data")
                for abi in variants.ABIS:
                    apk.writestr(f"lib/{abi}/libengine.so", abi.encode())
            for offset, abi in enumerate(("armeabi-v7a", "arm64-v8a", "x86_64"), 1):
                out = d / f"{abi}.apk"
                variants.make(uni, out, abi, (1300, 1300 + offset))
                variants.check(uni, out, abi, (1300, 1300 + offset))
                with zipfile.ZipFile(out) as apk:
                    self.assertEqual(apk.read("AndroidManifest.xml"), axml(1300 + offset))
                with self.assertRaises(ValueError):
                    variants.check(uni, out, abi, (1300, 1304))

    def test_legacy_unchanged(self):
        self.assertEqual(variants.update_manifest(axml(12), 12, 12), axml(12))
        with self.assertRaises(ValueError):
            variants.update_manifest(axml(12), 1300, 1301)


if __name__ == "__main__":
    unittest.main()
