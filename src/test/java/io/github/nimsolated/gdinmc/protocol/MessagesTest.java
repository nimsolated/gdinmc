package io.github.nimsolated.gdinmc.protocol;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages.CanvasFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewBounds;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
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
        assertArrayEquals(examples.get("hello"), bytes(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, "abc123", 0x000a0b2cL))));
        assertEquals(new Hello(Messages.PROTOCOL_VERSION, "abc123", 0x000a0b2cL), Messages.decodeHello(payload("hello")));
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
        assertArrayEquals(examples.get("frame_bytes_credit"), bytes(Messages.encodeFrameBytesCredit()));
    }

    @Test
    void windowRectMatchesTheExample() throws ProtocolException {
        WindowRect rect = new WindowRect(-8, 23, 1920, 1080);
        assertArrayEquals(examples.get("window_rect"), bytes(Messages.encodeWindowRect(rect)));
        assertEquals(rect, Messages.decodeWindowRect(payload("window_rect")));
    }

    @Test
    void viewMatchesTheExample() {
        float[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
        assertArrayEquals(examples.get("view"),
                bytes(Messages.encodeView(7, 4, 2, new float[] {1, 2, 3}, identity, -0.5f, 0.75f, -0.25f, 0.5f, 0.05f, 256)));
    }

    @Test
    void viewBoundsMatchTheExample() throws ProtocolException {
        ViewBounds bounds = Messages.decodeViewBounds(payload("view_bounds"));
        assertEquals(ViewBounds.BOXES, bounds.kind());
        assertArrayEquals(new float[] {-1, -2, -3, 4, 5, 6, 16, 0, 16, 17, 1, 17}, bounds.boxes());
    }

    @Test
    void viewBoundsWithAnUnknownKindOrAWrongCountAreRefusedAndABrokenBoxIsEverywhere() throws ProtocolException {
        ByteBuffer unknown = copyOf(payload("view_bounds"));
        unknown.put(0, (byte) 3);
        assertThrows(ProtocolException.class, () -> Messages.decodeViewBounds(unknown));
        ByteBuffer nothingWithBoxes = copyOf(payload("view_bounds"));
        nothingWithBoxes.put(0, (byte) ViewBounds.NOTHING);
        assertThrows(ProtocolException.class, () -> Messages.decodeViewBounds(nothingWithBoxes));
        ByteBuffer oneTooMany = copyOf(payload("view_bounds"));
        oneTooMany.order(ByteOrder.LITTLE_ENDIAN).putShort(1, (short) 3);
        assertThrows(ProtocolException.class, () -> Messages.decodeViewBounds(oneTooMany));
        // The second box's min y, the 3 bytes of kind and count and 7 floats in.
        int secondMinY = Messages.VIEW_BOUNDS_HEAD_BYTES + 7 * 4;
        ByteBuffer inside = copyOf(payload("view_bounds"));
        inside.order(ByteOrder.LITTLE_ENDIAN).putFloat(secondMinY, Float.NaN);
        assertEquals(ViewBounds.EVERYWHERE, Messages.decodeViewBounds(inside).kind());
        ByteBuffer turned = copyOf(payload("view_bounds"));
        turned.order(ByteOrder.LITTLE_ENDIAN).putFloat(secondMinY, 9);
        assertEquals(ViewBounds.EVERYWHERE, Messages.decodeViewBounds(turned).kind());
        assertEquals(ViewBounds.NOTHING, Messages.decodeViewBounds(ByteBuffer.wrap(new byte[] {0, 0, 0})).kind());
    }

    @Test
    void viewFrameHeaderThenColourAndDepthMatchTheExample() throws ProtocolException {
        byte[] pictures = HexFormat.of().parseHex("ff00008000ff00ff0a0b0c00ffffff00");
        ViewFrameHead head = new ViewFrameHead(7, 2, 1);
        ByteBuffer message = ByteBuffer.allocate(examples.get("view_frame").length).put(Messages.encodeViewFrameHeader(head)).put(pictures);
        assertArrayEquals(examples.get("view_frame"), message.array());

        ByteBuffer payload = payload("view_frame");
        assertEquals(head, Messages.decodeViewFrameHead(payload.slice(0, Messages.VIEW_FRAME_HEAD_BYTES), payload.remaining()));
    }

    @Test
    void aViewFrameWhoseLengthDoesNotMatchItsSizeIsRefused() {
        ByteBuffer payload = payload("view_frame");
        assertThrows(ProtocolException.class,
                () -> Messages.decodeViewFrameHead(payload.slice(0, Messages.VIEW_FRAME_HEAD_BYTES), payload.remaining() - 4));
        // A size whose bytes overflow an int must not wrap round to the message's length.
        ByteBuffer huge = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(7).putInt(16_384).putInt(16_384).flip();
        assertThrows(ProtocolException.class, () -> Messages.decodeViewFrameHead(huge, Messages.VIEW_FRAME_HEAD_BYTES));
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
    void pictureScaleMatchesTheExample() {
        assertArrayEquals(examples.get("picture_scale"), bytes(Messages.encodePictureScale(2)));
    }

    @Test
    void gameControlMatchesTheExamples() {
        assertArrayEquals(examples.get("stop_game"), bytes(Messages.encodeStopGame()));
        assertArrayEquals(examples.get("game_suspend"), bytes(Messages.encodeGameSuspend(true)));
    }

    @Test
    void mouseModeMatchesTheExample() throws ProtocolException {
        assertTrue(Messages.decodeMouseMode(payload("mouse_mode")));
        assertThrows(ProtocolException.class, () -> Messages.decodeMouseMode(ByteBuffer.allocate(2)));
    }

    @Test
    void canvasPlaceMatchesTheExample() throws ProtocolException {
        assertEquals(Messages.CANVAS_PANEL, Messages.decodeCanvasPlace(payload("canvas_place")));
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasPlace(ByteBuffer.allocate(2)));
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasPlace(ByteBuffer.wrap(new byte[] {3})));
    }

    @Test
    void shareOfferAndShareStateMatchTheExamples() throws ProtocolException {
        assertArrayEquals(examples.get("share_offer"),
                bytes(Messages.encodeShareOffer(Messages.POOL_CANVAS, 5, Messages.SHARE_D3D12, HexFormat.of().parseHex("c385010000000000"),
                        1280, 720)));
        assertEquals(new Messages.ShareState(Messages.POOL_CANVAS, false, "no RenderingDevice"), Messages.decodeShareState(payload("share_state")));
        ByteBuffer payload = payload("share_state");
        assertThrows(ProtocolException.class, () -> Messages.decodeShareState(payload.slice(0, payload.remaining() - 1)));
        assertThrows(ProtocolException.class, () -> Messages.decodeShareState(ByteBuffer.allocate(2)));
    }

    @Test
    void thePoolsMessagesMatchTheExamples() throws ProtocolException {
        Messages.SharePool pool = Messages.decodeSharePool(payload("share_pool"));
        assertEquals(Messages.POOL_WORLD, pool.pool());
        assertEquals(5, pool.generation());
        assertEquals(1280, pool.width());
        assertEquals(720, pool.height());
        assertArrayEquals(new long[] {3735552, 3997696}, pool.memoryBytes());
        assertEquals(2, pool.images());
        assertArrayEquals(new long[] {0x1a4, 0x1a8}, pool.handles());
        assertEquals(1, pool.slots());
        ByteBuffer poolPayload = payload("share_pool");
        assertThrows(ProtocolException.class, () -> Messages.decodeSharePool(poolPayload.slice(0, poolPayload.remaining() - 1)));
        Messages.ViewShared shared = Messages.decodeViewShared(payload("view_shared"));
        assertEquals(7, shared.view());
        assertEquals(5, shared.generation());
        assertEquals(2, shared.slot());
        assertEquals(640, shared.width());
        assertEquals(360, shared.height());
        assertEquals(Messages.SHARE_DIGEST_BYTES, shared.digest().length);
        assertEquals(31, shared.digest()[31]);
        ByteBuffer sharedPayload = payload("view_shared");
        assertThrows(ProtocolException.class, () -> Messages.decodeViewShared(sharedPayload.slice(0, sharedPayload.remaining() - 1)));
        Messages.CanvasShared canvas = Messages.decodeCanvasShared(payload("canvas_shared"));
        assertEquals(List.of(5, 2, 3, 4, 2, 1, 1280, 720), List.of(canvas.generation(), canvas.slot(), canvas.x(), canvas.y(), canvas.width(),
                canvas.height(), canvas.windowWidth(), canvas.windowHeight()));
        assertArrayEquals(shared.digest(), canvas.digest());
        Messages.FrameShared frame = Messages.decodeFrameShared(payload("frame_shared"));
        assertEquals(List.of(5, 2, 640, 360), List.of(frame.generation(), frame.slot(), frame.width(), frame.height()));
        assertArrayEquals(shared.digest(), frame.digest());
        ByteBuffer framePayload = payload("frame_shared");
        assertThrows(ProtocolException.class, () -> Messages.decodeFrameShared(framePayload.slice(0, framePayload.remaining() - 1)));
        ByteBuffer canvasPayload = payload("canvas_shared");
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasShared(canvasPayload.slice(0, canvasPayload.remaining() - 1)));
        assertArrayEquals(examples.get("share_result"), bytes(Messages.encodeShareResult(Messages.POOL_CANVAS, 5, false, "GL read other bytes")));
        assertArrayEquals(examples.get("slot_return"), bytes(Messages.encodeSlotReturn(Messages.POOL_CANVAS, 5, 3)));
    }

    @Test
    void cursorShapeMatchesTheExample() throws ProtocolException {
        assertEquals(1, Messages.decodeCursorShape(payload("cursor_shape")));
        assertThrows(ProtocolException.class, () -> Messages.decodeCursorShape(ByteBuffer.allocate(2)));
        assertThrows(ProtocolException.class, () -> Messages.decodeCursorShape(ByteBuffer.wrap(new byte[] {17})));
    }

    @Test
    void canvasFramesMatchTheExamples() throws ProtocolException {
        ByteBuffer payload = payload("canvas_frame");
        assertEquals(new CanvasFrameHead(3, 4, 2, 1, 1280, 720), Messages.decodeCanvasFrameHead(payload.slice(0, 24), payload.remaining()));
        ByteBuffer unchanged = payload("canvas_frame_unchanged");
        assertTrue(Messages.decodeCanvasFrameHead(unchanged.slice(0, 24), unchanged.remaining()).unchanged());
    }

    @Test
    void aCanvasFrameOutsideItsWindowOrOfTheWrongLengthIsRefused() {
        ByteBuffer payload = payload("canvas_frame");
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasFrameHead(payload.slice(0, 24), payload.remaining() - 1));
        ByteBuffer pastTheEdge = copyOf(payload("canvas_frame")).order(ByteOrder.LITTLE_ENDIAN).putInt(0, 1279);
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasFrameHead(pastTheEdge.slice(0, 24), payload.remaining()));
        ByteBuffer flat = copyOf(payload("canvas_frame")).order(ByteOrder.LITTLE_ENDIAN).putInt(12, 0);
        assertThrows(ProtocolException.class, () -> Messages.decodeCanvasFrameHead(flat.slice(0, 24), 24));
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

    /** A copy to change, since an example's payload shares the example's bytes. */
    private static ByteBuffer copyOf(ByteBuffer payload) {
        return ByteBuffer.allocate(payload.remaining()).put(payload).flip();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }
}
