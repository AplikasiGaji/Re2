// hp_d3d12.cpp - IDXGISwapChain4 for Direct3D 12: DXVK 1.9's DXGI factory (which the game got
// from CreateDXGIFactory) only knows D3D11 devices, so a swap chain for a vkd3d-proton command
// queue is made here, on top of vkd3d-proton's IDXGIVkSwapChain (vkd3d_swapchain_factory.idl).
#include <cstdint>
#include <cstring>
#include <atomic>
#include <dxgi1_6.h>

extern "C" {
void w64_log(const char* fmt, ...);
int w64_native_image(uint64_t va);
uint64_t w64_sem_create(int32_t initial, int32_t max);
void w64_handle_close(uint64_t h);
void hp_wsi_get_screen(uint32_t* w, uint32_t* h);
int hp_wsi_create_surface(void* instance, void* gipa, uint64_t* surface);   // gfx/dxvk/hp_wsi.cpp
void* re2GetCustomVulkanGipa(void) __attribute__((weak));
int hp_d3d12_relay_add(int fd, uint64_t guest, int once);                   // runtime/src/d3d12.c
void hp_d3d12_relay_remove(int slot);
}

namespace {
const GUID kIidFactory = {0xe7d6c3ca, 0x23a0, 0x4e08, {0x9f, 0x2f, 0xea, 0x52, 0x31, 0xdf, 0x66, 0x33}};

// Same method order as vkd3d_swapchain_factory.idl.
struct VkSurfaceFactory : IUnknown {
    virtual int32_t STDMETHODCALLTYPE CreateSurface(void* instance, void* adapter, uint64_t* surface) = 0;
};
struct VkChain : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE GetDesc(DXGI_SWAP_CHAIN_DESC1*) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetAdapter(REFIID, void**) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetDevice(REFIID, void**) = 0;
    virtual HRESULT STDMETHODCALLTYPE GetImage(UINT, REFIID, void**) = 0;
    virtual UINT STDMETHODCALLTYPE GetImageIndex() = 0;
    virtual UINT STDMETHODCALLTYPE GetFrameLatency() = 0;
    virtual HANDLE STDMETHODCALLTYPE GetFrameLatencyEvent() = 0;
    virtual HRESULT STDMETHODCALLTYPE ChangeProperties(const DXGI_SWAP_CHAIN_DESC1*, const UINT*, IUnknown* const*) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetPresentRegion(const RECT*) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetGammaControl(UINT, const void*) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetFrameLatency(UINT) = 0;
    virtual HRESULT STDMETHODCALLTYPE Present(UINT, UINT, const DXGI_PRESENT_PARAMETERS*) = 0;
    virtual UINT STDMETHODCALLTYPE CheckColorSpaceSupport(DXGI_COLOR_SPACE_TYPE) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetColorSpace(DXGI_COLOR_SPACE_TYPE) = 0;
    virtual HRESULT STDMETHODCALLTYPE SetHDRMetaData(const void*) = 0;
};
struct VkChainFactory : IUnknown {
    virtual HRESULT STDMETHODCALLTYPE CreateSwapChain(VkSurfaceFactory*, const DXGI_SWAP_CHAIN_DESC1*, VkChain**) = 0;
};

// One Android surface per process, so one factory; vkd3d asks it once per swap chain.
struct SurfaceFactory final : VkSurfaceFactory {
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID, void** out) override { *out = this; return S_OK; }
    ULONG STDMETHODCALLTYPE AddRef() override { return 1; }
    ULONG STDMETHODCALLTYPE Release() override { return 1; }
    int32_t STDMETHODCALLTYPE CreateSurface(void* instance, void*, uint64_t* surface) override {
        void* gipa = re2GetCustomVulkanGipa ? re2GetCustomVulkanGipa() : nullptr;
        int vr = hp_wsi_create_surface(instance, gipa, surface);
        w64_log("[dxgi] d3d12 surface -> VkResult %d", vr);
        return vr;
    }
} g_surfaces;

class SwapChain final : public IDXGISwapChain4 {
public:
    SwapChain(IDXGIFactory* factory, VkChain* chain, HWND hwnd, const DXGI_SWAP_CHAIN_DESC1& desc,
              const DXGI_SWAP_CHAIN_FULLSCREEN_DESC& fs)
        : m_factory(factory), m_chain(chain), m_hwnd(hwnd), m_desc(desc), m_fs(fs) { m_factory->AddRef(); }

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID riid, void** out) override {
        if (!out) return E_POINTER;
        if (riid == __uuidof(IUnknown) || riid == __uuidof(IDXGIObject) || riid == __uuidof(IDXGIDeviceSubObject) ||
            riid == __uuidof(IDXGISwapChain) || riid == __uuidof(IDXGISwapChain1) || riid == __uuidof(IDXGISwapChain2) ||
            riid == __uuidof(IDXGISwapChain3) || riid == __uuidof(IDXGISwapChain4)) {
            AddRef(); *out = static_cast<IDXGISwapChain4*>(this); return S_OK;
        }
        *out = nullptr; return E_NOINTERFACE;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++m_refs; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG n = --m_refs;
        if (!n) delete this;
        return n;
    }
    HRESULT STDMETHODCALLTYPE SetPrivateData(REFGUID, UINT, const void*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE SetPrivateDataInterface(REFGUID, const IUnknown*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetPrivateData(REFGUID, UINT*, void*) override { return DXGI_ERROR_NOT_FOUND; }
    HRESULT STDMETHODCALLTYPE GetParent(REFIID riid, void** out) override { return m_factory->QueryInterface(riid, out); }
    HRESULT STDMETHODCALLTYPE GetDevice(REFIID riid, void** out) override { return m_chain->GetDevice(riid, out); }

    HRESULT STDMETHODCALLTYPE Present(UINT sync, UINT flags) override { return m_chain->Present(sync, flags, nullptr); }
    HRESULT STDMETHODCALLTYPE Present1(UINT sync, UINT flags, const DXGI_PRESENT_PARAMETERS* p) override {
        return m_chain->Present(sync, flags, p);
    }
    HRESULT STDMETHODCALLTYPE GetBuffer(UINT i, REFIID riid, void** out) override { return m_chain->GetImage(i, riid, out); }

    // the app is always full screen on Android: remember what the game asked, change nothing
    HRESULT STDMETHODCALLTYPE SetFullscreenState(BOOL full, IDXGIOutput*) override { m_fs.Windowed = !full; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetFullscreenState(BOOL* full, IDXGIOutput** out) override {
        if (full) *full = !m_fs.Windowed;
        if (out) { *out = nullptr; if (!m_fs.Windowed) GetContainingOutput(out); }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetDesc(DXGI_SWAP_CHAIN_DESC* d) override {
        if (!d) return E_INVALIDARG;
        std::memset(d, 0, sizeof *d);
        d->BufferDesc.Width = m_desc.Width; d->BufferDesc.Height = m_desc.Height; d->BufferDesc.Format = m_desc.Format;
        d->BufferDesc.RefreshRate = m_fs.RefreshRate;
        d->BufferDesc.ScanlineOrdering = m_fs.ScanlineOrdering; d->BufferDesc.Scaling = m_fs.Scaling;
        d->SampleDesc = m_desc.SampleDesc; d->BufferUsage = m_desc.BufferUsage; d->BufferCount = m_desc.BufferCount;
        d->OutputWindow = m_hwnd; d->Windowed = m_fs.Windowed; d->SwapEffect = m_desc.SwapEffect; d->Flags = m_desc.Flags;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetDesc1(DXGI_SWAP_CHAIN_DESC1* d) override {
        if (!d) return E_INVALIDARG;
        *d = m_desc; return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetFullscreenDesc(DXGI_SWAP_CHAIN_FULLSCREEN_DESC* d) override {
        if (!d) return E_INVALIDARG;
        *d = m_fs; return S_OK;
    }
    HRESULT STDMETHODCALLTYPE ResizeBuffers(UINT count, UINT w, UINT h, DXGI_FORMAT fmt, UINT flags) override {
        return resize(count, w, h, fmt, flags, nullptr, nullptr);
    }
    HRESULT STDMETHODCALLTYPE ResizeBuffers1(UINT count, UINT w, UINT h, DXGI_FORMAT fmt, UINT flags,
                                             const UINT* masks, IUnknown* const* queues) override {
        return resize(count, w, h, fmt, flags, masks, queues);
    }
    HRESULT STDMETHODCALLTYPE ResizeTarget(const DXGI_MODE_DESC* m) override { return m ? S_OK : E_INVALIDARG; }
    HRESULT STDMETHODCALLTYPE GetContainingOutput(IDXGIOutput** out) override {
        if (!out) return E_INVALIDARG;
        *out = nullptr;
        IDXGIAdapter* a = nullptr;
        if (FAILED(m_factory->EnumAdapters(0, &a))) return DXGI_ERROR_NOT_FOUND;
        HRESULT hr = a->EnumOutputs(0, out);
        a->Release();
        return hr;
    }
    HRESULT STDMETHODCALLTYPE GetFrameStatistics(DXGI_FRAME_STATISTICS*) override { return DXGI_ERROR_FRAME_STATISTICS_DISJOINT; }
    HRESULT STDMETHODCALLTYPE GetLastPresentCount(UINT* n) override { if (n) *n = 0; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetHwnd(HWND* h) override { if (!h) return E_INVALIDARG; *h = m_hwnd; return S_OK; }
    HRESULT STDMETHODCALLTYPE GetCoreWindow(REFIID, void** out) override { if (out) *out = nullptr; return E_NOINTERFACE; }
    BOOL STDMETHODCALLTYPE IsTemporaryMonoSupported() override { return FALSE; }
    HRESULT STDMETHODCALLTYPE GetRestrictToOutput(IDXGIOutput** out) override { if (out) *out = nullptr; return S_OK; }
    HRESULT STDMETHODCALLTYPE SetBackgroundColor(const DXGI_RGBA*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetBackgroundColor(DXGI_RGBA* c) override { if (c) std::memset(c, 0, sizeof *c); return S_OK; }
    HRESULT STDMETHODCALLTYPE SetRotation(DXGI_MODE_ROTATION) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetRotation(DXGI_MODE_ROTATION* r) override { if (r) *r = DXGI_MODE_ROTATION_IDENTITY; return S_OK; }
    HRESULT STDMETHODCALLTYPE SetSourceSize(UINT, UINT) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetSourceSize(UINT* w, UINT* h) override {
        if (w) *w = m_desc.Width;
        if (h) *h = m_desc.Height;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetMaximumFrameLatency(UINT n) override { return m_chain->SetFrameLatency(n); }
    HRESULT STDMETHODCALLTYPE GetMaximumFrameLatency(UINT* n) override {
        if (!n) return E_INVALIDARG;
        *n = m_chain->GetFrameLatency(); return S_OK;
    }
    // vkd3d signals an eventfd; the game waits on a Win32 handle: relay one into the other
    HANDLE STDMETHODCALLTYPE GetFrameLatencyWaitableObject() override {
        if (!(m_desc.Flags & DXGI_SWAP_CHAIN_FLAG_FRAME_LATENCY_WAITABLE_OBJECT)) return nullptr;
        if (!m_waitable) {
            int fd = static_cast<int>(reinterpret_cast<intptr_t>(m_chain->GetFrameLatencyEvent()));
            if (fd <= 0) return nullptr;
            m_waitable = w64_sem_create(0, 16);
            m_slot = hp_d3d12_relay_add(fd, m_waitable, 0);    // the relay owns fd now
        }
        return reinterpret_cast<HANDLE>(m_waitable);
    }
    HRESULT STDMETHODCALLTYPE SetMatrixTransform(const DXGI_MATRIX_3X2_F*) override { return DXGI_ERROR_INVALID_CALL; }
    HRESULT STDMETHODCALLTYPE GetMatrixTransform(DXGI_MATRIX_3X2_F*) override { return DXGI_ERROR_INVALID_CALL; }
    UINT STDMETHODCALLTYPE GetCurrentBackBufferIndex() override { return m_chain->GetImageIndex(); }
    HRESULT STDMETHODCALLTYPE CheckColorSpaceSupport(DXGI_COLOR_SPACE_TYPE cs, UINT* support) override {
        if (!support) return E_INVALIDARG;
        *support = m_chain->CheckColorSpaceSupport(cs); return S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetColorSpace1(DXGI_COLOR_SPACE_TYPE cs) override { return m_chain->SetColorSpace(cs); }
    HRESULT STDMETHODCALLTYPE SetHDRMetaData(DXGI_HDR_METADATA_TYPE, UINT, void*) override { return S_OK; }

private:
    ~SwapChain() {
        if (m_slot >= 0) hp_d3d12_relay_remove(m_slot);
        if (m_waitable) w64_handle_close(m_waitable);
        m_chain->Release();
        m_factory->Release();
    }
    HRESULT resize(UINT count, UINT w, UINT h, DXGI_FORMAT fmt, UINT flags, const UINT* masks, IUnknown* const* queues) {
        DXGI_SWAP_CHAIN_DESC1 d = m_desc;
        uint32_t sw = 0, sh = 0;
        hp_wsi_get_screen(&sw, &sh);
        d.Width = w ? w : sw; d.Height = h ? h : sh; d.Flags = flags;
        if (count) d.BufferCount = count;
        if (fmt != DXGI_FORMAT_UNKNOWN) d.Format = fmt;
        HRESULT hr = m_chain->ChangeProperties(&d, masks, queues);
        if (SUCCEEDED(hr)) m_desc = d;
        return hr;
    }
    std::atomic<ULONG> m_refs{1};
    IDXGIFactory* m_factory;
    VkChain* m_chain;
    HWND m_hwnd;
    DXGI_SWAP_CHAIN_DESC1 m_desc;
    DXGI_SWAP_CHAIN_FULLSCREEN_DESC m_fs;
    uint64_t m_waitable = 0;
    int m_slot = -1;
};
}  // namespace

// CreateSwapChain (desc) or CreateSwapChainForHwnd (desc1, fsdesc). Returns 0 when `device` is not
// a D3D12 command queue, so the caller lets DXVK handle it; else 1 with the HRESULT in *result.
extern "C" int hp_d3d12_create_swapchain(void* factory, void* device, void* hwnd, const void* desc,
                                         const void* desc1, const void* fsdesc, void** out, int32_t* result) {
    // objects of this library (DXVK) have their vtable in our own image; vkd3d's do not
    if (!device || w64_native_image(reinterpret_cast<uint64_t>(*static_cast<void**>(device)))) return 0;
    VkChainFactory* cf = nullptr;
    if (FAILED(static_cast<IUnknown*>(device)->QueryInterface(kIidFactory, reinterpret_cast<void**>(&cf))) || !cf) return 0;

    DXGI_SWAP_CHAIN_DESC1 d{};
    DXGI_SWAP_CHAIN_FULLSCREEN_DESC fs{};
    fs.Windowed = TRUE;
    if (desc) {
        const auto* o = static_cast<const DXGI_SWAP_CHAIN_DESC*>(desc);
        d.Width = o->BufferDesc.Width; d.Height = o->BufferDesc.Height; d.Format = o->BufferDesc.Format;
        d.SampleDesc = o->SampleDesc; d.BufferUsage = o->BufferUsage; d.BufferCount = o->BufferCount;
        d.Scaling = DXGI_SCALING_STRETCH; d.SwapEffect = o->SwapEffect; d.Flags = o->Flags;
        fs.RefreshRate = o->BufferDesc.RefreshRate; fs.Windowed = o->Windowed;
        hwnd = o->OutputWindow;
    } else if (desc1) {
        d = *static_cast<const DXGI_SWAP_CHAIN_DESC1*>(desc1);
        if (fsdesc) fs = *static_cast<const DXGI_SWAP_CHAIN_FULLSCREEN_DESC*>(fsdesc);
    }
    if (!out || (!desc && !desc1)) { cf->Release(); *result = DXGI_ERROR_INVALID_CALL; return 1; }
    *out = nullptr;
    uint32_t sw = 0, sh = 0;
    hp_wsi_get_screen(&sw, &sh);
    if (!d.Width) d.Width = sw;
    if (!d.Height) d.Height = sh;

    VkChain* chain = nullptr;
    HRESULT hr = cf->CreateSwapChain(&g_surfaces, &d, &chain);
    cf->Release();
    if (SUCCEEDED(hr)) {
        *out = static_cast<IDXGISwapChain4*>(new SwapChain(static_cast<IDXGIFactory*>(factory), chain,
                                                           static_cast<HWND>(hwnd), d, fs));
    }
    w64_log("[dxgi] d3d12 swapchain %ux%u fmt %u, %u buffers -> %#x", d.Width, d.Height, unsigned(d.Format),
            d.BufferCount, unsigned(hr));
    *result = hr;
    return 1;
}
