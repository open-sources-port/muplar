"""Exercise the Linux-compatible archive checks using synthetic binary headers."""
from pathlib import Path
import tempfile
import unittest

from verify_jdk import verify


class JdkTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.home = Path(tmp.name)
        (self.home / "release").write_text(
            'OS_NAME="Darwin"\nOS_ARCH="aarch64"\nJAVA_VERSION="25.0.1"\n')
        for item in ("bin/java", "bin/javac", "bin/jar", "lib/server/libjvm.dylib",
                     "lib/libjava.dylib", "lib/modules", "include/jni.h", "include/darwin/jni_md.h"):
            path = self.home / item
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(bytes.fromhex("cf fa ed fe 0c 00 00 01"))
            path.chmod(0o755)

    def test_arm64(self):
        self.assertEqual(verify(self.home, "25"), "25.0.1")

    def test_wrong_major(self):
        with self.assertRaisesRegex(ValueError, "Expected JDK 21"):
            verify(self.home, "21")

    def test_intel_vm(self):
        (self.home / "lib/server/libjvm.dylib").write_bytes(bytes.fromhex("cf fa ed fe 07 00 00 01"))
        with self.assertRaisesRegex(ValueError, "ARM64 Mach-O"):
            verify(self.home, "25")

    def test_linux_launcher(self):
        (self.home / "bin/javac").write_bytes(b"\x7fELF")
        with self.assertRaisesRegex(ValueError, "ARM64 Mach-O"):
            verify(self.home, "25")

    def test_lost_executable_bit(self):
        (self.home / "bin/jar").chmod(0o644)
        with self.assertRaisesRegex(ValueError, "non-executable"):
            verify(self.home, "25")


if __name__ == "__main__":
    unittest.main()
