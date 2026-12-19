#pragma once

#include <godot_cpp/classes/ref_counted.hpp>
#include <godot_cpp/variant/dictionary.hpp>

// [P] What GDScript cannot do to share the game's pictures with Minecraft on the GPU. The Bridge's picture_share.gd loads it only
// in a game, when the mod offers to share, and keeps all the rest of the logic.
class GDinMCSharedPictures : public godot::RefCounted {
    GDCLASS(GDinMCSharedPictures, godot::RefCounted)

protected:
    static void _bind_methods();

public:
    // The game renderer's backend, its share kind (bridge_protocol.gd's ShareKind) and its GPU's adapter id, or a reason it
    // cannot share.
    [[nodiscard]] godot::Dictionary m_describe() const;
};
