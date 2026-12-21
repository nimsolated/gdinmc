package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.nimsolated.gdinmc.ModIdentity;
import java.nio.ByteBuffer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL21C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryUtil;

/** The editor's picture on the GPU. The texture manager owns it and frees it when the game closes. */
public final class EditorTexture extends AbstractTexture {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, "editor");

    private int width;
    private int height;
    private boolean linear;

    @Override
    public void load(ResourceManager resourceManager) {
        // Filled from the editor's frames, not from a resource.
    }

    public int width() {
        return width;
    }

    public int height() {
        return height;
    }

    /** Linear for the Editor Monitor, which shows the picture smaller than the editor draws it. */
    public void filter(boolean linear) {
        if (linear != this.linear) {
            this.linear = linear;
            setFilter(linear, false);
        }
    }

    /** Whether Minecraft's GL copies between textures, as {@link #copyFrom} does: core in OpenGL 4.3, else ARB_copy_image. */
    static boolean copiesTextures() {
        return GL.getCapabilities().glCopyImageSubData != 0;
    }

    /**
     * Copies the top left {@code width}x{@code height} of {@code source}, an RGBA8 texture, in on the GPU. Reallocates only when the
     * picture's size changed.
     */
    void copyFrom(int source, int width, int height) {
        RenderSystem.assertOnRenderThread();
        if (width != this.width || height != this.height) {
            TextureUtil.prepareImage(getId(), 0, width, height);
            setFilter(linear, false);
            this.width = width;
            this.height = height;
        }
        GL43C.glCopyImageSubData(source, GL11.GL_TEXTURE_2D, 0, 0, 0, 0, getId(), GL11.GL_TEXTURE_2D, 0, 0, 0, 0, width, height, 1);
    }

    /** Copies a top-row-first RGBA8 picture in. Reallocates only when the editor's size changed. */
    public void upload(ByteBuffer rgba, int width, int height) {
        uploadPart(rgba, width, height, 0, 0, width, height);
    }

    /**
     * Copies a packed top-row-first RGBA8 part of a picture of {@code pictureWidth}x{@code pictureHeight} in at {@code x}, {@code y}.
     * Reallocates only when the picture's size changed, which leaves the rest of it undefined.
     */
    public void uploadPart(ByteBuffer rgba, int pictureWidth, int pictureHeight, int x, int y, int width, int height) {
        prepareUpload(pictureWidth, pictureHeight);
        GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, x, y, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                MemoryUtil.memAddress(rgba, 0));
    }

    /**
     * Copies a top-row-first RGBA8 picture in from {@code offset} in the pixel buffer {@code buffer}, on the GPU. Reallocates only when
     * the picture's size changed.
     */
    void uploadFrom(int buffer, long offset, int width, int height) {
        prepareUpload(width, height);
        GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, buffer);
        GlStateManager._texSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, offset);
        // Minecraft's own uploads read from client memory, which a bound buffer would turn into offsets.
        GL15C.glBindBuffer(GL21C.GL_PIXEL_UNPACK_BUFFER, 0);
    }

    /** Binds the texture for an upload of a picture of {@code width}x{@code height}, reallocated when its size changed. */
    private void prepareUpload(int width, int height) {
        RenderSystem.assertOnRenderThread();
        if (width != this.width || height != this.height) {
            TextureUtil.prepareImage(getId(), 0, width, height);
            setFilter(linear, false);
            this.width = width;
            this.height = height;
        } else {
            bind();
        }
        GlStateManager._pixelStore(GL11.GL_UNPACK_ROW_LENGTH, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_PIXELS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_SKIP_ROWS, 0);
        GlStateManager._pixelStore(GL11.GL_UNPACK_ALIGNMENT, 4);
    }
}
