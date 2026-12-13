package io.github.nimsolated.gdinmc;

import io.github.nimsolated.gdinmc.config.ClientConfig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Client only: the mod adds nothing a server needs, so it can join any server. */
@Mod(value = ModIdentity.MOD_ID, dist = Dist.CLIENT)
public final class GDinMC {

    public GDinMC(ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, ClientConfig.SPEC);
        container.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
