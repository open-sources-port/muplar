"""Check a packaged Temurin JDK for macOS ARM64 without executing it."""
from pathlib import Path
import argparse
import os
import struct


def verify(home, major):
    fields = {}
    for line in (home / "release").read_text().splitlines():
        key, _, value = line.partition("=")
        fields[key] = value.strip('"')
    if fields.get("OS_NAME") != "Darwin" or fields.get("OS_ARCH") != "aarch64":
        raise ValueError("Expected a macOS aarch64 JDK")
    if fields.get("JAVA_VERSION", "").split(".")[0] != major:
        raise ValueError(f"Expected JDK {major}")

    for item in ("lib/modules", "include/jni.h", "include/darwin/jni_md.h"):
        if not (home / item).is_file():
            raise ValueError(f"Missing JDK file: {item}")

    launchers = [home / "bin" / tool for tool in ("java", "javac", "jar")]
    for path in launchers:
        if not path.is_file() or not os.access(path, os.X_OK):
            raise ValueError(f"Missing or non-executable launcher: {path}")

    libraries = set((home / "lib").rglob("*.dylib"))
    libraries.add(home / "lib/server/libjvm.dylib")
    # Little-endian MH_MAGIC_64 and CPU_TYPE_ARM64. Reject ELF, Intel and fat binaries.
    header = struct.pack("<II", 0xFEEDFACF, 0x0100000C)
    for path in launchers + sorted(libraries):
        with path.open("rb") as binary:
            if binary.read(len(header)) != header:
                raise ValueError(f"Expected ARM64 Mach-O: {path}")
    return fields["JAVA_VERSION"]


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("home", type=Path)
    parser.add_argument("major")
    args = parser.parse_args()
    version = verify(args.home, args.major)
    print(f"Verified JDK {version} for macOS ARM64")
