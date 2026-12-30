"""Offline checks for the prebuilt dependency resolver."""
import json
from pathlib import Path
import shutil
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import runtimes


class RuntimeTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.build = Path(tmp.name)
        stage = self.build / "stage"
        stage.mkdir()
        for item in runtimes.FILES["angle"]:
            path = stage / item
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(b"fixture")
        (stage / "manifest.json").write_text(json.dumps(runtimes.identity("angle")))
        cache = self.build / "runtime-cache"
        cache.mkdir()
        archive = cache / "temp"
        with tarfile.open(archive, "w:gz") as tar:
            tar.add(stage, arcname=".")
        sha = runtimes.digest(archive)
        self.archive = archive.rename(cache / sha)
        self.entry = dict(tag="angle-runtime-1.0.0", asset="angle.tar.gz", sha256=sha)

    def restore(self):
        return runtimes.restore(self.build, "angle", self.entry)

    def test_lipo_takes_library_before_architectures(self):
        src = self.build / "third_party/muplar-wayland/target/release"
        src.mkdir(parents=True)
        library = "libmuplar_wayland.a"
        (src / library).write_bytes(b"fixture")
        stage = self.build / "package"
        with patch.object(runtimes, "ROOT", self.build), \
                patch.object(runtimes, "identity", return_value={"revision": "abc"}), \
                patch("subprocess.check_output", return_value="abc"), patch("subprocess.run") as run:
            runtimes.stage_native(self.build, "wayland", stage)
        run.assert_called_once_with(["lipo", stage / "lib" / library, "-verify_arch", "arm64"], check=True)

    def test_cached_restore_and_revalidation(self):
        path = self.restore()
        self.assertEqual(self.restore(), path)
        shutil.rmtree(path / "include")
        with self.assertRaisesRegex(ValueError, "Missing"):
            self.restore()

    def test_corrupt_archive_rejected_before_extraction(self):
        self.archive.write_bytes(b"wrong bytes")
        with self.assertRaisesRegex(ValueError, "SHA-256"):
            self.restore()
        self.assertFalse((self.build / "prebuilt").exists())

    def test_recipe_mismatch_is_fatal(self):
        with patch.object(runtimes, "identity", return_value={"revision": "other"}):
            with self.assertRaisesRegex(ValueError, "does not match"):
                self.restore()

    def test_wrong_tag_rejected(self):
        self.entry["tag"] = "wayland-runtime-1.0.0"
        with self.assertRaisesRegex(ValueError, "Invalid"):
            self.restore()

    def test_package_versions(self):
        for name in runtimes.FILES:
            for version in ("0.0.1", "1.0.0", "12.34.567"):
                with self.subTest(name=name, version=version):
                    tag = runtimes.runtime_tag(name, version)
                    prefix = "jdk-runtime-25" if name == "jdk" else f"{name}-runtime"
                    self.assertEqual(tag, f"{prefix}-{version}")
                    self.assertTrue(runtimes.valid_tag(name, tag))

    def test_jdk_major_is_applied_once(self):
        for value in ("1.0.0", "25-1.0.0"):
            self.assertEqual(runtimes.runtime_tag("jdk", value), "jdk-runtime-25-1.0.0")
        for value in ("21-1.0.0", "25-25-1.0.0", "25-1.0", "25-1.0.01"):
            with self.assertRaises(ValueError):
                runtimes.runtime_tag("jdk", value)
        self.assertTrue(runtimes.valid_tag("jdk", "jdk-runtime-1.0.0"))
        self.assertTrue(runtimes.valid_tag("jdk", "jdk-runtime-21-1.0.0"))
        self.assertFalse(runtimes.valid_tag("jdk", "jdk-runtime-25-25-1.0.0"))
        self.assertFalse(runtimes.valid_tag("wine", "wine-runtime-25-1.0.0"))

    def test_invalid_package_versions(self):
        for version in ("001", "1.2", "v1.2.3", "1.2.03", "1.2.3.4", "1.2.3-dev", ""):
            with self.subTest(version=version):
                with self.assertRaises(ValueError):
                    runtimes.runtime_tag("angle", version)
                self.assertFalse(runtimes.valid_tag("angle", "angle-runtime-" + version))

    def test_legacy_wine_pin_is_read_only(self):
        self.entry["tag"] = "wine-runtime-001"
        with patch.object(runtimes, "validate"):
            self.assertTrue(runtimes.restore(self.build, "wine", self.entry).exists())
        self.assertFalse(runtimes.valid_tag("wine", self.entry["tag"]))
        self.entry["tag"] = "wine-runtime-002"
        with self.assertRaisesRegex(ValueError, "Invalid"):
            runtimes.restore(self.build, "wine", self.entry)

    def test_incomplete_jdk_rejected(self):
        with self.assertRaisesRegex(ValueError, "bin/java"):
            runtimes.validate(self.build, "jdk")


if __name__ == "__main__":
    unittest.main()
