#pragma once

#include <godot_cpp/classes/ref_counted.hpp>
#include <godot_cpp/variant/dictionary.hpp>
#include <godot_cpp/variant/vector2i.hpp>

#include <cstdint>
#include <memory>

#ifdef _WIN32
#define GDINMC_HAS_POOL 1
class D3d12Pool;
using SharedPool = D3d12Pool;
#elif defined(__linux__)
#define GDINMC_HAS_POOL 1
class VulkanPool;
using SharedPool = VulkanPool;
#else
// macOS's GL imports no shared images, so the library makes no pool there.
class SharedPool;
#endif

// [P] What GDScript cannot do to share the game's pictures with Minecraft on the GPU. The Bridge's picture_share.gd loads it only
// in a game, when the mod offers to share, and keeps all the rest of the logic.
class GDinMCSharedPictures : public godot::RefCounted {
    GDCLASS(GDinMCSharedPictures, godot::RefCounted)

protected:
    static void _bind_methods();

public:
    GDinMCSharedPictures();
    ~GDinMCSharedPictures() override;

    // The game renderer's backend, its share kind (bridge_protocol.gd's ShareKind) and its GPU's adapter id, or a reason it
    // cannot share.
    [[nodiscard]] godot::Dictionary m_describe() const;
    // Makes the pool, replacing any earlier one, with an image in each of formats, RenderingDevice data formats, for each slot: its
    // "handles" (each slot's images in the formats' order), "memory_bytes" for an image in each format and "textures"
    // (RenderingDevice RIDs in the same order), or a "reason" it could not.
    [[nodiscard]] godot::Dictionary m_createPool(int slots, godot::Vector2i size, const godot::PackedInt32Array &formats);
    // Called once the frame that carries a copy is submitted. The value passes when the GPU has run the copy.
    [[nodiscard]] std::int64_t m_markSubmitted();
    // On the worker thread only: whether the value passed within timeout_ms.
    [[nodiscard]] bool m_awaitGpu(std::int64_t value, int timeout_ms) const;
    void m_closeHandles();
    // The worker must have stopped waiting first.
    void m_closePool();

private:
    std::unique_ptr<SharedPool> m_pool;
};
