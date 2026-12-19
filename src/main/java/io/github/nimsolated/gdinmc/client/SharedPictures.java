package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import java.nio.ByteBuffer;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * [P] One game's side of sharing its pictures on the GPU (ADR 0009). Once the game's view joins, Minecraft offers the image handles
 * its GL imports and the id of the GPU it draws on, and the game answers whether it can share. Its pictures come over the view link
 * either way until a pool of shared images replaces them. Lives on the render thread, with the game's {@code ShownGame}.
 */
final class SharedPictures {

    private static final Logger LOGGER = LoggerFactory.getLogger(SharedPictures.class);
    private static final int UUID_BYTES = 16;
    /** The SHARE_OFFER every game gets, made once, as Minecraft's GL and GPU stay the same; null when the GL imports nothing. */
    private static @Nullable ByteBuffer offer;
    private static boolean offerMade;

    private final int slot;
    private boolean offered;
    private boolean answerLogged;

    SharedPictures(int slot) {
        this.slot = slot;
    }

    /** Offers to share once, and logs the game's answer once it comes. */
    void follow(GameLink.View view) {
        if (!offered) {
            offered = true;
            ByteBuffer message = offer();
            if (message != null) {
                view.send(message.duplicate());
            }
        }
        ShareState state = view.shareState();
        if (state != null && !answerLogged) {
            answerLogged = true;
            if (state.shared()) {
                LOGGER.info("Game {} shares its pictures on the GPU", slot);
            } else {
                LOGGER.info("Game {} sends its pictures over its view link: {}", slot, state.reason());
            }
        }
    }

    private static @Nullable ByteBuffer offer() {
        if (!offerMade) {
            offerMade = true;
            offer = makeOffer();
        }
        return offer;
    }

    private static @Nullable ByteBuffer makeOffer() {
        GLCapabilities gl = GL.getCapabilities();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (gl.GL_EXT_memory_object_win32) {
                ByteBuffer luid = stack.calloc(EXTMemoryObjectWin32.GL_LUID_SIZE_EXT);
                EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObjectWin32.GL_DEVICE_LUID_EXT, luid);
                return Messages.encodeShareOffer(Messages.SHARE_D3D12, bytes(luid));
            }
            if (gl.GL_EXT_memory_object_fd) {
                // The Vulkan spec's match for an fd import: the same device and the same driver.
                ByteBuffer ids = stack.calloc(2 * UUID_BYTES);
                EXTMemoryObject.glGetUnsignedBytei_vEXT(EXTMemoryObject.GL_DEVICE_UUID_EXT, 0, ids.slice(0, UUID_BYTES));
                EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObject.GL_DRIVER_UUID_EXT, ids.slice(UUID_BYTES, UUID_BYTES));
                return Messages.encodeShareOffer(Messages.SHARE_OPAQUE_FD, bytes(ids));
            }
        }
        LOGGER.info("Minecraft's GL imports no shared images, so the games send their pictures over their view links");
        return null;
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(buffer.position(), bytes);
        return bytes;
    }
}
