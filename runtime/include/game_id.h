/* Which game this native library runs. RE2 and RE3 share every source file; the RE3 library
 * (libre3main.so) is the same code compiled with -DW64_GAME_RE3. */
#pragma once

#ifdef W64_GAME_RE3
#define GAME_EXE    "re3.exe"
#define GAME_CONFIG "re3_config.ini"
#define GAME_TITLE  "Resident Evil 3"
#define GAME_APPID  952060
/* Classic Costume Pack, All In-game Rewards Unlock. Keep in step with GameContent.java. */
#define GAME_DLC_IDS { 1158730u, 1348140u }
#else
#define GAME_EXE    "re2.exe"
#define GAME_CONFIG "re2_config.ini"
#define GAME_TITLE  "Resident Evil 2"
#define GAME_APPID  883710
#define GAME_DLC_IDS { 920560u, 920561u, 920562u, 920563u, 920564u, 920565u, \
                       920566u, 920567u, 920568u, 920569u, 920570u, 920571u }
#endif
