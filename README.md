# Mular

**Mular** is a next-generation native execution layer for macOS that enables running applications from other platforms (Android, Windows) **without traditional virtualization or emulation**.

It focuses on **direct execution, system bridging, and composited rendering**, providing a lightweight and high-performance alternative to conventional approaches.

---

## 🚀 Vision

Mular aims to become a unified runtime layer where:

- Android apps run as native macOS windows
- Windows applications integrate seamlessly into macOS
- Multiple platform runtimes coexist under a single system layer
- No full OS virtualization is required

---

## 🛠 Dependencies

Muplar development currently depends on the following tools and libraries:

| Dependency | Purpose |
|---|---|
| Android NDK | Provides Clang toolchain, linker, and Android system headers/libraries |
| aarch64-elf-binutils | ELF inspection and binary utilities (`readelf`, `objdump`, etc.) |
| CMake | Cross-platform build system |
| Ninja | Fast build backend used by CMake |
| Apple Hypervisor Framework | Native virtualization support on macOS |
| Xcode Command Line Tools | macOS compiler and development utilities |
| ANGLE | Builds EGL and GLES from source for the Metal backend |

### Using prebuilt libraries on Apple Silicon

After [one-time setup](docs/runtime-packages.md#local-build), run
`./tools/build-and-run-instance-manager.sh` to build and launch or
`./tools/build-all-local-only.sh` to build without launching. Both reuse cached
libraries by default. Run either with `--help` for cleanup and source options.

See [Runtime packages](docs/runtime-packages.md) for per-library source
overrides, cache behavior and instructions for publishing a new version.

### Building ANGLE on Apple Silicon

Install full Xcode and make sure `xcrun metal --version` works. If the Metal
compiler is missing, run `xcodebuild -downloadComponent MetalToolchain`
and then `xcrun --no-cache metal --version`.

The normal Muplar build automatically initializes the pinned `third_party/angle`
submodule, syncs dependencies with gclient, and builds both dylibs using
`tools/angle-release.gn`. It uses depot_tools on PATH or downloads a local
copy under `build/`. Allow network access and several GB of disk space on
the first build. Git skips ANGLE during recursive submodule updates so
gclient can select the dependencies for macOS.

```bash
sh tools/configure-build.sh
cmake --build build
```

The CLI loads the libraries from `build/bin/angle`. The app bundles them in
`Contents/Frameworks/angle`. ANGLE keeps its incremental build in
`third_party/angle/out/muplar`. To build just ANGLE after configuration,
run `cmake --build build --target angle_external`.

To upgrade to upstream main, stage the new pin before rebuilding. Commit
the submodule change after testing.

```bash
git submodule update --init --remote --checkout -- third_party/angle
git add third_party/angle
cmake --build build
```

For a specific release, initialize the submodule and use
`git -C third_party/angle fetch origin <tag-or-commit>` followed by
`git -C third_party/angle checkout --detach FETCH_HEAD` in place of the
remote update above.

---

### macOS Installation

#### Install Xcode Command Line Tools

```bash
xcode-select --install
```

### Install Homebrew Dependencies
```bash
brew install android-ndk cmake ninja aarch64-elf-binutils
```
Then export the environment variable:
``` bash
export ANDROID_NDK_HOME=/opt/homebrew/share/android-ndk
```
