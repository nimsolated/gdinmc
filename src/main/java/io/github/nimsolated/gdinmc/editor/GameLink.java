package io.github.nimsolated.gdinmc.editor;

import io.github.nimsolated.gdinmc.game.BlockCells;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import io.github.nimsolated.gdinmc.game.GameMessages.ViewHello;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.PictureSlots;
import io.github.nimsolated.gdinmc.game.ActionQueue;
import io.github.nimsolated.gdinmc.game.Queries;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.CanvasFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.protocol.Messages.CanvasShared;
import io.github.nimsolated.gdinmc.protocol.Messages.SharePool;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import io.github.nimsolated.gdinmc.protocol.Messages.Shared;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewShared;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewBounds;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewFrameHead;
import java.io.EOFException;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Objects;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicLong;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The game link: the loopback connections from the Game Processes that Play in the editor starts, one per instance of Godot's Run
 * Instances. Every Play starts new Game Processes, so the port stays open for the whole editor session, and each Game Process finds it
 * in {@code GDINMC_GAME_PORT}. Up to {@link #MAX_GAMES} games are live at once: a connection past that is closed at once.
 *
 * <p>Its threads never call into Minecraft. They queue what happened, and the main thread takes it with {@link #drain}, so a restart's
 * ends and starts arrive in order. What a game sends goes into that game's own {@link Game}, which its start and its end hand over.
 *
 * <p>Each game also dials a second connection, its view link, which carries its pictures. Its VIEW_HELLO names the game by the id its
 * WELCOME gave, and the link joins that game as its {@link View}.
 */
public final class GameLink implements AutoCloseable {

    /** The most games live at once. Godot's Run Instances goes up to 20, and each game here takes its own place in the world. */
    public static final int MAX_GAMES = 4;

    private static final long ACCEPT_POLL_MILLIS = 100;
    /** An 8K picture's colour and depth. A larger VIEW_FRAME is a broken stream. */
    private static final int MAX_VIEW_FRAME_BYTES = 1 << 28;
    private static final byte[] IPV4_LOOPBACK = {127, 0, 0, 1};

    private static final Logger LOGGER = LoggerFactory.getLogger(GameLink.class);

    private final String token;
    private final ServerSocketChannel server;
    private final Queue<Event> events = new ConcurrentLinkedQueue<>();
    /** The live games by id. Added to by the acceptor alone, and taken from by each game's reader when its game ends. */
    private final Map<Integer, Game> live = new ConcurrentHashMap<>();
    /** Acceptor thread only. */
    private int nextGameId;

    /** Receives what happened on the game link, on the thread that drains it. */
    public interface GameSink {
        /** {@code game} fills with what this game sends until it ends. */
        void gameStarted(Game game);

        /** {@code game}, which started before, ended; the other games go on. */
        void gameEnded(Game game, String reason);
    }

    private sealed interface Event {
    }

    private record Started(Game game) implements Event {
    }

    private record Ended(Game game, String reason) implements Event {
    }

    GameLink(String token) throws IOException {
        this.token = token;
        // The Game Process dials 127.0.0.1, as the Bridge does.
        server = ServerSocketChannel.open().bind(new InetSocketAddress(InetAddress.getByAddress(IPV4_LOOPBACK), 0));
        server.configureBlocking(false);
    }

    int port() {
        return ((InetSocketAddress) server.socket().getLocalSocketAddress()).getPort();
    }

    void start() {
        Thread acceptor = new Thread(this::accept, "GDinMC game connection");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    /** Hands what happened since the last call to the sink, oldest first. */
    void drain(GameSink sink) {
        for (Event event = events.poll(); event != null; event = events.poll()) {
            switch (event) {
                case Started(Game game) -> sink.gameStarted(game);
                case Ended(Game game, String reason) -> sink.gameEnded(game, reason);
            }
        }
    }

    /** Stops listening and drops the live games, which quit when they see the link go. */
    @Override
    public void close() {
        // Before the live games, so a game the acceptor takes in now finds the port closed and drops itself.
        EditorSession.closeQuietly(server);
        for (Game game : live.values()) {
            game.close();
        }
    }

    private void accept() {
        try (Selector selector = Selector.open()) {
            server.register(selector, SelectionKey.OP_ACCEPT);
            try {
                while (server.isOpen()) {
                    selector.select(ACCEPT_POLL_MILLIS);
                    Arrival arrival = null;
                    Iterator<SelectionKey> keys = selector.selectedKeys().iterator();
                    while (arrival == null && keys.hasNext()) {
                        SelectionKey key = keys.next();
                        keys.remove();
                        if (!key.isValid()) {
                            continue;
                        }
                        if (key.channel() == server) {
                            welcomeOrClose(server.accept(), selector);
                        } else {
                            arrival = onceItsHelloArrives(key);
                        }
                    }
                    if (arrival != null) {
                        // Outside the key loop, as it adds keys: this deregisters the cancelled key, so the channel may block again.
                        selector.selectNow();
                        if (arrival.view() == null) {
                            startGame(arrival.channel());
                        } else {
                            startView(arrival.channel(), arrival.view());
                        }
                    }
                }
            } finally {
                for (SelectionKey key : selector.keys()) {
                    if (key.channel() != server) {
                        EditorSession.closeQuietly(key.channel());
                    }
                }
            }
        } catch (IOException e) {
            if (server.isOpen()) {
                LOGGER.warn("The game link stopped listening", e);
            }
        }
    }

    private void welcomeOrClose(@Nullable SocketChannel candidate, Selector selector) throws IOException {
        if (candidate == null) {
            return;
        }
        candidate.configureBlocking(false).register(selector, SelectionKey.OP_READ,
                new PendingHello(GameMessages.HELLO, GameMessages.VIEW_HELLO));
    }

    /** A connection whose first message carried the session token: a game, or with {@code view} a game's view link. */
    private record Arrival(SocketChannel channel, @Nullable ViewHello view) {
    }

    /** The connection, once its whole first message carries the session token. Null while it is still arriving or after a refusal. */
    private @Nullable Arrival onceItsHelloArrives(SelectionKey key) {
        SocketChannel candidate = (SocketChannel) key.channel();
        PendingHello pending = (PendingHello) key.attachment();
        Hello hello;
        ViewHello view = null;
        try {
            ByteBuffer payload = pending.readFrom(candidate);
            if (payload == null) {
                return null;
            }
            if (pending.type() == GameMessages.VIEW_HELLO) {
                view = GameMessages.decodeViewHello(payload);
                hello = new Hello(GameMessages.GAME_PROTOCOL_VERSION, view.token());
            } else {
                hello = GameMessages.decodeHello(payload);
            }
        } catch (IOException e) {
            refuse(candidate);
            return null;
        }
        if (!MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), hello.token().getBytes(StandardCharsets.UTF_8))) {
            refuse(candidate);
            return null;
        }
        if (view != null) {
            key.cancel();
            return new Arrival(candidate, view);
        }
        if (hello.protocolVersion() != GameMessages.GAME_PROTOCOL_VERSION) {
            LOGGER.warn("Refused a game that speaks game protocol {}, this GDinMC speaks {}", hello.protocolVersion(),
                    GameMessages.GAME_PROTOCOL_VERSION);
            EditorSession.closeQuietly(candidate);
            return null;
        }
        // shortcut: a game past MAX_GAMES live is refused, and it quits. Godot kills the old games before it starts new ones, so a
        // restart of that many instances needs a stalled reader to lose one; end the old games here if it does.
        if (live.size() >= MAX_GAMES) {
            EditorSession.closeQuietly(candidate);
            return null;
        }
        key.cancel();
        return new Arrival(candidate, null);
    }

    private void startGame(SocketChannel game) {
        int id = nextGameId++;
        try {
            game.configureBlocking(true);
            game.socket().setTcpNoDelay(true);
            ByteBuffer welcome = GameMessages.encodeWelcome(id);
            while (welcome.hasRemaining()) {
                game.write(welcome);
            }
        } catch (IOException e) {
            LOGGER.warn("A game connected but could not be welcomed", e);
            EditorSession.closeQuietly(game);
            return;
        }
        Game started = new Game(game, id);
        live.put(id, started);
        if (!server.isOpen()) {
            // close() ran while this game was being welcomed and did not see it.
            EditorSession.closeQuietly(game);
        }
        LOGGER.info("A game connected, {} live", live.size());
        // Started before the reader, whose end interrupts it.
        Thread writer = new Thread(started::write, "GDinMC game writer");
        writer.setDaemon(true);
        writer.start();
        events.add(new Started(started));
        Thread reader = new Thread(() -> read(game, started, writer), "GDinMC game reader");
        reader.setDaemon(true);
        reader.start();
    }

    private void read(SocketChannel game, Game started, Thread writer) {
        ByteBuffer header = ByteBuffer.allocate(Messages.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        // Grows to the largest message and stays, so the game's every-frame TRANSFORMS read into it without allocating.
        ByteBuffer payload = ByteBuffer.allocate(0);
        boolean refusedQueries = false;
        String reason;
        try {
            while (true) {
                EditorSession.readFully(game, header.clear());
                int length = header.getInt(0);
                if (length < 1 || length > GameMessages.MAX_MESSAGE_BYTES) {
                    throw new ProtocolException("The game sent a message of %s bytes".formatted(Integer.toUnsignedString(length)));
                }
                if (payload.capacity() < length - 1) {
                    payload = ByteBuffer.allocate(length - 1);
                }
                EditorSession.readFully(game, payload.clear().limit(length - 1));
                payload.flip();
                byte type = header.get(Messages.LENGTH_BYTES);
                if (type == GameMessages.TRANSFORMS) {
                    started.inbox.addTransforms(payload);
                } else if (type == GameMessages.BLOCK_REGIONS) {
                    started.regions.add(payload);
                } else if (type == GameMessages.QUERY) {
                    ByteBuffer refusal = started.queries.add(payload);
                    if (refusal != null) {
                        started.send(refusal);
                        if (!refusedQueries) {
                            refusedQueries = true;
                            LOGGER.warn("The game asked more than {} queries in one tick, so those past them are answered null",
                                    Queries.MAX_WAITING);
                        }
                    }
                } else if (type == GameMessages.ACTIONS) {
                    ByteBuffer refusals = started.actions.add(payload);
                    if (refusals != null) {
                        started.send(refusals);
                    }
                } else if (type == GameMessages.CASTERS) {
                    started.castersAsked = GameMessages.decodeCasters(payload.order(ByteOrder.LITTLE_ENDIAN));
                } else {
                    started.inbox.add(GameMessages.decode(type, payload));
                }
            }
        } catch (EOFException e) {
            reason = "The game stopped";
        } catch (IOException e) {
            reason = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        }
        if (started.endReason != null) {
            reason = started.endReason;
        }
        // The close also frees a write stuck in the kernel.
        started.close();
        writer.interrupt();
        LOGGER.info("The game ended: {}", reason);
        // Before the slot frees, so a game that takes the slot queues its start after this end.
        events.add(new Ended(started, reason));
        live.remove(started.id);
    }

    private void startView(SocketChannel channel, ViewHello hello) {
        Game game = live.get(hello.game());
        if (game == null || game.view != null) {
            LOGGER.warn("Refused a view link for game {}, which is not live or has one", hello.game());
            EditorSession.closeQuietly(channel);
            return;
        }
        try {
            channel.configureBlocking(true);
            channel.socket().setTcpNoDelay(true);
        } catch (IOException e) {
            EditorSession.closeQuietly(channel);
            return;
        }
        View view = new View(channel, hello.window(), hello.process());
        game.view = view;
        if (!server.isOpen() || !game.channel.isOpen()) {
            // The game, or the whole link, closed while its view was joining and did not see it.
            EditorSession.closeQuietly(channel);
        }
        Thread reader = new Thread(() -> readView(view), "GDinMC game view reader");
        reader.setDaemon(true);
        reader.start();
    }

    private static void readView(View view) {
        ByteBuffer header = ByteBuffer.allocate(Messages.HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer headBytes = ByteBuffer.allocate(Messages.VIEW_FRAME_HEAD_BYTES);
        ByteBuffer boundsBytes = ByteBuffer.allocate(Messages.VIEW_BOUNDS_HEAD_BYTES + Messages.MAX_VIEW_BOUNDS_BOXES
                * Messages.VIEW_BOUNDS_BOX_BYTES);
        ByteBuffer canvasHeadBytes = ByteBuffer.allocate(Messages.CANVAS_FRAME_HEAD_BYTES);
        ByteBuffer oneByte = ByteBuffer.allocate(1);
        String reason;
        try {
            while (true) {
                EditorSession.readFully(view.channel, header.clear());
                int payloadLength = header.getInt(0) - 1;
                if (header.get(Messages.LENGTH_BYTES) == Messages.CANVAS_FRAME && payloadLength >= Messages.CANVAS_FRAME_HEAD_BYTES) {
                    EditorSession.readFully(view.channel, canvasHeadBytes.clear());
                    CanvasFrameHead head = Messages.decodeCanvasFrameHead(canvasHeadBytes.flip(), payloadLength);
                    if (head.unchanged()) {
                        view.canvas.countRepeat();
                        continue;
                    }
                    ByteBuffer pixels = view.canvas.next(head.pixelBytes());
                    EditorSession.readFully(view.channel, pixels);
                    // Newer than a 2D waiting in a shared slot, which goes back first.
                    view.canvasShare.slots.giveBackWaiting();
                    view.canvas.publish(pixels.flip(), head);
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.MOUSE_MODE && payloadLength == 1) {
                    EditorSession.readFully(view.channel, oneByte.clear());
                    view.mouseCaptured = Messages.decodeMouseMode(oneByte.flip());
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.CURSOR_SHAPE && payloadLength == 1) {
                    EditorSession.readFully(view.channel, oneByte.clear());
                    view.cursorShape = Messages.decodeCursorShape(oneByte.flip());
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.CANVAS_PLACE && payloadLength == 1) {
                    EditorSession.readFully(view.channel, oneByte.clear());
                    // Read here, in order with the FRAMEs, so the pictures from before the change are known exactly.
                    view.canvasPlace = new CanvasPlace(Messages.decodeCanvasPlace(oneByte.flip()), view.canvas.received());
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.SHARE_STATE && payloadLength <= Messages.MAX_SHARE_STATE_BYTES) {
                    EditorSession.readFully(view.channel, boundsBytes.clear().limit(payloadLength));
                    ShareState state = Messages.decodeShareState(boundsBytes.flip());
                    view.poolLink(state.pool()).state = state;
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.SHARE_POOL && payloadLength <= Messages.MAX_SHARE_POOL_BYTES) {
                    EditorSession.readFully(view.channel, boundsBytes.clear().limit(payloadLength));
                    SharePool pool = Messages.decodeSharePool(boundsBytes.flip());
                    view.poolLink(pool.pool()).sharePool = pool;
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.VIEW_SHARED && payloadLength <= Messages.MAX_VIEW_SHARED_BYTES) {
                    EditorSession.readFully(view.channel, boundsBytes.clear().limit(payloadLength));
                    ViewShared shared = Messages.decodeViewShared(boundsBytes.flip());
                    // Only this thread writes it.
                    view.newestSharedView = Math.max(view.newestSharedView, shared.view());
                    view.worldShare.slots.arrive(shared);
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.CANVAS_SHARED && payloadLength <= Messages.MAX_CANVAS_SHARED_BYTES) {
                    EditorSession.readFully(view.channel, boundsBytes.clear().limit(payloadLength));
                    CanvasShared shared = Messages.decodeCanvasShared(boundsBytes.flip());
                    view.canvasShare.slots.arrive(shared);
                    // It answers a FRAME_CREDIT, as a CANVAS_FRAME does. A pool's first only proves the pool and never shows.
                    view.canvas.countSharedAnswer(shared.digest().length == 0);
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) == Messages.VIEW_BOUNDS && payloadLength >= Messages.VIEW_BOUNDS_HEAD_BYTES
                        && payloadLength <= boundsBytes.capacity()) {
                    EditorSession.readFully(view.channel, boundsBytes.clear().limit(payloadLength));
                    view.bounds = Messages.decodeViewBounds(boundsBytes.flip());
                    continue;
                }
                if (header.get(Messages.LENGTH_BYTES) != Messages.VIEW_FRAME || payloadLength < Messages.VIEW_FRAME_HEAD_BYTES
                        || payloadLength > MAX_VIEW_FRAME_BYTES) {
                    throw new ProtocolException("The game's view link sent message type %d of %d bytes"
                            .formatted(header.get(Messages.LENGTH_BYTES), payloadLength));
                }
                EditorSession.readFully(view.channel, headBytes.clear());
                ViewFrameHead head = Messages.decodeViewFrameHead(headBytes.flip(), payloadLength);
                ByteBuffer pictures = view.pictures.next(payloadLength - Messages.VIEW_FRAME_HEAD_BYTES);
                EditorSession.readFully(view.channel, pictures);
                view.pictures.publish(pictures.flip(), head);
            }
        } catch (EOFException e) {
            reason = "The game stopped";
        } catch (IOException e) {
            reason = Objects.toString(e.getMessage(), e.getClass().getSimpleName());
        } finally {
            view.pictures.readerEnded();
        }
        EditorSession.closeQuietly(view.channel);
        LOGGER.info("A game's view link ended: {}", reason);
    }

    /**
     * One game, from its HELLO to its end: what it sends, and the way to answer it. Answers go out on the game's own writer thread,
     * so a game that stops reading, as at a breakpoint, never stalls the caller.
     */
    public static final class Game {

        /** Past this much waiting to go out, {@link #backlogged} tells the senders to hold back. */
        static final long BACKLOG_BYTES = 4 << 20;
        /** Past this much waiting, the link ends: the senders hold back long before, so the game no longer reads at all. */
        static final long MAX_QUEUED_BYTES = 64 << 20;
        /** A buffer past this, once the writer drained it, becomes one of {@link #DRAINED_BYTES}, so a stall's peak does not stay. */
        static final int SHRINK_ABOVE_BYTES = 1 << 20;
        static final int DRAINED_BYTES = 1 << 16;

        private final SocketChannel channel;
        private final int id;
        /** Set once by the acceptor when the game's view link joins. */
        private volatile @Nullable View view;
        private final GameBodies.Inbox inbox = new GameBodies.Inbox();
        private final BlockCells.Regions regions = new BlockCells.Regions();
        private final Queries queries = new Queries();
        private final ActionQueue actions = new ActionQueue();
        /** What {@link #send} queued since the writer last took it, in order. It and the writer's buffer swap, so neither is made anew. */
        private ByteBuffer pending = ByteBuffer.allocate(DRAINED_BYTES);
        private ByteBuffer writing = ByteBuffer.allocate(DRAINED_BYTES);
        private final AtomicLong waiting = new AtomicLong();
        /** Why the mod ended the game itself, which the reader reports in place of the closed channel. */
        private volatile @Nullable String endReason;
        /** The game's last CASTERS. */
        private volatile boolean castersAsked;

        private Game(SocketChannel channel, int id) {
            this.channel = channel;
            this.id = id;
        }

        /** The game's view link once it joined, or null before. */
        public @Nullable View view() {
            return view;
        }

        /** Closes the game's connection and then its view link: a view that joins meanwhile sees the game closed and closes itself. */
        private void close() {
            EditorSession.closeQuietly(channel);
            View joined = view;
            if (joined != null) {
                EditorSession.closeQuietly(joined.channel);
            }
        }

        /** What the game sends to draw, for the render thread. */
        public GameBodies.Inbox inbox() {
            return inbox;
        }

        /** The regions the game asks for blocks in, for the client tick. */
        public BlockCells.Regions regions() {
            return regions;
        }

        /** The changes to Minecraft the game asked for, for the client tick to pass on. */
        public ActionQueue actions() {
            return actions;
        }

        /** Whether the game asks for CASTER_CUBES, as its last CASTERS said. */
        public boolean castersAsked() {
            return castersAsked;
        }

        /** The block, biome and light queries the game asked, for the client tick to answer. */
        public Queries queries() {
            return queries;
        }

        /**
         * Queues a message to this game, and to no later game, and returns at once; the caller may reuse the buffer. A game that
         * has ended drops it: the reader meets the same end and reports it.
         */
        public void send(ByteBuffer message) {
            if (!channel.isOpen()) {
                return;
            }
            int length = message.remaining();
            synchronized (this) {
                if (waiting.get() + length > MAX_QUEUED_BYTES) {
                    if (endReason == null) {
                        endReason = "The game read nothing while more than %d MiB waited for it".formatted(MAX_QUEUED_BYTES >> 20);
                        LOGGER.warn("Ending the game: {}", endReason);
                        close();
                    }
                    return;
                }
                if (pending.remaining() < length) {
                    pending = ByteBuffer.allocate(Math.max(pending.capacity() * 2, pending.position() + length)).put(pending.flip());
                }
                pending.put(message);
                waiting.addAndGet(length);
                notifyAll();
            }
        }

        /** True while more than {@link #BACKLOG_BYTES} wait to go out: the game reads too slowly or not at all. */
        public boolean backlogged() {
            return waiting.get() > BACKLOG_BYTES;
        }

        /** The two buffers' sizes, for the tests. */
        synchronized long bufferBytes() {
            return pending.capacity() + writing.capacity();
        }

        /** The writer thread: writes what was queued, in order, until the reader's end interrupts it or closes the channel. */
        private void write() {
            try {
                while (true) {
                    ByteBuffer out;
                    synchronized (this) {
                        while (pending.position() == 0) {
                            wait();
                        }
                        out = pending.flip();
                        pending = writing.clear();
                        writing = out;
                    }
                    while (out.hasRemaining()) {
                        waiting.addAndGet(-channel.write(out));
                    }
                    if (out.capacity() > SHRINK_ABOVE_BYTES) {
                        synchronized (this) {
                            writing = ByteBuffer.allocate(DRAINED_BYTES);
                        }
                    }
                }
            } catch (InterruptedException e) {
                // The game ended, and the reader reports it.
            } catch (IOException e) {
                // Most often the reader's close. A write that failed with the channel still open would leave the reader waiting.
                close();
            }
        }
    }

    /**
     * A game's view link: the VIEWs that ask for its pictures go out on it from the render thread, and its reader thread fills
     * {@link #pictures} with the answers. It also names the game's window and process, which Minecraft keeps behind its own window.
     */
    public static final class View {

        private final SocketChannel channel;
        private final long window;
        private final long process;
        private final FrameBuffers<ViewFrameHead> pictures = new FrameBuffers<>();
        private volatile @Nullable ViewBounds bounds;
        /** The game's 2D, which it sends as CANVAS_FRAMEs on credit. */
        private final FrameBuffers<CanvasFrameHead> canvas = new FrameBuffers<>();
        private volatile CanvasPlace canvasPlace = new CanvasPlace(Messages.CANVAS_NONE, 0);
        /** Whether the game captures the mouse, and its pointer's shape, as it last said; it says nothing until either changes. */
        private volatile boolean mouseCaptured;
        private volatile int cursorShape;
        private final PoolLink<ViewShared> worldShare = new PoolLink<>(Messages.POOL_WORLD);
        private final PoolLink<CanvasShared> canvasShare = new PoolLink<>(Messages.POOL_CANVAS);
        /** The newest VIEW a shared picture answered, or -1. */
        private volatile int newestSharedView = -1;

        private View(SocketChannel channel, long window, long process) {
            this.channel = channel;
            this.window = window;
            this.process = process;
        }

        /** The game window's native handle, as the editor's HELLO gives the editor's. */
        public long window() {
            return window;
        }

        public long process() {
            return process;
        }

        /** Each picture is the colour, then the depth, of the VIEW its head names. */
        public FrameBuffers<ViewFrameHead> pictures() {
            return pictures;
        }

        /** The game's 2D: each picture is the part of the game's window that its head names. */
        public FrameBuffers<CanvasFrameHead> canvas() {
            return canvas;
        }

        public boolean mouseCaptured() {
            return mouseCaptured;
        }

        /** One of Godot's DisplayServer.CursorShape numbers, 0 for the arrow. */
        public int cursorShape() {
            return cursorShape;
        }

        /** Where the game's 2D shows, as its newest CANVAS_PLACE gave it. */
        public CanvasPlace canvasPlace() {
            return canvasPlace;
        }

        /** The pool the game shares its world's pictures through. */
        public ShareLink<ViewShared> worldShare() {
            return worldShare;
        }

        /** The pool the game shares its 2D over Minecraft's screen through. */
        public ShareLink<CanvasShared> canvasShare() {
            return canvasShare;
        }

        /** The newest VIEW a shared picture answered, or -1. */
        public int newestSharedView() {
            return newestSharedView;
        }

        private PoolLink<?> poolLink(int pool) throws ProtocolException {
            return switch (pool) {
                case Messages.POOL_WORLD -> worldShare;
                case Messages.POOL_CANVAS -> canvasShare;
                default -> throw new ProtocolException("The game's view link named pool %d".formatted(pool));
            };
        }

        /** What the game draws, as its newest VIEW_BOUNDS gave it, or null before the first. */
        public @Nullable ViewBounds bounds() {
            return bounds;
        }

        public boolean isOpen() {
            return channel.isOpen();
        }

        /**
         * Writes a small message, a VIEW or a WINDOW_RECT, before returning. The caller keeps few in flight, so a game that stops
         * reading fills no socket buffer. A failed write closes the link, and its reader reports the end.
         */
        public synchronized void send(ByteBuffer message) {
            try {
                while (message.hasRemaining() && channel.isOpen()) {
                    channel.write(message);
                }
            } catch (IOException e) {
                EditorSession.closeQuietly(channel);
            }
        }

        /** One of the game's pools, which the view link's reader fills. */
        private final class PoolLink<T extends Shared> implements ShareLink<T> {

            private final int pool;
            private volatile @Nullable ShareState state;
            private volatile @Nullable SharePool sharePool;
            private final PictureSlots<T> slots;

            private PoolLink(int pool) {
                this.pool = pool;
                this.slots = new PictureSlots<>(shared -> send(Messages.encodeSlotReturn(pool, shared.generation(), shared.slot())));
            }

            @Override
            public int pool() {
                return pool;
            }

            @Override
            public @Nullable ShareState shareState() {
                return state;
            }

            @Override
            public @Nullable SharePool sharePool() {
                return sharePool;
            }

            @Override
            public PictureSlots<T> sharedPictures() {
                return slots;
            }

            @Override
            public void send(ByteBuffer message) {
                View.this.send(message);
            }

            @Override
            public long process() {
                return process;
            }
        }
    }

    private static void refuse(SocketChannel candidate) {
        LOGGER.warn("Refused a connection to the GDinMC game port that did not carry the session token");
        EditorSession.closeQuietly(candidate);
    }

    /**
     * Where a game's 2D shows, one of Messages' CANVAS_ places, and how many of its pictures had come when it changed: those show what
     * the game drew before, so only a later one counts.
     */
    public record CanvasPlace(int place, long picturesBefore) {
    }
}
