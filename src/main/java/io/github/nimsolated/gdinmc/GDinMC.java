package io.github.nimsolated.gdinmc;

import io.github.nimsolated.gdinmc.config.ServerConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

/**
 * The entry point on both sides. A server needs GDinMC only to relay Watching between players and to send a game the values only the
 * server knows. The mod adds no blocks, items or required payloads, so a client with GDinMC joins a server without it, and a client without it joins a server with it. The
 * client's own setup is in {@link GDinMCClient}.
 */
@Mod(ModIdentity.MOD_ID)
public final class GDinMC {

    public GDinMC(ModContainer container) {
        container.registerConfig(ModConfig.Type.SERVER, ServerConfig.SPEC);
    }
}
