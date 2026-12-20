package io.github.nimsolated.gdinmc.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.nimsolated.gdinmc.client.GamePlay;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Keeps a sneaking Owner on the game's bodies as on blocks: Minecraft backs a sneaking player's move off where it could fall, and
 * looks for blocks only. Its check that the player stands at all goes through the same method, so it sees the bodies too. A return
 * value modifier, unlike an inject, makes no callback object on each call while a player sneaks.
 */
@Mixin(Player.class)
public abstract class PlayerEdgeMixin {

    @ModifyReturnValue(method = "canFallAtLeast", at = @At("RETURN"))
    private boolean gdinmc$standOnTheGame(boolean canFall, double dx, double dz, float height) {
        return canFall && !GamePlay.ownerStandsOn((Player) (Object) this, dx, dz, height);
    }
}
