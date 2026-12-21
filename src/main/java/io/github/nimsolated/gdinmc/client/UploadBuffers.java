package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.nimsolated.gdinmc.editor.FrameBuffers;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL32C;
import org.lwjgl.opengl.GL44C;

/**
 * Pixel buffers that stay mapped, lent to a game's view link reader, which fills them straight from its socket. The render thread then
 * uploads a picture from its buffer on the GPU instead of copying its bytes, which took it 4.7 to 5.2 ms a picture at 1920x1080 on
 * Compatibility (#152). Needs glBufferStorage, core in OpenGL 4.4 and else ARB_buffer_storage. Render thread only.
 */
final class UploadBuffers {

    private static final Logger LOGGER = LoggerFactory.getLogger(UploadBuffers.class);

    /** One for the reader to fill, one waiting to be shown and one GL still reads. */
    private static final int BUFFERS = 3;
    private static final int MAP_FLAGS = GL30C.GL_MAP_WRITE_BIT | GL44C.GL_MAP_PERSISTENT_BIT | GL44C.GL_MAP_COHERENT_BIT;
    /** Buffers of games gone or grown that their reader was still filling, deleted once it lets go. */
    private static final List<Retiring> RETIRING = new ArrayList<>();

    private record Retiring(FrameBuffers<?> pictures, int id, ByteBuffer mapped) {
    }

    private final FrameBuffers<?> pictures;
    private final int[] ids = new int[BUFFERS];
    private final ByteBuffer[] mapped = new ByteBuffer[BUFFERS];
    /** The sync GL signals once it has read each buffer, or 0 while the reader has it. */
    private final long[] fences = new long[BUFFERS];
    private long capacity;

    UploadBuffers(FrameBuffers<?> pictures) {
        this.pictures = pictures;
    }

    /** Whether Minecraft's GL keeps buffers mapped while it reads them. macOS's OpenGL 4.1 does not. */
    static boolean available() {
        return GL.getCapabilities().glBufferStorage != 0;
    }

    /** The reader's link these buffers are lent to. */
    FrameBuffers<?> pictures() {
        return pictures;
    }

    /** The GL buffer {@code picture} was read into, or 0 when the reader used its own. */
    int bufferOf(ByteBuffer picture) {
        int index = indexOf(picture);
        return index < 0 ? 0 : ids[index];
    }

    /** After the uploads from {@code picture}'s buffer: it goes back to the reader once GL has read it. */
    void read(ByteBuffer picture) {
        int index = indexOf(picture);
        if (index >= 0) {
            fences[index] = GL32C.glFenceSync(GL32C.GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        }
    }

    /** A picture handed out but not uploaded: its buffer goes back to the reader at once. */
    void unread(ByteBuffer picture) {
        if (indexOf(picture) >= 0) {
            pictures.lend(picture);
        }
    }

    /**
     * Each frame: lends back the buffers GL is done with, and makes new ones of {@code bytes} when they are smaller, as a picture of the
     * window's size would not fit them.
     */
    void update(long bytes) {
        RenderSystem.assertOnRenderThread();
        for (int index = 0; index < BUFFERS; index++) {
            if (fences[index] != 0 && GL32C.glClientWaitSync(fences[index], 0, 0) != GL32C.GL_TIMEOUT_EXPIRED) {
                GL32C.glDeleteSync(fences[index]);
                fences[index] = 0;
                pictures.lend(mapped[index]);
            }
        }
        if (bytes > capacity) {
            free();
            make(bytes);
        }
    }

    /** Takes every buffer back from the reader and deletes it, or deletes it later while the reader still fills it. */
    void free() {
        for (int index = 0; index < BUFFERS; index++) {
            if (ids[index] == 0) {
                continue;
            }
            if (fences[index] != 0) {
                GL32C.glDeleteSync(fences[index]);
                fences[index] = 0;
            }
            if (pictures.withdraw(mapped[index])) {
                // GL deletes a buffer it still reads only once it is done, and unmaps it.
                GL15C.glDeleteBuffers(ids[index]);
            } else {
                RETIRING.add(new Retiring(pictures, ids[index], mapped[index]));
            }
            ids[index] = 0;
            mapped[index] = null;
        }
        capacity = 0;
    }

    /** Each frame: deletes the retiring buffers whose reader let go. */
    static void deleteRetired() {
        RETIRING.removeIf(retiring -> {
            if (!retiring.pictures().withdraw(retiring.mapped())) {
                return false;
            }
            GL15C.glDeleteBuffers(retiring.id());
            return true;
        });
    }

    private void make(long bytes) {
        for (int index = 0; index < BUFFERS; index++) {
            int id = GL15C.glGenBuffers();
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, id);
            GL44C.glBufferStorage(GL21C.GL_PIXEL_UNPACK_BUFFER, bytes, MAP_FLAGS);
            @Nullable ByteBuffer buffer = GL30C.glMapBufferRange(GL21C.GL_PIXEL_UNPACK_BUFFER, 0, bytes, MAP_FLAGS);
            GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
            if (buffer == null) {
                // The reader keeps its own buffers, and no picture asks for mapped ones again.
                GL15C.glDeleteBuffers(id);
                free();
                capacity = Long.MAX_VALUE;
                return;
            }
            ids[index] = id;
            mapped[index] = buffer;
            pictures.lend(buffer);
        }
        capacity = bytes;
        LOGGER.debug("Lent a game's view link {} mapped buffers of {} bytes", BUFFERS, bytes);
    }

    private int indexOf(ByteBuffer picture) {
        for (int index = 0; index < BUFFERS; index++) {
            if (mapped[index] == picture) {
                return index;
            }
        }
        return -1;
    }
}
