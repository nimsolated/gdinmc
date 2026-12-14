package io.github.nimsolated.gdinmc;

import net.neoforged.fml.common.Mod;

/**
 * The entry point on both sides. A server needs GDinMC only to relay Watching between players. The mod adds no blocks, items or
 * required payloads, so a client with GDinMC joins a server without it, and a client without it joins a server with it. The
 * client's own setup is in {@link GDinMCClient}.
 */
@Mod(ModIdentity.MOD_ID)
public final class GDinMC {
}
