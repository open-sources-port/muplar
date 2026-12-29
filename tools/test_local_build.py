"""Test the local build entry points without compiling or opening the GUI."""
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest


class LocalBuildTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name) / "project"
        self.tools = self.root / "tools"
        self.tools.mkdir(parents=True)
        for name in ("build-all-local-only.sh", "build-and-run-instance-manager.sh",
                     "clean-build.sh", "run-instance-manager.sh", "configure-build.sh"):
            shutil.copy2(Path(__file__).with_name(name), self.tools)
        self.log = self.root / "commands"
        self.env = dict(os.environ, PATH=f"{self.tools}:/usr/bin:/bin",
                        LOG=str(self.log), CMAKE_BIN="cmake", NINJA_BIN="ninja")
        for name in ("cmake", "ninja", "python3", "prepare-android-sysroot.sh",
                     "build-test-fixtures.sh", "codesign", "pgrep", "open"):
            stub = self.tools / name
            stub.write_text("""#!/bin/sh
echo "${0##*/} $*" >> "$LOG"
case "${0##*/}" in
    pgrep) exit 1 ;;
    cmake)
        [ -z "$FAIL_BUILD" ] || exit 1
        if [ "$*" = "--build build" ]; then
            app="build/bin/Muplar Instance Manager.app/Contents/MacOS"
            mkdir -p "$app"
            touch "$app/Muplar Instance Manager"
            chmod +x "$app/Muplar Instance Manager"
        fi ;;
esac
""")
            stub.chmod(0o755)
        self.dependencies = ["build/" + name for name in (
            "runtime-cache", "native-cache", "prebuilt", "wine-prefix", "ccache")]
        self.dependencies += ["third_party/angle/out/muplar", "third_party/elfuse/build",
                              "third_party/muplar-wayland/target"]
        for name in self.dependencies + ["build/launcher3", "build/old-output"]:
            (self.root / name).mkdir(parents=True)

    def invoke(self, *args, success=True):
        result = subprocess.run([self.tools / "build-and-run-instance-manager.sh", *args],
                                env=self.env, cwd=self.root.parent, capture_output=True, text=True)
        self.assertEqual(result.returncode == 0, success, result.stderr)
        return self.log.read_text() if self.log.exists() else ""

    def test_default_builds_once_then_launches(self):
        log = self.invoke()
        self.assertIn("-DMUPLAR_USE_PREBUILT=ON", log)
        self.assertIn("-DMUPLAR_USE_NATIVE_CACHE=ON", log)
        self.assertIn("-DMUPLAR_BUILD_ANGLE_FROM_SOURCE=OFF", log)
        self.assertTrue((self.root / "build/old-output").exists())
        self.assertEqual(log.count("cmake --build build\n"), 1)
        self.assertNotIn("populate_manager_bundle", log)
        self.assertIn("build-test-fixtures.sh", log)
        self.assertEqual(log.count("open -n"), 1)

    def test_clean_and_angle(self):
        log = self.invoke("--clean", "--build-angle")
        self.assertIn("-DMUPLAR_BUILD_ANGLE_FROM_SOURCE=ON", log)
        self.assertIn("-DMUPLAR_USE_PREBUILT=ON", log)
        self.assertNotIn("cache angle", log)
        self.assertFalse((self.root / "build/old-output").exists())
        for name in self.dependencies:
            self.assertTrue((self.root / name).exists(), name)

    def test_clean_all_and_source(self):
        log = self.invoke("--clean-all", "--from-source")
        self.assertIn("-DMUPLAR_USE_PREBUILT=OFF", log)
        self.assertIn("-DMUPLAR_USE_NATIVE_CACHE=OFF", log)
        self.assertNotIn("runtimes.py cache", log)
        for name in self.dependencies:
            self.assertFalse((self.root / name).exists(), name)
        self.assertTrue((self.root / "build/launcher3").exists())

    def test_no_side_effects_on_help_or_invalid_options(self):
        self.assertEqual(self.invoke("--help"), "")
        for arg in ("--bad", "--clean"):
            self.assertEqual(self.invoke("--clean-all", arg, success=False), "")
        self.assertTrue((self.root / "build/old-output").exists())

    def test_configuration_failure_stops_launch(self):
        self.env["FAIL_BUILD"] = "1"
        log = self.invoke(success=False)
        self.assertNotIn("--build", log)
        self.assertNotIn("open -n", log)


if __name__ == "__main__":
    unittest.main()
