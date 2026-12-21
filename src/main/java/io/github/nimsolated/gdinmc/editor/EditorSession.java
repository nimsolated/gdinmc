package io.github.nimsolated.gdinmc.editor;

import io.github.nimsolated.gdinmc.game.PictureSlots;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameShared;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.protocol.Messages.SharePool;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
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
import java.util.function.ToIntFunction;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One Editor Process and its connection. The mod listens on a loopback port and the Bridge connects out, proving with the session
 * token that GDinMC started it. A reader thread fills the back frame buffer and swaps it with the front one, which the render thread
 * uploads. Frames are paced by credits: the Bridge sends one only after the mod asked, so a monitor out of view costs the editor nothing.
 *
 * <p>The frame buffers are direct buffers owned by this object, so they are freed with it and never while a thread still uses them.
 */
public final class EditorSession implements AutoCloseable, ShareLink<FrameShared> {

    public enum State {
        STARTING, CONNECTED, ENDED
    }

    /** Godot's first start of a project imports it, which takes a while on a slow machine. */
    /**
     * Pictures the Bridge may capture before the mod has the first of them. With one, each picture waited for the last one's
     * whole round trip, about 55 ms on Forward+ with the read's two-frame delay. Eight gave 5% more pictures a second than four at
     * 1920x1080 on Forward+, and the editor still drew its 240 frames a second. Each can hold one more 8.3 MB picture at that size.
     */
    public static final int CREDITS_IN_FLIGHT = 8;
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
    /** Lives as long as the session: the editor's Play can start a game at any time, and closing the editor ends it. */
    private final GameLink gameLink;
    private final Object writeLock = new Object();
    private final FrameBuffers<FrameSize> frames = new FrameBuffers<>();
    private volatile @Nullable ShareState shareState;
    private volatile @Nullable SharePool sharePool;
    private final PictureSlots<FrameShared> sharedPictures = new PictureSlots<>(
            shared -> send(Messages.encodeSlotReturn(Messages.POOL_EDITOR, shared.generation(), shared.slot())));
    /** The pictures that came in a shared slot, which {@link #frames} leaves out. Only the reader thread writes it. */
    private volatile long sharedReceived;
    /** The size of the newest picture, over the connection or in a slot. */
    private volatile @Nullable FrameSize newestSize;
    /** The pictures over the connection when the last FRAME_BYTES_CREDIT went. Render thread only. */
    private long bytesAskedAt = -1;

    private volatile State state = State.STARTING;
    private volatile String endReason = "";
    private volatile @Nullable SocketChannel channel;
    private volatile boolean mouseCaptured;
    private volatile int cursorShape;
    private volatile long editorWindow;
    private @Nullable Process process;
    private @Nullable Path project;

    /** Credits sent so far. Each frame answers one, so the ones still out are this minus the frames received. Render thread only. */
    private long creditsSent;
    private @Nullable WindowRect sentWindowRect;
    /** The divisor the Bridge shrinks each side of its frames by. Render thread only. */
    private int sentPictureDivisor = 1;

    /** Receives a frame; the buffer is only valid during the call, which holds up the next frame's arrival. */
    @FunctionalInterface
    public interface FrameSink {
        void upload(ByteBuffer rgba, int width, int height);
    }

    EditorSession(String token) throws IOException {
        this.token = token;
        server = ServerSocketChannel.open().bind(new InetSocketAddress(InetAddress.getByAddress(IPV4_LOOPBACK), 0), 1);
        server.configureBlocking(false);
        try {
            gameLink = new GameLink(token);
        } catch (IOException e) {
            closeQuietly(server);
            throw e;
        }
    }

    /**
     * Listens, starts Godot on the project and waits for its Bridge on another thread. With {@code gamesDrawWithD3D12} the games
     * that draw with a RenderingDevice use D3D12.
     */
    public static EditorSession start(Path godotExecutable, Path project, Path logFile, boolean testRun, boolean gamesDrawWithD3D12)
            throws IOException {
        byte[] secret = new byte[16];
        new SecureRandom().nextBytes(secret);
        EditorSession session = new EditorSession(HexFormat.of().formatHex(secret));
        try {
            session.project = project;
            session.process = GodotLauncher.launch(godotExecutable, project, session.port(), session.gameLink.port(), session.token,
                    logFile, testRun, gamesDrawWithD3D12);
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
        gameLink.start();
    }

    /** The project folder the editor opened. */
    public @Nullable Path project() {
        return project;
    }

    /** Hands the game link's news since the last call to the sink. Main thread. */
    public void drainGame(GameLink.GameSink sink) {
        gameLink.drain(sink);
    }

    /** Asks the editor to stop its running game, as its Stop button would. */
    public void stopGame() {
        send(Messages.encodeStopGame());
    }

    /** Pauses the running game with the world, or lets it go on. */
    public void gameSuspend(boolean suspended) {
        send(Messages.encodeGameSuspend(suspended));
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

    /** Every picture so far, over the connection or in a slot. */
    public long framesReceived() {
        return frames.received() + sharedReceived;
    }

    /** The pictures so far that came over the connection, which {@link #readLatestFrame} reads. */
    public long bytePicturesReceived() {
        return frames.received();
    }

    /** Uploads the newest frame if one arrived since the last upload. Render thread only. */
    public boolean uploadLatestFrame(FrameSink sink) {
        return frames.takeNew((rgba, size) -> sink.upload(rgba, size.width(), size.height()));
    }

    /**
     * Hands the newest frame to a second reader, on any thread, and returns its number, or -1 before the first frame. It leaves the
     * frame for {@link #uploadLatestFrame}, and gives the same frame again until a newer one arrives.
     */
    public long readLatestFrame(FrameSink sink) {
        return frames.readNewest((rgba, size) -> sink.upload(rgba, size.width(), size.height()));
    }

    /** Asks the Bridge for another picture, unless {@link #CREDITS_IN_FLIGHT} are already asked for. Render thread only. */
    public void requestFrame() {
        if (state == State.CONNECTED && creditsSent - framesReceived() < CREDITS_IN_FLIGHT) {
            creditsSent++;
            send(Messages.encodeFrameCredit());
        }
    }

    /**
     * Asks for a picture whose bytes reach Minecraft, for Watching's JPEGs. While the editor shares its pictures on the GPU, that takes a
     * FRAME_BYTES_CREDIT, one at a time. Render thread only.
     */
    public void requestPictureBytes() {
        if (sharedReceived == 0) {
            requestFrame();
        } else if (state == State.CONNECTED && frames.received() > bytesAskedAt) {
            bytesAskedAt = frames.received();
            creditsSent++;
            send(Messages.encodeFrameBytesCredit());
        }
    }

    @Override
    public int pool() {
        return Messages.POOL_EDITOR;
    }

    @Override
    public @Nullable ShareState shareState() {
        return shareState;
    }

    @Override
    public @Nullable SharePool sharePool() {
        return sharePool;
    }

    @Override
    public PictureSlots<FrameShared> sharedPictures() {
        return sharedPictures;
    }

    @Override
    public long process() {
        return editorPid();
    }

    /** Tells the Bridge where Minecraft's window is whenever that changes, so the editor window sits exactly behind it. */
    public void followWindow(WindowRect rect) {
        if (state == State.CONNECTED && !rect.equals(sentWindowRect)) {
            sentWindowRect = rect;
            send(Messages.encodeWindowRect(rect));
        }
    }

    /** Asks for frames at 1/divisor of each side, 1 or 2, whenever that changes. Render thread only. */
    public void pictureScale(int divisor) {
        if (state == State.CONNECTED && divisor != sentPictureDivisor) {
            sentPictureDivisor = divisor;
            send(Messages.encodePictureScale(divisor));
        }
    }

    /** Sends a message to the Bridge, or drops it while the Bridge is not connected. */
    @Override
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

    public @Nullable FrameSize latestFrameSize() {
        return newestSize;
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
            ByteBuffer shareBytes = ByteBuffer.allocate(Math.max(Messages.MAX_SHARE_POOL_BYTES, Messages.MAX_SHARE_STATE_BYTES));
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
                } else if (type == Messages.FRAME_SHARED && payloadLength <= Messages.MAX_FRAME_SHARED_BYTES) {
                    readFully(bridge, shareBytes.clear().limit(payloadLength));
                    FrameShared shared = Messages.decodeFrameShared(shareBytes.flip());
                    // A pool's first only proves the pool and never shows.
                    if (shared.digest().length == 0) {
                        frames.supersede();
                    }
                    newestSize = new FrameSize(shared.width(), shared.height());
                    sharedPictures.arrive(shared);
                    sharedReceived++;
                } else if (type == Messages.SHARE_STATE && payloadLength <= Messages.MAX_SHARE_STATE_BYTES) {
                    readFully(bridge, shareBytes.clear().limit(payloadLength));
                    shareState = editorPool(Messages.decodeShareState(shareBytes.flip()), ShareState::pool);
                } else if (type == Messages.SHARE_POOL && payloadLength <= Messages.MAX_SHARE_POOL_BYTES) {
                    readFully(bridge, shareBytes.clear().limit(payloadLength));
                    sharePool = editorPool(Messages.decodeSharePool(shareBytes.flip()), SharePool::pool);
                } else if (type == Messages.CURSOR_SHAPE && payloadLength == 1) {
                    ByteBuffer payload = ByteBuffer.allocate(1);
                    readFully(bridge, payload);
                    cursorShape = Messages.decodeCursorShape(payload.flip());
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
                                candidate.configureBlocking(false).register(selector, SelectionKey.OP_READ, new PendingHello(Messages.HELLO));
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
            ByteBuffer payload = ((PendingHello) key.attachment()).readFrom(candidate);
            if (payload == null) {
                return null;
            }
            hello = Messages.decodeHello(payload);
        } catch (IOException e) {
            refuse(candidate);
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

    private void receiveFrame(SocketChannel bridge, int payloadLength, ByteBuffer frameSizeBytes) throws IOException {
        readFully(bridge, frameSizeBytes.clear());
        FrameSize size = Messages.decodeFrameSize(frameSizeBytes.flip(), payloadLength);
        ByteBuffer pixels = frames.next(size.pixelBytes());
        readFully(bridge, pixels);
        // Newer than a picture waiting in a shared slot, which goes back first.
        sharedPictures.giveBackWaiting();
        newestSize = size;
        frames.publish(pixels.flip(), size);
    }

    private static <T> T editorPool(T message, ToIntFunction<T> pool) throws ProtocolException {
        if (pool.applyAsInt(message) != Messages.POOL_EDITOR) {
            throw new ProtocolException("The editor named pool %d".formatted(pool.applyAsInt(message)));
        }
        return message;
    }

    static void readFully(SocketChannel from, ByteBuffer into) throws IOException {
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
        gameLink.close();
    }

    static void closeQuietly(@Nullable Channel toClose) {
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
