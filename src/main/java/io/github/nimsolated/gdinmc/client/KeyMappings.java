package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.nimsolated.gdinmc.ModIdentity;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class KeyMappings {

    public static final String CATEGORY = "key.categories.gdinmc";
    /** G is unbound in vanilla 1.21.1, and NeoForge binds no keys. */
    public static final KeyMapping OPEN_EDITOR = new KeyMapping("key.gdinmc.open_editor", KeyConflictContext.IN_GAME,
            InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY);

    private KeyMappings() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        event.register(OPEN_EDITOR);
    }
}
