package io.github.nimsolated.gdinmc;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.common.Mod;

/** Client only: the mod adds nothing a server needs, so it can join any server. */
@Mod(value = ModIdentity.MOD_ID, dist = Dist.CLIENT)
public final class GDinMC {
}
