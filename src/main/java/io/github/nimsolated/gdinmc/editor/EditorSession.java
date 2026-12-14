package io.github.nimsolated.gdinmc.editor;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channel;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One Editor Process and its connection. The mod listens on a loopback port and the Bridge connects out, proving with the session
 * token that GDinMC started it. A reader thread fills the back frame buffer and swaps it with the front one, which the render thread
 * uploads. Frames are paced by credits: the Bridge sends one only after the mod asked, so a closed Editor Screen costs the editor nothing.
 *
 * <p>The frame buffers are direct buffers owned by this object, so they are freed with it and never while a thread still uses them.
 */
public final class EditorSession implements AutoCloseable {

    public enum State {
        STARTING, CONNECTED, ENDED
    }

    /** Godot's first start of a project imports it, which takes a while on a slow machine. */
    /**
     * Pictures the Bridge may capture before the mod has the first of them. With one, each picture waited for the last one's
     * whole round trip, about 55 ms on Forward+ with the read's two-frame delay. Four cover that at 60 frames a second.
     */
    public static final int CREDITS_IN_FLIGHT = 4;
    private static final long CONNECT_TIMEOUT_NANOS = 5L * 60 * 1_000_000_000L;
    private static final long ACCEPT_POLL_MILLIS = 100;
    /** How long a reset connection waits for Godot to exit, to tell a quit from a crash. */
    private static final long EXIT_WAIT_SECONDS = 5;
    /**
     * The Bridge dials 127.0.0.1. Not {@link InetAddress#getLoopbackAddress()}: the game runs with preferIPv6Addresses=system, which
     * makes that ::1 on Windows.
     */
    private static final byte[] IPV4_LOOPBACK = {127, 0, 0, 1};

    private static final Logger LOGGER = LoggerFactory.getLogger(EditorSession.class);

    private final String token;
    private final ServerSocketChannel server;
    private final Object writeLock = new Object();
    private final Object frameLock = new Object();
    private final AtomicLong framesReceived = new AtomicLong();

    private volatile State state = State.STARTING;
    private volatile String endReason = "";
    private volatile @Nullable SocketChannel channel;
    private volatile @Nullable String testState;
    private volatile boolean mouseCaptured;
    private volatile int cursorShape;
    private volatile long editorWindow;
    private @Nullable Process process;
    private @Nullable Path project;

    /** Only the reader thread touches this. */
    private @Nullable ByteBuffer backBuffer;
    /** Guarded by {@link #frameLock}. */
    private @Nullable ByteBuffer frontBuffer;
    private @Nullable FrameSize frontSize;
    private boolean frontReady;

    /** Credits sent so far. Each frame answers one, so the ones still out are this minus the frames received. Render thread only. */
    private long creditsSent;
    private @Nullable WindowRect sentWindowRect;

    /** Receives a frame; the buffer is only valid during the call, which holds up the next frame's arrival. */
    @FunctionalInterface
    public interface FrameSink {
        void upload(ByteBuffer rgba, int width, int height);
    }

    EditorSession(String token) throws IOException {
        this.token = token;
        server = ServerSocketChannel.open().bind(new InetSocketAddress(InetAddress.getByAddress(IPV4_LOOPBACK), 0), 1);
        server.configureBlocking(false);
    }

    /** Listens, starts Godot on the project and waits for its Bridge on another thread. */
    public static EditorSession start(Path godotExecutable, Path project, Path logFile, boolean testRun) throws IOException {
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        EditorSession session = new EditorSession(HexFormat.of().formatHex(secret));
        try {
            session.project = project;
            session.process = GodotLauncher.launch(godotExecutable, project, session.port(), session.token, logFile, testRun);
        } catch (IOException e) {
            session.close();
            throw e;
        }
        session.startReading();
        return session;
    }

    int port() {
        return ((InetSocketAddress) server.socket().getLocalSocketAddress()).getPort();
    }

    void startReading() {
        Thread reader = new Thread(this::read, "GDinMC editor connection");
        // A connection to a Godot that outlives Minecraft must not keep the game's process alive.
        reader.setDaemon(true);
        reader.start();
    }

    /** The project folder the editor opened. */
    public @Nullable Path project() {
        return project;
    }

    /** Asks the editor to quit. It asks the player about unsaved work first, and the player may say no. */
    public void requestQuit() {
        send(Messages.encodeQuitRequest());
    }

    public State state() {
        return state;
    }

    public String endReason() {
        return endReason;
    }

    /** Whether Godot captures the mouse, as its freelook does. */
    public boolean mouseCaptured() {
        return mouseCaptured;
    }

    /** The shape Godot gives its pointer, as DisplayServer.CursorShape numbers it. */
    public int cursorShape() {
        return cursorShape;
    }

    /**
     * The editor window's native handle, an HWND on Windows and an X11 window id on Linux; 0 until the Bridge connects or when it has
     * none.
     */
    public long editorWindow() {
        return editorWindow;
    }

    /** The Editor Process's id, or 0 before it starts. */
    public long editorPid() {
        Process started = process;
        return started == null ? 0 : started.pid();
    }

    public long framesReceived() {
        return framesReceived.get();
    }

    /** Uploads the newest frame if one arrived since the last upload. Render thread only. */
    public boolean uploadLatestFrame(FrameSink sink) {
        synchronized (frameLock) {
            if (!frontReady || frontBuffer == null || frontSize == null) {
                return false;
            }
            sink.upload(frontBuffer, frontSize.width(), frontSize.height());
            frontReady = false;
        }
        return true;
    }

    /**
     * Hands the newest frame to a second reader, on any thread, and returns its number, or -1 before the first frame. It leaves the
     * frame for {@link #uploadLatestFrame}, and gives the same frame again until a newer one arrives.
     */
    public long readLatestFrame(FrameSink sink) {
        synchronized (frameLock) {
            if (frontBuffer == null || frontSize == null) {
                return -1;
            }
            sink.upload(frontBuffer, frontSize.width(), frontSize.height());
            return framesReceived.get();
        }
    }

    /** Asks the Bridge for another picture, unless {@link #CREDITS_IN_FLIGHT} are already asked for. Render thread only. */
    public void requestFrame() {
        if (state == State.CONNECTED && creditsSent - framesReceived.get() < CREDITS_IN_FLIGHT) {
            creditsSent++;
            send(Messages.encodeFrameCredit());
        }
    }

    /** Tells the Bridge where Minecraft's window is whenever that changes, so the editor window sits exactly behind it. */
    public void followWindow(WindowRect rect) {
        if (state == State.CONNECTED && !rect.equals(sentWindowRect)) {
            sentWindowRect = rect;
            send(Messages.encodeWindowRect(rect));
        }
    }

    /** Sends a message to the Bridge, or drops it while the Bridge is not connected. */
    public void send(ByteBuffer message) {
        SocketChannel bridge = channel;
        if (bridge == null) {
            return;
        }
        synchronized (writeLock) {
            try {
                while (message.hasRemaining()) {
                    bridge.write(message);
                }
            } catch (IOException e) {
                // The reader thread meets the same broken connection and ends the session. It gives the reason, because a reset from an
                // editor that then exits with code 0 is a normal close, and only that thread can wait for the exit code.
            }
        }
    }

    /** For the client test run: asks the Bridge's test probe to act and report. {@link #testState()} holds the answer once it is in. */
    public void sendTestCommand(String command) {
        testState = null;
        send(Messages.encodeTestCommand(command));
    }

    /** The answer to the last test command as JSON, or null while it has not arrived. */
    public @Nullable String testState() {
        return testState;
    }

    public @Nullable FrameSize latestFrameSize() {
        synchronized (frameLock) {
            return frontSize;
        }
    }

    /** For the client test run: whether the newest frame is a picture rather than one flat color. */
    public boolean latestFrameHasMoreThanOneColour() {
        synchronized (frameLock) {
            if (frontBuffer == null) {
                return false;
            }
            int first = frontBuffer.getInt(0);
            for (int i = 0; i + 4 <= frontBuffer.limit(); i += 4 * 97) {
                if (frontBuffer.getInt(i) != first) {
                    return true;
                }
            }
            return false;
        }
    }

    /** For the client test run only. A player's editor is never stopped by the mod. */
    public void stopEditorForTestRun() {
        if (process != null) {
            process.destroy();
        }
    }

    /** Drops the connection. The Bridge sees it go and leaves the editor running. */
    @Override
    public void close() {
        end("GDinMC closed the connection");
    }

    private void read() {
        try {
            SocketChannel bridge = acceptBridge();
            channel = bridge;
            state = State.CONNECTED;
            LOGGER.info("The GDinMC Bridge connected");
            ByteBuffer header = ByteBuffer.allocate(Messages.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer frameSizeBytes = ByteBuffer.allocate(Messages.FRAME_SIZE_BYTES);
            while (state == State.CONNECTED) {
                readFully(bridge, header.clear());
                int payloadLength = header.flip().getInt() - 1;
                byte type = header.get();
                if (type == Messages.FRAME) {
                    receiveFrame(bridge, payloadLength, frameSizeBytes);
                } else if (type == Messages.MOUSE_MODE && payloadLength == 1) {
                    ByteBuffer payload = ByteBuffer.allocate(1);
                    readFully(bridge, payload);
                    mouseCaptured = Messages.decodeMouseMode(payload.flip());
                } else if (type == Messages.CURSOR_SHAPE && payloadLength == 1) {
                    ByteBuffer payload = ByteBuffer.allocate(1);
                    readFully(bridge, payload);
                    cursorShape = Messages.decodeCursorShape(payload.flip());
                } else if (type == Messages.TEST_STATE && payloadLength >= 0 && payloadLength <= Messages.MAX_TEST_STATE_BYTES) {
                    ByteBuffer payload = ByteBuffer.allocate(payloadLength);
                    readFully(bridge, payload);
                    testState = Messages.decodeTestState(payload.flip());
                } else {
                    throw new ProtocolException("Unexpected message type %d of %d bytes".formatted(type, payloadLength));
                }
            }
        } catch (IOException e) {
            end(endReason(e, process));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            end("Interrupted");
        }
    }

    /**
     * Why the connection ended. On Windows, Godot's exit resets the connection instead of closing it when messages from the mod are
     * still unread, so a reset from an editor that then exits with code 0 is a normal close too. A crash exits with another code.
     */
    static String endReason(IOException failure, @Nullable Process editor) {
        if (failure instanceof EOFException || failure instanceof SocketException && exitedNormally(editor)) {
            return "The editor closed";
        }
        return Objects.toString(failure.getMessage(), failure.getClass().getSimpleName());
    }

    private static boolean exitedNormally(@Nullable Process editor) {
        try {
            return editor != null && editor.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS) && editor.exitValue() == 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /**
     * Accepts connections until one proves it is the Bridge GDinMC started. Every connection's HELLO is read as its bytes arrive,
     * so a local program that connects and stays silent holds up no other connection, and the connect limit still runs.
     */
    private SocketChannel acceptBridge() throws IOException, InterruptedException {
        long deadline = System.nanoTime() + CONNECT_TIMEOUT_NANOS;
        SocketChannel bridge = null;
        try (Selector selector = Selector.open()) {
            server.register(selector, SelectionKey.OP_ACCEPT);
            try {
                while (bridge == null) {
                    if (!server.isOpen()) {
                        throw new ClosedChannelException();
                    }
                    if (process != null && !process.isAlive()) {
                        throw new IOException("Godot closed before its GDinMC Bridge connected. Is the Bridge enabled in the project?");
                    }
                    if (System.nanoTime() > deadline) {
                        throw new IOException("Godot's GDinMC Bridge did not connect in time. Is the Bridge enabled in the project?");
                    }
                    selector.select(ACCEPT_POLL_MILLIS);
                    if (Thread.interrupted()) {
                        throw new InterruptedException();
                    }
                    Iterator<SelectionKey> keys = selector.selectedKeys().iterator();
                    while (bridge == null && keys.hasNext()) {
                        SelectionKey key = keys.next();
                        keys.remove();
                        if (key.channel() == server) {
                            SocketChannel candidate = server.accept();
                            if (candidate != null) {
                                candidate.configureBlocking(false).register(selector, SelectionKey.OP_READ, new PendingHello());
                            }
                        } else if (key.isValid()) {
                            bridge = bridgeOnceItsHelloArrives(key);
                        }
                    }
                }
            } finally {
                for (SelectionKey key : selector.keys()) {
                    if (key.channel() != server && key.channel() != bridge) {
                        closeQuietly(key.channel());
                    }
                }
            }
        }
        // The selector is closed, so the connection may block again.
        bridge.configureBlocking(true);
        bridge.socket().setTcpNoDelay(true);
        return bridge;
    }

    /** The connection, once its whole HELLO carries the session token. Null while the HELLO is still arriving or after a refusal. */
    private @Nullable SocketChannel bridgeOnceItsHelloArrives(SelectionKey key) throws IOException {
        SocketChannel candidate = (SocketChannel) key.channel();
        Hello hello;
        try {
            hello = ((PendingHello) key.attachment()).readFrom(candidate);
        } catch (IOException e) {
            refuse(candidate);
            return null;
        }
        if (hello == null) {
            return null;
        }
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), hello.token().getBytes(StandardCharsets.UTF_8))) {
            refuse(candidate);
            return null;
        }
        server.close();
        if (hello.protocolVersion() != Messages.PROTOCOL_VERSION) {
            candidate.close();
            throw new IOException("The project's GDinMC Bridge speaks protocol %d, this GDinMC speaks %d"
                    .formatted(hello.protocolVersion(), Messages.PROTOCOL_VERSION));
        }
        editorWindow = hello.editorWindow();
        return candidate;
    }

    private static void refuse(SocketChannel candidate) {
        LOGGER.warn("Refused a connection to the GDinMC port that did not carry the session token");
        closeQuietly(candidate);
    }

    /** One connection's HELLO, read as its bytes arrive. */
    private static final class PendingHello {
        private final ByteBuffer header = ByteBuffer.allocate(Messages.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        private @Nullable ByteBuffer payload;

        /** The HELLO once all of it is in, or null while more is to come. Throws when the connection sends anything else. */
        @Nullable Hello readFrom(SocketChannel candidate) throws IOException {
            if (payload == null) {
                if (candidate.read(header) < 0) {
                    throw new EOFException();
                }
                if (header.hasRemaining()) {
                    return null;
                }
                int payloadLength = header.flip().getInt() - 1;
                if (header.get() != Messages.HELLO || payloadLength < 0 || payloadLength > Messages.MAX_HELLO_BYTES) {
                    throw new ProtocolException("The first message is not a HELLO");
                }
                payload = ByteBuffer.allocate(payloadLength);
            }
            if (payload.hasRemaining() && candidate.read(payload) < 0) {
                throw new EOFException();
            }
            return payload.hasRemaining() ? null : Messages.decodeHello(payload.flip());
        }
    }

    private void receiveFrame(SocketChannel bridge, int payloadLength, ByteBuffer frameSizeBytes) throws IOException {
        readFully(bridge, frameSizeBytes.clear());
        FrameSize size = Messages.decodeFrameSize(frameSizeBytes.flip(), payloadLength);
        int pixelBytes = size.pixelBytes();
        ByteBuffer back = backBuffer;
        if (back == null || back.capacity() < pixelBytes) {
            back = ByteBuffer.allocateDirect(pixelBytes);
        }
        readFully(bridge, back.clear().limit(pixelBytes));
        back.flip();
        synchronized (frameLock) {
            backBuffer = frontBuffer;
            frontBuffer = back;
            frontSize = size;
            frontReady = true;
            // Inside the lock, so readLatestFrame's number belongs to the buffer it hands out.
            framesReceived.incrementAndGet();
        }
    }

    private static void readFully(SocketChannel from, ByteBuffer into) throws IOException {
        while (into.hasRemaining()) {
            if (from.read(into) < 0) {
                throw new EOFException();
            }
        }
    }

    private void end(String reason) {
        synchronized (this) {
            if (state == State.ENDED) {
                return;
            }
            state = State.ENDED;
            endReason = reason;
        }
        LOGGER.info("The editor connection ended: {}", reason);
        closeQuietly(server);
        closeQuietly(channel);
    }

    private static void closeQuietly(@Nullable Channel toClose) {
        if (toClose == null) {
            return;
        }
        try {
            toClose.close();
        } catch (IOException e) {
            LOGGER.debug("Closing a GDinMC channel failed", e);
        }
    }
}
