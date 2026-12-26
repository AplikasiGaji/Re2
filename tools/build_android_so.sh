#!/bin/sh
# Build libmain.so + libSDL3.so + libadrenotools hooks (+ bundled Mesa Turnip) for arm64-v8a.
# env: ANDROID_SDK (default /sdk), JOBS (default 14)
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=${ANDROID_SDK:-/sdk}
NDK=$SDK/ndk/27.3.13750724
CMAKE=$SDK/cmake/3.31.6/bin/cmake
NINJA=$SDK/cmake/3.31.6/bin/ninja
BD=$ROOT/build/android-lazy
RE3=OFF
RE7=OFF
RE4=OFF
LIB=libmain.so
if [ "${W64_GAME_RE3:-0}" = "1" ]; then BD=$ROOT/build/android-re3; RE3=ON; LIB=libre3main.so; fi
if [ "${W64_GAME_RE7:-0}" = "1" ]; then BD=$ROOT/build/android-re7; RE7=ON; LIB=libre7main.so; fi
if [ "${W64_GAME_RE4:-0}" = "1" ]; then BD=$ROOT/build/android-re4; RE4=ON; LIB=libre4main.so; fi
mkdir -p "$BD"
$CMAKE -S "$ROOT/android/native" -B "$BD" -G Ninja -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-29 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release -DW64_LAZY_JIT=ON -DW64_GAME_RE3=$RE3 -DW64_GAME_RE7=$RE7 -DW64_GAME_RE4=$RE4 > "$BD.cmake.log" 2>&1 || { tail -40 "$BD.cmake.log"; exit 1; }
if [ $# -gt 0 ]; then "$NINJA" -C "$BD" -j"${JOBS:-14}" "$@"; exit $?; fi
"$NINJA" -C "$BD" -j"${JOBS:-14}" main
J="$ROOT/android/app/src/main/jniLibs/arm64-v8a"
mkdir -p "$J"
if [ "$RE3" = "ON" ] || [ "$RE7" = "ON" ] || [ "$RE4" = "ON" ]; then
  # SDL3, the adrenotools hooks and Turnip are shared with the RE2 build
  "$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" --strip-unneeded -o "$J/$LIB" "$BD/$LIB"
  exit 0
fi
S="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip"
"$S" --strip-unneeded -o "$J/libmain.so" "$BD/libmain.so"
"$NINJA" -C "$BD" -j"${JOBS:-14}" VkLayer_winfg
"$S" --strip-unneeded -o "$J/libVkLayer_winfg.so" "$(find "$BD" -name libVkLayer_winfg.so | head -1)"
sh "$ROOT/tools/build_winfg.sh"
"$NINJA" -C "$BD" -j"${JOBS:-14}" re2_lsfg
"$S" --strip-unneeded -o "$J/libre2_lsfg.so" "$(find "$BD" -name libre2_lsfg.so | head -1)"
"$S" --strip-unneeded -o "$J/libSDL3.so" "$(find "$BD" -name libSDL3.so | head -1)"
if [ -d "$BD/adrenotools" ]; then
  "$NINJA" -C "$BD" -j"${JOBS:-14}" main_hook file_redirect_hook gsl_alloc_hook hook_impl
  for h in libmain_hook.so libfile_redirect_hook.so libgsl_alloc_hook.so libhook_impl.so; do
    SRC=$(find "$BD/adrenotools" -name "$h" | head -n1)
    [ -n "$SRC" ] && "$S" --strip-unneeded -o "$J/$h" "$SRC"
  done
fi
if [ -f "$ROOT/third_party/turnip/libvulkan_turnip.so" ]; then
  cp "$ROOT/third_party/turnip/libvulkan_turnip.so" "$J/libvulkan_turnip.so"
fi
ls -lh "$J"
