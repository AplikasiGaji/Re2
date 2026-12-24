#!/bin/sh
# Stage 1 of the Direct3D 12 port: cross-compile vkd3d-proton (LGPL-2.1) for Android arm64-v8a.
# The APK does not load these libraries yet; no game uses them.
# needs: git meson ninja glslangValidator x86_64-w64-mingw32-widl, and an Android NDK
# env: ANDROID_NDK_HOME (or CROSS_FILE to use a ready-made meson cross file)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
TAG=v2.14.1
SRC=$ROOT/third_party/vkd3d-proton
BD=$ROOT/build/vkd3d-arm64
OUT=$ROOT/out/vkd3d-arm64

if [ ! -d "$SRC/.git" ]; then
  git clone -q --depth 1 --branch "$TAG" --recurse-submodules --shallow-submodules \
    https://github.com/HansKristian-Work/vkd3d-proton.git "$SRC"
fi
if ! git -C "$SRC" apply --reverse --check "$ROOT/gfx/vkd3d/android.patch" 2>/dev/null; then
  git -C "$SRC" apply "$ROOT/gfx/vkd3d/android.patch"
fi

mkdir -p "$ROOT/build" "$OUT"
if [ -z "$CROSS_FILE" ]; then
  BIN="${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"
  [ -x "$BIN/aarch64-linux-android29-clang" ] || { echo "no NDK compiler in $BIN" >&2; exit 1; }
  CROSS_FILE=$ROOT/build/vkd3d-android-cross.txt
  # system = 'linux' on purpose: vkd3d-proton's meson.build rejects 'android'
  cat > "$CROSS_FILE" <<CROSS
[binaries]
c = '$BIN/aarch64-linux-android29-clang'
cpp = '$BIN/aarch64-linux-android29-clang++'
ar = '$BIN/llvm-ar'
strip = '$BIN/llvm-strip'
widl = 'x86_64-w64-mingw32-widl'
[built-in options]
c_args = ['-include', '$ROOT/gfx/vkd3d/bionic_compat.h']
cpp_link_args = ['-static-libstdc++', '-Wl,-z,max-page-size=16384']
c_link_args = ['-Wl,-z,max-page-size=16384']
[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'armv8-a'
endian = 'little'
CROSS
fi

rm -rf "$BD"
meson setup "$BD" "$SRC" --cross-file "$CROSS_FILE" --buildtype release \
  -Denable_tests=false -Denable_extras=false
ninja -C "$BD" -k 0   # report every error in one run
cp "$BD/libs/d3d12/libvkd3d-proton-d3d12.so" "$BD/libs/d3d12core/libvkd3d-proton-d3d12core.so" "$OUT/"
cp "$SRC/COPYING" "$SRC/LICENSE" "$OUT/"
ls -lh "$OUT"
