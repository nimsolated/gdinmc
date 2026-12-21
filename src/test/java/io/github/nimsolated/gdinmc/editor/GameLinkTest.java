package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.GameMessages.Hello;
import io.github.nimsolated.gdinmc.game.GameMessages.ViewHello;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.game.Queries;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.CanvasFrameHead;
import io.github.nimsolated.gdinmc.protocol.Messages.ViewFrameHead;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.ServerSocketChannel;
import java.nio.channels.SocketChannel;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/** The game link over a real loopback socket, as the Game Process dials it. */
class GameLinkTest {

    private static final String TOKEN = "0123456789abcdef";
    private static final long WAIT_MILLIS = 5_000;
    private static final int WELCOME_BYTES = 9;

    @Test
    void theSessionTokenGetsAWelcomeAndStartsTheGame() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            assertArrayEquals(bytes(GameMessages.encodeWelcome(0)), readBytes(game, WELCOME_BYTES));
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
        }
    }

    @Test
    void aViewLinkJoinsItsGameAndItsPicturesArrive() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link); SocketChannel view = connect(link)) {
            hello(game, TOKEN);
            int id = ByteBuffer.wrap(readBytes(game, WELCOME_BYTES)).order(ByteOrder.LITTLE_ENDIAN).getInt(5);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            view.write(GameMessages.encodeViewHello(new ViewHello(TOKEN, id, 0x2c0b0aL, 4242)));
            waitFor(() -> events.game.view() != null);
            assertEquals(0x2c0b0aL, events.game.view().window());
            assertEquals(4242, events.game.view().process());

            byte[] colourThenDepth = {1, 2, 3, 4, 5, 6, 7, 8};
            view.write(Messages.encodeViewFrameHeader(new ViewFrameHead(9, 1, 1)));
            view.write(ByteBuffer.wrap(colourThenDepth));
            byte[] received = new byte[8];
            waitFor(() -> events.game.view().pictures().takeNew((picture, head) -> {
                assertEquals(new ViewFrameHead(9, 1, 1), head);
                picture.get(received);
            }));
            assertArrayEquals(colourThenDepth, received);

            // The 2D's rect at (3, 4) of 2x1 in a 1280x720 window, then an answer that says it did not change.
            String canvasFrame = "210000000c0300000004000000020000000100000000050000d0020000ff00008000ff00ff";
            view.write(ByteBuffer.wrap(HexFormat.of().parseHex(canvasFrame)));
            byte[] canvas = new byte[8];
            waitFor(() -> events.game.view().canvas().takeNew((picture, head) -> {
                assertEquals(new CanvasFrameHead(3, 4, 2, 1, 1280, 720), head);
                picture.get(canvas);
            }));
            assertArrayEquals(HexFormat.of().parseHex("ff00008000ff00ff"), canvas);
            view.write(ByteBuffer.wrap(HexFormat.of().parseHex("190000000c0000000000000000000000000000000000050000d0020000")));
            waitFor(() -> events.game.view().canvas().received() == 2);
            assertFalse(events.game.view().canvas().takeNew((picture, head) -> fail("an unchanged 2D brings no picture")));

            // A 2D shared in slot 2 is newer than the one waiting, and a 2D over the link after it sends the slot back.
            view.write(ByteBuffer.wrap(HexFormat.of().parseHex(canvasFrame)));
            // Generation 5, slot 2, the same rect and window, and no digest.
            view.write(ByteBuffer.wrap(HexFormat.of().parseHex("1c0000000d0502" + "03000000040000000200000001000000" + "00050000d0020000" + "00")));
            waitFor(() -> events.game.view().canvas().received() == 4);
            assertFalse(events.game.view().canvas().takeNew((picture, head) -> fail("the shared 2D replaced the one waiting")));
            view.write(ByteBuffer.wrap(HexFormat.of().parseHex(canvasFrame)));
            byte[] slotReturn = bytes(Messages.encodeSlotReturn(Messages.POOL_CANVAS, 5, 2));
            assertArrayEquals(slotReturn, readBytes(view, slotReturn.length));
            assertEquals(null, events.game.view().canvasShare().sharedPictures().takeNew());

            view.write(ByteBuffer.wrap(HexFormat.of().parseHex("1700000009010012006e6f2052656e646572696e67446576696365")));
            waitFor(() -> events.game.view().canvasShare().shareState() != null);
            assertEquals(new Messages.ShareState(Messages.POOL_CANVAS, false, "no RenderingDevice"),
                    events.game.view().canvasShare().shareState());
            assertEquals(null, events.game.view().worldShare().shareState());

            ByteBuffer rect = Messages.encodeWindowRect(new Messages.WindowRect(1, 2, 3, 4));
            byte[] expected = bytes(rect.duplicate());
            events.game.view().send(rect);
            assertArrayEquals(expected, readBytes(view, expected.length));
        }
    }

    @Test
    void aViewLinkForNoLiveGameIsClosed() throws Exception {
        try (GameLink link = listening(); SocketChannel view = connect(link)) {
            view.write(GameMessages.encodeViewHello(new ViewHello(TOKEN, 7, 0, 0)));
            assertGone(view);
        }
    }

    @Test
    void theStartedGameAnswersItsGame() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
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
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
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
    void aGameThatReadsNothingEndsOnceTooMuchWaits() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            ByteBuffer message = ByteBuffer.allocate(1 << 20);
            for (long sent = 0; sent <= GameLink.Game.MAX_QUEUED_BYTES + message.capacity(); sent += message.capacity()) {
                events.game.send(message.clear());
            }
            waitFor(() -> events.drained(link).equals(List.of("started 0", "ended 0: The game read nothing while more than 64 MiB waited for it")));
        }
    }

    @Test
    void theBuffersShrinkOnceAStallDrains() throws Exception {
        Events events = new Events();
        // Linux can grow loopback's buffers to 4 MiB, so the stall is well past that.
        int stall = 16 << 20;
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            ByteBuffer message = ByteBuffer.allocate(1 << 20);
            for (int sent = 0; sent < stall; sent += message.capacity()) {
                events.game.send(message.clear());
            }
            assertTrue(events.game.bufferBytes() > 8 << 20);
            readBytes(game, stall);
            waitFor(() -> events.game.bufferBytes() <= GameLink.Game.SHRINK_ABOVE_BYTES + GameLink.Game.DRAINED_BYTES);
        }
    }

    @Test
    void closingTheLinkEndsAWriterThatWaitsOnAGameThatReadsNothing() throws Exception {
        Events events = new Events();
        GameLink link = listening();
        try (SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            events.game.send(ByteBuffer.allocate(Math.toIntExact(GameLink.Game.BACKLOG_BYTES)));
            // The writer began, and most of the message does not fit loopback's buffers, so it waits in the kernel.
            readBytes(game, 1);
            link.close();
            waitFor(() -> threadsNamed("GDinMC game writer") == 0);
        }
    }

    @Test
    void queriesWaitForTheClientTickAndOnePastTheCapIsAnsweredNotFoundAtOnce() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            ByteBuffer queries = ByteBuffer.allocate((Queries.MAX_WAITING + 1) * 22).order(ByteOrder.LITTLE_ENDIAN);
            for (int request = 0; request <= Queries.MAX_WAITING; request++) {
                queries.putInt(18).put(GameMessages.QUERY).putInt(request).put((byte) GameMessages.QUERY_BIOME).putFloat(0).putFloat(0)
                        .putFloat(0);
            }
            queries.flip();
            while (queries.hasRemaining()) {
                game.write(queries);
            }
            // The reader answers the last at once, so every query before it is in by then.
            byte[] notFound = bytes(GameMessages.appendAnswer(ByteBuffer.allocate(0), Queries.MAX_WAITING, GameMessages.QUERY_BIOME,
                    new int[0], 0).flip());
            assertArrayEquals(notFound, readBytes(game, notFound.length));
            int[] reads = {0};
            events.game.queries().answer((kind, x, y, z, values) -> {
                reads[0]++;
                return 0;
            }, new Placement(0, 0, 0, 0f), ByteBuffer.allocate(0));
            assertEquals(Queries.MAX_WAITING, reads[0]);
        }
    }

    @Test
    void actionsWaitForTheClientTickAndOnePastTheCapIsAnsweredRateAtOnce() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel game = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            waitFor(() -> events.drained(link).equals(List.of("started 0")));
            // Request 3 sets the time, then request 4 brings a payload too big ever to wait.
            ByteBuffer actions = ByteBuffer.allocate(Messages.HEADER_BYTES + 2 + 2 * Actions.ACTION_HEADER_BYTES + 8 + 0xFFFF)
                    .order(ByteOrder.LITTLE_ENDIAN);
            actions.putInt(actions.capacity() - Messages.LENGTH_BYTES).put(GameMessages.ACTIONS).putShort((short) 2);
            actions.putInt(3).put((byte) Actions.SET_TIME).putShort((short) 8).putLong(6000);
            actions.putInt(4).put((byte) Actions.SET_TIME).putShort((short) 0xFFFF).position(actions.capacity()).flip();
            while (actions.hasRemaining()) {
                game.write(actions);
            }
            byte[] rate = bytes(GameMessages.appendActionResult(ByteBuffer.allocate(0), 4, Actions.RATE, ByteBuffer.allocate(0), 0)
                    .flip());
            assertArrayEquals(rate, readBytes(game, rate.length));
            ByteBuffer waiting = events.game.actions().take();
            assertEquals(Actions.ACTION_HEADER_BYTES + 8, waiting.remaining());
            assertEquals(3, Actions.request(waiting, waiting.position()));
            assertEquals(6000, waiting.getLong(waiting.position() + Actions.ACTION_HEADER_BYTES));
            assertEquals(0, events.game.actions().take().remaining(), "a take empties the queue");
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
    void twoGamesBothStartAndOneEndingLeavesTheOtherRunning() throws Exception {
        Events events = new Events();
        try (GameLink link = listening(); SocketChannel second = connect(link)) {
            try (SocketChannel first = connect(link)) {
                hello(first, TOKEN);
                readBytes(first, WELCOME_BYTES);
                waitFor(() -> events.drained(link).equals(List.of("started 0")));
                hello(second, TOKEN);
                readBytes(second, WELCOME_BYTES);
                waitFor(() -> events.drained(link).equals(List.of("started 0", "started 1")));
            }
            waitFor(() -> events.drained(link).equals(List.of("started 0", "started 1", "ended 0: The game stopped")));
            ByteBuffer owner = GameMessages.encodeOwner(ByteBuffer.allocate(0), true, new double[6], new double[3]);
            byte[] expected = bytes(owner.duplicate());
            events.games.get(1).send(owner);
            assertArrayEquals(expected, readBytes(second, expected.length));
        }
    }

    @Test
    void aGamePastTheMostLiveIsClosed() throws Exception {
        Events events = new Events();
        List<SocketChannel> games = new ArrayList<>();
        try (GameLink link = listening()) {
            for (int g = 0; g < GameLink.MAX_GAMES; g++) {
                SocketChannel game = connect(link);
                games.add(game);
                hello(game, TOKEN);
                readBytes(game, WELCOME_BYTES);
            }
            // A game counts as live once its start is queued.
            waitFor(() -> events.drained(link).equals(List.of("started 0", "started 1", "started 2", "started 3")));
            try (SocketChannel extra = connect(link)) {
                // Refused once its HELLO says it is a game, since a game's view link dials the same port.
                hello(extra, TOKEN);
                assertEquals(-1, extra.read(ByteBuffer.allocate(1)), "the extra game's connection is closed");
            }
            assertEquals(List.of("started 0", "started 1", "started 2", "started 3"), events.drained(link));
        } finally {
            for (SocketChannel game : games) {
                game.close();
            }
        }
    }

    @Test
    void theGameStoppingEndsItAndANewGameIsTakenAfter() throws Exception {
        Events events = new Events();
        try (GameLink link = listening()) {
            try (SocketChannel first = connect(link)) {
                hello(first, TOKEN);
                readBytes(first, WELCOME_BYTES);
            }
            waitFor(() -> events.drained(link).equals(List.of("started 0", "ended 0: The game stopped")));
            try (SocketChannel second = connect(link)) {
                hello(second, TOKEN);
                readBytes(second, WELCOME_BYTES);
                waitFor(() -> events.drained(link).equals(List.of("started 0", "ended 0: The game stopped", "started 1")));
            }
        }
    }

    @Test
    void closeDropsEveryGameFreesThePortAndEndsTheirThreads() throws Exception {
        GameLink link = listening();
        int port = link.port();
        try (SocketChannel game = connect(link); SocketChannel other = connect(link)) {
            hello(game, TOKEN);
            readBytes(game, WELCOME_BYTES);
            hello(other, TOKEN);
            readBytes(other, WELCOME_BYTES);
            waitFor(() -> threadsNamed("GDinMC game reader") == 2);
            link.close();
            assertGone(game);
            assertGone(other);
        }
        waitFor(() -> threadsNamed("GDinMC game") == 0);
        try (ServerSocketChannel again = ServerSocketChannel.open()) {
            again.bind(new InetSocketAddress("127.0.0.1", port));
        }
    }

    /** What the link reported, in order, across every drain so far. Each game is named by the order it started in. */
    private static final class Events implements GameLink.GameSink {
        private final List<String> log = new ArrayList<>();
        private final List<GameLink.Game> games = new ArrayList<>();
        private GameLink.Game game;

        List<String> drained(GameLink link) {
            link.drain(this);
            return log;
        }

        @Override
        public void gameStarted(GameLink.Game started) {
            game = started;
            log.add("started " + games.size());
            games.add(started);
        }

        @Override
        public void gameEnded(GameLink.Game ended, String reason) {
            log.add("ended " + games.indexOf(ended) + ": " + reason);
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
