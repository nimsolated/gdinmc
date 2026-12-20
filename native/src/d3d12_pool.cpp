#include "d3d12_pool.hpp"

#include <godot_cpp/variant/packed_byte_array.hpp>

using godot::RenderingDevice;
using godot::RID;
using godot::String;

namespace {

[[nodiscard]] String hresultText(const char *call, HRESULT result) {
    return godot::vformat("%s failed with 0x%08x", call, static_cast<int64_t>(static_cast<std::uint32_t>(result)));
}

} // namespace

std::unique_ptr<D3d12Pool> D3d12Pool::m_create(RenderingDevice &device, int slots, int width, int height, String &failure) {
    auto *const d3d12 = reinterpret_cast<ID3D12Device *>(device.get_driver_resource(RenderingDevice::DRIVER_RESOURCE_LOGICAL_DEVICE, RID(), 0));
    auto *const queue = reinterpret_cast<ID3D12CommandQueue *>(device.get_driver_resource(RenderingDevice::DRIVER_RESOURCE_COMMAND_QUEUE, RID(), 0));
    if (d3d12 == nullptr || queue == nullptr) {
        failure = "Godot gave no D3D12 device or queue";
        return nullptr;
    }
    std::unique_ptr<D3d12Pool> pool(new D3d12Pool(device));
    pool->m_queue = queue;

    D3D12_HEAP_PROPERTIES heap{};
    heap.Type = D3D12_HEAP_TYPE_DEFAULT;
    D3D12_RESOURCE_DESC desc{};
    desc.Dimension = D3D12_RESOURCE_DIMENSION_TEXTURE2D;
    desc.Width = static_cast<UINT64>(width);
    desc.Height = static_cast<UINT>(height);
    desc.DepthOrArraySize = 1;
    desc.MipLevels = 1;
    desc.SampleDesc.Count = 1;
    desc.Flags = D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET;
    // A slot's colour, then its depth, which keeps each pixel's distance as a float.
    constexpr DXGI_FORMAT FORMATS[] = {DXGI_FORMAT_R8G8B8A8_UNORM, DXGI_FORMAT_R32_FLOAT};
    constexpr RenderingDevice::DataFormat DATA_FORMATS[] = {RenderingDevice::DATA_FORMAT_R8G8B8A8_UNORM, RenderingDevice::DATA_FORMAT_R32_SFLOAT};
    for (const DXGI_FORMAT format : FORMATS) {
        desc.Format = format;
        D3D12_RESOURCE_ALLOCATION_INFO allocation;
        d3d12->GetResourceAllocationInfo(&allocation, 0, 1, &desc);
        // SHARE_POOL carries one size for every image.
        if (pool->m_memory_bytes != 0 && pool->m_memory_bytes != static_cast<std::int64_t>(allocation.SizeInBytes)) {
            failure = "The game's GPU sizes a depth image unlike a colour image";
            return nullptr;
        }
        pool->m_memory_bytes = static_cast<std::int64_t>(allocation.SizeInBytes);
    }

    pool->m_images.resize(static_cast<std::size_t>(2 * slots));
    for (std::size_t index = 0; index < pool->m_images.size(); ++index) {
        Image &image = pool->m_images[index];
        desc.Format = FORMATS[index % 2];
        // Godot takes an outside texture to be in RENDER_TARGET state.
        HRESULT result = d3d12->CreateCommittedResource(&heap, D3D12_HEAP_FLAG_SHARED, &desc, D3D12_RESOURCE_STATE_RENDER_TARGET, nullptr,
                IID_PPV_ARGS(&image.m_resource));
        if (FAILED(result)) {
            failure = hresultText("CreateCommittedResource", result);
            return nullptr;
        }
        HANDLE shared = nullptr;
        result = d3d12->CreateSharedHandle(image.m_resource.Get(), nullptr, GENERIC_ALL, nullptr, &shared);
        if (FAILED(result)) {
            failure = hresultText("CreateSharedHandle", result);
            return nullptr;
        }
        image.m_shared = UniqueHandle(shared);
        image.m_texture = device.texture_create_from_extension(RenderingDevice::TEXTURE_TYPE_2D, DATA_FORMATS[index % 2],
                RenderingDevice::TEXTURE_SAMPLES_1, RenderingDevice::TEXTURE_USAGE_COLOR_ATTACHMENT_BIT | RenderingDevice::TEXTURE_USAGE_CAN_COPY_TO_BIT,
                reinterpret_cast<std::uint64_t>(image.m_resource.Get()), static_cast<std::uint64_t>(width), static_cast<std::uint64_t>(height), 1, 1, 1);
        if (!image.m_texture.is_valid()) {
            failure = "Godot refused the shared image as a texture";
            return nullptr;
        }
    }
    HRESULT result = d3d12->CreateFence(0, D3D12_FENCE_FLAG_NONE, IID_PPV_ARGS(&pool->m_fence));
    if (FAILED(result)) {
        failure = hresultText("CreateFence", result);
        return nullptr;
    }
    pool->m_fence_event = UniqueHandle(CreateEventW(nullptr, FALSE, FALSE, nullptr));
    if (pool->m_fence_event.m_get() == nullptr) {
        failure = "CreateEventW failed";
        return nullptr;
    }
    pool->m_flush_buffer = device.storage_buffer_create(4);
    return pool;
}

D3d12Pool::~D3d12Pool() {
    if (m_flush_buffer.is_valid()) {
        (void)m_device.buffer_get_data(m_flush_buffer, 0, 0);
        m_device.free_rid(m_flush_buffer);
    }
    for (const Image &image : m_images) {
        if (image.m_texture.is_valid()) {
            m_device.free_rid(image.m_texture);
        }
    }
    // Godot frees a texture it did not make without touching the image, so the ComPtrs release them now.
}

godot::PackedInt64Array D3d12Pool::m_handles() const {
    godot::PackedInt64Array handles;
    for (const Image &image : m_images) {
        handles.push_back(static_cast<std::int64_t>(reinterpret_cast<std::uintptr_t>(image.m_shared.m_get())));
    }
    return handles;
}

std::uint64_t D3d12Pool::m_markSubmitted() {
    m_queue->Signal(m_fence.Get(), ++m_fence_value);
    return m_fence_value;
}

bool D3d12Pool::m_awaitGpu(std::uint64_t value, int timeout_ms) const {
    if (m_fence->GetCompletedValue() >= value) {
        return true;
    }
    if (FAILED(m_fence->SetEventOnCompletion(value, m_fence_event.m_get()))) {
        return false;
    }
    // An earlier wait that timed out may set the event for a smaller value, so the fence decides.
    return WaitForSingleObject(m_fence_event.m_get(), static_cast<DWORD>(timeout_ms)) == WAIT_OBJECT_0 && m_fence->GetCompletedValue() >= value;
}

void D3d12Pool::m_closeHandles() {
    for (Image &image : m_images) {
        image.m_shared.m_reset();
    }
}
