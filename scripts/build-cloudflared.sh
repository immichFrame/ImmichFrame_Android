#!/usr/bin/env bash
# Cross-compiles cloudflared for Android and places it in the APK as
# app/src/main/jniLibs/<abi>/libcloudflared.so. Android only allows apps to
# execute files from their native library directory, hence the lib*.so name.
#
#   scripts/build-cloudflared.sh fetch   # download + verify pinned source
#   scripts/build-cloudflared.sh build   # needs Go (version from go.mod) and the NDK
#
# Environment:
#   ANDROID_NDK_HOME / ANDROID_NDK_LATEST_HOME  NDK root (preinstalled on GitHub runners)
#   CLOUDFLARED_ABIS  space-separated ABIs (default: "arm64-v8a armeabi-v7a")
set -euo pipefail

VERSION="2026.12.2"
SHA256="e3d378cd68010c3f911b9ca33b3b3ea434de21ad5b0863ed5ceecaa311247a4a"
API_LEVEL=23 # app minSdk

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/build/cloudflared-src"
OUT="$ROOT/app/src/main/jniLibs"

fetch() {
    local tarball="$ROOT/build/cloudflared-$VERSION.tar.gz"
    mkdir -p "$ROOT/build"
    curl -fsSL -o "$tarball" "https://github.com/cloudflare/cloudflared/archive/refs/tags/$VERSION.tar.gz"
    echo "$SHA256  $tarball" | sha256sum -c -
    rm -rf "$SRC"
    mkdir -p "$SRC"
    tar -xzf "$tarball" -C "$SRC" --strip-components=1
}

build() {
    local ndk="${ANDROID_NDK_HOME:-${ANDROID_NDK_LATEST_HOME:-}}"
    [[ -d "$ndk" ]] || { echo "Set ANDROID_NDK_HOME to an Android NDK install." >&2; exit 1; }
    [[ -f "$SRC/go.mod" ]] || { echo "Run '$0 fetch' first." >&2; exit 1; }
    local toolchain
    toolchain="$(echo "$ndk"/toolchains/llvm/prebuilt/*/bin)"

    for abi in ${CLOUDFLARED_ABIS:-arm64-v8a armeabi-v7a}; do
        local goarch goarm="" cc
        case "$abi" in
            arm64-v8a)   goarch=arm64; cc="aarch64-linux-android$API_LEVEL-clang" ;;
            armeabi-v7a) goarch=arm; goarm=7; cc="armv7a-linux-androideabi$API_LEVEL-clang" ;;
            x86_64)      goarch=amd64; cc="x86_64-linux-android$API_LEVEL-clang" ;;
            *) echo "Unsupported ABI: $abi" >&2; exit 1 ;;
        esac
        mkdir -p "$OUT/$abi"
        echo "Building cloudflared $VERSION for $abi"
        # GOOS=android with cgo uses Android's DNS resolver; Linux builds would
        # look for /etc/resolv.conf, which Android does not have.
        (cd "$SRC" && GOOS=android GOARCH="$goarch" GOARM="$goarm" CGO_ENABLED=1 \
            CC="$toolchain/$cc" go build -trimpath \
            -ldflags "-s -w -X main.Version=$VERSION" \
            -o "$OUT/$abi/libcloudflared.so" ./cmd/cloudflared)
    done
}

case "${1:-}" in
    fetch) fetch ;;
    build) build ;;
    *) echo "usage: $0 fetch|build" >&2; exit 2 ;;
esac
