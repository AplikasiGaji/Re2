/* Which game this native library runs. RE2, RE3 and RE7 share every source file; libre3main.so and
 * libre7main.so are the same code compiled with -DW64_GAME_RE3 / -DW64_GAME_RE7. */
#pragma once

#if defined(W64_GAME_RE4)
/* Test build only: Direct3D 12 is not wired up yet, so this is for collecting logs. */
#define GAME_EXE    "re4.exe"
#define GAME_CONFIG "re4_config.ini"
#define GAME_TITLE  "Resident Evil 4"
#define GAME_APPID  2050650
#define GAME_DLC_IDS { 0u }
#elif defined(W64_GAME_RE7)
#define GAME_EXE    "re7.exe"
#define GAME_CONFIG "re7_config.ini"
#define GAME_TITLE  "Resident Evil 7"
#define GAME_APPID  418370
/* Banned Footage Vol.1, Vol.2, End of Zoe. Keep in step with GameContent.java. */
#define GAME_DLC_IDS { 529930u, 530610u, 530611u }
#elif defined(W64_GAME_RE3)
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
