/*
 * d3d12.c - d3d12.dll on top of a native vkd3d-proton (Android arm64).
 *
 * W64_VKD3D_DIR (set by Re2Activity for RE4) is an app-private folder holding
 * libvkd3d-proton-d3d12.so and libvkd3d-proton-d3d12core.so. Without it every call answers
 * DXGI_ERROR_UNSUPPORTED. The COM objects vkd3d returns are used by the guest directly, through
 * native_call.c. Not done yet: a DXGI that shares the device (swapchain), and float arguments of
 * command list methods.
 */
#include "w64.h"
#include <dlfcn.h>
#include <pthread.h>
#include <string.h>
#include <unistd.h>

#define UNSUPPORTED 0x887A0004u   /* DXGI_ERROR_UNSUPPORTED */

int w64_native_add_library(const char *needle);   /* native_call.c */

typedef int32_t (*create_fn)(void *, uint32_t, const void *, void **);
typedef int32_t (*debug_fn)(const void *, void **);
typedef int32_t (*ser_fn)(const void *, uint32_t, void **, void **);
typedef int32_t (*serv_fn)(const void *, void **, void **);
typedef int32_t (*deser_fn)(const void *, size_t, const void *, void **);

static struct { create_fn create; ser_fn ser; serv_fn serv; deser_fn deser, deserv; } vk;
static pthread_once_t g_once = PTHREAD_ONCE_INIT;

void *re2GetCustomVulkanGipa(void) __attribute__((weak));   /* android/native/vk_driver.cpp */

/* vkd3d's own messages say why a call failed: copy the end of its log into ours */
static void dump_vkd3d_log(void)
{
    static int done;
    if (done++) return;
    char path[1200], line[512];
    snprintf(path, sizeof path, "%s/vkd3d.log", w64_userdir);
    FILE *f = fopen(path, "r");
    if (!f) { w64_log("[vkd3d] no log file"); return; }
    if (!fseek(f, 0, SEEK_END) && ftell(f) > 6000) { fseek(f, -6000, SEEK_END); if (!fgets(line, sizeof line, f)) {} }
    else rewind(f);
    int n = 0;
    while (fgets(line, sizeof line, f)) { line[strcspn(line, "\r\n")] = 0; w64_log("[vkd3d] %s", line); n++; }
    if (!n) w64_log("[vkd3d] log is empty");
    fclose(f);
}

static void load(void)
{
    const char *dir = getenv("W64_VKD3D_DIR");
    if (!dir || !*dir) { w64_log("[d3d12] no vkd3d-proton .so (APK assets or import)"); return; }
    char path[1200], logp[1200];
    snprintf(logp, sizeof logp, "%s/vkd3d.log", w64_userdir);
    unlink(logp);
    setenv("VKD3D_LOG_FILE", logp, 0);
    setenv("VKD3D_DEBUG", "warn", 0);
    /* use the driver chosen in the launcher (needs the hook added by tools/build_vkd3d_android.sh) */
    void *gipa = re2GetCustomVulkanGipa ? re2GetCustomVulkanGipa() : NULL;
    if (gipa) {
        char hex[32];
        snprintf(hex, sizeof hex, "%llx", (unsigned long long)(uintptr_t)gipa);
        setenv("HP_VKD3D_GIPA", hex, 1);
    }
    w64_log("[d3d12] Vulkan for vkd3d: %s", gipa ? "custom driver" : "system driver");
    /* core first: d3d12.so later opens it by name and gets this copy */
    snprintf(path, sizeof path, "%s/libvkd3d-proton-d3d12core.so", dir);
    if (!dlopen(path, RTLD_NOW | RTLD_GLOBAL)) { w64_log("[d3d12] dlopen core: %s", dlerror()); return; }
    snprintf(path, sizeof path, "%s/libvkd3d-proton-d3d12.so", dir);
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) { w64_log("[d3d12] dlopen: %s", dlerror()); return; }
    int n = w64_native_add_library("libvkd3d-proton-");
    if (n < 2) { w64_log("[d3d12] only %d vkd3d images registered", n); return; }
    vk.ser = (ser_fn)dlsym(h, "D3D12SerializeRootSignature");
    vk.serv = (serv_fn)dlsym(h, "D3D12SerializeVersionedRootSignature");
    vk.deser = (deser_fn)dlsym(h, "D3D12CreateRootSignatureDeserializer");
    vk.deserv = (deser_fn)dlsym(h, "D3D12CreateVersionedRootSignatureDeserializer");
    vk.create = (create_fn)dlsym(h, "D3D12CreateDevice");
    w64_log("[d3d12] vkd3d-proton loaded from %s (create %s)", dir, vk.create ? "ok" : "MISSING");
}

static void CreateDevice_(CPU *c)
{
    pthread_once(&g_once, load);
    if (A(3)) wr64(A(3), 0);
    if (!vk.create) RET(UNSUPPORTED);
    /* the game's adapter belongs to DXVK 1.9 (D3D11), which vkd3d cannot use: let vkd3d pick the GPU */
    int32_t hr = vk.create(NULL, AU(1), AP(2), (void **)AP(3));
    w64_log("[d3d12] D3D12CreateDevice(adapter %p ignored, feature level %#x) -> %#x", AP(0), AU(1), (unsigned)hr);
    if (hr < 0) dump_vkd3d_log();
    RET((uint32_t)hr);
}
static void Serialize_(CPU *c)
{
    pthread_once(&g_once, load);
    if (!vk.ser) RET(UNSUPPORTED);
    RET((uint32_t)vk.ser(AP(0), AU(1), (void **)AP(2), (void **)AP(3)));
}
static void SerializeVersioned_(CPU *c)
{
    pthread_once(&g_once, load);
    if (!vk.serv) RET(UNSUPPORTED);
    RET((uint32_t)vk.serv(AP(0), (void **)AP(1), (void **)AP(2)));
}
static void Deserializer_(CPU *c)
{
    pthread_once(&g_once, load);
    if (!vk.deser) RET(UNSUPPORTED);
    RET((uint32_t)vk.deser(AP(0), (size_t)A(1), AP(2), (void **)AP(3)));
}
static void VersionedDeserializer_(CPU *c)
{
    pthread_once(&g_once, load);
    if (!vk.deserv) RET(UNSUPPORTED);
    RET((uint32_t)vk.deserv(AP(0), (size_t)A(1), AP(2), (void **)AP(3)));
}
static void DebugInterface_(CPU *c) { if (A(1)) wr64(A(1), 0); RET(UNSUPPORTED); }

static const w64_export_t d3d12_exports[] = {
    { "d3d12.dll", "#101", CreateDevice_ }, { "d3d12.dll", "D3D12CreateDevice", CreateDevice_ },
    { "d3d12.dll", "#102", DebugInterface_ }, { "d3d12.dll", "D3D12GetDebugInterface", DebugInterface_ },
    { "d3d12.dll", "D3D12SerializeRootSignature", Serialize_ },
    { "d3d12.dll", "D3D12SerializeVersionedRootSignature", SerializeVersioned_ },
    { "d3d12.dll", "D3D12CreateRootSignatureDeserializer", Deserializer_ },
    { "d3d12.dll", "D3D12CreateVersionedRootSignatureDeserializer", VersionedDeserializer_ },
    { 0 }
};
__attribute__((constructor(102))) static void d3d12_init(void) { w64_register(d3d12_exports); }
