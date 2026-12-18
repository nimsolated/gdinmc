package io.github.nimsolated.gdinmc.watch;

import org.jetbrains.annotations.Nullable;

/**
 * The credit an Owner's client holds: the server's newest, which one update answers. A credit with other limits replaces the one
 * before, and the server checks an update against the limits it has when the update comes. So only a picture encoded for the held
 * credit's limits answers it, and the credit waits for the next encode otherwise. Client thread only.
 */
public final class PictureCredit {

    /** Null without a credit. */
    private @Nullable PictureSize maxSize;
    private int maxBytes;

    /** The server's newest credit, in place of any held. */
    public void give(PictureSize maxSize, int maxBytes) {
        this.maxSize = maxSize;
        this.maxBytes = maxBytes;
    }

    public void drop() {
        maxSize = null;
    }

    public boolean held() {
        return maxSize != null;
    }

    /** The held credit's largest picture, null without one. */
    public @Nullable PictureSize maxSize() {
        return maxSize;
    }

    public int maxBytes() {
        return maxBytes;
    }

    /** Uses the credit for a picture encoded for these limits. False, and the credit kept, without one or when it carries others. */
    public boolean take(PictureSize encodedForSize, int encodedForBytes) {
        if (!encodedForSize.equals(maxSize) || encodedForBytes != maxBytes) {
            return false;
        }
        maxSize = null;
        return true;
    }
}
