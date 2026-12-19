package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.PictureSlots;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.SharePool;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * [P] One game's side of sharing its pictures on the GPU (ADR 0009). Once the game's view joins, Minecraft offers the image handles
 * its GL imports, the id of the GPU it draws on and the largest picture it asks for. A game that can share makes a pool of images,
 * which Minecraft pulls from the game's process and imports. The pool's first picture also comes over the view link with a SHA-256 of
 * its bytes: Minecraft reads the slot back once and answers whether the two match, so a driver that imports garbage falls back to the
 * view link by itself. Then the game puts its pictures into the pool's slots, and a slot goes back once Minecraft is done drawing from
 * it. Lives on the render thread, with the game's {@code ShownGame}.
 */
final class SharedPictures {

    private static final Logger LOGGER = LoggerFactory.getLogger(SharedPictures.class);
    private static final int UUID_BYTES = 16;
    /** The kinds and adapter id every game's SHARE_OFFER carries, found once, as Minecraft's GL and GPU stay the same. */
    private static int offerKinds;
    private static byte @Nullable [] offerAdapter;
    private static boolean offerFound;

    /** How far the pool got. */
    enum Proof {
        /** No pool, or its first picture has not come yet. */
        WAITING,
        PASSED,
        /** The import or the proof failed, so the game's pictures come over the view link. */
        FAILED
    }

    private final int slot;
    private boolean offered;
    private boolean answerLogged;
    private @Nullable SharePool imported;
    private Proof proof = Proof.WAITING;
    /** Each slot's colour, then its depth: the memory objects and the textures made from them. */
    private int[] memoryObjects = new int[0];
    private int[] textures = new int[0];
    /** The slot the screen shows, or -1. */
    private int shownSlot = -1;
    private long picturesShared;

    SharedPictures(int slot) {
        this.slot = slot;
    }

    /** Offers to share once, logs the game's answer once it comes, imports the game's pool and gives back the slots GL is done with. */
    void follow(GameLink.View view) {
        if (!offered) {
            offered = true;
            offer(view);
        }
        ShareState state = view.shareState();
        if (state != null && !answerLogged) {
            answerLogged = true;
            if (state.shared()) {
                LOGGER.info("Game {} makes a pool to share its pictures on the GPU", slot);
            } else {
                LOGGER.info("Game {} sends its pictures over its view link: {}", slot, state.reason());
            }
        }
        SharePool pool = view.sharePool();
        if (pool != null && imported == null) {
            imported = pool;
            importPool(view, pool);
        }
        view.sharedPictures().giveBackLeft(SharedPictures::signalled, GL32::glDeleteSync);
    }

    /**
     * The newest picture in a slot since the last frame that may show, or null. A pool's first is only read for the proof, as the same
     * picture came over the view link. A picture that cannot show goes back at once.
     */
    @Nullable ViewShared take(GameLink.View view) {
        ViewShared shared = view.sharedPictures().takeNew();
        if (shared == null) {
            return null;
        }
        if (proof == Proof.PASSED && shared.slot() < textures.length / 2) {
            return shared;
        }
        if (proof == Proof.WAITING && imported != null) {
            prove(view, shared);
        }
        view.send(Messages.encodeSlotReturn(shared.slot()));
        return null;
    }

    /** The screen shows the picture in {@code shownSlot}, or -1 for one that came over the view link; a slot it no longer shows leaves. */
    void show(GameLink.View view, int shownSlot) {
        if (this.shownSlot >= 0 && this.shownSlot != shownSlot) {
            // Every draw from the slot is in GL's queue before the sync, so it signals once GL is done with the slot.
            view.sharedPictures().leave(this.shownSlot, GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0));
        }
        if (shownSlot >= 0 && shownSlot != this.shownSlot) {
            picturesShared++;
        }
        this.shownSlot = shownSlot;
    }

    int colourTexture(int slot) {
        return textures[2 * slot];
    }

    int depthTexture(int slot) {
        return textures[2 * slot + 1];
    }

    Proof proof() {
        return proof;
    }

    /** Shared pictures shown so far, for the client test run. */
    long picturesShared() {
        return picturesShared;
    }

    /** Frees the pool's GL objects, when the game ends. Its slots go nowhere. */
    void free(@Nullable GameLink.View view) {
        if (view != null) {
            view.sharedPictures().forget(GL32::glDeleteSync);
        }
        for (int texture : textures) {
            GlStateManager._deleteTexture(texture);
        }
        for (int memory : memoryObjects) {
            EXTMemoryObject.glDeleteMemoryObjectsEXT(memory);
        }
        textures = new int[0];
        memoryObjects = new int[0];
        shownSlot = -1;
    }

    private void offer(GameLink.View view) {
        if (!ClientConfig.SHARE_PICTURES.get() || "off".equals(System.getProperty("gdinmc.testShare"))) {
            LOGGER.info("Sharing pictures on the GPU is off, so game {} sends them over its view link", slot);
            return;
        }
        findOffer();
        if (offerAdapter == null) {
            return;
        }
        var target = Minecraft.getInstance().getMainRenderTarget();
        view.send(Messages.encodeShareOffer(offerKinds, offerAdapter, GameViewRenderer.fullPictureSize(target.width),
                GameViewRenderer.fullPictureSize(target.height)));
    }

    private static void findOffer() {
        if (offerFound) {
            return;
        }
        offerFound = true;
        GLCapabilities gl = GL.getCapabilities();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (gl.GL_EXT_memory_object_win32) {
                ByteBuffer luid = stack.calloc(EXTMemoryObjectWin32.GL_LUID_SIZE_EXT);
                EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObjectWin32.GL_DEVICE_LUID_EXT, luid);
                offerKinds = Messages.SHARE_D3D12;
                offerAdapter = bytes(luid);
                return;
            }
            if (gl.GL_EXT_memory_object_fd) {
                // The Vulkan spec's match for an fd import: the same device and the same driver.
                ByteBuffer ids = stack.calloc(2 * UUID_BYTES);
                EXTMemoryObject.glGetUnsignedBytei_vEXT(EXTMemoryObject.GL_DEVICE_UUID_EXT, 0, ids.slice(0, UUID_BYTES));
                EXTMemoryObject.glGetUnsignedBytevEXT(EXTMemoryObject.GL_DRIVER_UUID_EXT, ids.slice(UUID_BYTES, UUID_BYTES));
                offerKinds = Messages.SHARE_OPAQUE_FD;
                offerAdapter = bytes(ids);
                return;
            }
        }
        LOGGER.info("Minecraft's GL imports no shared images, so the games send their pictures over their view links");
    }

    private void importPool(GameLink.View view, SharePool pool) {
        if (!GL.getCapabilities().GL_EXT_memory_object_win32) {
            // shortcut: only the Windows import yet; the Linux one comes with the Vulkan pool.
            fail(view, "Minecraft imports only D3D12 images yet");
            return;
        }
        long[] pulled;
        try {
            pulled = NativeHandles.pullWindows(view.process(), pool.handles());
        } catch (IOException e) {
            fail(view, "Minecraft could not pull the game's image handles: " + e.getMessage());
            return;
        }
        try {
            // Earlier errors are not the import's. A lost context may keep one set, so the drain stops.
            for (int drained = 0; drained < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; drained++) {
            }
            memoryObjects = new int[pulled.length];
            textures = new int[pulled.length];
            for (int image = 0; image < pulled.length; image++) {
                memoryObjects[image] = EXTMemoryObject.glCreateMemoryObjectsEXT();
                EXTMemoryObject.glMemoryObjectParameteriEXT(memoryObjects[image], EXTMemoryObject.GL_DEDICATED_MEMORY_OBJECT_EXT, GL11.GL_TRUE);
                EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memoryObjects[image], pool.memoryBytes(),
                        EXTMemoryObjectWin32.GL_HANDLE_TYPE_D3D12_RESOURCE_EXT, pulled[image]);
                textures[image] = GlStateManager._genTexture();
                GlStateManager._bindTexture(textures[image]);
                EXTMemoryObject.glTexStorageMem2DEXT(GL11.GL_TEXTURE_2D, 1, GL11.GL_RGBA8, pool.width(), pool.height(), memoryObjects[image], 0);
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            }
            GlStateManager._bindTexture(0);
            int error = GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                fail(view, "Minecraft's GL refused the game's images with error 0x%x".formatted(error));
            }
        } finally {
            // GL keeps its own reference to an imported NT handle's image.
            NativeHandles.closeWindows(pulled);
        }
    }

    /** Reads the first picture's slot back and compares it with the digest of the same picture's bytes as the game read them. */
    private void prove(GameLink.View view, ViewShared shared) {
        SharePool pool = imported;
        if (shared.digest().length != Messages.SHARE_DIGEST_BYTES || shared.slot() >= textures.length / 2) {
            fail(view, "The game's first shared picture carried no digest");
            return;
        }
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Java lacks SHA-256", e);
        }
        int rowBytes = pool.width() * 4;
        ByteBuffer pixels = MemoryUtil.memAlloc(rowBytes * pool.height());
        try {
            GlStateManager._pixelStore(GL11.GL_PACK_ALIGNMENT, 4);
            GlStateManager._pixelStore(GL11.GL_PACK_ROW_LENGTH, 0);
            GlStateManager._pixelStore(GL11.GL_PACK_SKIP_ROWS, 0);
            GlStateManager._pixelStore(GL11.GL_PACK_SKIP_PIXELS, 0);
            for (int texture : new int[] {colourTexture(shared.slot()), depthTexture(shared.slot())}) {
                GlStateManager._bindTexture(texture);
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
                // The picture fills the slot's top left, and GL's first row is the slot's top, as Godot's is.
                for (int row = 0; row < shared.height(); row++) {
                    sha.update(pixels.slice(row * rowBytes, shared.width() * 4));
                }
            }
            GlStateManager._bindTexture(0);
        } finally {
            MemoryUtil.memFree(pixels);
        }
        if (!MessageDigest.isEqual(sha.digest(), shared.digest())) {
            fail(view, "Minecraft's GL read other bytes than the game's first picture");
            return;
        }
        proof = Proof.PASSED;
        view.send(Messages.encodeShareResult(true, ""));
        LOGGER.info("Game {} shares its pictures on the GPU: {} slots of {}x{}, and its first picture read back right", slot,
                textures.length / 2, pool.width(), pool.height());
    }

    private void fail(GameLink.View view, String reason) {
        proof = Proof.FAILED;
        view.send(Messages.encodeShareResult(false, reason));
        LOGGER.warn("Game {} sends its pictures over its view link: {}", slot, reason);
        free(view);
    }

    private static boolean signalled(long sync) {
        int status = GL32.glClientWaitSync(sync, 0, 0);
        // A sync GL cannot wait on would hold its slot for good.
        return status != GL32.GL_TIMEOUT_EXPIRED;
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(buffer.position(), bytes);
        return bytes;
    }
}
