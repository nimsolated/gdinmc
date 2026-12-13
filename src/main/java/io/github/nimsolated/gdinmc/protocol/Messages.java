package io.github.nimsolated.gdinmc.protocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * GDinMC's wire format, shared with the Bridge's {@code bridge_protocol.gd}. Every message is {@code [u32 length][u8 type][payload]},
 * little-endian, where the length counts the type byte and the payload. Strings are a u16 byte count followed by UTF-8.
 * {@code bridge/test/protocol_examples.txt} pins the bytes for both sides.
 */
public final class Messages {

    public static final int PROTOCOL_VERSION = 1;
    public static final int LENGTH_BYTES = 4;
    public static final int HEADER_BYTES = LENGTH_BYTES + 1;
    /** The width and height that open a FRAME payload, before its pixels. */
    public static final int FRAME_SIZE_BYTES = 8;

    public static final byte HELLO = 1;
    public static final byte FRAME = 2;
    public static final byte FRAME_CREDIT = 101;
    public static final byte WINDOW_RECT = 102;

    /** A side of a frame larger than this is a broken stream, not a picture. */
    public static final int MAX_FRAME_SIDE = 16_384;
    /** The longest HELLO payload accepted, so a stranger on the port cannot make the mod allocate much. */
    public static final int MAX_HELLO_BYTES = 1024;

    /** A message that does not follow the format: the connection is dropped. */
    public static final class ProtocolException extends IOException {

        private static final long serialVersionUID = 1L;

        public ProtocolException(String message) {
            super(message);
        }
    }

    public record Hello(int protocolVersion, String token) {
    }

    public record FrameSize(int width, int height) {

        public int pixelBytes() {
            return width * height * 4;
        }
    }

    public record WindowRect(int x, int y, int width, int height) {
    }

    private Messages() {
    }

    public static ByteBuffer encodeHello(Hello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(HELLO, 4 + 2 + token.length);
        message.putInt(hello.protocolVersion()).putShort((short) token.length).put(token);
        return message.flip();
    }

    /** Only the header: the pixels follow it. */
    public static ByteBuffer encodeFrameHeader(FrameSize size) {
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES + FRAME_SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(1 + FRAME_SIZE_BYTES + size.pixelBytes()).put(FRAME).putInt(size.width()).putInt(size.height());
        return header.flip();
    }

    public static ByteBuffer encodeFrameCredit() {
        return message(FRAME_CREDIT, 0).flip();
    }

    public static ByteBuffer encodeWindowRect(WindowRect rect) {
        ByteBuffer message = message(WINDOW_RECT, 16);
        message.putInt(rect.x()).putInt(rect.y()).putInt(rect.width()).putInt(rect.height());
        return message.flip();
    }

    /** Reads a HELLO payload, the bytes after the type byte. */
    public static Hello decodeHello(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 6) {
            throw new ProtocolException("HELLO is too short");
        }
        int version = payload.getInt();
        int tokenBytes = Short.toUnsignedInt(payload.getShort());
        if (payload.remaining() != tokenBytes) {
            throw new ProtocolException("HELLO's token length does not match the message");
        }
        byte[] token = new byte[tokenBytes];
        payload.get(token);
        return new Hello(version, new String(token, StandardCharsets.UTF_8));
    }

    /** Reads the width and height that open a FRAME payload and checks they account for the rest of it. */
    public static FrameSize decodeFrameSize(ByteBuffer sizeBytes, int payloadLength) throws ProtocolException {
        sizeBytes.order(ByteOrder.LITTLE_ENDIAN);
        int width = sizeBytes.getInt();
        int height = sizeBytes.getInt();
        if (width <= 0 || height <= 0 || width > MAX_FRAME_SIDE || height > MAX_FRAME_SIDE) {
            throw new ProtocolException("FRAME has an impossible size %dx%d".formatted(width, height));
        }
        FrameSize size = new FrameSize(width, height);
        if (payloadLength != FRAME_SIZE_BYTES + size.pixelBytes()) {
            throw new ProtocolException("FRAME's length does not match its %dx%d size".formatted(width, height));
        }
        return size;
    }

    /** Reads a WINDOW_RECT payload. */
    public static WindowRect decodeWindowRect(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() != 16) {
            throw new ProtocolException("WINDOW_RECT has the wrong length");
        }
        return new WindowRect(payload.getInt(), payload.getInt(), payload.getInt(), payload.getInt());
    }

    private static ByteBuffer message(byte type, int payloadBytes) {
        ByteBuffer message = ByteBuffer.allocate(HEADER_BYTES + payloadBytes).order(ByteOrder.LITTLE_ENDIAN);
        return message.putInt(1 + payloadBytes).put(type);
    }
}
