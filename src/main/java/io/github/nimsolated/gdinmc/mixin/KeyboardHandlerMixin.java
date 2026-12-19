package io.github.nimsolated.gdinmc.mixin;

import io.github.nimsolated.gdinmc.client.InputForwarder;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Minecraft acts on F2, F3, F11 and Esc before a screen sees them. In Focus, and while the player controls the game, every key belongs
 * to Godot instead.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerMixin {

    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void gdinmc$giveKeysToTheEditor(long window, int key, int scancode, int action, int modifiers, CallbackInfo callback) {
        Minecraft minecraft = Minecraft.getInstance();
        if (window == minecraft.getWindow().getWindow() && minecraft.screen instanceof InputForwarder forwarder) {
            forwarder.keyFromKeyboard(key, scancode, action, modifiers);
            callback.cancel();
        }
    }
}
