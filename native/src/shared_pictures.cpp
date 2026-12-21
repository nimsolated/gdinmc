#include "shared_pictures.hpp"

#ifdef _WIN32
#include "d3d12_pool.hpp"
#elif defined(__linux__)
#include "vulkan_pool.hpp"
#endif

#include <godot_cpp/classes/rendering_device.hpp>
#include <godot_cpp/classes/rendering_server.hpp>
#include <godot_cpp/core/class_db.hpp>
#include <godot_cpp/variant/packed_byte_array.hpp>
#include <godot_cpp/variant/packed_int32_array.hpp>
#include <godot_cpp/variant/typed_array.hpp>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <d3d12.h>
#include <windows.h>
// GCC returns small structs from COM methods differently from the MSVC-built D3D12, which MinGW's headers work around.
#if defined(__GNUC__) && !defined(WIDL_EXPLICIT_AGGREGATE_RETURNS)
#error "This MinGW's d3d12.h would read a wrong adapter LUID: use mingw-w64 9 or newer"
#endif
#endif

#include <cstdint>
#include <vector>

using godot::Dictionary;
using godot::RenderingDevice;
using godot::RenderingServer;
using godot::String;

namespace {

// bridge_protocol.gd's ShareKind.D3D12 and OPAQUE_FD.
constexpr int SHARE_D3D12 = 1;
constexpr int SHARE_OPAQUE_FD = 2;
// Messages.MAX_POOL_IMAGES: the most images a slot holds.
constexpr std::int64_t MAX_IMAGES_PER_SLOT = 2;

#ifdef _WIN32
// The LUID as GL_EXT_memory_object_win32 gives Minecraft's: the low part, then the high part, each little-endian.
[[nodiscard]] godot::PackedByteArray luidBytes(const LUID &luid) {
    godot::PackedByteArray bytes;
    bytes.resize(8);
    const auto low = static_cast<std::uint32_t>(luid.LowPart);
    const auto high = static_cast<std::uint32_t>(luid.HighPart);
    for (int i = 0; i < 4; ++i) {
        bytes[i] = static_cast<std::uint8_t>(low >> (8 * i));
        bytes[4 + i] = static_cast<std::uint8_t>(high >> (8 * i));
    }
    return bytes;
}
#endif

} // namespace

#ifndef GDINMC_HAS_POOL
class SharedPool {};
#endif

GDinMCSharedPictures::GDinMCSharedPictures() = default;

GDinMCSharedPictures::~GDinMCSharedPictures() = default;

void GDinMCSharedPictures::_bind_methods() {
    godot::ClassDB::bind_method(godot::D_METHOD("describe"), &GDinMCSharedPictures::m_describe);
    godot::ClassDB::bind_method(godot::D_METHOD("create_pool", "slots", "size", "formats"), &GDinMCSharedPictures::m_createPool);
    godot::ClassDB::bind_method(godot::D_METHOD("mark_submitted"), &GDinMCSharedPictures::m_markSubmitted);
    godot::ClassDB::bind_method(godot::D_METHOD("await_gpu", "value", "timeout_ms"), &GDinMCSharedPictures::m_awaitGpu);
    godot::ClassDB::bind_method(godot::D_METHOD("close_handles"), &GDinMCSharedPictures::m_closeHandles);
    godot::ClassDB::bind_method(godot::D_METHOD("close_pool"), &GDinMCSharedPictures::m_closePool);
}

Dictionary GDinMCSharedPictures::m_createPool(int slots, godot::Vector2i size, const godot::PackedInt32Array &formats) {
    m_pool.reset();
    Dictionary made;
#ifdef GDINMC_HAS_POOL
    RenderingDevice *const device = RenderingServer::get_singleton()->get_rendering_device();
    if (device == nullptr) {
        made["reason"] = "The game has no RenderingDevice";
        return made;
    }
    if (formats.is_empty() || formats.size() > MAX_IMAGES_PER_SLOT) {
        made["reason"] = godot::vformat("A pool cannot hold %d images a slot", formats.size());
        return made;
    }
    std::vector<RenderingDevice::DataFormat> data_formats;
    data_formats.reserve(static_cast<std::size_t>(formats.size()));
    for (const std::int32_t format : formats) {
        data_formats.push_back(static_cast<RenderingDevice::DataFormat>(format));
    }
    String failure;
    m_pool = SharedPool::m_create(*device, slots, data_formats, size.x, size.y, failure);
    if (m_pool == nullptr) {
        made["reason"] = failure;
        return made;
    }
    godot::TypedArray<godot::RID> textures;
    for (int image = 0; image < slots * static_cast<int>(data_formats.size()); ++image) {
        textures.push_back(m_pool->m_texture(image));
    }
    made["handles"] = m_pool->m_handles();
    made["memory_bytes"] = m_pool->m_memoryBytes();
    made["textures"] = textures;
#else
    (void)slots;
    (void)size;
    (void)formats;
    made["reason"] = "The Bridge does not share pictures on this system";
#endif
    return made;
}

std::int64_t GDinMCSharedPictures::m_markSubmitted() {
#ifdef GDINMC_HAS_POOL
    if (m_pool != nullptr) {
        return static_cast<std::int64_t>(m_pool->m_markSubmitted());
    }
#endif
    return 0;
}

bool GDinMCSharedPictures::m_awaitGpu(std::int64_t value, int timeout_ms) const {
#ifdef GDINMC_HAS_POOL
    return m_pool != nullptr && m_pool->m_awaitGpu(static_cast<std::uint64_t>(value), timeout_ms);
#else
    (void)value;
    (void)timeout_ms;
    return false;
#endif
}

void GDinMCSharedPictures::m_closeHandles() {
#ifdef GDINMC_HAS_POOL
    if (m_pool != nullptr) {
        m_pool->m_closeHandles();
    }
#endif
}

void GDinMCSharedPictures::m_closePool() {
    m_pool.reset();
}

Dictionary GDinMCSharedPictures::m_describe() const {
    Dictionary described;
    RenderingServer *const server = RenderingServer::get_singleton();
    const String driver = server->get_current_rendering_driver_name();
    RenderingDevice *const device = server->get_rendering_device();
    if (device == nullptr) {
        described["reason"] = godot::vformat("The game has no RenderingDevice, as it draws with %s", driver);
        return described;
    }
#ifdef _WIN32
    if (driver != "d3d12") {
        described["reason"] = godot::vformat("The game draws with %s, and only D3D12 shares on Windows", driver);
        return described;
    }
    auto *const d3d12 = reinterpret_cast<ID3D12Device *>(device->get_driver_resource(RenderingDevice::DRIVER_RESOURCE_LOGICAL_DEVICE, godot::RID(), 0));
    if (d3d12 == nullptr) {
        described["reason"] = "Godot gave no D3D12 device";
        return described;
    }
    described["backend"] = "D3D12";
    described["kind"] = SHARE_D3D12;
    described["adapter"] = luidBytes(d3d12->GetAdapterLuid());
#elif defined(__linux__)
    if (driver != "vulkan") {
        described["reason"] = godot::vformat("The game draws with %s, and only Vulkan shares on Linux", driver);
        return described;
    }
    String failure;
    const godot::PackedByteArray adapter = VulkanPool::m_adapterId(*device, failure);
    if (adapter.is_empty()) {
        described["reason"] = failure;
        return described;
    }
    described["backend"] = "Vulkan";
    described["kind"] = SHARE_OPAQUE_FD;
    described["adapter"] = adapter;
#else
    described["reason"] = godot::vformat("The game draws with %s, and the Bridge does not share pictures on this system", driver);
#endif
    return described;
}
