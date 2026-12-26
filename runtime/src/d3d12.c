/*
 * d3d12.c - d3d12.dll on top of a native vkd3d-proton (Android arm64).
 *
 * W64_VKD3D_DIR (set by Re2Activity for RE4) is an app-private folder holding
 * libvkd3d-proton-d3d12.so and libvkd3d-proton-d3d12core.so. Without it every call answers
 * DXGI_ERROR_UNSUPPORTED. The COM objects vkd3d returns are used by the guest directly, through
 * native_call.c. The swap chain is in gfx/hp_d3d12.cpp. vkd3d treats an event HANDLE as an eventfd,
 * so SetEventOnCompletion gets a real eventfd and a relay thread sets the game's event.
 */
#include "w64.h"
#include <dlfcn.h>
#include <pthread.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <unistd.h>

#define UNSUPPORTED 0x887A0004u   /* DXGI_ERROR_UNSUPPORTED */

int w64_native_add_library(const char *needle);   /* native_call.c */
void w64_native_set_d3d12(void *obj, int slot, int what);
uint64_t w64_sem_create(int32_t initial, int32_t max);
void w64_sem_release(uint64_t h);                 /* also sets events */

/* ---- eventfd -> guest handle relay ---- */
#define RELAYS 1024
static struct { int fd, once; uint32_t gen; uint64_t guest; } g_relay[RELAYS];
static pthread_mutex_t g_relay_mu = PTHREAD_MUTEX_INITIALIZER;
static int g_epoll = -1;

static void relay_drop(int i)   /* g_relay_mu held */
{
    epoll_ctl(g_epoll, EPOLL_CTL_DEL, g_relay[i].fd, NULL);
    close(g_relay[i].fd);
    g_relay[i].guest = 0;
    g_relay[i].gen++;
}
static void *relay_thread(void *arg)
{
    (void)arg;
    struct epoll_event ev[32];
    for (;;) {
        int n = epoll_wait(g_epoll, ev, 32, -1);
        for (int k = 0; k < n; k++) {
            uint32_t i = (uint32_t)ev[k].data.u64, gen = (uint32_t)(ev[k].data.u64 >> 32);
            uint64_t count;
            pthread_mutex_lock(&g_relay_mu);
            if (g_relay[i].guest && g_relay[i].gen == gen
                    && read(g_relay[i].fd, &count, sizeof count) == sizeof count) {
                w64_sem_release(g_relay[i].guest);
                if (g_relay[i].once) relay_drop((int)i);
            }
            pthread_mutex_unlock(&g_relay_mu);
        }
    }
    return NULL;
}
/* Takes ownership of fd. Returns a slot for hp_d3d12_relay_remove, or -1 (fd closed). */
int hp_d3d12_relay_add(int fd, uint64_t guest, int once)
{
    int slot = -1;
    pthread_mutex_lock(&g_relay_mu);
    if (g_epoll < 0) {
        pthread_t t;
        g_epoll = epoll_create1(EPOLL_CLOEXEC);
        if (g_epoll >= 0 && !pthread_create(&t, NULL, relay_thread, NULL)) pthread_detach(t);
    }
    for (int i = 0; i < RELAYS; i++) {
        if (g_relay[i].guest) continue;
        struct epoll_event ev = { .events = EPOLLIN, .data.u64 = (uint64_t)g_relay[i].gen << 32 | (uint32_t)i };
        if (!epoll_ctl(g_epoll, EPOLL_CTL_ADD, fd, &ev)) {
            g_relay[i].fd = fd; g_relay[i].once = once; g_relay[i].guest = guest;
            slot = i;
        }
        break;
    }
    pthread_mutex_unlock(&g_relay_mu);
    if (slot < 0) { w64_log("[d3d12] event relay full or failed"); close(fd); }
    return slot;
}
void hp_d3d12_relay_remove(int slot)
{
    pthread_mutex_lock(&g_relay_mu);
    if (slot >= 0 && slot < RELAYS && g_relay[slot].guest) relay_drop(slot);
    pthread_mutex_unlock(&g_relay_mu);
}

/* A null event means "block until reached", which vkd3d does itself. */
int32_t hp_d3d12_set_event(uint64_t fn, void *fence, uint64_t value, uint64_t guest)
{
    typedef int32_t (*set_fn)(void *, uint64_t, void *);
    if (!guest) return ((set_fn)(uintptr_t)fn)(fence, value, NULL);
    int fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (fd < 0) return (int32_t)0x8007000Eu;
    int slot = hp_d3d12_relay_add(fd, guest, 1);
    if (slot < 0) return (int32_t)0x8007000Eu;
    int32_t hr = ((set_fn)(uintptr_t)fn)(fence, value, (void *)(uintptr_t)fd);
    if (hr < 0) hp_d3d12_relay_remove(slot);
    return hr;
}
int32_t hp_d3d12_set_event_multi(uint64_t fn, void *dev, void *fences, const void *values, uint32_t n, uint32_t flags,
                                 uint64_t guest)
{
    typedef int32_t (*set_fn)(void *, void *, const void *, uint32_t, uint32_t, void *);
    if (!guest) return ((set_fn)(uintptr_t)fn)(dev, fences, values, n, flags, NULL);
    int fd = eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK);
    if (fd < 0) return (int32_t)0x8007000Eu;
    int slot = hp_d3d12_relay_add(fd, guest, 1);
    if (slot < 0) return (int32_t)0x8007000Eu;
    int32_t hr = ((set_fn)(uintptr_t)fn)(dev, fences, values, n, flags, (void *)(uintptr_t)fd);
    if (hr < 0) hp_d3d12_relay_remove(slot);
    return hr;
}

/* ---- tell native_call.c where the special methods are, using throw-away objects ----
 * Slots from vkd3d_d3d12.idl: Device CreateCommandAllocator 9, CreateCommandList 12, CreateFence 36,
 * Device1 SetEventOnMultipleFenceCompletion 45, Fence SetEventOnCompletion 9, CommandList Close 9,
 * ClearDepthStencilView 47, CommandList1 OMSetDepthBounds 62. */
#define SLOT(obj, i, type) ((type)(*(void ***)(obj))[i])
typedef uint32_t (*release_fn)(void *);
static void hook_methods(void *dev)
{
    static const uint8_t iid_fence[16] = { 0xcf,0x3d,0x75,0x0a, 0xd8,0xc4, 0x91,0x4b, 0xad,0xf6,0xbe,0x5a,0x60,0xd9,0x5a,0x76 };
    static const uint8_t iid_alloc[16] = { 0xe4,0xde,0x02,0x61, 0x59,0xaf, 0x09,0x4b, 0xb9,0x99,0xb4,0x4d,0x73,0xf0,0x9b,0x24 };
    static const uint8_t iid_list[16]  = { 0x0f,0x0d,0x16,0x5b, 0x1b,0xac, 0x85,0x41, 0x8b,0xa8,0xb3,0xae,0x42,0xa5,0xa4,0x55 };
    static const uint8_t iid_dev1[16]  = { 0x80,0xce,0xac,0x77, 0x8e,0x63, 0x65,0x4e, 0x88,0x95,0xc1,0xf2,0x33,0x86,0x86,0x3e };
    typedef int32_t (*qi_fn)(void *, const void *, void **);
    typedef int32_t (*fence_fn)(void *, uint64_t, uint32_t, const void *, void **);
    typedef int32_t (*alloc_fn)(void *, uint32_t, const void *, void **);
    typedef int32_t (*list_fn)(void *, uint32_t, uint32_t, void *, void *, const void *, void **);
    void *fence = NULL, *alloc = NULL, *list = NULL, *dev1 = NULL;
    if (SLOT(dev, 36, fence_fn)(dev, 0, 0, iid_fence, &fence) >= 0 && fence) {
        w64_native_set_d3d12(fence, 9, 0);
        SLOT(fence, 2, release_fn)(fence);
    } else w64_log("[d3d12] hook: no fence");
    if (SLOT(dev, 0, qi_fn)(dev, iid_dev1, &dev1) >= 0 && dev1) {
        w64_native_set_d3d12(dev1, 45, 3);
        SLOT(dev1, 2, release_fn)(dev1);
    }
    if (SLOT(dev, 9, alloc_fn)(dev, 0, iid_alloc, &alloc) >= 0 && alloc
            && SLOT(dev, 12, list_fn)(dev, 0, 0, alloc, NULL, iid_list, &list) >= 0 && list) {
        w64_native_set_d3d12(list, 47, 1);
        w64_native_set_d3d12(list, 62, 2);
        SLOT(list, 9, int32_t (*)(void *))(list);
        SLOT(list, 2, release_fn)(list);
    } else w64_log("[d3d12] hook: no command list");
    if (alloc) SLOT(alloc, 2, release_fn)(alloc);
}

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
/* A black screen has no failing call: vkd3d presents and compiles on its own threads and only
 * writes why to its log. Copy new warnings and errors into ours while the game runs, each kind of
 * message once, 200 lines at most. */
static void *follow_thread(void *arg)
{
    char *path = arg, line[512];
    static uint32_t seen[200];
    int n = 0;
    FILE *f = NULL;
    size_t len = 0;
    while (n < 200) {
        if (!f) f = fopen(path, "r");
        int ch = f ? fgetc(f) : EOF;
        if (ch == EOF) {                       /* wait for more; a half-written line stays in `line` */
            if (f) clearerr(f);
            usleep(500000);
            continue;
        }
        if (ch != '\n') { if (len < sizeof line - 1) line[len++] = (char)ch; continue; }
        line[len] = 0;
        len = 0;
        if (!strstr(line, ":err:") && !strstr(line, ":warn:") && !strstr(line, ":fixme:")
                && !strstr(line, "wapchain") && !strstr(line, "swap_chain")) continue;
        const char *msg = strchr(line, ':');   /* skip the thread id */
        uint32_t h = 2166136261u;              /* numbers differ between repeats: leave them out */
        for (const char *p = msg ? msg : line; *p; p++)
            if (*p < '0' || *p > '9') h = (h ^ (uint8_t)*p) * 16777619u;
        int i = 0;
        while (i < n && seen[i] != h) i++;
        if (i < n) continue;
        seen[n++] = h;
        w64_log("[vkd3d-live] %s", line);
    }
    if (f) fclose(f);
    free(path);
    return NULL;
}
static void follow_vkd3d_log(const char *path)
{
    pthread_t t;
    char *copy = strdup(path);
    if (copy && !pthread_create(&t, NULL, follow_thread, copy)) pthread_detach(t);
    else free(copy);
}

/* FatalAppExit: vkd3d's last warnings and errors name the call that failed */
void w64_d3d12_dump_log(void)
{
    if (vk.create) dump_vkd3d_log();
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
    setenv("VKD3D_SHADER_DEBUG", "warn", 0);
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
    follow_vkd3d_log(logp);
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
    else if (A(3) && rd64(A(3))) hook_methods((void *)(uintptr_t)rd64(A(3)));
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
