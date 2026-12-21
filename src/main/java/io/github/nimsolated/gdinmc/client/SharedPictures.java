package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.ShareLink;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.SharePool;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import io.github.nimsolated.gdinmc.protocol.Messages.Shared;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.opengl.EXTMemoryObject;
import org.lwjgl.opengl.EXTMemoryObjectFD;
import org.lwjgl.opengl.EXTMemoryObjectWin32;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * [P] Minecraft's side of one pool that shares a game's pictures on the GPU (ADR 0009): its world's, or its 2D's over the screen. Once
 * the game's view joins, Minecraft offers the image handles its GL imports, the id of the GPU it draws on and the largest picture it
 * asks for. A game that can share makes a pool of images, which Minecraft pulls from the game's process and imports. The pool's first
 * picture carries a SHA-256 of its bytes: Minecraft reads the slot back once and answers whether the two match, so a driver that
 * imports garbage falls back to the view link by itself. Then the game puts its pictures into the pool's slots, and a slot goes back
 * once Minecraft is done drawing from it. Once a new window size has held for {@link #RESIZE_SETTLE_NANOS}, Minecraft offers again with
 * the next generation, and the game replaces its pool. Lives on the render thread, with the game's {@code ShownGame} or its 2D's
 * {@code Canvas}.
 */
final class SharedPictures<T extends Shared> {

    private static final Logger LOGGER = LoggerFactory.getLogger(SharedPictures.class);
    private static final int UUID_BYTES = 16;
    /** [P] How long a new window size holds before Minecraft offers a pool of that size, so a dragged edge makes one pool, not dozens. */
    private static final long RESIZE_SETTLE_NANOS = 300_000_000L;
    /** The GL textures, memory objects and syncs every game's pool holds, for the client test run. */
    private static int liveObjects;
    /** The kinds and adapter id every game's SHARE_OFFER carries, found once, as Minecraft's GL and GPU stay the same. */
    private static int offerKinds;
    private static byte @Nullable [] offerAdapter;
    private static boolean offerFound;
    /** The handle type Minecraft's GL takes a D3D12 image's NT handle as, found at the first import. */
    private static int win32HandleType = EXTMemoryObjectWin32.GL_HANDLE_TYPE_D3D12_RESOURCE_EXT;

    /** How far the pool got. */
    enum Proof {
        /** No pool, or its first picture has not come yet. */
        WAITING,
        PASSED,
        /** The import or the proof failed, so the game's pictures come over the view link. */
        FAILED
    }

    /** Who shares, what and over which link they send it otherwise, for the log. */
    private final String owner;
    private final String what;
    private final String link;
    /** The GL format of each image in a slot. */
    private final int[] formats;
    /** Counts the offers to the game, 0 before the first. The wire carries it modulo 256. */
    private int generation;
    /** Sharing is off, or Minecraft's GL imports nothing, so the game is never offered. */
    private boolean neverOffered;
    private int offeredWidth;
    private int offeredHeight;
    /** A window size other than the offered one, and since when it has held. */
    private int wantedWidth;
    private int wantedHeight;
    private long wantedSince;
    private boolean answerLogged;
    private @Nullable SharePool imported;
    private Proof proof = Proof.WAITING;
    /** Each slot's images in turn, one in each of {@link #formats}: the memory objects and the textures made from them. */
    private int[] memoryObjects = new int[0];
    private int[] textures = new int[0];
    /** The shared picture the screen shows, or null. */
    private @Nullable T shown;
    /** The pool went while the screen showed one of its pictures. */
    private boolean shownFreed;
    private long picturesShared;
    /** The GL textures, memory objects and syncs this game's pool holds. */
    private int objects;

    private SharedPictures(String owner, String what, String link, int... formats) {
        this.owner = owner;
        this.what = what;
        this.link = link;
        this.formats = formats;
    }

    /** The pool for the world's pictures of the game in {@code slot}: each slot a colour and the distances as floats. */
    static SharedPictures<Messages.ViewShared> world(int slot) {
        return new SharedPictures<>("Game " + slot, "pictures", "its view link", GL11.GL_RGBA8, GL30.GL_R32F);
    }

    /** The pool for the 2D over the screen of the game in {@code slot}: each slot a colour. */
    static SharedPictures<Messages.CanvasShared> canvas(int slot) {
        return new SharedPictures<>("Game " + slot, "2D", "its view link", GL11.GL_RGBA8);
    }

    /** The pool for the editor's pictures: each slot a colour. */
    static SharedPictures<Messages.FrameShared> editor() {
        return new SharedPictures<>("The editor", "pictures", "its connection", GL11.GL_RGBA8);
    }

    /**
     * Offers to share pictures of up to {@code width}x{@code height}, logs the game's first answer and gives back the slots GL is done
     * with.
     */
    void follow(ShareLink<T> link, int width, int height) {
        offer(link, width, height);
        ShareState state = link.shareState();
        if (state != null && !answerLogged) {
            answerLogged = true;
            if (state.shared()) {
                LOGGER.info("{} makes a pool to share its {} on the GPU", owner, what);
            } else {
                LOGGER.info("{} sends its {} over {}: {}", owner, what, this.link, state.reason());
            }
        }
        link.sharedPictures().giveBackLeft(SharedPictures::signalled, this::deleteSync);
    }

    /**
     * The newest picture in a slot since the last frame that may show, or null. It imports the pool of the newest offer first, in place
     * of the one before. A pool's first picture is only read for the proof: the world's came over the view link too, and the 2D keeps
     * its last picture until the next. A picture that cannot show goes back at once, and one of a pool a newer one replaced goes nowhere,
     * as the game freed that pool.
     */
    @Nullable T take(ShareLink<T> link) {
        T shared = link.sharedPictures().takeNew();
        // After the picture: a pool's SHARE_POOL comes before its pictures, so this sees the pool of any picture taken.
        SharePool pool = link.sharePool();
        if (pool != null && pool != imported && pool.generation() == (generation & 0xFF)) {
            free(link);
            imported = pool;
            proof = Proof.WAITING;
            importPool(link, pool);
        }
        if (shared == null || imported == null || shared.generation() != imported.generation()) {
            return null;
        }
        if (proof == Proof.PASSED && shared.slot() < slots()) {
            return shared;
        }
        if (proof == Proof.WAITING) {
            prove(link, shared);
        }
        link.send(Messages.encodeSlotReturn(link.pool(), shared.generation(), shared.slot()));
        return null;
    }

    /** The screen shows {@code shared}, or null for a picture that came over the view link; a slot it no longer shows leaves. */
    void show(ShareLink<T> link, @Nullable T shared) {
        if (shown != null && shown != shared) {
            // Every draw from the slot is in GL's queue before the sync, so it signals once GL is done with the slot.
            link.sharedPictures().leave(shown, GL32.glFenceSync(GL32.GL_SYNC_GPU_COMMANDS_COMPLETE, 0));
            count(1);
        }
        if (shared != null && shared != shown) {
            picturesShared++;
        }
        shown = shared;
    }

    /** Whether the pool went since the last call while the screen showed one of its pictures, whose textures are gone. */
    boolean takeShownFreed() {
        boolean freed = shownFreed;
        shownFreed = false;
        return freed;
    }

    /** The texture of a slot's {@code image}, in the order of the pool's formats. */
    int texture(int slot, int image) {
        return textures[formats.length * slot + image];
    }

    private int slots() {
        return textures.length / formats.length;
    }

    Proof proof() {
        return proof;
    }

    /** Shared pictures shown so far, for the client test run. */
    long picturesShared() {
        return picturesShared;
    }

    /** The width of the pool's images, or 0 without one, for the client test run. */
    int poolWidth() {
        return imported == null || textures.length == 0 ? 0 : imported.width();
    }

    /** The height of the pool's images, or 0 without one. */
    int poolHeight() {
        return imported == null || textures.length == 0 ? 0 : imported.height();
    }

    /** Whether Minecraft has offered the game this pool, or knows it never will. */
    boolean offered() {
        return generation > 0 || neverOffered;
    }

    /** Whether the screen shows a shared picture, for the client test run. */
    boolean showsShared() {
        return shown != null;
    }

    /** The GL objects this game's pool holds, for the client test run. */
    int objects() {
        return objects;
    }

    /** The GL objects every game's pool holds, which the client test run checks are gone once the games are. */
    static int liveObjects() {
        return liveObjects;
    }

    /** Frees the pool's GL objects, when the game ends or a newer pool comes. Its slots go nowhere. */
    void free(@Nullable ShareLink<T> link) {
        if (link != null) {
            link.sharedPictures().forget(this::deleteSync);
        }
        for (int texture : textures) {
            if (texture != 0) {
                GlStateManager._deleteTexture(texture);
                count(-1);
            }
        }
        for (int memory : memoryObjects) {
            if (memory != 0) {
                EXTMemoryObject.glDeleteMemoryObjectsEXT(memory);
                count(-1);
            }
        }
        textures = new int[0];
        memoryObjects = new int[0];
        shownFreed |= shown != null;
        shown = null;
    }

    /**
     * Offers to share at the given size, and again with the next generation once a new size has held for {@link #RESIZE_SETTLE_NANOS}.
     * Not after a failed import or proof, or once the game said it cannot share.
     */
    private void offer(ShareLink<T> link, int width, int height) {
        if (neverOffered) {
            return;
        }
        if (generation == 0) {
            if (!sharingOn()) {
                LOGGER.info("{} sends its {} over {}, as sharing pictures on the GPU is off", owner, what, this.link);
                neverOffered = true;
                return;
            }
            findOffer();
            if (offerAdapter == null) {
                neverOffered = true;
                return;
            }
        } else {
            ShareState state = link.shareState();
            if (proof == Proof.FAILED || state != null && !state.shared() || width == offeredWidth && height == offeredHeight) {
                wantedWidth = 0;
                return;
            }
            if (width != wantedWidth || height != wantedHeight) {
                wantedWidth = width;
                wantedHeight = height;
                wantedSince = System.nanoTime();
                return;
            }
            if (System.nanoTime() - wantedSince < RESIZE_SETTLE_NANOS) {
                return;
            }
        }
        generation++;
        offeredWidth = width;
        offeredHeight = height;
        wantedWidth = 0;
        link.send(Messages.encodeShareOffer(link.pool(), generation & 0xFF, offerKinds, offerAdapter, width, height));
    }

    /**
     * Whether the games should draw with D3D12, so they share their pictures: sharing and {@link ClientConfig#DRAW_GAMES_WITH_D3D12}
     * are on and Minecraft's GL imports D3D12 images, which it does only on Windows. On the render thread.
     */
    static boolean gamesDrawWithD3D12() {
        if (!sharingOn() || !ClientConfig.DRAW_GAMES_WITH_D3D12.get() || "off".equals(System.getProperty("gdinmc.testD3D12"))) {
            return false;
        }
        findOffer();
        return offerKinds == Messages.SHARE_D3D12;
    }

    private static boolean sharingOn() {
        return ClientConfig.SHARE_PICTURES.get() && !"off".equals(System.getProperty("gdinmc.testShare"));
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

    private void importPool(ShareLink<T> link, SharePool pool) {
        if (pool.images() != formats.length) {
            fail(link, "The pool holds %d images a slot, not %d".formatted(pool.images(), formats.length));
            return;
        }
        // findOffer offered only the kind this GL imports, so the game's pool is of that kind.
        boolean d3d12 = offerKinds == Messages.SHARE_D3D12;
        long[] pulled;
        try {
            pulled = d3d12 ? NativeHandles.pullWindows(link.process(), pool.handles()) : NativeHandles.pullLinux(link.process(), pool.handles());
        } catch (IOException e) {
            fail(link, "Minecraft could not pull the game's image handles: " + e.getMessage());
            return;
        }
        int importError = GL11.GL_NO_ERROR;
        try {
            // Earlier errors are not the import's. A lost context may keep one set, so the drain stops.
            for (int drained = 0; drained < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; drained++) {
            }
            memoryObjects = new int[pulled.length];
            textures = new int[pulled.length];
            for (int image = 0; image < pulled.length; image++) {
                memoryObjects[image] = EXTMemoryObject.glCreateMemoryObjectsEXT();
                count(1);
                EXTMemoryObject.glMemoryObjectParameteriEXT(memoryObjects[image], EXTMemoryObject.GL_DEDICATED_MEMORY_OBJECT_EXT, GL11.GL_TRUE);
                if (d3d12) {
                    int error = importWin32(memoryObjects[image], pool.memoryBytes()[image % formats.length], pulled[image]);
                    if (importError == GL11.GL_NO_ERROR) {
                        importError = error;
                    }
                } else {
                    EXTMemoryObjectFD.glImportMemoryFdEXT(memoryObjects[image], pool.memoryBytes()[image % formats.length],
                            EXTMemoryObjectFD.GL_HANDLE_TYPE_OPAQUE_FD_EXT, (int) pulled[image]);
                    int error = GL11.glGetError();
                    if (error == GL11.GL_NO_ERROR) {
                        // A successful import gives the descriptor to GL, which closes it.
                        pulled[image] = -1;
                    } else if (importError == GL11.GL_NO_ERROR) {
                        importError = error;
                    }
                }
                textures[image] = GlStateManager._genTexture();
                count(1);
                GlStateManager._bindTexture(textures[image]);
                EXTMemoryObject.glTexStorageMem2DEXT(GL11.GL_TEXTURE_2D, 1, formats[image % formats.length], pool.width(), pool.height(),
                        memoryObjects[image], 0);
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
                GlStateManager._texParameter(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            }
            GlStateManager._bindTexture(0);
            int error = importError != GL11.GL_NO_ERROR ? importError : GL11.glGetError();
            if (error != GL11.GL_NO_ERROR) {
                fail(link, "Minecraft's GL refused the game's images with error 0x%x".formatted(error));
            }
        } finally {
            if (d3d12) {
                // GL keeps its own reference to an imported NT handle's image.
                NativeHandles.closeWindows(pulled);
            } else {
                NativeHandles.closeLinux(pulled);
            }
        }
    }

    /**
     * Imports a D3D12 image's NT handle. Intel's GL refuses it as a D3D12 resource with GL_INVALID_ENUM and takes it as an opaque
     * Win32 handle, so after one refusal every import goes that way.
     */
    private static int importWin32(int memoryObject, long bytes, long handle) {
        EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memoryObject, bytes, win32HandleType, handle);
        int error = GL11.glGetError();
        if (error == GL11.GL_INVALID_ENUM && win32HandleType == EXTMemoryObjectWin32.GL_HANDLE_TYPE_D3D12_RESOURCE_EXT) {
            // A command that raises an error does nothing else, so the memory object is still empty.
            win32HandleType = EXTMemoryObjectWin32.GL_HANDLE_TYPE_OPAQUE_WIN32_EXT;
            LOGGER.info("Minecraft's GL takes the games' D3D12 images as opaque Win32 handles");
            EXTMemoryObjectWin32.glImportMemoryWin32HandleEXT(memoryObject, bytes, win32HandleType, handle);
            error = GL11.glGetError();
        }
        return error;
    }

    /** Reads the first picture's slot back and compares it with the digest of the same picture's bytes as the game read them. */
    private void prove(ShareLink<T> link, T shared) {
        SharePool pool = imported;
        if (shared.digest().length != Messages.SHARE_DIGEST_BYTES || shared.slot() >= slots()) {
            fail(link, "The game's first shared picture carried no digest");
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
            for (int image = 0; image < formats.length; image++) {
                GlStateManager._bindTexture(texture(shared.slot(), image));
                boolean floats = formats[image] == GL30.GL_R32F;
                // Every format is 4 bytes a pixel: a colour's RGBA8 and the distances' one float.
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, floats ? GL11.GL_RED : GL11.GL_RGBA, floats ? GL11.GL_FLOAT : GL11.GL_UNSIGNED_BYTE,
                        pixels);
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
            fail(link, "Minecraft's GL read other bytes than the game's first picture");
            return;
        }
        proof = Proof.PASSED;
        link.send(Messages.encodeShareResult(link.pool(), pool.generation(), true, ""));
        LOGGER.info("{} shares its {} on the GPU: {} slots of {}x{}, and its first picture read back right", owner, what, slots(),
                pool.width(), pool.height());
    }

    private void fail(ShareLink<T> link, String reason) {
        proof = Proof.FAILED;
        link.send(Messages.encodeShareResult(link.pool(), imported.generation(), false, reason));
        LOGGER.warn("{} sends its {} over {}: {}", owner, what, this.link, reason);
        free(link);
    }

    private void deleteSync(long sync) {
        GL32.glDeleteSync(sync);
        count(-1);
    }

    private void count(int change) {
        objects += change;
        liveObjects += change;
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
