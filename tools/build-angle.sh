#!/usr/bin/env bash
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
dest=${1:?Expected an output directory}
cd "$root"
# Keep ordinary recursive Git updates out of ANGLE's conditional dependencies.
# Only gclient should resolve its DEPS file.
angle=third_party/angle
pin=$(git rev-parse ":$angle")
if [[ ! -e "$angle/.git" || $(git -C "$angle" rev-parse HEAD) != "$pin" ]]; then
    git submodule update --init --checkout -- "$angle"
fi

cd "$angle"
config="$root/tools/angle.gclient"
out=out/muplar
stamp="$out/synced-revision"
if [[ ! -f "$stamp" || $(cat "$stamp") != "$pin" || ! -x buildtools/mac/gn ||
      ! -x third_party/ninja/ninja ]] || ! cmp -s "$config" .gclient; then
    if ! command -v gclient >/dev/null; then
        depot="$root/build/depot_tools"
        if [[ ! -x "$depot/gclient" ]]; then
            git clone --depth 1 https://chromium.googlesource.com/chromium/tools/depot_tools.git "$depot"
        fi
        export PATH="$depot:$PATH"
    fi
    mkdir -p "$out"
    # A failed sync must be retried even when only the configuration changed.
    : > "$stamp"
    cp "$config" .gclient
    gclient sync --no-history
    echo "$pin" > "$stamp"
fi

# Ninja handles subsequent GN regenerations when the source files change.
args="$root/tools/angle-release.gn"
if [[ ! -f "$out/build.ninja" || "$stamp" -nt "$out/build.ninja.stamp" ]] ||
   ! cmp -s "$args" "$out/args.gn"; then
    cp "$args" "$out/args.gn"
    buildtools/mac/gn gen "$out"
fi
third_party/ninja/ninja -C "$out" libEGL libGLESv2
mkdir -p "$dest"
cmake -E copy_if_different "$out/libEGL.dylib" "$out/libGLESv2.dylib" "$dest"
