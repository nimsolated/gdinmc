package io.github.nimsolated.gdinmc.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The mod encodes and decodes exactly the bytes in game_protocol_examples.txt, which the Bridge's tests read too. */
class GameMessagesTest {

    private static final Path EXAMPLES = Path.of("bridge", "test", "game_protocol_examples.txt");
    private static final Map<String, byte[]> examples = new HashMap<>();

    @BeforeAll
    static void readExamples() throws IOException {
        for (String line : Files.readAllLines(EXAMPLES)) {
            String trimmed = line.strip();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            String[] parts = trimmed.split("=");
            examples.put(parts[0].strip(), HexFormat.of().parseHex(parts[1].strip()));
        }
    }

    @Test
    void helloMatchesTheExample() throws ProtocolException {
        assertArrayEquals(examples.get("hello"), bytes(GameMessages.encodeHello(new Hello(1, "abc123"))));
        assertEquals(new Hello(1, "abc123"), GameMessages.decodeHello(payload("hello")));
    }

    @Test
    void welcomeMatchesTheExample() {
        assertArrayEquals(examples.get("welcome"), bytes(GameMessages.encodeWelcome()));
    }

    @Test
    void aHelloWhoseTokenLengthIsWrongIsRefused() {
        ByteBuffer payload = payload("hello");
        assertThrows(ProtocolException.class, () -> GameMessages.decodeHello(payload.limit(payload.limit() - 1)));
    }

    private static ByteBuffer payload(String name) {
        byte[] message = examples.get(name);
        return ByteBuffer.wrap(message, Messages.HEADER_BYTES, message.length - Messages.HEADER_BYTES).slice();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
