cmake_minimum_required(VERSION 3.22)
project(re2recomp C CXX)
set(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../..)
option(W64_LAZY_JIT "Clean-room on-device Cranelift ARM64 JIT (zero lifted game code)" ON)
set(DXVK_SOURCE "${ROOT}/build/dxvk-src" CACHE PATH "DXVK prepared by gfx/dxvk/prepare.py + shaders.py")
set(RE2_JIT_LIB "${ROOT}/jit/target/aarch64-linux-android/release/libre2jit.a" CACHE FILEPATH "Cranelift ARM64 static library for Lazy JIT")

# Ensure every shared library (SDL3, libmain, adrenotools hooks) is 16-KiB ELF page aligned for Android 15+.
add_link_options("-Wl,-z,max-page-size=16384")

set(SDL_SHARED ON CACHE BOOL "" FORCE)
set(SDL_STATIC OFF CACHE BOOL "" FORCE)
set(SDL_TEST_LIBRARY OFF CACHE BOOL "" FORCE)
set(SDL_TESTS OFF CACHE BOOL "" FORCE)
set(SDL_EXAMPLES OFF CACHE BOOL "" FORCE)
add_subdirectory(${ROOT}/third_party/SDL3-3.2.12 sdl3)

add_subdirectory(${ROOT}/gfx/dxvk dxvk)

set(ADRENO_DIR "")
if(EXISTS ${ROOT}/third_party/libadrenotools/CMakeLists.txt)
  set(ADRENO_DIR ${ROOT}/third_party/libadrenotools)
  add_subdirectory(${ADRENO_DIR} adrenotools)
endif()

file(GLOB RT_SOURCES CONFIGURE_DEPENDS ${ROOT}/runtime/src/*.c)
add_library(main SHARED ${CMAKE_CURRENT_SOURCE_DIR}/android_main.c ${CMAKE_CURRENT_SOURCE_DIR}/vk_driver.cpp
    ${CMAKE_CURRENT_SOURCE_DIR}/lsfg_present.cpp
    ${RT_SOURCES} ${ROOT}/runtime/include/eh64.c ${ROOT}/gfx/hp_d3d11.cpp ${ROOT}/gfx/hp_d3d12.cpp)
target_include_directories(main PRIVATE ${ROOT}/runtime/include ${ROOT}/runtime/src ${ROOT}/third_party/stb)
if(W64_LAZY_JIT)
  target_compile_definitions(main PRIVATE W64_LAZY_JIT=1)
endif()
if(ADRENO_DIR)
  target_compile_definitions(main PRIVATE RE2_ADRENOTOOLS=1)
  target_link_libraries(main PRIVATE adrenotools)
  target_link_options(main PRIVATE "-Wl,--exclude-libs,libadrenotools.a:liblinkernsbypass.a")
endif()
target_compile_options(main PRIVATE $<$<COMPILE_LANGUAGE:C>:-O2 -g -fwrapv -fno-strict-aliasing -ffp-contract=off -fsigned-char -Wno-unused-function>
    $<$<COMPILE_LANGUAGE:CXX>:-O2 -std=c++17 -w>)
target_link_libraries(main PRIVATE SDL3::SDL3-shared hp_dxvk vulkan log android mediandk m)
if(W64_LAZY_JIT)
  target_link_libraries(main PRIVATE "${RE2_JIT_LIB}" dl)
endif()
set_target_properties(main PROPERTIES LINKER_LANGUAGE CXX)

# Same sources, other game: see runtime/include/game_id.h. Set both ways so a stale cache cannot leak it.
option(W64_GAME_RE7 "Build the Resident Evil 7 library (libre7main.so)" OFF)
if(W64_GAME_RE7)
  target_compile_definitions(main PRIVATE W64_GAME_RE7=1)
  set_target_properties(main PROPERTIES OUTPUT_NAME re7main)
endif()
option(W64_GAME_RE4 "Build the Resident Evil 4 test library (libre4main.so)" OFF)
if(W64_GAME_RE4)
  target_compile_definitions(main PRIVATE W64_GAME_RE4=1)
  set_target_properties(main PROPERTIES OUTPUT_NAME re4main)
endif()
option(W64_GAME_RE3 "Build the Resident Evil 3 library (libre3main.so)" OFF)
if(W64_GAME_RE3)
  target_compile_definitions(main PRIVATE W64_GAME_RE3=1)
  set_target_properties(main PROPERTIES OUTPUT_NAME re3main)
endif()

# Frame generation: loader shim for libwin_fg.so (tools/build_winfg.sh)
add_library(VkLayer_winfg SHARED ${CMAKE_CURRENT_SOURCE_DIR}/winfg_layer.c)
target_link_libraries(VkLayer_winfg PRIVATE log dl)

# LSFG frame generation (GPL-3.0, from Machlator) and DXVK's DXBC -> SPIR-V translator (zlib) for the shaders of the
# player's own Lossless.dll. A library of its own: lsfg_present.cpp opens it with dlopen.
set(LSFG ${CMAKE_CURRENT_SOURCE_DIR}/lsfg)
set(DXBC ${CMAKE_CURRENT_SOURCE_DIR}/dxbc)
file(GLOB LSFG_SOURCES CONFIGURE_DEPENDS ${LSFG}/*.cpp ${DXBC}/src/dxbc/*.cpp ${DXBC}/src/spirv/*.cpp ${DXBC}/src/util/*.cpp)
# lsfg_present.cpp belongs to the main library (one folder up); a stray copy here must not be built twice
list(REMOVE_ITEM LSFG_SOURCES ${LSFG}/lsfg_present.cpp)
add_library(re2_lsfg SHARED ${LSFG_SOURCES})
set_target_properties(re2_lsfg PROPERTIES CXX_STANDARD 17)
target_include_directories(re2_lsfg PRIVATE ${LSFG} ${DXBC}/include/dxbc ${DXBC}/include/spirv ${DXBC}/include/util ${DXBC}/include/dxvk)
target_compile_options(re2_lsfg PRIVATE -O2 -fexceptions -frtti -fvisibility=hidden -w -DNDEBUG -DVK_NO_PROTOTYPES=1
    -DVK_USE_PLATFORM_ANDROID_KHR -include ${LSFG}/lsfg_log_redirect.h)
target_link_libraries(re2_lsfg PRIVATE log dl)
