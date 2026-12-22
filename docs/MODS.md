# Mod Manager (Fluffy-style)

The launcher has a **Mods** button that opens an on-device mod manager. Mods are imported inside the app —
no PC, no manual file copying into the game folder.

## How it works

- **Import:** *Import Mod (ZIP)* (multi-select allowed) or *Import Mod Folder* (an already extracted mod).
  The importer finds the mod root automatically, also when the archive wraps everything in one extra folder.
  `modinfo.ini` (Fluffy format: `name=`, `version=`, `author=`, `description=`) is used for the list entry.
- **Enable / disable:** tick the box. Nothing is installed until a mod is ticked.
- **Load order:** ▲ / ▼. Mods lower in the list override files of mods above them (same as Fluffy).
- **Delete:** removes the mod and every file it placed.
- **Original game is never modified.** Active mod files are placed in `user/game_overlay/`, the copy-on-write layer the
  runtime already resolves *before* the read-only game folder (`runtime/src/k32_file.c`, `w64_host_path`).
  Unticking or deleting a mod restores the stock game exactly.

## Conflict warnings

If two mods ship the same file, the manager warns you in three places:

- right after **import** (status line names both mods and the number of shared files),
- as a ⚠ line on each affected mod card (orange = both enabled and one is being overridden, yellow = they *would* conflict if both were enabled; tap it for the file list),
- as a **popup when you enable** a mod that overrides, or is overridden by, another active mod.

The mod lower in the list wins; use ▲ / ▼ or untick one of them to resolve it.

Only files this manager installed are ever replaced or removed. A file that already exists in the overlay for another
reason is left alone and reported as "skipped".

## Supported mod content

| Content | Supported |
|---|---|
| Loose files under `natives/...` | yes |
| PAK patches `re_chunk_000.pak.patch_NNN.pak` | yes (see numbering below) |
| `.zip` archives, extracted folders | yes |
| `.rar` / `.7z` | no — extract first, then use *Import Mod Folder* |
| DLL / REFramework / Lua plug-ins | no — reported and skipped |

Everything else in an archive (readme, screenshots, …) is ignored. Paths are normalised to lower case because the
RE Engine requests lower-case paths and Android file systems are case-sensitive.

## Important: loose `natives` files vs. PAK patches

The upstream README documents one test (issue #44, Infinite Ammo) where the `natives` folder **alone did not work**, while the
PAK patches written by Fluffy Mod Manager **together with** the matching `natives` folder did. The manager therefore supports both.
Recommended workflow for mods that need PAK patches:

1. Install the mod with Fluffy Mod Manager on a PC copy of the game.
2. Put the generated `re_chunk_000.pak.patch_NNN.pak` and the mod's `natives/` folder into one ZIP.
3. Import that ZIP with the in-app manager.

**PAK patch numbers:** a patch that has the same number as one of the game's own patches is *skipped* (it would shadow the
game's patch). Rename it to the next free number and import again. This app does not generate PAK patches itself.

## Storage

- Library: `<app files>/user/mods/<id>/files/` (+ `index.json`, `installed.json`)
- Active files: `<app files>/user/game_overlay/`
- Active files are hard-linked from the library when the file system allows it (no extra space); otherwise copied.
- Uninstalling the app deletes mods together with the saves — back up `Android/data/ch.plum.re2recomp/files/` first.

## Tests

`ModCore` (archive layout detection, path sanitising, load order) is Android-free and covered by
`tools/tests/ModCoreTest.java`:

```sh
javac -d /tmp/t android/app/src/main/java/ch/plum/re2recomp/ModCore.java tools/tests/ModCoreTest.java
java -ea -cp /tmp/t ch.plum.re2recomp.ModCoreTest
```
