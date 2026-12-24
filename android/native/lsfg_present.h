/* LSFG (Lossless Scaling) frame generation on DXVK's present path. See lsfg_present.cpp. */
#pragma once
#include <vulkan/vulkan.h>

/* Wraps the loader entry `next`: returns a vkGetInstanceProcAddr that enables the features the LSFG shaders need and
 * inserts generated frames at vkQueuePresentKHR. Returns `next` unchanged when libre2_lsfg.so or Lossless.dll is
 * missing, so a failure never stops the game. Reads W64_LSFG_DLL, W64_LSFG_CACHE, W64_LSFG_MULT, W64_LSFG_FLOW,
 * W64_LSFG_PERF and W64_DISPLAY_HZ. */
PFN_vkGetInstanceProcAddr re2LsfgInstall(PFN_vkGetInstanceProcAddr next);
