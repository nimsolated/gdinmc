package io.github.nimsolated.gdinmc.protocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * GDinMC's wire format, shared with the Bridge's {@code bridge_protocol.gd}. Every message is {@code [u32 length][u8 type][payload]},
 * little-endian, where the length counts the type byte and the payload. Strings are a u16 byte count followed by UTF-8. A modifiers
 * byte uses GLFW's bits: Shift 1, Ctrl 2, Alt 4, Meta 8. Positions are window pixels.
 * {@code bridge/test/protocol_examples.txt} pins the bytes for both sides.
 */
public final class Messages {

    public static final int PROTOCOL_VERSION = 16;
    public static final int LENGTH_BYTES = 4;
    public static final int HEADER_BYTES = LENGTH_BYTES + 1;
    /** The width and height that open a FRAME payload, before its pixels. */
    public static final int FRAME_SIZE_BYTES = 8;

    public static final byte HELLO = 1;
    public static final byte FRAME = 2;
    // 3 and 106 were the client test run's TEST_STATE and TEST_COMMAND. Never reuse them: protocol 3 Bridges still know them.
    /** Whether Godot captures the mouse, as its freelook does. */
    public static final byte MOUSE_MODE = 4;
    /** The shape Godot gives its pointer, numbered as DisplayServer.CursorShape numbers it. */
    public static final byte CURSOR_SHAPE = 5;
    /** On a view link: the game's picture of its world for a VIEW, its colour then its depth. */
    public static final byte VIEW_FRAME = 6;
    /** On a view link: the box the game draws in, 20 times a second, so Minecraft asks only for the part of the screen it covers. */
    public static final byte VIEW_BOUNDS = 7;
    /**
     * [P] On a view link: where the game's 2D shows, one of {@link #CANVAS_NONE}, {@link #CANVAS_SCREEN} and {@link #CANVAS_PANEL}, sent
     * when it changes. Its pictures come as FRAMEs, one for each FRAME_CREDIT, which the game holds while it has no 2D to show.
     */
    public static final byte CANVAS_PLACE = 8;
    /** No CanvasItem of the game's root viewport is visible. */
    public static final int CANVAS_NONE = 0;
    /** Over Minecraft's screen, as the scene's root is 3D, so the picture is clear where the world shows through. */
    public static final int CANVAS_SCREEN = 1;
    /** On the Editor Monitor's panel, as the scene's root is a 2D or Control node. */
    public static final int CANVAS_PANEL = 2;
    /**
     * [P] On a view link: the game's answer to a SHARE_OFFER, whether it shares the pictures of the offer's pool on the GPU and, if not,
     * why. The mod logs the reason once and keeps reading the pictures that come over the view link.
     */
    public static final byte SHARE_STATE = 9;
    /**
     * [P] On a view link: the game's pool of shared images, an image in each of the pool's formats for each slot, sized for the largest
     * picture the SHARE_OFFER asked for, and their handles in the game's process, which the mod pulls and imports. It carries its offer's
     * generation, as do the pictures, SHARE_RESULT and SLOT_RETURNs about it, so each side drops a message about a pool a newer offer
     * replaced. Every share message names its pool, {@link #POOL_WORLD} or {@link #POOL_CANVAS}.
     */
    public static final byte SHARE_POOL = 10;
    /**
     * [P] On a view link: a picture for a VIEW that the game copied into a slot of its pool, which the mod shows from there until it
     * returns the slot. A pool's first carries the SHA-256 of its colour and depth rows, which the mod checks against what GL reads.
     */
    public static final byte VIEW_SHARED = 11;
    /**
     * [P] On a view link: the game's 2D for a FRAME_CREDIT, only the rect of its window that may hold some, or a zero-size rect when
     * it is as in the last one.
     */
    public static final byte CANVAS_FRAME = 12;
    /**
     * [P] On a view link: the game's 2D for a FRAME_CREDIT, copied into the top left of a slot of the 2D's pool, and where it sits in the
     * window. A pool's first carries the SHA-256 of its rows, which the mod checks before it shows the slot.
     */
    public static final byte CANVAS_SHARED = 13;
    /**
     * [P] On the editor's link: the editor's picture for a FRAME_CREDIT, copied into the top left of a slot of the editor's pool. A
     * pool's first carries the SHA-256 of its rows, which the mod checks before it uses the slot.
     */
    public static final byte FRAME_SHARED = 14;
    public static final byte FRAME_CREDIT = 101;
    public static final byte WINDOW_RECT = 102;
    public static final byte KEY = 103;
    public static final byte MOUSE_BUTTON = 104;
    public static final byte MOUSE_MOTION = 105;
    /** How far the mouse moved while Godot captures it. */
    public static final byte MOUSE_RELATIVE = 107;
    /** Asks the editor to quit as its own window's close button would, save prompt included. */
    public static final byte QUIT_REQUEST = 108;
    /** The divisor of each side of the frames that follow: 1 for full size, 2 for half. */
    public static final byte PICTURE_SCALE = 109;
    /** Asks the editor to stop the running game, as its Stop button would. */
    public static final byte STOP_GAME = 110;
    /** Whether the running game is paused with the world: 1 to pause, 0 to go on. */
    public static final byte GAME_SUSPEND = 111;
    /** On a view link: where the game's world camera stands for its next picture, and how it sees. */
    public static final byte VIEW = 112;
    /**
     * [P] On a view link: the image handles Minecraft's GL can import, as {@link #SHARE_D3D12} and {@link #SHARE_OPAQUE_FD} bits, and
     * the id of the GPU it draws on, which a game must match to share its pictures. The mod offers again when its window's size changes,
     * with the next generation, and the game replaces its pool.
     */
    public static final byte SHARE_OFFER = 113;
    /** A D3D12 resource's NT handle, which GL_EXT_memory_object_win32 imports. Its adapter id is the GPU's 8-byte LUID. */
    public static final int SHARE_D3D12 = 1;
    /** A Vulkan image's opaque fd, which GL_EXT_memory_object_fd imports. Its adapter id is the device UUID, then the driver UUID. */
    public static final int SHARE_OPAQUE_FD = 2;
    /** The longest adapter id a SHARE_OFFER carries. */
    public static final int MAX_ADAPTER_ID_BYTES = 32;
    /** [P] A game's pool for its world's pictures: a colour and a depth image in each slot. */
    public static final int POOL_WORLD = 0;
    /** [P] A game's pool for its 2D over Minecraft's screen: a colour image in each slot. */
    public static final int POOL_CANVAS = 1;
    /** [P] The editor's pool for its pictures: a colour image in each slot. */
    public static final int POOL_EDITOR = 2;
    /** The most images a slot holds. */
    public static final int MAX_POOL_IMAGES = 2;
    /** [P] On a view link: whether the mod imported the game's pool and read its first picture right, and if not, why. */
    public static final byte SHARE_RESULT = 114;
    /** [P] On a view link: the mod no longer reads a slot of the pool, so the game may copy into it again. */
    public static final byte SLOT_RETURN = 115;
    /**
     * [P] On the editor's link: a FRAME_CREDIT whose picture comes as a FRAME even while the editor shares its pictures, as Watching
     * encodes its bytes.
     */
    public static final byte FRAME_BYTES_CREDIT = 116;
    /** The most slots a SHARE_POOL holds. */
    public static final int MAX_POOL_SLOTS = 8;
    /** A SHA-256, which a pool's first VIEW_SHARED carries. */
    public static final int SHARE_DIGEST_BYTES = 32;
    public static final int MAX_SHARE_POOL_BYTES = 1 + 1 + 2 + 2 + 1 + 1 + MAX_POOL_IMAGES * 8 * (1 + MAX_POOL_SLOTS);
    public static final int MAX_VIEW_SHARED_BYTES = 4 + 1 + 1 + 2 + 2 + 1 + SHARE_DIGEST_BYTES;
    public static final int MAX_CANVAS_SHARED_BYTES = 1 + 1 + 24 + 1 + SHARE_DIGEST_BYTES;
    public static final int MAX_FRAME_SHARED_BYTES = 1 + 1 + 8 + 1 + SHARE_DIGEST_BYTES;
    /** The longest SHARE_STATE payload the mod reads: a pool, a flag and a short reason. */
    public static final int MAX_SHARE_STATE_BYTES = 1 + 1 + 2 + 512;

    /** The view id, width and height that open a VIEW_FRAME payload, before its colour and depth. */
    public static final int VIEW_FRAME_HEAD_BYTES = 12;
    /** A CANVAS_FRAME's head: the rect's x, y, width and height, then the window's width and height. */
    public static final int CANVAS_FRAME_HEAD_BYTES = 24;
    /** A VIEW_BOUNDS payload starts with its kind and its count of boxes, each of six floats. */
    public static final int VIEW_BOUNDS_HEAD_BYTES = 1 + 2;
    public static final int VIEW_BOUNDS_BOX_BYTES = 6 * 4;
    /** [P] The most boxes a VIEW_BOUNDS holds. A game with more sends one box round them all. */
    public static final int MAX_VIEW_BOUNDS_BOXES = 64;

    /** Godot's last DisplayServer.CursorShape, CURSOR_HELP. */
    public static final int MAX_CURSOR_SHAPE = 16;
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

    /** {@code editorWindow} is the editor window's native handle, an HWND on Windows, or 0 when the Bridge has none. */
    public record Hello(int protocolVersion, String token, long editorWindow) {
    }

    public record FrameSize(int width, int height) {

        public int pixelBytes() {
            return width * height * 4;
        }
    }

    public record WindowRect(int x, int y, int width, int height) {
    }

    /** Where a picture of a game's 2D sits in the game's window, and that window's size. */
    public interface CanvasArea {

        int x();

        int y();

        int width();

        int height();

        int windowWidth();

        int windowHeight();
    }

    /** Where a CANVAS_FRAME's pixels sit in the game's window, and that window's size. */
    public record CanvasFrameHead(int x, int y, int width, int height, int windowWidth, int windowHeight) implements CanvasArea {

        public int pixelBytes() {
            return width * height * 4;
        }

        /** An answer that says the 2D is as in the last picture, which carries no pixels. */
        public boolean unchanged() {
            return width == 0;
        }
    }

    /** A game's answer to a SHARE_OFFER for {@code pool}: {@code reason} says why it does not share, and is empty when it does. */
    public record ShareState(int pool, boolean shared, String reason) {
    }

    /**
     * A game's {@code pool} for the offer of {@code generation}: its slots' images are {@code width}x{@code height}, one in each format.
     * {@code memoryBytes} holds what an image in each format takes, and {@code handles} holds each slot's handles in turn.
     */
    public record SharePool(int pool, int generation, int width, int height, long[] memoryBytes, long[] handles) {

        public int images() {
            return memoryBytes.length;
        }

        public int slots() {
            return handles.length / memoryBytes.length;
        }
    }

    /** A picture in a slot of a pool, in its top left {@code width}x{@code height}. {@code digest} is empty but for a pool's first. */
    public interface Shared {

        int generation();

        int slot();

        int width();

        int height();

        byte[] digest();
    }

    /** A picture for a VIEW in a slot of the world's pool. */
    public record ViewShared(int view, int generation, int slot, int width, int height, byte[] digest) implements Shared {
    }

    /** The editor's picture in a slot of the editor's pool. */
    public record FrameShared(int generation, int slot, int width, int height, byte[] digest) implements Shared {
    }

    /** The game's 2D in a slot of the 2D's pool, which shows at {@code x}, {@code y} of a window of {@code windowWidth}x{@code windowHeight}. */
    public record CanvasShared(int generation, int slot, int x, int y, int width, int height, int windowWidth, int windowHeight, byte[] digest)
            implements Shared, CanvasArea {
    }

    /**
     * What the game draws, in its world's space: {@link #NOTHING}, what is inside some {@link #BOXES}, or {@link #EVERYWHERE}, as when its
     * environment draws a sky. {@code boxes} holds each box's min and max corner, six floats a box, and is empty for the other kinds.
     */
    public record ViewBounds(int kind, float[] boxes) {

        public static final int NOTHING = 0;
        public static final int BOXES = 1;
        public static final int EVERYWHERE = 2;

        public int count() {
            return boxes.length / 6;
        }
    }

    /** A VIEW_FRAME's head: the VIEW it answers and its size. Colour and depth follow, each 4 bytes a pixel. */
    public record ViewFrameHead(int view, int width, int height) {

        /** The bytes of the colour, and as many again of the depth. */
        public int pictureBytes() {
            return width * height * 4;
        }
    }

    /**
     * A key as Godot's {@code InputEventKey}: {@code keycode} is a Godot {@code Key} (0 for a character with no key), {@code unicode} the
     * character it typed (0 for none) and {@code location} a Godot {@code KeyLocation}.
     */
    /**
     * {@code keycode} is where the key sits on a US keyboard, and {@code label} is its character on the player's layout, as Godot's
     * {@code key_label}, or {@link GodotKeys#NONE} for a key without one.
     */
    public record Key(int keycode, int label, int unicode, int location, boolean pressed, boolean echo, int modifiers) {
    }

    /** {@code button} is a Godot {@code MouseButton}; {@code factor} is how far a wheel turned, 1 for other buttons. */
    public record MouseButton(int button, boolean pressed, boolean doubleClick, int modifiers, int x, int y, float factor) {
    }

    public record MouseMotion(int modifiers, int x, int y) {
    }

    public record MouseRelative(int modifiers, int dx, int dy) {
    }

    private Messages() {
    }

    public static ByteBuffer encodeHello(Hello hello) {
        byte[] token = hello.token().getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(HELLO, 4 + 2 + token.length + 8);
        message.putInt(hello.protocolVersion()).putShort((short) token.length).put(token).putLong(hello.editorWindow());
        return message.flip();
    }

    /**
     * {@code width} and {@code height} are the largest picture the mod will ask for, which the pool's images take. {@code generation}
     * counts the offers to one game, modulo 256.
     */
    public static ByteBuffer encodeShareOffer(int pool, int generation, int kinds, byte[] adapterId, int width, int height) {
        if (adapterId.length > MAX_ADAPTER_ID_BYTES) {
            throw new IllegalArgumentException("An adapter id of %d bytes".formatted(adapterId.length));
        }
        ByteBuffer message = message(SHARE_OFFER, 4 + adapterId.length + 4);
        message.put((byte) pool).put((byte) generation).put((byte) kinds).put((byte) adapterId.length).put(adapterId).putShort((short) width)
                .putShort((short) height);
        return message.flip();
    }

    public static ByteBuffer encodeShareResult(int pool, int generation, boolean ok, String reason) {
        byte[] text = reason.getBytes(StandardCharsets.UTF_8);
        ByteBuffer message = message(SHARE_RESULT, 3 + 2 + text.length);
        message.put((byte) pool).put((byte) generation).put((byte) (ok ? 1 : 0)).putShort((short) text.length).put(text);
        return message.flip();
    }

    public static ByteBuffer encodeSlotReturn(int pool, int generation, int slot) {
        return message(SLOT_RETURN, 3).put((byte) pool).put((byte) generation).put((byte) slot).flip();
    }

    public static ByteBuffer encodeKey(Key key) {
        ByteBuffer message = message(KEY, 15);
        message.putInt(key.keycode()).putInt(key.label()).putInt(key.unicode()).put((byte) key.location()).put(flags(key.pressed(), key.echo()))
                .put((byte) key.modifiers());
        return message.flip();
    }

    public static ByteBuffer encodeMouseButton(MouseButton button) {
        ByteBuffer message = message(MOUSE_BUTTON, 15);
        message.put((byte) button.button()).put(flags(button.pressed(), button.doubleClick())).put((byte) button.modifiers())
                .putInt(button.x()).putInt(button.y()).putFloat(button.factor());
        return message.flip();
    }

    public static ByteBuffer encodeMouseMotion(MouseMotion motion) {
        ByteBuffer message = message(MOUSE_MOTION, 9);
        message.put((byte) motion.modifiers()).putInt(motion.x()).putInt(motion.y());
        return message.flip();
    }

    public static ByteBuffer encodeQuitRequest() {
        return message(QUIT_REQUEST, 0).flip();
    }

    public static ByteBuffer encodePictureScale(int divisor) {
        return message(PICTURE_SCALE, 1).put((byte) divisor).flip();
    }

    public static ByteBuffer encodeStopGame() {
        return message(STOP_GAME, 0).flip();
    }

    public static ByteBuffer encodeGameSuspend(boolean suspended) {
        return message(GAME_SUSPEND, 1).put((byte) (suspended ? 1 : 0)).flip();
    }

    public static ByteBuffer encodeMouseRelative(MouseRelative motion) {
        ByteBuffer message = message(MOUSE_RELATIVE, 9);
        message.put((byte) motion.modifiers()).putInt(motion.dx()).putInt(motion.dy());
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

    public static ByteBuffer encodeFrameBytesCredit() {
        return message(FRAME_BYTES_CREDIT, 0).flip();
    }

    public static ByteBuffer encodeWindowRect(WindowRect rect) {
        ByteBuffer message = message(WINDOW_RECT, 16);
        message.putInt(rect.x()).putInt(rect.y()).putInt(rect.width()).putInt(rect.height());
        return message.flip();
    }

    /**
     * A VIEW: the picture's id and size, the camera's place in the game's space and its basis as Godot's x, y and z axes, the tangents
     * at which the picture's left, right, bottom and top edges lie, and its near and far planes. A VIEW of size 0x0 only moves the
     * camera, which carries the game's listener, and asks for no picture.
     */
    public static ByteBuffer encodeView(int view, int width, int height, float[] origin, float[] basis, float tanLeft, float tanRight,
            float tanBottom, float tanTop, float near, float far) {
        ByteBuffer message = message(VIEW, 12 + 3 * 4 + 9 * 4 + 6 * 4);
        message.putInt(view).putInt(width).putInt(height);
        for (float value : origin) {
            message.putFloat(value);
        }
        for (float value : basis) {
            message.putFloat(value);
        }
        return message.putFloat(tanLeft).putFloat(tanRight).putFloat(tanBottom).putFloat(tanTop).putFloat(near).putFloat(far).flip();
    }

    /** Only the header: the colour and then the depth follow it. */
    public static ByteBuffer encodeViewFrameHeader(ViewFrameHead head) {
        ByteBuffer header = ByteBuffer.allocate(HEADER_BYTES + VIEW_FRAME_HEAD_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(1 + VIEW_FRAME_HEAD_BYTES + 2 * head.pictureBytes()).put(VIEW_FRAME).putInt(head.view()).putInt(head.width())
                .putInt(head.height());
        return header.flip();
    }

    /** Reads the id and size that open a VIEW_FRAME payload and checks they account for the rest of it. */
    public static ViewFrameHead decodeViewFrameHead(ByteBuffer head, int payloadLength) throws ProtocolException {
        head.order(ByteOrder.LITTLE_ENDIAN);
        int view = head.getInt();
        int width = head.getInt();
        int height = head.getInt();
        if (width <= 0 || height <= 0 || width > MAX_FRAME_SIDE || height > MAX_FRAME_SIDE) {
            throw new ProtocolException("VIEW_FRAME has an impossible size %dx%d".formatted(width, height));
        }
        if (payloadLength != VIEW_FRAME_HEAD_BYTES + 8L * width * height) {
            throw new ProtocolException("VIEW_FRAME's length does not match its %dx%d size".formatted(width, height));
        }
        return new ViewFrameHead(view, width, height);
    }

    /** Reads a VIEW_BOUNDS payload, the bytes after the type byte. A box that is not finite, or turned inside out, counts as everywhere. */
    public static ViewBounds decodeViewBounds(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < VIEW_BOUNDS_HEAD_BYTES) {
            throw new ProtocolException("VIEW_BOUNDS has %d bytes".formatted(payload.remaining()));
        }
        int kind = payload.get();
        int count = Short.toUnsignedInt(payload.getShort());
        if (kind < ViewBounds.NOTHING || kind > ViewBounds.EVERYWHERE || (kind == ViewBounds.BOXES) != (count > 0)
                || count > MAX_VIEW_BOUNDS_BOXES || payload.remaining() != count * VIEW_BOUNDS_BOX_BYTES) {
            throw new ProtocolException("VIEW_BOUNDS has kind %d with %d boxes in %d bytes".formatted(kind, count, payload.remaining()));
        }
        float[] boxes = new float[count * 6];
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = payload.getFloat();
        }
        for (int box = 0; box < boxes.length; box += 6) {
            for (int axis = 0; axis < 3; axis++) {
                if (!(Float.isFinite(boxes[box + axis]) && Float.isFinite(boxes[box + 3 + axis]) && boxes[box + axis] <= boxes[box + 3 + axis])) {
                    return new ViewBounds(ViewBounds.EVERYWHERE, new float[0]);
                }
            }
        }
        return new ViewBounds(kind, boxes);
    }

    /** Reads a HELLO payload, the bytes after the type byte. */
    public static Hello decodeHello(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 6) {
            throw new ProtocolException("HELLO is too short");
        }
        int version = payload.getInt();
        int tokenBytes = Short.toUnsignedInt(payload.getShort());
        // Protocol 1 had no window handle. Reading it anyway lets the version check name the mismatch.
        if (payload.remaining() != tokenBytes && payload.remaining() != tokenBytes + 8) {
            throw new ProtocolException("HELLO's token length does not match the message");
        }
        byte[] token = new byte[tokenBytes];
        payload.get(token);
        long editorWindow = payload.hasRemaining() ? payload.getLong() : 0;
        return new Hello(version, new String(token, StandardCharsets.UTF_8), editorWindow);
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

    /** Reads a CANVAS_FRAME's head, {@code payloadLength} being the whole payload's, pixels included. */
    public static CanvasFrameHead decodeCanvasFrameHead(ByteBuffer head, int payloadLength) throws ProtocolException {
        head.order(ByteOrder.LITTLE_ENDIAN);
        CanvasFrameHead read = new CanvasFrameHead(head.getInt(), head.getInt(), head.getInt(), head.getInt(), head.getInt(),
                head.getInt());
        boolean unchanged = read.width() == 0 && read.height() == 0;
        if (read.windowWidth() <= 0 || read.windowHeight() <= 0 || read.windowWidth() > MAX_FRAME_SIDE
                || read.windowHeight() > MAX_FRAME_SIDE || !unchanged && (read.width() <= 0 || read.height() <= 0 || read.x() < 0
                || read.y() < 0 || read.x() > read.windowWidth() - read.width() || read.y() > read.windowHeight() - read.height())) {
            throw new ProtocolException("CANVAS_FRAME has an impossible rect %d, %d, %dx%d in a %dx%d window".formatted(read.x(), read.y(),
                    read.width(), read.height(), read.windowWidth(), read.windowHeight()));
        }
        if (payloadLength != CANVAS_FRAME_HEAD_BYTES + read.pixelBytes()) {
            throw new ProtocolException("CANVAS_FRAME's length does not match its %dx%d rect".formatted(read.width(), read.height()));
        }
        return read;
    }

    /** Reads a WINDOW_RECT payload. */
    public static WindowRect decodeWindowRect(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() != 16) {
            throw new ProtocolException("WINDOW_RECT has the wrong length");
        }
        return new WindowRect(payload.getInt(), payload.getInt(), payload.getInt(), payload.getInt());
    }

    /** Reads a MOUSE_MODE payload: whether Godot captures the mouse. */
    public static boolean decodeMouseMode(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 1) {
            throw new ProtocolException("MOUSE_MODE has the wrong length");
        }
        return payload.get() != 0;
    }

    /** Reads a SHARE_STATE payload, the bytes after the type byte. */
    public static ShareState decodeShareState(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 4 || payload.remaining() != 4 + Short.toUnsignedInt(payload.getShort(payload.position() + 2))) {
            throw new ProtocolException("SHARE_STATE's reason length does not match the message");
        }
        int pool = Byte.toUnsignedInt(payload.get());
        boolean shared = payload.get() != 0;
        byte[] reason = new byte[Short.toUnsignedInt(payload.getShort())];
        payload.get(reason);
        return new ShareState(pool, shared, new String(reason, StandardCharsets.UTF_8));
    }

    /** Reads a SHARE_POOL payload, the bytes after the type byte. */
    public static SharePool decodeSharePool(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 8) {
            throw new ProtocolException("SHARE_POOL is too short");
        }
        int pool = Byte.toUnsignedInt(payload.get());
        int generation = Byte.toUnsignedInt(payload.get());
        int width = Short.toUnsignedInt(payload.getShort());
        int height = Short.toUnsignedInt(payload.getShort());
        int slots = Byte.toUnsignedInt(payload.get());
        int images = Byte.toUnsignedInt(payload.get());
        if (slots < 1 || slots > MAX_POOL_SLOTS || images < 1 || images > MAX_POOL_IMAGES
                || payload.remaining() != images * 8 * (1 + slots) || width < 1 || height < 1) {
            throw new ProtocolException("SHARE_POOL of %d slots of %d images at %dx%d does not match the message".formatted(slots, images,
                    width, height));
        }
        long[] memoryBytes = new long[images];
        for (int i = 0; i < memoryBytes.length; i++) {
            memoryBytes[i] = payload.getLong();
            if (memoryBytes[i] < 1) {
                throw new ProtocolException("SHARE_POOL gives an image no memory");
            }
        }
        long[] handles = new long[images * slots];
        for (int i = 0; i < handles.length; i++) {
            handles[i] = payload.getLong();
        }
        return new SharePool(pool, generation, width, height, memoryBytes, handles);
    }

    /** Reads a VIEW_SHARED payload, the bytes after the type byte. */
    public static ViewShared decodeViewShared(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 11) {
            throw new ProtocolException("VIEW_SHARED is too short");
        }
        int view = payload.getInt();
        int generation = Byte.toUnsignedInt(payload.get());
        int slot = Byte.toUnsignedInt(payload.get());
        int width = Short.toUnsignedInt(payload.getShort());
        int height = Short.toUnsignedInt(payload.getShort());
        int digestBytes = Byte.toUnsignedInt(payload.get());
        if ((digestBytes != 0 && digestBytes != SHARE_DIGEST_BYTES) || payload.remaining() != digestBytes || width < 1 || height < 1) {
            throw new ProtocolException("VIEW_SHARED of %dx%d with a %d-byte digest does not match the message".formatted(width, height,
                    digestBytes));
        }
        byte[] digest = new byte[digestBytes];
        payload.get(digest);
        return new ViewShared(view, generation, slot, width, height, digest);
    }

    /** Reads a FRAME_SHARED payload, the bytes after the type byte. */
    public static FrameShared decodeFrameShared(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 11) {
            throw new ProtocolException("FRAME_SHARED is too short");
        }
        int generation = Byte.toUnsignedInt(payload.get());
        int slot = Byte.toUnsignedInt(payload.get());
        int width = payload.getInt();
        int height = payload.getInt();
        int digestBytes = Byte.toUnsignedInt(payload.get());
        if ((digestBytes != 0 && digestBytes != SHARE_DIGEST_BYTES) || payload.remaining() != digestBytes || width < 1 || height < 1) {
            throw new ProtocolException("FRAME_SHARED of %dx%d with a %d-byte digest does not match the message".formatted(width, height,
                    digestBytes));
        }
        byte[] digest = new byte[digestBytes];
        payload.get(digest);
        return new FrameShared(generation, slot, width, height, digest);
    }

    /** Reads a CANVAS_SHARED payload, the bytes after the type byte. */
    public static CanvasShared decodeCanvasShared(ByteBuffer payload) throws ProtocolException {
        payload.order(ByteOrder.LITTLE_ENDIAN);
        if (payload.remaining() < 27) {
            throw new ProtocolException("CANVAS_SHARED is too short");
        }
        int generation = Byte.toUnsignedInt(payload.get());
        int slot = Byte.toUnsignedInt(payload.get());
        int x = payload.getInt();
        int y = payload.getInt();
        int width = payload.getInt();
        int height = payload.getInt();
        int windowWidth = payload.getInt();
        int windowHeight = payload.getInt();
        int digestBytes = Byte.toUnsignedInt(payload.get());
        if ((digestBytes != 0 && digestBytes != SHARE_DIGEST_BYTES) || payload.remaining() != digestBytes || width < 1 || height < 1 || x < 0
                || y < 0 || x > windowWidth - width || y > windowHeight - height) {
            throw new ProtocolException("CANVAS_SHARED of %d, %d, %dx%d in a %dx%d window with a %d-byte digest does not match the message"
                    .formatted(x, y, width, height, windowWidth, windowHeight, digestBytes));
        }
        byte[] digest = new byte[digestBytes];
        payload.get(digest);
        return new CanvasShared(generation, slot, x, y, width, height, windowWidth, windowHeight, digest);
    }

    /** Reads a CANVAS_PLACE payload: one of {@link #CANVAS_NONE}, {@link #CANVAS_SCREEN} and {@link #CANVAS_PANEL}. */
    public static int decodeCanvasPlace(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 1) {
            throw new ProtocolException("CANVAS_PLACE has the wrong length");
        }
        int place = payload.get();
        if (place < CANVAS_NONE || place > CANVAS_PANEL) {
            throw new ProtocolException("CANVAS_PLACE has place %d".formatted(place));
        }
        return place;
    }

    /** Reads a CURSOR_SHAPE payload: one of Godot's DisplayServer.CursorShape numbers. */
    public static int decodeCursorShape(ByteBuffer payload) throws ProtocolException {
        if (payload.remaining() != 1) {
            throw new ProtocolException("CURSOR_SHAPE has the wrong length");
        }
        int shape = Byte.toUnsignedInt(payload.get());
        if (shape > MAX_CURSOR_SHAPE) {
            throw new ProtocolException("CURSOR_SHAPE %d is not one of Godot's".formatted(shape));
        }
        return shape;
    }

    /** Bit 0 is the first, bit 1 the second. */
    private static byte flags(boolean first, boolean second) {
        return (byte) ((first ? 1 : 0) | (second ? 2 : 0));
    }

    private static ByteBuffer message(byte type, int payloadBytes) {
        ByteBuffer message = ByteBuffer.allocate(HEADER_BYTES + payloadBytes).order(ByteOrder.LITTLE_ENDIAN);
        return message.putInt(1 + payloadBytes).put(type);
    }
}
