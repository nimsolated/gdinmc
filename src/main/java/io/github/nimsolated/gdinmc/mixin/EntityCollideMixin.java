package io.github.nimsolated.gdinmc.mixin;

import io.github.nimsolated.gdinmc.client.GamePlay;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Makes the game's bodies solid for the Owner: its movement meets them first, then Minecraft clips what is left against blocks,
 * and sets the Owner on the ground and stops its speed from the difference as it does for blocks.
 */
@Mixin(Entity.class)
public abstract class EntityCollideMixin {

    @ModifyVariable(method = "collide", at = @At("HEAD"), argsOnly = true)
    private Vec3 gdinmc$collideWithTheGame(Vec3 movement) {
        return GamePlay.ownerMovement((Entity) (Object) this, movement);
    }
}
