package io.github.nimsolated.gdinmc.game;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * The game link's messages, shared with the Bridge's {@code game/game_protocol.gd}. The framing is the Bridge connection's, from
 * {@link Messages}, but the numbers and the version are the game link's own: the Game Process is a different program from the
 * Editor Process. {@code bridge/test/game_protocol_examples.txt} pins the bytes for both sides.
 */
public final class GameMessages {

    /** The Bridge and the mod always come from the same jar, so this changes only when a message does, never within a milestone. */
    public static final int GAME_PROTOCOL_VERSION = 1;

    // Game to mod.
    public static final byte HELLO = 1;

    // Mod to game.
    public static final byte WELCOME = 101;

    /** The game proves with the session token that GDinMC's editor started it. */
    public record Hello(int protocolVersion, String token) {
    }

    private GameMessages() {
    }

    public static ByteBuffer encodeHello(Hello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(HELLO, 4 + 2 + token.length);
        message.putInt(hello.protocolVersion()).putShort((short) token.length).put(token);
        return message.flip();
    }

    public static ByteBuffer encodeWelcome() {
        return message(WELCOME, 0).flip();
    }

    /** Reads a HELLO payload, the bytes after the type byte. */
    public static Hello decodeHello(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 6) {
            throw new ProtocolException("The game's HELLO is too short");
        }
        int version = payload.getInt();
        int tokenBytes = Short.toUnsignedInt(payload.getShort());
        if (payload.remaining() != tokenBytes) {
            throw new ProtocolException("The game's HELLO has a token length that does not match the message");
        }
        byte[] token = new byte[tokenBytes];
        payload.get(token);
        return new Hello(version, new String(token, StandardCharsets.UTF_8));
    }

    private static ByteBuffer message(byte type, int payloadBytes) {
        ByteBuffer message = ByteBuffer.allocate(Messages.HEADER_BYTES + payloadBytes).order(ByteOrder.LITTLE_ENDIAN);
        return message.putInt(1 + payloadBytes).put(type);
    }
}
