package io.github.nimsolated.gdinmc.mixin;

import io.github.nimsolated.gdinmc.client.GamePlay;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the running game's blocks which block changed, so a tick reads only those. Every block change on the client, from the
 * server's block and section updates, the client's own predictions, explosions and pistons, passes here; chunk loads do not.
 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin {

    @Inject(method = "setBlocksDirty", at = @At("HEAD"))
    private void gdinmc$blockChanged(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo info) {
        GamePlay.blockChanged(pos);
    }
}
