// LSFG frame generation for DXVK's swapchain. The engine (android/native/lsfg, GPL-3.0, from Machlator) is a library
// of its own, libre2_lsfg.so, opened at run time and used only through lsfg/lsfg_bridge.h. The shaders come from the
// player's own Lossless.dll (Lossless Scaling); none are shipped.
//
// Per game frame: the image DXVK presents is copied aside, the engine interpolates between it and the previous one,
// the generated frames are presented first and the game's own image last. The swapchain is FIFO, so the display
// spaces them one refresh apart.
#include "lsfg_present.h"
#include "lsfg/lsfg_bridge.h"

#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

/* libmain.so is compiled against DXVK's bundled Vulkan headers (1.2.182), which come before the NDK's. */
#ifndef VK_API_VERSION_1_3
#define VK_API_VERSION_1_3 VK_MAKE_VERSION(1, 3, 0)
#endif

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "RE2Lsfg", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "RE2Lsfg", __VA_ARGS__)

namespace {

constexpr uint32_t kMaxGen = 3;   // 4x
constexpr uint32_t kSlots = 3;    // frames in flight

// ---- settings (any thread) ----
std::atomic<uint32_t> g_mult{0};
std::atomic<uint32_t> g_flow{50};
std::atomic<bool> g_perf{true};
std::atomic<float> g_hz{60.0f};

// ---- status for the Java side ----
std::mutex g_statusMu;
std::string g_status = "off";
void setStatus(const std::string& s) {
    std::lock_guard<std::mutex> lk(g_statusMu);
    if (g_status == s) return;
    g_status = s;
    LOGI("%s", s.c_str());
}

// ---- engine ----
struct Api {
    decltype(&lsfgb_start) start;
    decltype(&lsfgb_status) status;
    decltype(&lsfgb_reason) reason;
    decltype(&lsfgb_init) init;
    decltype(&lsfgb_prepare) prepare;
    decltype(&lsfgb_plan) plan;
    decltype(&lsfgb_process) process;
    decltype(&lsfgb_generate) generate;
    decltype(&lsfgb_reset) reset;
    decltype(&lsfgb_destroy) destroy;
} g_api{};

PFN_vkGetInstanceProcAddr g_next = nullptr;
VkInstance g_instance = VK_NULL_HANDLE;
VkDevice g_engineDevice = VK_NULL_HANDLE;              // the engine's GPU objects belong to it
PFN_vkGetDeviceProcAddr g_nextGdpa = nullptr;

#define DEVICE_FNS(X) \
    X(DestroyDevice) X(GetDeviceQueue) X(CreateSwapchainKHR) X(DestroySwapchainKHR) X(QueuePresentKHR) \
    X(GetSwapchainImagesKHR) X(AcquireNextImageKHR) X(CreateCommandPool) X(DestroyCommandPool) \
    X(AllocateCommandBuffers) X(BeginCommandBuffer) X(EndCommandBuffer) X(ResetCommandBuffer) X(CreateFence) \
    X(DestroyFence) X(WaitForFences) X(ResetFences) X(CreateSemaphore) X(DestroySemaphore) X(QueueSubmit) \
    X(CreateImage) X(DestroyImage) X(GetImageMemoryRequirements) X(AllocateMemory) X(FreeMemory) \
    X(BindImageMemory) X(CreateImageView) X(DestroyImageView) X(CmdPipelineBarrier) X(CmdCopyImage) \
    X(CmdBlitImage) X(DeviceWaitIdle)

struct Fns {
#define X(n) PFN_vk##n n = nullptr;
    DEVICE_FNS(X)
#undef X
};

struct Device {
    VkPhysicalDevice pd = VK_NULL_HANDLE;
    bool capable = false;
    Fns fn;
    std::unordered_map<VkQueue, uint32_t> families;
};

struct Picture { VkImage image = VK_NULL_HANDLE; VkDeviceMemory memory = VK_NULL_HANDLE; VkImageView view = VK_NULL_HANDLE; };

struct Slot {
    VkCommandBuffer cb = VK_NULL_HANDLE;
    VkFence fence = VK_NULL_HANDLE;
    VkSemaphore acquired[kMaxGen] = {};
};

struct Chain {
    VkDevice device = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    VkFormat format = VK_FORMAT_UNDEFINED;
    VkExtent2D extent{};
    std::vector<VkImage> images;
    std::vector<VkSemaphore> done;          // one per swapchain image, waited on by its present
    Picture real;                           // copy of the game's frame: the engine's input
    Picture out[kMaxGen];                   // generated frames
    VkCommandPool pool = VK_NULL_HANDLE;
    uint32_t family = ~0u;
    Slot slots[kSlots];
    uint32_t slot = 0;
    uint64_t preparedKey = 0;
    uint64_t sourceFrames = 0;
    bool running = false;
    bool broken = false;
};

std::mutex g_mu;                                     // g_devices, g_chains
std::unordered_map<VkDevice, Device> g_devices;
std::unordered_map<VkSwapchainKHR, Chain> g_chains;

template <typename T> T inst(const char* name) { return reinterpret_cast<T>(g_next(g_instance, name)); }

uint32_t memoryType(VkPhysicalDevice pd, uint32_t bits) {
    VkPhysicalDeviceMemoryProperties mp{};
    inst<PFN_vkGetPhysicalDeviceMemoryProperties>("vkGetPhysicalDeviceMemoryProperties")(pd, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++)
        if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) return i;
    for (uint32_t i = 0; i < mp.memoryTypeCount; i++)
        if (bits & (1u << i)) return i;
    return 0;
}

bool makePicture(Device& d, VkDevice dev, VkFormat fmt, VkExtent2D ext, VkImageUsageFlags usage, bool view, Picture& p) {
    VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
    ci.imageType = VK_IMAGE_TYPE_2D;
    ci.format = fmt;
    ci.extent = {ext.width, ext.height, 1};
    ci.mipLevels = 1;
    ci.arrayLayers = 1;
    ci.samples = VK_SAMPLE_COUNT_1_BIT;
    ci.tiling = VK_IMAGE_TILING_OPTIMAL;
    ci.usage = usage;
    if (d.fn.CreateImage(dev, &ci, nullptr, &p.image) != VK_SUCCESS) return false;
    VkMemoryRequirements req{};
    d.fn.GetImageMemoryRequirements(dev, p.image, &req);
    VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
    ai.allocationSize = req.size;
    ai.memoryTypeIndex = memoryType(d.pd, req.memoryTypeBits);
    if (d.fn.AllocateMemory(dev, &ai, nullptr, &p.memory) != VK_SUCCESS) return false;
    if (d.fn.BindImageMemory(dev, p.image, p.memory, 0) != VK_SUCCESS) return false;
    if (!view) return true;
    VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
    vi.image = p.image;
    vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    vi.format = fmt;
    vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    return d.fn.CreateImageView(dev, &vi, nullptr, &p.view) == VK_SUCCESS;
}

void freePicture(Device& d, VkDevice dev, Picture& p) {
    if (p.view) d.fn.DestroyImageView(dev, p.view, nullptr);
    if (p.image) d.fn.DestroyImage(dev, p.image, nullptr);
    if (p.memory) d.fn.FreeMemory(dev, p.memory, nullptr);
    p = Picture{};
}

void freeResources(Device& d, Chain& c) {
    VkDevice dev = c.device;
    if (!c.pool && !c.real.image && c.done.empty()) return;
    d.fn.DeviceWaitIdle(dev);
    if (g_api.reset) g_api.reset();
    for (Slot& s : c.slots) {
        if (s.fence) d.fn.DestroyFence(dev, s.fence, nullptr);
        for (VkSemaphore& a : s.acquired)
            if (a) d.fn.DestroySemaphore(dev, a, nullptr);
        s = Slot{};
    }
    for (VkSemaphore s : c.done) d.fn.DestroySemaphore(dev, s, nullptr);
    c.done.clear();
    freePicture(d, dev, c.real);
    for (Picture& p : c.out) freePicture(d, dev, p);
    if (c.pool) d.fn.DestroyCommandPool(dev, c.pool, nullptr);
    c.pool = VK_NULL_HANDLE;
    c.preparedKey = 0;
}

bool makeResources(Device& d, Chain& c, uint32_t family) {
    VkDevice dev = c.device;
    c.family = family;
    VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
    pi.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
    pi.queueFamilyIndex = family;
    if (d.fn.CreateCommandPool(dev, &pi, nullptr, &c.pool) != VK_SUCCESS) return false;
    VkSemaphoreCreateInfo si{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    for (Slot& s : c.slots) {
        VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        ai.commandPool = c.pool;
        ai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        ai.commandBufferCount = 1;
        if (d.fn.AllocateCommandBuffers(dev, &ai, &s.cb) != VK_SUCCESS) return false;
        VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        fi.flags = VK_FENCE_CREATE_SIGNALED_BIT;
        if (d.fn.CreateFence(dev, &fi, nullptr, &s.fence) != VK_SUCCESS) return false;
        for (VkSemaphore& a : s.acquired)
            if (d.fn.CreateSemaphore(dev, &si, nullptr, &a) != VK_SUCCESS) return false;
    }
    c.done.assign(c.images.size(), VK_NULL_HANDLE);
    for (VkSemaphore& s : c.done)
        if (d.fn.CreateSemaphore(dev, &si, nullptr, &s) != VK_SUCCESS) return false;
    if (!makePicture(d, dev, c.format, c.extent,
                     VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                     false, c.real))
        return false;
    for (Picture& p : c.out)
        if (!makePicture(d, dev, VK_FORMAT_R8G8B8A8_UNORM, c.extent,
                         VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_SAMPLED_BIT,
                         true, p))
            return false;
    return true;
}

// ---- recording ----

void barrier(Device& d, VkCommandBuffer cb, VkImage image, VkImageLayout from, VkImageLayout to) {
    VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
    b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    b.oldLayout = from;
    b.newLayout = to;
    b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = image;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    d.fn.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr,
                            0, nullptr, 1, &b);
}

void fullBarrier(Device& d, VkCommandBuffer cb) {
    VkMemoryBarrier b{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    d.fn.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 1, &b, 0,
                            nullptr, 0, nullptr);
}

// ---- present ----

// Brings the engine up and builds its chain. False: present as usual (the status says why).
bool engineReady(Device& d, Chain& c, uint32_t mult) {
    int st = g_api.status();
    if (st == LSFGB_CACHED) {
        g_api.init(g_next, g_instance, d.pd, c.device);
        g_engineDevice = c.device;
        st = g_api.status();
    }
    if (st != LSFGB_READY) {
        setStatus(st < 0 ? std::string("error: ") + g_api.reason() : "preparing shaders");
        return false;
    }
    const uint32_t flow = g_flow.load();
    const bool perf = g_perf.load();
    const float hz = g_hz.load();
    const uint64_t key = 1u | (uint64_t(mult) << 1) | (uint64_t(flow) << 8) | (uint64_t(perf) << 16) |
                         (uint64_t(hz + 0.5f) << 24);
    if (key == c.preparedKey) return true;
    if (!g_api.prepare(c.extent.width, c.extent.height, c.format, mult, hz, flow / 100.0f, perf ? 1 : 0)) {
        setStatus(std::string("error: ") + g_api.reason());
        return false;
    }
    c.preparedKey = key;
    c.sourceFrames = 0;
    g_api.reset();
    return true;
}

VkResult presentWithGeneration(Device& d, Chain& c, VkQueue queue, const VkPresentInfoKHR* info, bool* handled) {
    *handled = false;
    const uint32_t mult = g_mult.load();
    if (c.broken || mult < 2) {
        if (c.running) { g_api.reset(); c.running = false; }
        if (!c.broken) setStatus("off");
        return VK_SUCCESS;
    }
    if (c.format != VK_FORMAT_R8G8B8A8_UNORM && c.format != VK_FORMAT_B8G8R8A8_UNORM) {
        setStatus("error: swapchain format " + std::to_string(int(c.format)) + " is not supported");
        return VK_SUCCESS;
    }
    auto fam = d.families.find(queue);
    if (fam == d.families.end()) return VK_SUCCESS;
    if (!c.pool && !makeResources(d, c, fam->second)) {
        setStatus("error: not enough GPU memory");
        freeResources(d, c);
        c.broken = true;
        return VK_SUCCESS;
    }
    if (!engineReady(d, c, mult)) return VK_SUCCESS;

    Slot& s = c.slots[c.slot];
    if (d.fn.WaitForFences(c.device, 1, &s.fence, VK_TRUE, 1000000000ull) != VK_SUCCESS) return VK_SUCCESS;

    const uint32_t real = info->pImageIndices[0];
    // 0 while the engine's history fills and when the display has no room for more frames
    const uint32_t planned = std::min({g_api.plan(mult - 1, ++c.sourceFrames), mult - 1, kMaxGen});
    uint32_t extra[kMaxGen], made = 0;
    for (; made < planned; made++) {
        VkResult r = d.fn.AcquireNextImageKHR(c.device, c.swapchain, 50000000ull, s.acquired[made], VK_NULL_HANDLE,
                                              &extra[made]);
        if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) break;
    }

    d.fn.ResetCommandBuffer(s.cb, 0);
    VkCommandBufferBeginInfo bi{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
    bi.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
    d.fn.BeginCommandBuffer(s.cb, &bi);
    fullBarrier(d, s.cb);

    const VkImage game = c.images[real];
    barrier(d, s.cb, game, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL);
    barrier(d, s.cb, c.real.image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL);
    VkImageCopy copy{};
    copy.srcSubresource = copy.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    copy.extent = {c.extent.width, c.extent.height, 1};
    d.fn.CmdCopyImage(s.cb, game, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, c.real.image, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
    barrier(d, s.cb, game, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
    fullBarrier(d, s.cb);

    for (uint32_t g = 0; g < made; g++) barrier(d, s.cb, c.out[g].image, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_GENERAL);
    g_api.process(s.cb, c.real.image, c.extent.width, c.extent.height, made);
    for (uint32_t g = 0; g < made; g++)
        g_api.generate(s.cb, g, g, c.out[g].image, c.out[g].view, c.extent.width, c.extent.height);
    fullBarrier(d, s.cb);

    VkImageBlit blit{};
    blit.srcSubresource = blit.dstSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
    blit.srcOffsets[1] = blit.dstOffsets[1] = {int32_t(c.extent.width), int32_t(c.extent.height), 1};
    for (uint32_t g = 0; g < made; g++) {
        const VkImage target = c.images[extra[g]];
        barrier(d, s.cb, target, VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL);
        // a blit, not a copy: it also puts the channels in the swapchain's order
        d.fn.CmdBlitImage(s.cb, c.out[g].image, VK_IMAGE_LAYOUT_GENERAL, target, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                          1, &blit, VK_FILTER_NEAREST);
        barrier(d, s.cb, target, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_PRESENT_SRC_KHR);
    }
    d.fn.EndCommandBuffer(s.cb);

    std::vector<VkSemaphore> waits(info->pWaitSemaphores, info->pWaitSemaphores + info->waitSemaphoreCount);
    waits.insert(waits.end(), s.acquired, s.acquired + made);
    std::vector<VkPipelineStageFlags> stages(waits.size(), VK_PIPELINE_STAGE_ALL_COMMANDS_BIT);
    VkSemaphore signals[kMaxGen + 1];
    for (uint32_t g = 0; g < made; g++) signals[g] = c.done[extra[g]];
    signals[made] = c.done[real];

    VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.waitSemaphoreCount = uint32_t(waits.size());
    submit.pWaitSemaphores = waits.data();
    submit.pWaitDstStageMask = stages.data();
    submit.commandBufferCount = 1;
    submit.pCommandBuffers = &s.cb;
    submit.signalSemaphoreCount = made + 1;
    submit.pSignalSemaphores = signals;
    d.fn.ResetFences(c.device, 1, &s.fence);
    VkResult r = d.fn.QueueSubmit(queue, 1, &submit, s.fence);
    if (r != VK_SUCCESS) {   // nothing was consumed: the caller presents the game's frame as it came
        c.broken = true;
        setStatus("error: submit failed " + std::to_string(int(r)));
        return VK_SUCCESS;
    }
    c.slot = (c.slot + 1) % kSlots;
    c.running = true;
    *handled = true;

    VkPresentInfoKHR p{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    p.waitSemaphoreCount = 1;
    p.swapchainCount = 1;
    p.pSwapchains = &c.swapchain;
    for (uint32_t g = 0; g < made; g++) {
        p.pWaitSemaphores = &c.done[extra[g]];
        p.pImageIndices = &extra[g];
        d.fn.QueuePresentKHR(queue, &p);   // an out-of-date swapchain shows again on the game's own present below
    }
    VkPresentInfoKHR last = *info;
    last.waitSemaphoreCount = 1;
    last.pWaitSemaphores = &c.done[real];
    r = d.fn.QueuePresentKHR(queue, &last);
    setStatus("on: " + std::to_string(made + 1) + "x");
    return r;
}

// ---- hooks ----

VKAPI_ATTR VkResult VKAPI_CALL hookQueuePresentKHR(VkQueue queue, const VkPresentInfoKHR* info) {
    std::unique_lock<std::mutex> lk(g_mu);
    Chain* chain = nullptr;
    Device* dev = nullptr;
    if (info->swapchainCount == 1) {
        auto it = g_chains.find(info->pSwapchains[0]);
        if (it != g_chains.end()) {
            chain = &it->second;
            auto di = g_devices.find(chain->device);
            if (di != g_devices.end()) dev = &di->second;
        }
    }
    if (!dev) {
        for (auto& e : g_devices)
            if (e.second.families.count(queue)) dev = &e.second;
        if (!dev) return VK_ERROR_DEVICE_LOST;
        return dev->fn.QueuePresentKHR(queue, info);
    }
    bool handled = false;
    VkResult r = presentWithGeneration(*dev, *chain, queue, info, &handled);
    return handled ? r : dev->fn.QueuePresentKHR(queue, info);
}

VKAPI_ATTR VkResult VKAPI_CALL hookCreateSwapchainKHR(VkDevice device, const VkSwapchainCreateInfoKHR* ci,
        const VkAllocationCallbacks* alloc, VkSwapchainKHR* out) {
    std::unique_lock<std::mutex> lk(g_mu);
    Device& d = g_devices[device];
    VkSwapchainCreateInfoKHR mine = *ci;
    bool usable = d.capable;
    if (usable) {
        VkSurfaceCapabilitiesKHR caps{};
        auto query = inst<PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR>("vkGetPhysicalDeviceSurfaceCapabilitiesKHR");
        const VkImageUsageFlags need = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        usable = query && query(d.pd, ci->surface, &caps) == VK_SUCCESS && (caps.supportedUsageFlags & need) == need;
        if (usable) {
            mine.imageUsage |= need;
            mine.minImageCount = ci->minImageCount + kMaxGen;
            if (caps.maxImageCount) mine.minImageCount = std::min(mine.minImageCount, caps.maxImageCount);
            mine.presentMode = VK_PRESENT_MODE_FIFO_KHR;   // every frame is shown, one per refresh
        } else {
            setStatus("error: the screen surface cannot be read back");
        }
    }
    VkResult r = d.fn.CreateSwapchainKHR(device, usable ? &mine : ci, alloc, out);
    if (r != VK_SUCCESS && usable) { usable = false; r = d.fn.CreateSwapchainKHR(device, ci, alloc, out); }
    if (r != VK_SUCCESS || !usable) return r;
    Chain c;
    c.device = device;
    c.swapchain = *out;
    c.format = ci->imageFormat;
    c.extent = ci->imageExtent;
    uint32_t n = 0;
    d.fn.GetSwapchainImagesKHR(device, *out, &n, nullptr);
    c.images.resize(n);
    d.fn.GetSwapchainImagesKHR(device, *out, &n, c.images.data());
    g_chains[*out] = std::move(c);
    LOGI("swapchain %ux%u format %d, %u images", ci->imageExtent.width, ci->imageExtent.height, int(ci->imageFormat), n);
    return r;
}

VKAPI_ATTR void VKAPI_CALL hookDestroySwapchainKHR(VkDevice device, VkSwapchainKHR sc, const VkAllocationCallbacks* alloc) {
    std::unique_lock<std::mutex> lk(g_mu);
    Device& d = g_devices[device];
    auto it = g_chains.find(sc);
    if (it != g_chains.end()) {
        freeResources(d, it->second);
        g_chains.erase(it);
    }
    d.fn.DestroySwapchainKHR(device, sc, alloc);
}

VKAPI_ATTR void VKAPI_CALL hookGetDeviceQueue(VkDevice device, uint32_t family, uint32_t index, VkQueue* queue) {
    std::unique_lock<std::mutex> lk(g_mu);
    Device& d = g_devices[device];
    d.fn.GetDeviceQueue(device, family, index, queue);
    if (*queue) d.families[*queue] = family;
}

VKAPI_ATTR void VKAPI_CALL hookDestroyDevice(VkDevice device, const VkAllocationCallbacks* alloc) {
    std::unique_lock<std::mutex> lk(g_mu);
    auto it = g_devices.find(device);
    if (it == g_devices.end()) return;
    for (auto c = g_chains.begin(); c != g_chains.end();) {
        if (c->second.device == device) { freeResources(it->second, c->second); c = g_chains.erase(c); }
        else ++c;
    }
    PFN_vkDestroyDevice destroy = it->second.fn.DestroyDevice;
    if (g_engineDevice == device && g_api.destroy) {
        g_api.destroy();
        g_engineDevice = VK_NULL_HANDLE;
    }
    g_devices.erase(it);
    destroy(device, alloc);
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL hookGetDeviceProcAddr(VkDevice device, const char* name) {
    PFN_vkVoidFunction real = g_nextGdpa(device, name);
    if (!real) return real;
#define H(n) if (std::strcmp(name, "vk" #n) == 0) return reinterpret_cast<PFN_vkVoidFunction>(hook##n);
    H(QueuePresentKHR) H(CreateSwapchainKHR) H(DestroySwapchainKHR) H(GetDeviceQueue) H(DestroyDevice)
#undef H
    return real;
}

template <typename T> T* findInChain(const void* chain, VkStructureType type) {
    for (auto* p = static_cast<const VkBaseInStructure*>(chain); p; p = p->pNext)
        if (p->sType == type) return reinterpret_cast<T*>(const_cast<VkBaseInStructure*>(p));
    return nullptr;
}

void remember(VkPhysicalDevice pd, VkDevice device, bool capable) {
    std::unique_lock<std::mutex> lk(g_mu);
    Device& d = g_devices[device];
    d = Device{};
    d.pd = pd;
    d.capable = capable;
    // DXVK asks for vkGetDeviceProcAddr only after the device exists, so hookGetInstanceProcAddr may not have
    // seen it yet: calling the empty pointer crashed the game at start.
    if (!g_nextGdpa) g_nextGdpa = inst<PFN_vkGetDeviceProcAddr>("vkGetDeviceProcAddr");
#define X(n) d.fn.n = reinterpret_cast<PFN_vk##n>(g_nextGdpa(device, "vk" #n));
    DEVICE_FNS(X)
#undef X
}

VKAPI_ATTR VkResult VKAPI_CALL hookCreateDevice(VkPhysicalDevice pd, const VkDeviceCreateInfo* ci,
        const VkAllocationCallbacks* alloc, VkDevice* out) {
    auto create = inst<PFN_vkCreateDevice>("vkCreateDevice");
    VkPhysicalDeviceProperties props{};
    inst<PFN_vkGetPhysicalDeviceProperties>("vkGetPhysicalDeviceProperties")(pd, &props);

    VkPhysicalDeviceVulkan12Features has12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
    VkPhysicalDeviceFeatures2 has{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    has.pNext = &has12;
    auto features2 = inst<PFN_vkGetPhysicalDeviceFeatures2>("vkGetPhysicalDeviceFeatures2");
    bool capable = props.apiVersion >= VK_API_VERSION_1_3 && features2;
    if (capable) {
        features2(pd, &has);
        capable = has12.vulkanMemoryModel && has.features.shaderStorageImageWriteWithoutFormat &&
                  has.features.shaderStorageImageExtendedFormats;
    }
    if (!capable) {
        setStatus("error: this GPU driver lacks what LSFG needs (Vulkan 1.3); try a Turnip driver");
        VkResult r = create(pd, ci, alloc, out);
        if (r == VK_SUCCESS) remember(pd, *out, false);
        return r;
    }

    // Turn the features on in whatever form DXVK passed its own, and put them back afterwards.
    VkDeviceCreateInfo mine = *ci;
    VkPhysicalDeviceFeatures core{};
    auto* f2 = findInChain<VkPhysicalDeviceFeatures2>(ci->pNext, VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2);
    VkPhysicalDeviceFeatures saved{};
    if (f2) {
        saved = f2->features;
        f2->features.shaderStorageImageWriteWithoutFormat = VK_TRUE;
        f2->features.shaderStorageImageExtendedFormats = VK_TRUE;
    } else {
        if (ci->pEnabledFeatures) core = *ci->pEnabledFeatures;
        core.shaderStorageImageWriteWithoutFormat = VK_TRUE;
        core.shaderStorageImageExtendedFormats = VK_TRUE;
        mine.pEnabledFeatures = &core;
    }
    auto* v12 = findInChain<VkPhysicalDeviceVulkan12Features>(ci->pNext,
            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES);
    auto* mm = findInChain<VkPhysicalDeviceVulkanMemoryModelFeatures>(ci->pNext,
            VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_MEMORY_MODEL_FEATURES);
    VkPhysicalDeviceVulkanMemoryModelFeatures own{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_MEMORY_MODEL_FEATURES};
    VkBool32 old[2] = {};
    if (v12) {
        old[0] = v12->vulkanMemoryModel; old[1] = v12->vulkanMemoryModelDeviceScope;
        v12->vulkanMemoryModel = VK_TRUE;
        v12->vulkanMemoryModelDeviceScope = has12.vulkanMemoryModelDeviceScope;
    } else if (mm) {
        old[0] = mm->vulkanMemoryModel; old[1] = mm->vulkanMemoryModelDeviceScope;
        mm->vulkanMemoryModel = VK_TRUE;
        mm->vulkanMemoryModelDeviceScope = has12.vulkanMemoryModelDeviceScope;
    } else {
        own.vulkanMemoryModel = VK_TRUE;
        own.vulkanMemoryModelDeviceScope = has12.vulkanMemoryModelDeviceScope;
        own.pNext = const_cast<void*>(mine.pNext);
        mine.pNext = &own;
    }
    VkResult r = create(pd, &mine, alloc, out);
    if (f2) f2->features = saved;
    if (v12) { v12->vulkanMemoryModel = old[0]; v12->vulkanMemoryModelDeviceScope = old[1]; }
    else if (mm) { mm->vulkanMemoryModel = old[0]; mm->vulkanMemoryModelDeviceScope = old[1]; }
    if (r != VK_SUCCESS) {
        LOGE("vkCreateDevice with LSFG features failed (%d), creating it as asked", int(r));
        capable = false;
        r = create(pd, ci, alloc, out);
    }
    if (r == VK_SUCCESS) remember(pd, *out, capable);
    return r;
}

VKAPI_ATTR VkResult VKAPI_CALL hookCreateInstance(const VkInstanceCreateInfo* ci, const VkAllocationCallbacks* alloc,
        VkInstance* out) {
    auto create = reinterpret_cast<PFN_vkCreateInstance>(g_next(VK_NULL_HANDLE, "vkCreateInstance"));
    auto version = reinterpret_cast<PFN_vkEnumerateInstanceVersion>(g_next(VK_NULL_HANDLE, "vkEnumerateInstanceVersion"));
    uint32_t have = VK_API_VERSION_1_0;
    if (version) version(&have);
    VkResult r = VK_ERROR_INITIALIZATION_FAILED;
    if (have >= VK_API_VERSION_1_3) {   // the engine's shaders are SPIR-V 1.6
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        if (ci->pApplicationInfo) app = *ci->pApplicationInfo;
        app.apiVersion = std::max(app.apiVersion, uint32_t(VK_API_VERSION_1_3));
        VkInstanceCreateInfo mine = *ci;
        mine.pApplicationInfo = &app;
        r = create(&mine, alloc, out);
    }
    if (r != VK_SUCCESS) r = create(ci, alloc, out);
    if (r == VK_SUCCESS) g_instance = *out;
    return r;
}

VKAPI_ATTR PFN_vkVoidFunction VKAPI_CALL hookGetInstanceProcAddr(VkInstance instance, const char* name) {
    if (name && std::strcmp(name, "vkCreateInstance") == 0)
        return reinterpret_cast<PFN_vkVoidFunction>(hookCreateInstance);
    PFN_vkVoidFunction real = g_next(instance, name);
    if (!real || !name) return real;
    if (instance) g_instance = instance;
    if (std::strcmp(name, "vkCreateDevice") == 0) return reinterpret_cast<PFN_vkVoidFunction>(hookCreateDevice);
    if (std::strcmp(name, "vkGetDeviceProcAddr") == 0) {
        g_nextGdpa = reinterpret_cast<PFN_vkGetDeviceProcAddr>(real);
        return reinterpret_cast<PFN_vkVoidFunction>(hookGetDeviceProcAddr);
    }
    return real;
}

uint32_t envU(const char* name, uint32_t def) {
    const char* e = std::getenv(name);
    return e && *e ? uint32_t(std::atoi(e)) : def;
}

uint32_t clampMult(uint32_t m) { return m < 2 ? 0 : std::min(m, kMaxGen + 1); }

}  // namespace

PFN_vkGetInstanceProcAddr re2LsfgInstall(PFN_vkGetInstanceProcAddr next) {
    const char* dll = std::getenv("W64_LSFG_DLL");
    const char* cache = std::getenv("W64_LSFG_CACHE");
    if (!dll || !*dll || !cache || !*cache) { setStatus("error: choose Lossless.dll in the settings first"); return next; }
    void* lib = dlopen("libre2_lsfg.so", RTLD_NOW | RTLD_LOCAL);
    if (!lib) { setStatus(std::string("error: ") + dlerror()); return next; }
    bool ok = true;
#define S(n) g_api.n = reinterpret_cast<decltype(g_api.n)>(dlsym(lib, "lsfgb_" #n)); ok = ok && g_api.n;
    S(start) S(status) S(reason) S(init) S(prepare) S(plan) S(process) S(generate) S(reset) S(destroy)
#undef S
    if (!ok) { setStatus("error: libre2_lsfg.so is incomplete"); return next; }
    g_mult = clampMult(envU("W64_LSFG_MULT", 2));
    g_flow = std::min(100u, std::max(25u, envU("W64_LSFG_FLOW", 50)));
    g_perf = envU("W64_LSFG_PERF", 1) != 0;
    g_hz = float(std::max(24u, envU("W64_DISPLAY_HZ", 60)));
    g_api.start(dll, cache);   // translates the shaders on a thread of its own
    g_next = next;
    setStatus("preparing shaders");
    return hookGetInstanceProcAddr;
}

extern "C" JNIEXPORT void JNICALL Java_ch_plum_re2recomp_Re2Activity_nativeSetFrameGen(JNIEnv*, jclass, jint mult,
        jint flow, jboolean perf) {
    g_mult = clampMult(uint32_t(std::max(0, mult)));
    g_flow = uint32_t(std::min(100, std::max(25, int(flow))));
    g_perf = perf == JNI_TRUE;
}

extern "C" JNIEXPORT void JNICALL Java_ch_plum_re2recomp_Re2Activity_nativeSetDisplayHz(JNIEnv*, jclass, jfloat hz) {
    if (hz >= 24.0f && hz <= 480.0f) g_hz = hz;
}

extern "C" JNIEXPORT jstring JNICALL Java_ch_plum_re2recomp_Re2Activity_nativeFrameGenStatus(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lk(g_statusMu);
    return env->NewStringUTF(g_status.c_str());
}
