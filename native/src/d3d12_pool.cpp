#include "d3d12_pool.hpp"

#include <godot_cpp/variant/packed_byte_array.hpp>

using godot::RenderingDevice;
using godot::RID;
using godot::String;

namespace {

[[nodiscard]] String hresultText(const char *call, HRESULT result) {
    return godot::vformat("%s failed with 0x%08x", call, static_cast<int64_t>(static_cast<std::uint32_t>(result)));
}

// The formats a pool takes: a picture's colour, and its distances as floats. UNKNOWN for any other.
[[nodiscard]] DXGI_FORMAT dxgiFormat(RenderingDevice::DataFormat format) {
    switch (format) {
    case RenderingDevice::DATA_FORMAT_R8G8B8A8_UNORM:
        return DXGI_FORMAT_R8G8B8A8_UNORM;
    case RenderingDevice::DATA_FORMAT_R32_SFLOAT:
        return DXGI_FORMAT_R32_FLOAT;
    default:
        return DXGI_FORMAT_UNKNOWN;
    }
}

// Godot draws into each image. Intel's GL reads an R32F image that may only be a render target in another layout than Intel's D3D12
// gives it, and in the same layout once it may be an unordered access view too. That changes its size, so each format has its own.
[[nodiscard]] D3D12_RESOURCE_FLAGS resourceFlags(DXGI_FORMAT format) {
    return format == DXGI_FORMAT_R32_FLOAT ? D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET | D3D12_RESOURCE_FLAG_ALLOW_UNORDERED_ACCESS
                                           : D3D12_RESOURCE_FLAG_ALLOW_RENDER_TARGET;
}

} // namespace

std::unique_ptr<D3d12Pool> D3d12Pool::m_create(RenderingDevice &device, int slots, std::span<const RenderingDevice::DataFormat> formats,
        int width, int height, String &failure) {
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
    for (const RenderingDevice::DataFormat format : formats) {
        desc.Format = dxgiFormat(format);
        if (desc.Format == DXGI_FORMAT_UNKNOWN) {
            failure = godot::vformat("A pool cannot share images in data format %d", static_cast<int64_t>(format));
            return nullptr;
        }
        desc.Flags = resourceFlags(desc.Format);
        D3D12_RESOURCE_ALLOCATION_INFO allocation;
        d3d12->GetResourceAllocationInfo(&allocation, 0, 1, &desc);
        pool->m_memory_bytes.push_back(static_cast<std::int64_t>(allocation.SizeInBytes));
    }

    pool->m_images.resize(static_cast<std::size_t>(slots) * formats.size());
    for (std::size_t index = 0; index < pool->m_images.size(); ++index) {
        Image &image = pool->m_images[index];
        const RenderingDevice::DataFormat format = formats[index % formats.size()];
        desc.Format = dxgiFormat(format);
        desc.Flags = resourceFlags(desc.Format);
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
        image.m_texture = device.texture_create_from_extension(RenderingDevice::TEXTURE_TYPE_2D, format,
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
