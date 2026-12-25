# Third-Party Notices

This repository contains clean-room runtime, launcher, build tooling, and JIT glue code licensed under the MIT License (see `LICENSE`). It contains **no** copyrighted game binaries or game assets from *Resident Evil 2 / Biohazard RE:2* (© Capcom Co., Ltd.).

Building the Android APK fetches and links the following open-source third-party projects:

## Cranelift (`cranelift-codegen`, `cranelift-frontend`)
- **Project**: Bytecode Alliance / Wasmtime — <https://github.com/bytecodealliance/wasmtime>
- **License**: Apache License 2.0 with LLVM Exception
- **Usage**: On-device x86-64 → ARM64 / x86-64 code generation in the clean-room Lazy JIT (`jit/`).

## `iced-x86`
- **Project**: <https://github.com/icedland/iced>
- **License**: MIT License
- **Usage**: x86-64 instruction decoding in `jit/`.

## DXVK Native 1.9.2b
- **Project**: <https://github.com/Joshua-Ashton/dxvk-native> (upstream <https://github.com/doitsujin/dxvk>)
- **License**: zlib/libpng License
- **Usage**: Direct3D 11 & DXGI translation layer over Vulkan (with Android WSI in `gfx/dxvk/`).

## SDL3 (3.2.12)
- **Project**: <https://github.com/libsdl-org/SDL>
- **License**: zlib License
- **Usage**: Android Activity/window lifecycle, touch/mouse/gamepad input, and audio playback (`android/`).

## `libadrenotools`
- **Project**: <https://github.com/bylaws/libadrenotools>
- **License**: BSD-2-Clause License
- **Usage**: Custom Vulkan driver loading on Android (Auto-Turnip on Adreno 6xx and user-imported `.zip`/`.so` drivers).

## Mesa Turnip (Freedreno Vulkan Driver)
- **Project**: Mesa 3D (<https://gitlab.freedesktop.org/mesa/mesa>) / AdrenoToolsDrivers packaging
- **License**: MIT License
- **Usage**: Optional bundled open-source Vulkan driver for Qualcomm Adreno 6xx GPUs (`libvulkan_turnip.so`).

## `stb_vorbis` / `stb`
- **Project**: <https://github.com/nothings/stb>
- **License**: MIT / Public Domain (Unlicense)
- **Usage**: Optional runtime utility headers.

## Orion Emu (performance HUD, colour presets, power plan, look)
- **Project**: Orion Emu (Orion-beta-1), itself based on Winlator (MIT, kept in Orion's `licenses/Winlator-MIT.txt`)
- **License**: GNU GPL v3
- **Usage**: `android/app/src/main/java/ch/plum/re2recomp/hud/*.kt` is Orion's `com.orion.emu.hud` package (and `PowerPlan.kt` from `ingame/`) with the package renamed and the Wine/Orion-only parts cut out; `GlassPainter.java`, `Orion.java`, `GameMenu.java` and `ColorGrade.java` follow Orion's glass look, palette, game menu pages and colour preset names. **A build that contains this code is distributed under the GPL v3**; keep that in mind before publishing an APK.

## Inter (typeface)
- **Project**: <https://rsms.me/inter/>
- **License**: SIL Open Font License 1.1 (`android/app/src/main/assets/fonts/Inter-OFL.txt`)
- **Usage**: Typeface of the launcher, the game menu and the performance HUD.

## Game Trademarks & Copyright
*Resident Evil*, *Resident Evil 2*, *Biohazard*, and *RE Engine* are trademarks or registered trademarks of Capcom Co., Ltd. This is an independent, unofficial open-source compatibility project and is not affiliated with or endorsed by Capcom Co., Ltd. You must own a legal PC copy of the game (Steam DX11 non-RT branch) to supply the game files.

## 7-Zip-JBinding-4Android

Reads ZIP and RAR data packs. https://github.com/omicronapps/7-Zip-JBinding-4Android
7-Zip and 7-Zip-JBinding are LGPL-2.1 or later; the RAR code carries the unRAR restriction
(it must not be used to recreate the RAR compression algorithm).

## win-fg

Frame generation layer by The412Banner, MIT, https://github.com/The412Banner/win-fg (built from source, tag v0.3.0). Its optical flow adapts AMD FidelityFX FSR3 (MIT).

## Machlator

The update sheet and the settings layout are adapted from Machlator (MIT, Copyright (c) 2026 K1rAQu and the CyPort-Android contributors). Licence text: `android/app/src/main/assets/licenses/Machlator-MIT.txt`.
