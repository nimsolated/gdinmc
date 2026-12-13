package io.github.nimsolated.gdinmc.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** The mod encodes and decodes exactly the bytes in protocol_examples.txt, which the Bridge's tests read too. */
class MessagesTest {

    private static final Path EXAMPLES = Path.of("bridge", "test", "protocol_examples.txt");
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
        assertArrayEquals(examples.get("hello"), bytes(Messages.encodeHello(new Hello(3, "abc123", 0x000a0b2cL))));
        assertEquals(new Hello(3, "abc123", 0x000a0b2cL), Messages.decodeHello(payload("hello")));
    }

    @Test
    void aProtocolOneHelloIsReadSoItsVersionCanBeNamed() throws ProtocolException {
        ByteBuffer withoutWindow = ByteBuffer.wrap(bytes(payload("hello"))).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 1);
        assertEquals(new Hello(1, "abc123", 0), Messages.decodeHello(withoutWindow.slice(0, withoutWindow.remaining() - 8)));
    }

    @Test
    void frameHeaderThenPixelsMatchTheExample() throws ProtocolException {
        byte[] pixels = HexFormat.of().parseHex("ff00008000ff00ff");
        ByteBuffer message = ByteBuffer.allocate(examples.get("frame").length)
                .put(Messages.encodeFrameHeader(new FrameSize(2, 1))).put(pixels);
        assertArrayEquals(examples.get("frame"), message.array());

        ByteBuffer payload = payload("frame");
        assertEquals(new FrameSize(2, 1), Messages.decodeFrameSize(payload.slice(0, 8), payload.remaining()));
    }

    @Test
    void frameCreditMatchesTheExample() {
        assertArrayEquals(examples.get("frame_credit"), bytes(Messages.encodeFrameCredit()));
    }

    @Test
    void windowRectMatchesTheExample() throws ProtocolException {
        WindowRect rect = new WindowRect(-8, 23, 1920, 1080);
        assertArrayEquals(examples.get("window_rect"), bytes(Messages.encodeWindowRect(rect)));
        assertEquals(rect, Messages.decodeWindowRect(payload("window_rect")));
    }

    @Test
    void inputMatchesTheExamples() {
        assertArrayEquals(examples.get("key"), bytes(Messages.encodeKey(new Messages.Key('W', 'Z', 'Z', 0, true, true, 1))));
        assertArrayEquals(examples.get("mouse_button"),
                bytes(Messages.encodeMouseButton(new Messages.MouseButton(1, true, true, 2, 640, 360, 1f))));
        assertArrayEquals(examples.get("mouse_motion"), bytes(Messages.encodeMouseMotion(new Messages.MouseMotion(0, 1279, -3))));
        assertArrayEquals(examples.get("mouse_relative"), bytes(Messages.encodeMouseRelative(new Messages.MouseRelative(1, 40, -3))));
        assertArrayEquals(examples.get("quit_request"), bytes(Messages.encodeQuitRequest()));
    }

    @Test
    void mouseModeMatchesTheExample() throws ProtocolException {
        assertTrue(Messages.decodeMouseMode(payload("mouse_mode")));
        assertThrows(ProtocolException.class, () -> Messages.decodeMouseMode(ByteBuffer.allocate(2)));
    }

    @Test
    void cursorShapeMatchesTheExample() throws ProtocolException {
        assertEquals(1, Messages.decodeCursorShape(payload("cursor_shape")));
        assertThrows(ProtocolException.class, () -> Messages.decodeCursorShape(ByteBuffer.allocate(2)));
        assertThrows(ProtocolException.class, () -> Messages.decodeCursorShape(ByteBuffer.wrap(new byte[] {17})));
    }

    @Test
    void testMessagesMatchTheExamples() throws ProtocolException {
        assertArrayEquals(examples.get("test_command"), bytes(Messages.encodeTestCommand("state")));
        assertEquals("{\"text\":\"abc\"}", Messages.decodeTestState(payload("test_state")));
        ByteBuffer cut = payload("test_state");
        assertThrows(ProtocolException.class, () -> Messages.decodeTestState(cut.slice(0, cut.remaining() - 1)));
    }

    @Test
    void aFrameWhoseLengthDoesNotMatchItsSizeIsRefused() {
        ByteBuffer payload = payload("frame");
        assertThrows(ProtocolException.class, () -> Messages.decodeFrameSize(payload.slice(0, 8), payload.remaining() - 1));
        ByteBuffer zeroWide = ByteBuffer.wrap(new byte[] {0, 0, 0, 0, 1, 0, 0, 0});
        assertThrows(ProtocolException.class, () -> Messages.decodeFrameSize(zeroWide, 8));
    }

    @Test
    void aHelloWhoseTokenLengthIsWrongIsRefused() {
        ByteBuffer payload = payload("hello");
        assertThrows(ProtocolException.class, () -> Messages.decodeHello(payload.slice(0, payload.remaining() - 1)));
    }

    /** The payload of an example: the bytes after its length and type. */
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
