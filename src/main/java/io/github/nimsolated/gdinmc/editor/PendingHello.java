package io.github.nimsolated.gdinmc.editor;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import org.jetbrains.annotations.Nullable;

/**
 * One connection's HELLO, read as its bytes arrive on a non-blocking channel, so a local program that connects and stays silent holds
 * up no other connection. The Bridge connection and the game link share it.
 */
final class PendingHello {

    private final byte type;
    private final byte otherType;
    private final ByteBuffer header = ByteBuffer.allocate(Messages.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    private @Nullable ByteBuffer payload;

    /** {@code type} is the HELLO's type byte in the protocol the connection speaks. */
    PendingHello(byte type) {
        this(type, type);
    }

    /** For a port that takes two kinds of first message, such as the game link's HELLO and VIEW_HELLO. */
    PendingHello(byte type, byte otherType) {
        this.type = type;
        this.otherType = otherType;
    }

    /** The type byte of the HELLO that arrived, once {@link #readFrom} has returned its payload. */
    byte type() {
        return header.get(Messages.LENGTH_BYTES);
    }

    /** The HELLO's payload once all of it is in, or null while more is to come. Throws when the connection sends anything else. */
    @Nullable ByteBuffer readFrom(SocketChannel candidate) throws IOException {
        if (payload == null) {
            if (candidate.read(header) < 0) {
                throw new EOFException();
            }
            if (header.hasRemaining()) {
                return null;
            }
            int payloadLength = header.flip().getInt() - 1;
            byte arrived = header.get();
            if (arrived != type && arrived != otherType || payloadLength < 0 || payloadLength > Messages.MAX_HELLO_BYTES) {
                throw new ProtocolException("The first message is not a HELLO");
            }
            payload = ByteBuffer.allocate(payloadLength);
        }
        if (payload.hasRemaining() && candidate.read(payload) < 0) {
            throw new EOFException();
        }
        return payload.hasRemaining() ? null : payload.flip();
    }
}
