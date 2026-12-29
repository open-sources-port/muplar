#!/bin/zsh
set -eu

ROOT_DIR="$(cd "$(dirname "$0")/.." && pwd)"
for arg in "$@"; do
    case "$arg" in
        -h|--help) exec "$ROOT_DIR/tools/build-all-local-only.sh" --help ;;
    esac
done

"$ROOT_DIR/tools/build-all-local-only.sh" "$@"
exec "$ROOT_DIR/tools/run-instance-manager.sh" --launch-only
