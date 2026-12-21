package io.github.nimsolated.gdinmc.editor;

import io.github.nimsolated.gdinmc.game.PictureSlots;
import io.github.nimsolated.gdinmc.protocol.Messages.SharePool;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import io.github.nimsolated.gdinmc.protocol.Messages.Shared;
import java.nio.ByteBuffer;
import org.jetbrains.annotations.Nullable;

/**
 * [P] One pool's side of a connection that shares pictures on the GPU: the other side's answer to the offer, its pool, the pictures it
 * put into the pool's slots, and the way back to it. A game's view link has one for its world and one for its 2D.
 */
public interface ShareLink<T extends Shared> {

    /** One of Messages' POOL_ ids, which every share message about this pool carries. */
    int pool();

    /** The answer to the mod's SHARE_OFFER, or null before it comes. */
    @Nullable ShareState shareState();

    /** The pool of shared images, or null before it comes. */
    @Nullable SharePool sharePool();

    /** The pictures put into the pool's slots. */
    PictureSlots<T> sharedPictures();

    /** Writes a small message, such as a SHARE_OFFER or a SLOT_RETURN, before returning. */
    void send(ByteBuffer message);

    /** The process that holds the pool's image handles, which the mod pulls from it. */
    long process();
}
