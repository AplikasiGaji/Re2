# Mod Manager (Fluffy-style)

The launcher has a **Mods** button that opens an on-device mod manager. Mods are imported inside the app —
no PC, no manual file copying into the game folder.

## How it works (the Fluffy Mod Manager way)

- **Import:** *Import Mod (ZIP)* or *Import Mod Folder*. Every folder that holds `natives/x64/` or a `.pak` is listed as
  its own mod, so an archive with several variants gives several entries. `modinfo.ini` names them.
- **Loose files** go into `user/game_overlay/`. The matching entries in the game's PAKs (base, patches, DLC) are
  *invalidated*: their path hashes are zeroed, so the engine reads the loose file.
- **PAK mods** (any file name) are copied into the game folder as the next free `re_chunk_000.pak.patch_NNN.pak`.
- **Load order:** mods lower in the list win, between loose and PAK mods too.
- **Restore:** every PAK change is journaled in `user/mods/invalidated.json` before it is made and undone before each
  apply. With no mod enabled, the imported PAKs are byte for byte as before and no mod patch remains.
  This changes the app's imported copy only, never the files on your PC.
- **Re-import:** enabled mods are applied again after importing game files.

## Which Nexus Mods downloads work

| Content | Supported |
|---|---|
| Loose files under `natives/x64/...` (RE2 DX11 / non-RT) | yes |
| Loose files under `natives/stm/...` (RE3 DX11 / non-RT) | yes |
| `.pak` mods | yes |
| `.zip`, extracted folders | yes |
| `.rar` / `.7z` | no: extract first, then *Import Mod Folder* |
| Ray-tracing files (RE2: `natives/STM/...`; RE3: e.g. `.tex.34`) | no: rejected, the file formats differ |
| DLL / REFramework / Lua plug-ins | no: skipped |

A warning appears when nothing in an enabled mod matches the game's files (usually a mod for another version).
PAKs with an encrypted entry table are not edited; the manager says so.

Import the game from a clean PC install (Steam: *Verify integrity of game files*, mods uninstalled in Fluffy).

## DLC

A DLC counts as installed only when its file is in the imported folder: `<AppID>/re_dlc_000.pak` or
`dlc/re_dlc_stm_<AppID>.pak`, AppIDs 920560–920571. The import result lists what was found.

## Storage

- Library: `<app files>/user/mods/<id>/files/` (+ `index.json`, `installed.json`, `invalidated.json`)
- Uninstalling the app deletes mods together with the saves; back up `Android/data/ch.plum.re2recomp/files/` first.

## Tests

`tools/test/ModCoreTest.java` and `tools/test/PakModTest.java` are Android-free:

```sh
J=android/app/src/main/java/ch/plum/re2recomp
javac -d /tmp/t $J/ModCore.java $J/PakFile.java $J/GameContent.java tools/test/ModCoreTest.java tools/test/PakModTest.java
java -ea -cp /tmp/t ch.plum.re2recomp.ModCoreTest && java -ea -cp /tmp/t ch.plum.re2recomp.PakModTest
```
