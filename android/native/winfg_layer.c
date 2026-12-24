/*
 * libVkLayer_winfg.so - Android Vulkan loader entry points for win-fg (MIT, github.com/The412Banner/win-fg).
 * The Android loader only finds layers named libVkLayer_*.so that export the vkEnumerate*Properties
 * functions; this shim adds those and forwards everything else to the unmodified libwin_fg.so.
 */
#include <android/log.h>
#include <dlfcn.h>
#include <string.h>
#include <vulkan/vulkan.h>

#define LAYER_NAME "VK_LAYER_WIN_framegen"
#define EXPORT __attribute__((visibility("default")))

/* VkNegotiateLayerInterface, declared here so no loader header is needed */
typedef struct {
    int sType;
    void *pNext;
    uint32_t loaderLayerInterfaceVersion;
    PFN_vkGetInstanceProcAddr gipa;
    PFN_vkGetDeviceProcAddr gdpa;
    PFN_vkVoidFunction (*gpdpa)(VkInstance, const char *);
} negotiate_t;

static PFN_vkGetInstanceProcAddr next_gipa;
static PFN_vkGetDeviceProcAddr next_gdpa;

__attribute__((constructor)) static void load(void)
{
    void *h = dlopen("libwin_fg.so", RTLD_NOW | RTLD_LOCAL);
    if (!h) { __android_log_print(ANDROID_LOG_ERROR, "winfg", "dlopen: %s", dlerror()); return; }
    VkResult (*negotiate)(negotiate_t *) = (VkResult (*)(negotiate_t *))dlsym(h, "vkNegotiateLoaderLayerInterfaceVersion");
    if (negotiate) {
        negotiate_t n = { 1 /* LAYER_NEGOTIATE_INTERFACE_STRUCT */, 0, 2, 0, 0, 0 };
        if (negotiate(&n) == VK_SUCCESS) { next_gipa = n.gipa; next_gdpa = n.gdpa; }
    }
    if (!next_gipa) next_gipa = (PFN_vkGetInstanceProcAddr)dlsym(h, "vkGetInstanceProcAddr");
    if (!next_gdpa) next_gdpa = (PFN_vkGetDeviceProcAddr)dlsym(h, "vkGetDeviceProcAddr");
    __android_log_print(ANDROID_LOG_INFO, "winfg", "layer gipa=%d gdpa=%d", !!next_gipa, !!next_gdpa);
}

static VkResult one_layer(uint32_t *count, VkLayerProperties *props)
{
    if (!next_gipa || !next_gdpa) { *count = 0; return VK_SUCCESS; }
    if (!props) { *count = 1; return VK_SUCCESS; }
    if (*count < 1) return VK_INCOMPLETE;
    memset(props, 0, sizeof *props);
    strcpy(props->layerName, LAYER_NAME);
    strcpy(props->description, "win-fg frame generation");
    props->specVersion = VK_API_VERSION_1_1;
    props->implementationVersion = 1;
    *count = 1;
    return VK_SUCCESS;
}

EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceLayerProperties(uint32_t *c, VkLayerProperties *p) { return one_layer(c, p); }
EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceLayerProperties(VkPhysicalDevice d, uint32_t *c, VkLayerProperties *p) { (void)d; return one_layer(c, p); }

EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateInstanceExtensionProperties(const char *layer, uint32_t *c, VkExtensionProperties *p)
{
    (void)p;
    if (!layer || strcmp(layer, LAYER_NAME)) return VK_ERROR_LAYER_NOT_PRESENT;
    *c = 0;
    return VK_SUCCESS;
}

EXPORT VKAPI_ATTR VkResult VKAPI_CALL vkEnumerateDeviceExtensionProperties(VkPhysicalDevice d, const char *layer, uint32_t *c, VkExtensionProperties *p)
{
    (void)d;
    return vkEnumerateInstanceExtensionProperties(layer, c, p);
}

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetInstanceProcAddr(VkInstance i, const char *name)
{
    return next_gipa ? next_gipa(i, name) : 0;
}

EXPORT VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL vkGetDeviceProcAddr(VkDevice d, const char *name)
{
    return next_gdpa ? next_gdpa(d, name) : 0;
}
