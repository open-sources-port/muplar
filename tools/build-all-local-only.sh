#!/bin/zsh
set -eu

usage() {
    cat <<'HELP'
Usage: tools/build-all-local-only.sh [--clean | --clean-all] [--from-source | --build-angle]

Default: incremental build with pinned packages and cached native libraries.
  --clean        Remove application outputs and CMake state, keeping dependencies.
  --clean-all    Also remove downloaded and compiled dependency caches.
  --from-source  Use source targets for all native libraries and the local JDK.
  --build-angle  Build ANGLE from source and reuse the other dependencies.
  -h, --help     Show this help without building or launching.
HELP
}

clean=
prebuilt=ON
angle=OFF
for arg in "$@"; do
    case "$arg" in
        --clean|--clean-all)
            if [ -n "$clean" ] && [ "$clean" != "$arg" ]; then
                echo "Choose either --clean or --clean-all." >&2
                exit 2
            fi
            clean=$arg ;;
        --from-source) prebuilt=OFF ;;
        --build-angle) angle=ON ;;
        -h|--help) usage; exit 0 ;;
        *) echo "Unknown option: $arg" >&2; usage >&2; exit 2 ;;
    esac
done
if [ "$prebuilt" = OFF ] && [ "$angle" = ON ]; then
    echo "--from-source already builds ANGLE. Choose one source mode." >&2
    exit 2
fi

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT_DIR"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-/opt/homebrew/share/android-ndk}"
CMAKE_BIN="${CMAKE_BIN:-cmake}"
if ! command -v "$CMAKE_BIN" >/dev/null 2>&1; then
    for candidate in /opt/homebrew/bin/cmake /Applications/CMake.app/Contents/bin/cmake; do
        if [ -x "$candidate" ]; then
            CMAKE_BIN=$candidate
            break
        fi
    done
fi
export CMAKE_BIN
command -v "$CMAKE_BIN" >/dev/null || { echo "CMake is required." >&2; exit 1; }

if [ -n "$clean" ]; then
    tools/clean-build.sh "$clean"
fi

# Explicitly reset the previous invocation's CMake switches.
tools/configure-build.sh -DMUPLAR_USE_PREBUILT="$prebuilt" \
    -DMUPLAR_USE_NATIVE_CACHE="$prebuilt" \
    -DMUPLAR_BUILD_ANGLE_FROM_SOURCE="$angle" \
    -DMUPLAR_BUILD_ELFUSE_FROM_SOURCE=OFF \
    -DMUPLAR_BUILD_WAYLAND_FROM_SOURCE=OFF \
    -DMUPLAR_BUILD_WINE_FROM_SOURCE=OFF \
    -DMUPLAR_BUILD_JDK_FROM_SOURCE=OFF

# Generate headers before parallel consumers start compiling.
"$CMAKE_BIN" --build build --target elfuse_external
"$CMAKE_BIN" --build build

if [ "$prebuilt" = ON ]; then
    for name in elfuse wayland angle; do
        if [ "$name" = angle ] && [ "$angle" = ON ]; then
            continue
        fi
        python3 tools/runtimes.py cache "$name"
    done
fi

# CMake already built the bootstrap jar in this sysroot.
tools/prepare-android-sysroot.sh --sysroot "$ROOT_DIR/build/sysroot" \
    --no-android-root --no-art-bootstrap
tools/build-test-fixtures.sh
codesign --entitlements mup.entitlements --force -s - build/bin/mup
codesign -d --entitlements - build/bin/mup 2>&1
