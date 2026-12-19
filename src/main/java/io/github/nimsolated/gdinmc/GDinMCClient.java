package io.github.nimsolated.gdinmc;

import io.github.nimsolated.gdinmc.client.GameObjectRenderer;
import io.github.nimsolated.gdinmc.client.GameViewRenderer;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** The client's entry point: the editor, its config, its config screen and its shaders. A server never loads this class. */
@Mod(value = ModIdentity.MOD_ID, dist = Dist.CLIENT)
public final class GDinMCClient {

    public GDinMCClient(ModContainer container, IEventBus modBus) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
        modBus.addListener(GameObjectRenderer::registerShaders);
        modBus.addListener(GameViewRenderer::registerShaders);
        modBus.addListener(GameObjectRenderer::registerReloadListeners);
    }
}
