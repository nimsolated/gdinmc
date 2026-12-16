package io.github.nimsolated.gdinmc.mixin;

import io.github.nimsolated.gdinmc.client.GamePlay;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps a sneaking Owner on the game's bodies as on blocks: Minecraft backs a sneaking player's move off where it could fall, and
 * looks for blocks only. Its check that the player stands at all goes through the same method, so it sees the bodies too.
 */
@Mixin(Player.class)
public abstract class PlayerEdgeMixin {

    @Inject(method = "canFallAtLeast", at = @At("RETURN"), cancellable = true)
    private void gdinmc$standOnTheGame(double dx, double dz, float height, CallbackInfoReturnable<Boolean> info) {
        if (info.getReturnValueZ() && GamePlay.ownerStandsOn((Player) (Object) this, dx, dz, height)) {
            info.setReturnValue(false);
        }
    }
}
