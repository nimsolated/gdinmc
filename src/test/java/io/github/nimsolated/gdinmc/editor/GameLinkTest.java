package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/** The game link over a real loopback socket, as the Game Process dials it. */
class GameLinkTest {

    private static final String TOKEN = "0123456789abcdef";
    private static final long WAIT_MILLIS = 5_000;

    @Test
    void theSessionTokenGetsAWelcomeAndStartsTheGame() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            assertArrayEquals(bytes(GameMessages.encodeWelcome()), readBytes(game, 5));
            waitFor(() -> events.drained(link).equals(List.of("started")));
        }
    }

    @Test
    void theStartedGameAnswersItsGame() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, 5);
            waitFor(() -> events.drained(link).equals(List.of("started")));
            ByteBuffer owner = GameMessages.encodeOwner(ByteBuffer.allocate(0), true, new double[6], new double[3]);
            byte[] expected = bytes(owner.duplicate());
            events.game.send(owner);
            assertArrayEquals(expected, readBytes(game, expected.length));
        }
    }

    @Test
    void sendsToAGameThatReadsNothingReturnAtOnceAndArriveWholeAndInOrderOnceItReads() throws Exception {
        Events events = new Events();
        // Four times the backlog, where loopback's buffers take about half a MiB.
        int messages = 256;
        int ints = Math.toIntExact(GameLink.Game.BACKLOG_BYTES * 4 / messages / Integer.BYTES);
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, 5);
            waitFor(() -> events.drained(link).equals(List.of("started")));
            // One buffer, rewritten for each message, as the senders reuse theirs.
            ByteBuffer message = ByteBuffer.allocate(ints * Integer.BYTES);
            assertTimeoutPreemptively(Duration.ofSeconds(1), () -> {
                for (int m = 0; m < messages; m++) {
                    message.clear();
                    for (int i = 0; i < ints; i++) {
                        message.putInt(m * ints + i);
                    }
                    events.game.send(message.flip());
                }
            });
            assertTrue(events.game.backlogged());
            ByteBuffer received = ByteBuffer.allocate(messages * ints * Integer.BYTES);
            EditorSession.readFully(game, received);
            received.flip();
            for (int i = 0; i < messages * ints; i++) {
                if (received.getInt() != i) {
                    fail("int " + i + " arrived out of order");
                }
            }
            waitFor(() -> !events.game.backlogged());
        }
    }

    @Test
    void closingTheLinkEndsAWriterThatWaitsOnAGameThatReadsNothing() throws Exception {
        Events events = new Events();
        GameLink link = listening();
        try (SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, 5);
            waitFor(() -> events.drained(link).equals(List.of("started")));
            events.game.send(ByteBuffer.allocate(Math.toIntExact(GameLink.Game.BACKLOG_BYTES)));
            // The writer began, and most of the message does not fit loopback's buffers, so it waits in the kernel.
            readBytes(game, 1);
            link.close();
            waitFor(() -> threadsNamed("GDinMC game writer") == 0);
        }
    }

    @Test
    void aConnectionWithoutTheTokenIsClosed() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel stranger = connect(link)) {
            hello(stranger, "fedcba9876543210");
            assertEquals(-1, stranger.read(ByteBuffer.allocate(1)), "the stranger's connection is closed");
            assertEquals(List.of(), events.drained(link));
        }
    }

    @Test
    void aSecondGameDuringALiveOneIsClosed() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel first = connect(link)) {
            hello(first, TOKEN);
            readBytes(first, 5);
            try (SocketChannel second = connect(link)) {
                assertEquals(-1, second.read(ByteBuffer.allocate(1)), "the second game's connection is closed");
            }
            waitFor(() -> events.drained(link).equals(List.of("started")));
        }
    }

    @Test
    void theGameStoppingEndsItAndANewGameIsTakenAfter() throws Exception {
        Events events = new Events();
        try (GameLink link = listening()) {
            try (SocketChannel first = connect(link)) {
                hello(first, TOKEN);
                readBytes(first, 5);
            }
            waitFor(() -> events.drained(link).equals(List.of("started", "ended: The game stopped")));
            try (SocketChannel second = connect(link)) {
                hello(second, TOKEN);
                readBytes(second, 5);
                waitFor(() -> events.drained(link).equals(List.of("started", "ended: The game stopped", "started")));
            }
        }
    }

    @Test
    void closeDropsTheGameFreesThePortAndEndsBothThreads() throws Exception {
        GameLink link = listening();
        int port = link.port();
        try (SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, 5);
            waitFor(() -> threadsNamed("GDinMC game reader") == 1);
            link.close();
            assertGone(game);
        }
        waitFor(() -> threadsNamed("GDinMC game") == 0);
        try (ServerSocketChannel again = ServerSocketChannel.open()) {
            again.bind(new InetSocketAddress("127.0.0.1", port));
        }
    }

    /** What the link reported, in order, across every drain so far. */
    private static final class Events implements GameLink.GameSink {
        private final List<String> log = new ArrayList<>();
        private GameLink.Game game;

        List<String> drained(GameLink link) {
            link.drain(this);
            return log;
        }

        @Override
        public void gameStarted(GameLink.Game started) {
            game = started;
            log.add("started");
        }

        @Override
        public void gameEnded(String reason) {
            log.add("ended: " + reason);
        }
    }

    private static GameLink listening() throws IOException {
        GameLink link = new GameLink(TOKEN);
        link.start();
        return link;
    }

    private static SocketChannel connect(GameLink link) throws IOException {
        // The address the Game Process dials.
        return SocketChannel.open(new InetSocketAddress("127.0.0.1", link.port()));
    }

    private static void hello(SocketChannel game, String token) throws IOException {
        game.write(GameMessages.encodeHello(new Hello(GameMessages.GAME_PROTOCOL_VERSION, token)));
    }

    /** Windows resets a socket closed while another thread reads it, where Linux ends it. The game quits on either. */
    private static void assertGone(SocketChannel game) {
        try {
            assertEquals(-1, game.read(ByteBuffer.allocate(1)), "the game sees the link go");
        } catch (IOException reset) {
            // The link is gone.
        }
    }

    private static byte[] readBytes(SocketChannel from, int count) throws IOException {
        ByteBuffer into = ByteBuffer.allocate(count);
        EditorSession.readFully(from, into);
        return into.array();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        byte[] bytes = new byte[buffer.remaining()];
        buffer.get(bytes);
        return bytes;
    }

    private static long threadsNamed(String prefix) {
        return Thread.getAllStackTraces().keySet().stream().filter(thread -> thread.getName().startsWith(prefix)).count();
    }

    private static void waitFor(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + WAIT_MILLIS;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("Timed out waiting");
            }
            Thread.sleep(10);
        }
    }
}
