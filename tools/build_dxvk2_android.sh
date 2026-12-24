#!/bin/sh
# Experimental: DXVK 2.x native for Android arm64. The APK does not load these yet.
# needs: git meson ninja glslangValidator; env: ANDROID_NDK_HOME
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC=$ROOT/third_party/dxvk2
SDL=$ROOT/third_party/sdl3-headers
BD=$ROOT/build/dxvk2-arm64
OUT=$ROOT/out/dxvk2-arm64
BIN=${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin
[ -d "$SRC/.git" ] || git clone -q --depth 1 --branch v2.7.1 --recurse-submodules --shallow-submodules \
  https://github.com/doitsujin/dxvk.git "$SRC"
[ -d "$SDL/.git" ] || git clone -q --depth 1 --branch release-3.2.0 https://github.com/libsdl-org/SDL.git "$SDL"
mkdir -p "$ROOT/build/pc" "$OUT"
# DXVK opens SDL3 at run time, so only the headers are needed
cat > "$ROOT/build/pc/sdl3.pc" <<PC
Name: sdl3
Description: SDL3 headers
Version: 3.2.0
Cflags: -I$SDL/include
PC
cat > "$ROOT/build/dxvk2-cross.txt" <<CROSS
[binaries]
c = '$BIN/aarch64-linux-android29-clang'
cpp = '$BIN/aarch64-linux-android29-clang++'
ar = '$BIN/llvm-ar'
strip = '$BIN/llvm-strip'
pkg-config = 'pkg-config'
[properties]
pkg_config_libdir = '$ROOT/build/pc'
[built-in options]
cpp_link_args = ['-static-libstdc++', '-Wl,-z,max-page-size=16384']
[host_machine]
system = 'linux'
cpu_family = 'aarch64'
cpu = 'armv8-a'
endian = 'little'
CROSS
rm -rf "$BD"
meson setup "$BD" "$SRC" --cross-file "$ROOT/build/dxvk2-cross.txt" --buildtype release \
  -Dnative_sdl3=enabled -Dnative_sdl2=disabled -Dnative_glfw=disabled \
  -Denable_d3d8=false -Denable_d3d9=false -Denable_d3d10=false
ninja -C "$BD"
find "$BD/src" -name '*.so*' -type f -exec cp {} "$OUT/" \;
cp "$SRC/LICENSE" "$OUT/"
ls -lh "$OUT"
