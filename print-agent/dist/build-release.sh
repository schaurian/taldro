#!/usr/bin/env bash
# Static musl binaries of taldro-print for x86_64 and aarch64 (label printers plan, decided
# question 21). zig is the cross C compiler `ring` needs; it comes from PyPI's `ziglang` into a
# throwaway venv, so neither the runner nor w0 needs it installed.
#   print-agent/dist/build-release.sh v0.18.0      -> print-agent/dist/bin/taldro-print-linux-{amd64,arm64}
set -euo pipefail
TAG="${1:?usage: build-release.sh vX.Y.Z}"
AGENT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
VENV="$(mktemp -d)"
trap 'rm -rf "$VENV"' EXIT
python3 -m venv "$VENV"
"$VENV/bin/pip" install --quiet ziglang==0.14.1
ZIGDIR="$("$VENV/bin/python" -c 'import os, ziglang; print(os.path.dirname(ziglang.__file__))')"
export PATH="$ZIGDIR:$PATH"
command -v cargo-zigbuild >/dev/null || cargo install --locked cargo-zigbuild@0.20.1
rustup target add x86_64-unknown-linux-musl aarch64-unknown-linux-musl
cd "$AGENT"
export TALDRO_VERSION="$TAG"
cargo zigbuild --locked --release --target x86_64-unknown-linux-musl
cargo zigbuild --locked --release --target aarch64-unknown-linux-musl
mkdir -p dist/bin
cp "${CARGO_TARGET_DIR:-target}"/x86_64-unknown-linux-musl/release/taldro-print dist/bin/taldro-print-linux-amd64
cp "${CARGO_TARGET_DIR:-target}"/aarch64-unknown-linux-musl/release/taldro-print dist/bin/taldro-print-linux-arm64
./dist/bin/taldro-print-linux-amd64 --version
