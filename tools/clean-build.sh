#!/bin/zsh
set -eu

cd "$(dirname "$0")/.."
if [ "$#" -gt 1 ]; then
    echo "Usage: tools/clean-build.sh [--clean | --clean-all]" >&2
    exit 2
fi

# Never follow an external build directory when deleting generated files.
if [ -L build ]; then
    echo "Cannot clean a symlinked build directory." >&2
    exit 1
fi
case "${1:-}" in
    ''|--clean)
        set -- ! -name native-cache ! -name runtime-cache ! -name prebuilt \
            ! -name ccache ! -name depot_tools ! -name wine-build \
            ! -name wine-prefix ! -name dxmt-build ! -name busybox-x86_64 \
            ! -name busybox-aarch64 ! -name busybox_external-prefix ;;
    --clean-all)
        set --
        rm -rf -- third_party/elfuse/build third_party/muplar-wayland/target \
            third_party/angle/out/muplar ;;
    *) echo "Usage: tools/clean-build.sh [--clean | --clean-all]" >&2; exit 2 ;;
esac

# Launcher3 can be a manually imported input. Keep it in both modes.
if [ -d build ]; then
    find build -mindepth 1 -maxdepth 1 ! -name launcher3 "$@" -exec rm -rf -- {} +
fi
