"""Restore locked Muplar dependencies and package native macOS builds."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
LOCK = ROOT / "runtimes.lock.json"
RELEASES = "https://github.com/open-sources-port/muplar/releases/download"
MODULES = {"angle": "angle", "elfuse": "elfuse", "wayland": "muplar-wayland"}
RECIPES = {
    "angle": ["tools/build-angle.sh", "tools/angle-release.gn", "tools/angle.gclient"],
    "elfuse": ["cmake/Elfuse.cmake"],
    "wayland": ["tools/build-muplar-wayland.sh"],
}
FILES = {
    "angle": ["lib/libEGL.dylib", "lib/libGLESv2.dylib", "include/EGL/egl.h",
              "include/GLES2/gl2.h", "include/KHR/khrplatform.h"],
    "elfuse": ["lib/libelfuse.a", "include/shim_blob.h", "include/version.h", "include/dispatch.h"],
    "wayland": ["lib/libmuplar_wayland.a"],
    "wine": ["wine-prefix/bin/wine", "wine-prefix/lib/wine/x86_64-unix/winemetal.so"],
    "jdk": ["third_party/jdk-bin/macos-aarch64/bin/" + tool for tool in ("java", "javac", "jar")],
}


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def identity(name):
    module = "third_party/" + MODULES[name]
    revision = subprocess.check_output(["git", "rev-parse", ":" + module], cwd=ROOT, text=True).strip()
    recipe = hashlib.sha256()
    for path in RECIPES[name]:
        recipe.update(bytes.fromhex(digest(ROOT / path)))
    return dict(revision=revision, recipe=recipe.hexdigest(), target="macos-arm64")


def validate(path, name):
    for item in FILES[name]:
        if not (path / item).is_file():
            raise ValueError(f"Missing {path / item}")
    if name == "jdk" and not all(os.access(path / tool, os.X_OK) for tool in FILES[name]):
        raise ValueError("JDK launchers must be executable")
    if name in MODULES:
        manifest = json.loads((path / "manifest.json").read_text())
        if name != "angle":
            module = ROOT / "third_party" / MODULES[name]
            checkout = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=module, text=True).strip()
            if checkout != manifest["revision"]:
                raise ValueError(f"Update {module} to match the prebuilt library")
        if manifest != identity(name):
            raise ValueError(f"{name} package does not match the submodule or build recipe")


JDK_MAJOR = "25"
VERSION = re.compile(r"(?:0|[1-9][0-9]*)(?:\.(?:0|[1-9][0-9]*)){2}")
LEGACY_TAGS = {"wine": "wine-runtime-001", "jdk": "jdk-runtime-21-001"}


def runtime_tag(name, version):
    if name == "jdk":
        major, separator, package = version.partition("-")
        if separator:
            if major != JDK_MAJOR:
                raise ValueError(f"Expected JDK {JDK_MAJOR}. Enter only the package version, e.g. 1.0.0")
            version = package
    if not VERSION.fullmatch(version):
        raise ValueError("Expected MAJOR.MINOR.PATCH, e.g. 1.0.0")
    if name == "jdk":
        return f"jdk-runtime-{JDK_MAJOR}-{version}"
    return f"{name}-runtime-{version}"


def valid_tag(name, tag):
    prefix = f"{name}-runtime-"
    if not tag.startswith(prefix):
        return False
    version = tag[len(prefix):]
    # Allow restoring older Java majors and releases predating the major prefix.
    if name == "jdk" and "-" in version:
        major, version = version.split("-", 1)
        if not re.fullmatch(r"[1-9][0-9]*", major):
            return False
    return VERSION.fullmatch(version) is not None


def restore(build, name, entry):
    tag, asset, sha = (entry[k] for k in ("tag", "asset", "sha256"))
    if not ((valid_tag(name, tag) or tag == LEGACY_TAGS.get(name))
            and re.fullmatch(r"[a-zA-Z0-9_-]+\.tar\.gz", asset)
            and re.fullmatch(r"[0-9a-f]{64}", sha)):
        raise ValueError(f"Invalid {name} lock entry")
    cache = build / "runtime-cache"
    cache.mkdir(parents=True, exist_ok=True)
    archive = cache / sha
    dest = build / "prebuilt" / name / sha
    if not archive.exists():
        with tempfile.TemporaryDirectory(dir=cache) as tmp:
            download = Path(tmp) / asset
            subprocess.run(["curl", "-fsSL", "--retry", "3", "-o", download,
                            f"{RELEASES}/{tag}/{asset}"], check=True)
            if digest(download) != sha:
                raise ValueError(f"SHA-256 mismatch for {asset}")
            download.replace(archive)
    elif digest(archive) != sha:
        raise ValueError(f"SHA-256 mismatch for {archive}. Remove the corrupt cache file and retry.")
    if not dest.exists():
        dest.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=dest.parent) as tmp:
            stage = Path(tmp) / "stage"
            stage.mkdir()
            subprocess.run(["tar", "-xzf", archive, "-C", stage], check=True)
            validate(stage, name)
            stage.rename(dest)
    validate(dest, name)
    return dest


def stage_native(build, name, stage):
    src = ROOT / "third_party" / MODULES[name]
    actual = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=src, text=True).strip()
    manifest = identity(name)
    if actual != manifest["revision"]:
        raise ValueError(f"Update {src} to the pinned commit before packaging")
    lib = stage / "lib"
    lib.mkdir(parents=True)
    if name == "angle":
        for filename in ("libEGL.dylib", "libGLESv2.dylib"):
            shutil.copy2(build / "bin/angle" / filename, lib)
        shutil.copytree(src / "include", stage / "include")
    elif name == "elfuse":
        shutil.copy2(build / "libelfuse.a", lib)
        (stage / "include").mkdir()
        for header in FILES[name][1:]:
            shutil.copy2(src / "build" / Path(header).name, stage / header)
    else:
        shutil.copy2(src / "target/release/libmuplar_wayland.a", lib)
    for binary in lib.iterdir():
        # Xcode 16 treats every argument after -verify_arch as an architecture.
        subprocess.run(["lipo", binary, "-verify_arch", "arm64"], check=True)
    (stage / "manifest.json").write_text(json.dumps(manifest, indent=2) + "\n")
    validate(stage, name)


def package(build, name, tag):
    if not valid_tag(name, tag):
        raise ValueError("Use a matching package tag, e.g. angle-runtime-1.0.0")
    out = ROOT / "dist"
    out.mkdir(exist_ok=True)
    archive = out / f"muplar-{name}-runtime-macos-arm64.tar.gz"
    with tempfile.TemporaryDirectory() as tmp:
        stage_native(build, name, Path(tmp))
        subprocess.run(["tar", "-czf", archive, "-C", tmp, "."], check=True,
                       env=dict(os.environ, COPYFILE_DISABLE="1"))
    sha = digest(archive)
    Path(str(archive) + ".sha256").write_text(f"{sha}  {archive.name}\n")
    entry = {name: dict(tag=tag, asset=archive.name, sha256=sha)}
    (out / f"{name}.lock.json").write_text(json.dumps(entry, indent=2) + "\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["restore", "package", "cache", "key", "tag"])
    parser.add_argument("name", choices=FILES)
    parser.add_argument("--build", type=Path, default=ROOT / "build")
    versions = parser.add_mutually_exclusive_group()
    versions.add_argument("--tag")
    versions.add_argument("--version")
    parser.add_argument("--use-cache", action="store_true")
    args = parser.parse_args()
    build, name = args.build.resolve(), args.name
    if args.version is not None:
        try:
            args.tag = runtime_tag(name, args.version)
        except ValueError as error:
            parser.error(str(error))
    if args.command == "tag":
        if args.version is None:
            parser.error("tag requires --version")
        print(args.tag)
        return
    lock = json.loads(LOCK.read_text())
    if lock["schemaVersion"] != 1:
        parser.error("Unsupported runtime lock schema")
    entry = lock["runtimes"][name]
    cached = build / "native-cache" / name
    if args.command == "restore":
        if entry is not None:
            print(restore(build, name, entry))
        elif name == "wine":
            parser.error("Missing required Wine pin")
        elif name in MODULES and args.use_cache and cached.exists():
            validate(cached, name)
            print(cached)
    elif args.command == "key":
        if entry:
            print(entry["sha256"])
        elif name in MODULES:
            print("-".join(identity(name).values()))
        else:
            print("local")
    elif name not in MODULES:
        parser.error("Only native libraries can be staged")
    elif args.command == "cache":
        if entry is None and not cached.exists():
            stage_native(build, name, cached)
    elif args.tag:
        package(build, name, args.tag)
    else:
        parser.error("package requires --version or --tag")


if __name__ == "__main__":
    main()
