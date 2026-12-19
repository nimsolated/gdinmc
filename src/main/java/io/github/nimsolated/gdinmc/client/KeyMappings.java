package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.nimsolated.gdinmc.ModIdentity;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import net.neoforged.neoforge.client.settings.KeyModifier;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class KeyMappings {

    public static final String CATEGORY = "key.categories.gdinmc";
    /** G is unbound in vanilla 1.21.1, and NeoForge binds no keys. */
    public static final KeyMapping OPEN_EDITOR = new KeyMapping("key.gdinmc.open_editor", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);
    /** H is unbound in vanilla 1.21.1. */
    public static final KeyMapping TOGGLE_MONITOR = new KeyMapping("key.gdinmc.toggle_monitor", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_H, CATEGORY);
    /** J is unbound in vanilla 1.21.1. */
    public static final KeyMapping TOGGLE_WATCHING = new KeyMapping("key.gdinmc.toggle_watching", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_J, CATEGORY);
    /** [P] Hands the keys and the pointer to the games that play. K is unbound in vanilla 1.21.1. */
    public static final KeyMapping CONTROL_GAME = new KeyMapping("key.gdinmc.control_game", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, CATEGORY);
    /** The Release Key. Right Ctrl is unbound in vanilla 1.21.1, and Godot's shortcuts use Ctrl from either side. */
    public static final KeyMapping RELEASE_EDITOR = new KeyMapping("key.gdinmc.release_editor", KeyConflictContext.GUI,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_CONTROL, CATEGORY);

    private KeyMappings() {
    }

    /**
     * Whether a key is the Release Key. Not {@code isActiveAndMatches}: in a GUI context NeoForge turns down a binding without a
     * modifier whenever Ctrl is held, and Right Ctrl is held while it is being pressed.
     */
    static boolean isReleaseKey(InputConstants.Key key) {
        KeyModifier modifier = RELEASE_EDITOR.getKeyModifier();
        return key.equals(RELEASE_EDITOR.getKey()) && (modifier == KeyModifier.NONE || modifier.isActive(null));
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(OPEN_EDITOR);
        event.register(TOGGLE_MONITOR);
        event.register(TOGGLE_WATCHING);
        event.register(CONTROL_GAME);
        event.register(RELEASE_EDITOR);
    }
}
