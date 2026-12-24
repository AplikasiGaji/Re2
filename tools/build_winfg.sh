#!/bin/sh
# Build libwin_fg.so (MIT, pinned tag) from source into jniLibs. Never committed.
set -e
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=${ANDROID_SDK:-/sdk}
NDK=$SDK/ndk/27.3.13750724
CMAKE=$SDK/cmake/3.31.6/bin/cmake
NINJA=$SDK/cmake/3.31.6/bin/ninja
SRC=$ROOT/third_party/win-fg
BD=$ROOT/build/winfg
J=$ROOT/android/app/src/main/jniLibs/arm64-v8a
[ -d "$SRC/.git" ] || git clone --depth 1 --branch v0.3.0 --recursive https://github.com/The412Banner/win-fg.git "$SRC"
"$CMAKE" -S "$SRC" -B "$BD" -G Ninja -DCMAKE_MAKE_PROGRAM="$NINJA" \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-29 -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384
"$NINJA" -C "$BD" win_fg
SO=$(find "$BD" -name libwin_fg.so | head -n1)
TOOLS=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
"$TOOLS/llvm-nm" -D --defined-only "$SO" | grep -qE " (vkNegotiateLoaderLayerInterfaceVersion|vkGetInstanceProcAddr)$" || {
  echo "ERROR: libwin_fg.so does not export a known layer entry point. Its exports:"
  "$TOOLS/llvm-nm" -D --defined-only "$SO"; exit 1; }
mkdir -p "$J"
"$TOOLS/llvm-strip" --strip-unneeded -o "$J/libwin_fg.so" "$SO"
