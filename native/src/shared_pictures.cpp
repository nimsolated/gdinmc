#include "shared_pictures.hpp"

#include <godot_cpp/classes/rendering_device.hpp>
#include <godot_cpp/classes/rendering_server.hpp>
#include <godot_cpp/core/class_db.hpp>
#include <godot_cpp/variant/packed_byte_array.hpp>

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

using godot::Dictionary;
using godot::RenderingDevice;
using godot::RenderingServer;
using godot::String;

namespace {

// bridge_protocol.gd's ShareKind.D3D12.
constexpr int SHARE_D3D12 = 1;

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

void GDinMCSharedPictures::_bind_methods() {
    godot::ClassDB::bind_method(godot::D_METHOD("describe"), &GDinMCSharedPictures::m_describe);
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
#else
    // shortcut: no Vulkan backend yet, so Linux never shares; it comes with the Vulkan pool.
    described["reason"] = godot::vformat("The game draws with %s, and sharing on it is not built yet", driver);
#endif
    return described;
}
