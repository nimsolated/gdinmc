package io.github.nimsolated.gdinmc.editor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.Hello;
import io.github.nimsolated.gdinmc.protocol.Messages.WindowRect;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.SocketChannel;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.Test;

/** The session against a fake Bridge on a real loopback socket, with no Godot. */
class EditorSessionTest {

    private static final String TOKEN = "0123456789abcdef";
    private static final long WAIT_MILLIS = 5_000;

    @Test
    void aBridgeWithTheTokenConnectsAndItsFrameReachesTheRenderThread() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0)));
            waitFor(() -> session.state() == EditorSession.State.CONNECTED);

            byte[] pixels = {1, 2, 3, 4, 5, 6, 7, 8};
            bridge.write(Messages.encodeFrameHeader(new FrameSize(2, 1)));
            bridge.write(ByteBuffer.wrap(pixels));
            waitFor(() -> session.framesReceived() == 1);

            byte[] uploaded = new byte[8];
            int[] size = new int[2];
            assertTrue(session.uploadLatestFrame((rgba, width, height) -> {
                rgba.get(0, uploaded);
                size[0] = width;
                size[1] = height;
            }));
            assertArrayEquals(pixels, uploaded);
            assertArrayEquals(new int[] {2, 1}, size);
            assertFalse(session.uploadLatestFrame((rgba, width, height) -> { }), "the same frame is uploaded only once");
        }
    }

    @Test
    void aSecondReaderGetsTheNewestFrameAgainWithoutTakingItFromTheRenderThread() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0)));
            waitFor(() -> session.state() == EditorSession.State.CONNECTED);
            assertEquals(-1, session.readLatestFrame((rgba, width, height) -> { }), "no frame yet");

            byte[] pixels = {1, 2, 3, 4};
            bridge.write(Messages.encodeFrameHeader(new FrameSize(1, 1)));
            bridge.write(ByteBuffer.wrap(pixels));
            waitFor(() -> session.framesReceived() == 1);

            byte[] read = new byte[4];
            assertEquals(1, session.readLatestFrame((rgba, width, height) -> rgba.get(0, read)));
            assertArrayEquals(pixels, read);
            assertEquals(1, session.readLatestFrame((rgba, width, height) -> { }), "the same frame, with the same number");
            assertTrue(session.uploadLatestFrame((rgba, width, height) -> { }), "the render thread still gets it once");
            assertFalse(session.uploadLatestFrame((rgba, width, height) -> { }));
        }
    }

    @Test
    void creditsStopAtTheLimitInFlightAndTheWindowGoesOnlyWhenItChanges() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0)));
            waitFor(() -> session.state() == EditorSession.State.CONNECTED);

            for (int request = 0; request <= EditorSession.CREDITS_IN_FLIGHT; request++) {
                session.requestFrame();
            }
            WindowRect rect = new WindowRect(10, 20, 1280, 720);
            session.followWindow(rect);
            session.followWindow(rect);

            ByteBuffer credit = Messages.encodeFrameCredit();
            ByteBuffer windowRect = Messages.encodeWindowRect(rect);
            ByteBuffer expected = ByteBuffer.allocate(credit.remaining() * EditorSession.CREDITS_IN_FLIGHT + windowRect.remaining());
            for (int sent = 0; sent < EditorSession.CREDITS_IN_FLIGHT; sent++) {
                expected.put(credit.duplicate());
            }
            expected.put(windowRect).flip();
            ByteBuffer received = ByteBuffer.allocate(expected.remaining() + 1);
            long deadline = System.currentTimeMillis() + WAIT_MILLIS;
            while (received.position() < expected.remaining() && System.currentTimeMillis() < deadline) {
                bridge.read(received);
            }
            assertEquals(expected, received.flip(), "the credits up to the limit and one window rectangle, nothing more");
        }
    }

    @Test
    void theNewerOfASharedPictureAndAFrameWinsAndPictureBytesAreAskedForOneAtATime() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0)));
            waitFor(() -> session.state() == EditorSession.State.CONNECTED);

            bridge.write(Messages.encodeFrameHeader(new FrameSize(1, 1)));
            bridge.write(ByteBuffer.wrap(new byte[] {1, 2, 3, 4}));
            bridge.write(frameShared(2));
            waitFor(() -> session.framesReceived() == 2);
            assertEquals(1, session.bytePicturesReceived());
            assertEquals(new FrameSize(640, 360), session.latestFrameSize());
            assertFalse(session.uploadLatestFrame((rgba, width, height) -> { }), "the shared picture is newer");
            assertEquals(2, session.sharedPictures().takeNew().slot());

            bridge.write(frameShared(3));
            bridge.write(Messages.encodeFrameHeader(new FrameSize(1, 1)));
            bridge.write(ByteBuffer.wrap(new byte[] {1, 2, 3, 4}));
            waitFor(() -> session.framesReceived() == 4);
            assertTrue(session.uploadLatestFrame((rgba, width, height) -> { }), "the frame is newer");
            assertNull(session.sharedPictures().takeNew(), "the frame gave slot 3 back");

            session.requestPictureBytes();
            session.requestPictureBytes();
            ByteBuffer expected = ByteBuffer.allocate(64);
            expected.put(Messages.encodeSlotReturn(Messages.POOL_EDITOR, 5, 3)).put(Messages.encodeFrameBytesCredit()).flip();
            ByteBuffer received = ByteBuffer.allocate(expected.remaining() + 1);
            long deadline = System.currentTimeMillis() + WAIT_MILLIS;
            while (received.position() < expected.remaining() && System.currentTimeMillis() < deadline) {
                bridge.read(received);
            }
            assertEquals(expected, received.flip(), "slot 3 back and one bytes credit until a frame answers it");
        }
    }

    @Test
    void theEditorsWindowAndMouseCaptureAreKept() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0x000a0b2cL)));
            waitFor(() -> session.state() == EditorSession.State.CONNECTED);
            assertEquals(0x000a0b2cL, session.editorWindow());

            bridge.write(mouseMode(true));
            waitFor(session::mouseCaptured);
            bridge.write(mouseMode(false));
            waitFor(() -> !session.mouseCaptured());
            assertEquals(EditorSession.State.CONNECTED, session.state());
        }
    }

    @Test
    void aConnectionWithoutTheTokenIsRefused() throws Exception {
        try (EditorSession session = listening(); SocketChannel stranger = connect(session)) {
            stranger.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, "fedcba9876543210", 0)));
            assertEquals(-1, stranger.read(ByteBuffer.allocate(1)), "the stranger's connection is closed");
            assertEquals(EditorSession.State.STARTING, session.state());
        }
    }

    @Test
    void aSilentConnectionHoldsUpNeitherTheBridgeNorItself() throws Exception {
        try (EditorSession session = listening(); SocketChannel silent = connect(session)) {
            // Half a header, then nothing, as a program that connects and stays silent.
            silent.write(ByteBuffer.wrap(new byte[] {9, 0}));
            // The port's backlog holds one connection, so the session takes the silent one first.
            Thread.sleep(200);
            try (SocketChannel bridge = connect(session)) {
                bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION, TOKEN, 0)));
                waitFor(() -> session.state() == EditorSession.State.CONNECTED);
            }
            assertEquals(-1, silent.read(ByteBuffer.allocate(1)), "the silent connection is closed once the Bridge is in");
        }
    }

    @Test
    void aBridgeOfAnotherProtocolVersionEndsTheSession() throws Exception {
        try (EditorSession session = listening(); SocketChannel bridge = connect(session)) {
            bridge.write(Messages.encodeHello(new Hello(Messages.PROTOCOL_VERSION + 1, TOKEN, 0)));
            waitFor(() -> session.state() == EditorSession.State.ENDED);
            assertTrue(session.endReason().contains("protocol"), session.endReason());
        }
    }

    @Test
    void aResetIsANormalCloseOnlyWhenTheEditorExitsWithCodeZero() {
        SocketException reset = new SocketException("Connection reset");
        assertEquals("The editor closed", EditorSession.endReason(new EOFException(), null));
        assertEquals("The editor closed", EditorSession.endReason(reset, new ExitedEditor(0)));
        assertEquals("Connection reset", EditorSession.endReason(reset, new ExitedEditor(-1073741819)), "a crash keeps its reason");
        assertEquals("Connection reset", EditorSession.endReason(reset, new ExitedEditor(null)), "an editor still running");
        assertEquals("Connection reset", EditorSession.endReason(reset, null));
    }

    /** An editor process that has exited with the code, or is still running when the code is null. */
    private static final class ExitedEditor extends Process {
        private final Integer exitCode;

        ExitedEditor(Integer exitCode) {
            this.exitCode = exitCode;
        }

        @Override
        public boolean waitFor(long timeout, TimeUnit unit) {
            return exitCode != null;
        }

        @Override
        public int waitFor() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int exitValue() {
            if (exitCode == null) {
                throw new IllegalThreadStateException();
            }
            return exitCode;
        }

        @Override
        public OutputStream getOutputStream() {
            return OutputStream.nullOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public InputStream getErrorStream() {
            return InputStream.nullInputStream();
        }

        @Override
        public void destroy() {
        }
    }

    private static ByteBuffer mouseMode(boolean captured) {
        return ByteBuffer.allocate(Messages.HEADER_BYTES + 1).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(2).put(Messages.MOUSE_MODE).put((byte) (captured ? 1 : 0)).flip();
    }

    /** A FRAME_SHARED of the editor's 640x360 picture in {@code slot} of generation 5's pool, without a digest. */
    private static ByteBuffer frameShared(int slot) {
        return ByteBuffer.allocate(Messages.HEADER_BYTES + 11).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(12).put(Messages.FRAME_SHARED).put((byte) 5).put((byte) slot).putInt(640).putInt(360).put((byte) 0).flip();
    }

    private static EditorSession listening() throws IOException {
        EditorSession session = new EditorSession(TOKEN);
        session.startReading();
        return session;
    }

    private static SocketChannel connect(EditorSession session) throws IOException {
        // The address the Bridge dials.
        return SocketChannel.open(new InetSocketAddress("127.0.0.1", session.port()));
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
