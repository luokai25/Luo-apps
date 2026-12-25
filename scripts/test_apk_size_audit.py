import tempfile
import unittest
import zipfile
from pathlib import Path

from scripts.apk_size_audit import audit_apk, classify_entry, render_report


class ApkSizeAuditTest(unittest.TestCase):
    def make_apk(self, directory: Path, name: str, entries: list[tuple[str, bytes]]) -> Path:
        path = directory / name
        with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
            for entry, content in entries:
                archive.writestr(entry, content)
        return path

    def test_audits_one_abi_and_reports_hash_and_composition(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = self.make_apk(Path(temporary), "Luo-Apps-1.0.0-arm64-v8a.apk", [
                ("classes.dex", b"dex"),
                ("lib/arm64-v8a/libodr_jni.so", b"native"),
                ("assets/readme.txt", b"assets"),
            ])
            result = audit_apk(path)
            self.assertEqual("arm64-v8a", result["abi"])
            self.assertEqual(1, result["dex_count"])
            self.assertEqual(1, result["native_count"])
            self.assertEqual(64, len(result["sha256"]))
            report = render_report([result])
            self.assertIn("arm64-v8a", report)
            self.assertIn("libodr_jni.so", report)

    def test_audits_single_release_apk_with_all_supported_abis(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = self.make_apk(Path(temporary), "Luo-Apps-1.0.0.apk", [
                ("classes.dex", b"dex"),
                ("lib/arm64-v8a/libone.so", b"a"),
                ("lib/armeabi-v7a/libone.so", b"b"),
                ("lib/x86_64/libone.so", b"c"),
            ])
            result = audit_apk(path)
            self.assertEqual("all", result["abi"])
            self.assertEqual(["arm64-v8a", "armeabi-v7a", "x86_64"], result["abis"])
            self.assertEqual(3, result["native_count"])
            self.assertIn("all", render_report([result]))

    def test_keeps_old_universal_filename_compatible(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = self.make_apk(Path(temporary), "Luo-Apps-1.0.0-universal.apk", [
                ("lib/arm64-v8a/libone.so", b"a"),
                ("lib/armeabi-v7a/libone.so", b"b"),
                ("lib/x86_64/libone.so", b"c"),
            ])
            self.assertEqual("all", audit_apk(path)["abi"])

    def test_rejects_single_release_apk_missing_an_abi(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = self.make_apk(Path(temporary), "Luo-Apps-1.0.0.apk", [
                ("lib/arm64-v8a/libone.so", b"a"),
                ("lib/x86_64/libone.so", b"b"),
            ])
            with self.assertRaisesRegex(ValueError, "single APK must contain exactly"):
                audit_apk(path)

    def test_rejects_mixed_abi_apk(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = self.make_apk(Path(temporary), "Luo-Apps-1.0.0-arm64-v8a.apk", [
                ("lib/arm64-v8a/libone.so", b"a"),
                ("lib/x86_64/libtwo.so", b"b"),
            ])
            with self.assertRaisesRegex(ValueError, "expected only arm64-v8a"):
                audit_apk(path)

    def test_rejects_duplicate_zip_paths(self):
        with tempfile.TemporaryDirectory() as temporary:
            path = Path(temporary) / "Luo-Apps-1.0.0-arm64-v8a.apk"
            with zipfile.ZipFile(path, "w") as archive:
                archive.writestr("classes.dex", b"one")
                archive.writestr("classes.dex", b"two")
                archive.writestr("lib/arm64-v8a/libone.so", b"native")
            with self.assertRaisesRegex(ValueError, "duplicate ZIP paths"):
                audit_apk(path)

    def test_classifies_dex_resources_and_native_entries(self):
        self.assertEqual("DEX", classify_entry("classes2.dex"))
        self.assertEqual("Resource table", classify_entry("resources.arsc"))
        self.assertEqual("Native libraries", classify_entry("lib/arm64-v8a/libc++_shared.so"))
        self.assertEqual("Resources", classify_entry("res/drawable/icon.png"))


if __name__ == "__main__":
    unittest.main()
