package io.github.nimsolated.gdinmc.mixin;

import io.github.nimsolated.gdinmc.client.GamePlay;
import net.minecraft.client.multiplayer.ClientChunkCache;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Has the running game read all its blocks again when the server changes the view radius, or moves the view centre by more than a
 * chunk. The client then keeps only the chunks inside the new range and drops the rest with no chunk unload event.
 */
@Mixin(ClientChunkCache.class)
public abstract class ClientChunkCacheMixin {

    @Inject(method = "updateViewRadius", at = @At("TAIL"))
    private void gdinmc$viewRadiusChanged(int radius, CallbackInfo info) {
        GamePlay.chunksChanged();
    }

    @Inject(method = "updateViewCenter", at = @At("TAIL"))
    private void gdinmc$viewCenterMoved(int x, int z, CallbackInfo info) {
        GamePlay.viewCenterMoved(x, z);
    }
}
