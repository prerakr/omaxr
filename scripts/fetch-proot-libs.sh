#!/usr/bin/env bash
# Copies proot, its loader and their libraries out of OmaLauncher's release APK (built from Termux's proot
# with OmaLauncher's patches; see README for licences) into app/src/main/jniLibs/arm64-v8a.
# Needs gh, unzip and sha256sum.
set -euo pipefail

VERSION=v1.22.0
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"
WORK="${WORK:-$(mktemp -d)}"

cd "$WORK"
gh release download "$VERSION" -R SimonSchubert/omalauncher -p "omalauncher-*.apk" -p SHA256SUMS --clobber
sha256sum -c --ignore-missing SHA256SUMS
unzip -o -q omalauncher-*.apk 'lib/arm64-v8a/libproot.so' 'lib/arm64-v8a/libproot-loader.so' \
  'lib/arm64-v8a/libtalloc.so' 'lib/arm64-v8a/libandroid-shmem.so' -d x
mkdir -p "$OUT"
cp x/lib/arm64-v8a/*.so "$OUT/"
ls -la "$OUT"
