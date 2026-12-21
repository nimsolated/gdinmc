#pragma once

#include "unique_handle.hpp"

#include <godot_cpp/classes/rendering_device.hpp>
#include <godot_cpp/variant/packed_int64_array.hpp>
#include <godot_cpp/variant/rid.hpp>
#include <godot_cpp/variant/string.hpp>

#include <d3d12.h>
#include <wrl/client.h>

#include <cstdint>
#include <memory>
#include <span>
#include <vector>

// [P] A game's shared images on D3D12: for each slot an image in each of the pool's formats, which Godot copies into and
// Minecraft's GL imports by their NT handles, and the fence that says when the GPU has finished a copy.
class D3d12Pool {
public:
    // Makes the pool on Godot's own device, or returns null and says why in failure.
    [[nodiscard]] static std::unique_ptr<D3d12Pool> m_create(godot::RenderingDevice &device, int slots,
            std::span<const godot::RenderingDevice::DataFormat> formats, int width, int height, godot::String &failure);

    D3d12Pool(const D3d12Pool &) = delete;
    D3d12Pool &operator=(const D3d12Pool &) = delete;
    // Godot may still hold copies into the images in commands it has not submitted, so it flushes them and waits for the GPU
    // before the images go.
    ~D3d12Pool();

    // Each slot's colour handle, then its depth handle, as numbers in this process.
    [[nodiscard]] godot::PackedInt64Array m_handles() const;
    // What GL's import of an image in each format asks for, which differs by adapter and format.
    [[nodiscard]] godot::PackedInt64Array m_memoryBytes() const { return m_memory_bytes; }
    // The RenderingDevice texture of image 2 * slot (colour) or 2 * slot + 1 (depth).
    [[nodiscard]] godot::RID m_texture(int image) const { return m_images[static_cast<std::size_t>(image)].m_texture; }
    // Called once the frame that carries a copy is submitted: the returned value passes when the GPU has run it.
    [[nodiscard]] std::uint64_t m_markSubmitted();
    // Waits at most timeout_ms for value to pass. Only one thread may wait.
    [[nodiscard]] bool m_awaitGpu(std::uint64_t value, int timeout_ms) const;
    // The handles are no longer needed once Minecraft has pulled them.
    void m_closeHandles();

private:
    struct Image {
        Microsoft::WRL::ComPtr<ID3D12Resource> m_resource;
        UniqueHandle m_shared;
        godot::RID m_texture;
    };

    explicit D3d12Pool(godot::RenderingDevice &device) : m_device(device) {}

    godot::RenderingDevice &m_device;
    ID3D12CommandQueue *m_queue = nullptr;
    std::vector<Image> m_images;
    godot::PackedInt64Array m_memory_bytes;
    Microsoft::WRL::ComPtr<ID3D12Fence> m_fence;
    std::uint64_t m_fence_value = 0;
    UniqueHandle m_fence_event;
    // Reading it back flushes Godot's unsubmitted commands and waits for its GPU work.
    godot::RID m_flush_buffer;
};
