package io.github.nimsolated.gdinmc.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.config.ServerConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorTilesPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.PictureCreditPayload;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.PictureTiles;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Tile;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture fills the window. The checks in progress are the server's Watching config and the picture's tiles: lowered on the
 * integrated server to 320x180 in 16 KB, the limits must reach the credit, come back through the credit's codec, and make the editor's
 * picture that size in all its tiles, each within its share of the bytes; a credit over the ceiling is clamped, and the tiles codec takes a
 * tile of its share of the ceiling and no more, and no more tiles than a picture has. Once the editor stops changing, a newer frame must
 * give no tile. A second player's panel, fed the tiles as the server would send them, shows all of them, then one, and takes nothing from a tile
 * with a bad index or from one tile of a picture of another size; its picture is saved to look for seams. Then it opens the Editor Screen
 * again, asks the editor to quit and checks that the connection ends with a normal close. That is what the CI job needs to catch a crash
 * while the client starts or draws the editor, and the next check starts from that open editor. The checks of milestone 1, and the
 * questions to the Bridge's test probe, the input calls and the picture taking they use, are in the git history of this file and come back
 * with the next check: the project picker and Bridge prompt pictures, the picture's size and the window stacking, the frame rate without
 * focus, typing, clicks, F2 and Esc, Godot's mouse capture, a game window smaller than Godot's smallest editor, the speed count at
 * 1920x1080, the idle editor, the Release Key and the frames while the screen is closed. The checks of the work merged after milestone 2
 * are there too: the picture of a change on an idle editor, Godot's pointer shapes on Minecraft's pointer, the editor window kept behind
 * Minecraft's and the real pointer after a raise, the monitor's size from the config, and the editor's own window placement in the
 * project's layout. So are milestone 3's: Watching's state on the integrated server through {@code J}, {@code H}, the swing and Focus, no
 * picture with nobody near, the editor's picture as a JPEG within the payload's limit, a second player's panel dark, behind a block and
 * with the picture, bad pictures refused, and every Watching payload through its codec.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class ScreenshotDirector {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("gdinmc.screenshots");

    private static final String WORLD_NAME = "shots";
    private static final long WORLD_SEED = 12345L;
    /** A stuck run must not hang the build. Wide, because CI draws both Minecraft and Godot with software rendering. */
    private static final long TIMEOUT_NANOS = 8L * 60 * 1_000_000_000L;
    private static final int TICKS_BEFORE_OPENING_THE_WORLD = 40;
    private static final int TICKS_TO_SETTLE_IN_THE_WORLD = 60;
    private static final List<String> SETUP_COMMANDS = List.of("gamerule doDaylightCycle false", "gamerule doWeatherCycle false",
            "gamerule doMobSpawning false", "time set noon", "weather clear");
    private static final int TICKS_TO_WAIT_FOR_GODOT = 400;
    private static final WatchLimits LOWERED = new WatchLimits(16.0, new PictureSize(320, 180), 16 * 1024, 4);
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    /** North, where the second player's panel floats. */
    private static final float CAMERA_YAW = 180f;
    private static final UUID WATCHED_OWNER = new UUID(0x6764696e6d63L, 1L);
    /** The second player stands to the right, ahead, and their panel floats in the middle of the picture. */
    private static final double OWNER_TO_THE_RIGHT = 1.5;
    private static final double OWNER_AHEAD = 3.0;
    private static final double PANEL_AHEAD = 5.0;
    /** The panel's face is drawn without lighting, but the picture is read back after blending. */
    private static final int COLOUR_TOLERANCE = 8;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        ENCODING_TO_THE_LIMITS, ENCODING_AN_UNCHANGED_FRAME, SHOWING_ALL_TILES, SHOWING_ONE_TILE, SHOWING_A_BAD_INDEX, SHOWING_ANOTHER_SIZE,
        SHOWING_THE_WATCHED_PICTURE, OPENING_THE_EDITOR_SCREEN, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static final PictureEncoder ENCODER = new PictureEncoder();
    private static PictureEncoder.@Nullable Picture encoded;
    private static PictureEncoder.@Nullable Picture unchanged;
    private static @Nullable RemotePlayer watchedOwner;
    /** The panel's counts before the update fed last. */
    private static int updatesBefore;
    private static int tilesBefore;
    private static @Nullable String pendingShot;
    private static int centrePixel;

    private ScreenshotDirector() {
    }

    /** Keeps the run quiet: the accessibility screen would speak on every launch, and the tutorial toast would be in the pictures. */
    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        if (!ENABLED) {
            return;
        }
        event.enqueueWork(() -> {
            var options = Minecraft.getInstance().options;
            options.onboardAccessibility = false;
            options.narrator().set(NarratorStatus.OFF);
            options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
            options.tutorialStep = TutorialSteps.NONE;
        });
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (!ENABLED || phase == Phase.DONE) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (startedAt == 0) {
            startedAt = System.nanoTime();
            // Godot's window takes focus when it starts; the game must not open its pause menu over the check.
            minecraft.options.pauseOnLostFocus = false;
        }
        if (System.nanoTime() - startedAt > TIMEOUT_NANOS) {
            throw failed("Timed out in %s".formatted(phase));
        }
        ticksInPhase++;
        EditorSession session = EditorSessions.current();
        if (session != null && session.state() == EditorSession.State.ENDED && phase.compareTo(Phase.QUITTING) < 0) {
            throw failed("The editor connection ended: " + session.endReason());
        }
        switch (phase) {
            case WAITING_FOR_THE_GAME -> {
                if (minecraft.level == null && minecraft.getOverlay() == null && ticksInPhase > TICKS_BEFORE_OPENING_THE_WORLD) {
                    openTheWorld(minecraft);
                    enter(Phase.OPENING_THE_WORLD);
                }
            }
            case OPENING_THE_WORLD -> {
                if (minecraft.level != null && minecraft.player != null && minecraft.screen == null) {
                    enter(Phase.SETTLING_IN_THE_WORLD);
                }
            }
            case SETTLING_IN_THE_WORLD -> {
                if (ticksInPhase == 1) {
                    setUpTheScene(minecraft);
                } else if (ticksInPhase >= TICKS_TO_SETTLE_IN_THE_WORLD) {
                    Path godot = Path.of(System.getProperty("gdinmc.testGodot"));
                    ClientConfig.GODOT_EXECUTABLE.set(godot.toString());
                    writeProjectList(godot);
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.PICKING_THE_PROJECT);
                }
            }
            case PICKING_THE_PROJECT -> {
                if (waitUntil(minecraft.screen instanceof ProjectPickerScreen, "the project picker")) {
                    ((ProjectPickerScreen) minecraft.screen).open(testProject());
                    enter(Phase.ADDING_THE_BRIDGE);
                }
            }
            case ADDING_THE_BRIDGE -> {
                // The test project is copied without the Bridge, so GDinMC asks before adding it.
                if (waitUntil(minecraft.screen instanceof ConfirmScreen, "the prompt to add the Bridge")) {
                    Component yes = Component.translatable("gdinmc.install.yes");
                    minecraft.screen.children().stream().filter(child -> child instanceof Button button && button.getMessage().equals(yes))
                            .findFirst().map(Button.class::cast).orElseThrow(() -> failed("The prompt has no button to add the Bridge")).onPress();
                    enter(Phase.WAITING_FOR_THE_PICTURE);
                }
            }
            case WAITING_FOR_THE_PICTURE -> {
                if (session != null && fitsTheWindow(minecraft, session.latestFrameSize()) && session.latestFrameHasMoreThanOneColour()) {
                    LOGGER.info("[screenshots] The editor's picture arrived at {} after {} frames", session.latestFrameSize(),
                            session.framesReceived());
                    enter(Phase.ENCODING_TO_THE_LIMITS);
                }
            }
            case ENCODING_TO_THE_LIMITS -> {
                if (ticksInPhase == 1) {
                    PictureCreditPayload credit = lowerTheLimits();
                    if (!ENCODER.encode(session, credit.maxSize(), credit.maxBytes(), picture -> {
                        encoded = picture;
                        return true;
                    })) {
                        throw failed("The encoder did not start on the editor's picture");
                    }
                } else if (waitUntil(encoded != null, "the editor's picture at the lowered limits")) {
                    int share = LOWERED.maxBytes() / PictureTiles.COUNT;
                    if (!encoded.size().equals(LOWERED.maxSize()) || encoded.tiles().size() != PictureTiles.COUNT
                            || encoded.tiles().stream().anyMatch(tile -> tile.jpeg().length > share)) {
                        throw failed("The picture at 320x180 in tiles of %d bytes came out %s in %d tiles of %d bytes".formatted(share,
                                encoded.size(), encoded.tiles().size(), encoded.bytes()));
                    }
                    LOGGER.info("[screenshots] At the lowered limits the editor's picture is {} in {} tiles of {} bytes at quality {}",
                            encoded.size(), encoded.tiles().size(), encoded.bytes(), encoded.quality());
                    enter(Phase.ENCODING_AN_UNCHANGED_FRAME);
                }
            }
            case ENCODING_AN_UNCHANGED_FRAME -> {
                // In CI the editor may still be drawing its start when the picture arrives, so each changed frame becomes the next
                // baseline until one equals it. A diff that never finds an unchanged frame still fails once Godot has had its time.
                if (waitUntil(unchanged != null && unchanged.tiles().isEmpty(), "a newer frame of the unchanged editor with no tile, the last"
                        + " gave " + (unchanged == null ? "none" : unchanged.tiles().size() + " tiles"))) {
                    LOGGER.info("[screenshots] A newer frame of the unchanged editor gave no tile");
                    minecraft.setScreen(null);
                    minecraft.options.hideGui = true;
                    addWatchedOwner(minecraft);
                    feed(encoded.size(), encoded.tiles());
                    enter(Phase.SHOWING_ALL_TILES);
                } else {
                    // The Bridge's test probe keeps the editor drawing, so newer frames of the same picture keep coming.
                    ENCODER.encode(session, LOWERED.maxSize(), LOWERED.maxBytes(), picture -> {
                        unchanged = picture;
                        return true;
                    });
                }
            }
            case SHOWING_ALL_TILES -> {
                if (handled(PictureTiles.COUNT, "all tiles")) {
                    if (!encoded.size().equals(WatchedMonitors.pictureSize(WATCHED_OWNER))) {
                        throw failed("All tiles made the panel's picture " + WatchedMonitors.pictureSize(WATCHED_OWNER));
                    }
                    feed(encoded.size(), List.of(encoded.tiles().get(PictureTiles.COUNT / 2)));
                    enter(Phase.SHOWING_ONE_TILE);
                }
            }
            case SHOWING_ONE_TILE -> {
                if (handled(1, "one tile")) {
                    feed(encoded.size(), List.of(new Tile(PictureTiles.COUNT, encoded.tiles().getFirst().jpeg())));
                    enter(Phase.SHOWING_A_BAD_INDEX);
                }
            }
            case SHOWING_A_BAD_INDEX -> {
                if (handled(0, "a tile with an index past the last")) {
                    // Tile 0 keeps its size in a picture a pixel wider, so only the rule that a new size comes in all tiles refuses it.
                    feed(new PictureSize(encoded.size().width() + 1, encoded.size().height()), List.of(encoded.tiles().getFirst()));
                    enter(Phase.SHOWING_ANOTHER_SIZE);
                }
            }
            case SHOWING_ANOTHER_SIZE -> {
                if (handled(0, "one tile of a picture of another size")) {
                    if (!encoded.size().equals(WatchedMonitors.pictureSize(WATCHED_OWNER))) {
                        throw failed("One tile of another size made the panel's picture " + WatchedMonitors.pictureSize(WATCHED_OWNER));
                    }
                    LOGGER.info("[screenshots] The second player's panel showed all {} tiles, then one, and took nothing from a bad index"
                            + " or one tile of another size", PictureTiles.COUNT);
                    enter(Phase.SHOWING_THE_WATCHED_PICTURE);
                }
            }
            case SHOWING_THE_WATCHED_PICTURE -> {
                if (shotSaved("01_watched_tiles.png")) {
                    if (EditorMonitor.isOut() || isDarkFace(centrePixel)) {
                        throw failed("The window's centre must show the second player's picture: own monitor out %s, pixel %08x"
                                .formatted(EditorMonitor.isOut(), centrePixel));
                    }
                    WatchedMonitors.hidden(WATCHED_OWNER);
                    minecraft.level.removeEntity(watchedOwner.getId(), Entity.RemovalReason.DISCARDED);
                    if (WatchedMonitors.count() != 0) {
                        throw failed("The second player's panel is still there once hidden");
                    }
                    minecraft.options.hideGui = false;
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.OPENING_THE_EDITOR_SCREEN);
                }
            }
            case OPENING_THE_EDITOR_SCREEN -> {
                if (waitUntil(minecraft.screen != null && minecraft.screen.getClass() == EditorScreen.class,
                        "G to open the Editor Screen")) {
                    session.requestQuit();
                    enter(Phase.QUITTING);
                }
            }
            case QUITTING -> {
                if (session.state() == EditorSession.State.ENDED) {
                    // The Editor Screen is open, so the mod's frame credits may be unread when Godot exits.
                    if (!"The editor closed".equals(session.endReason())) {
                        throw failed("The editor quit when asked, but the connection ended with: " + session.endReason());
                    }
                    LOGGER.info("[screenshots] Done, the editor quit when asked: {}", session.endReason());
                    phase = Phase.DONE;
                    minecraft.stop();
                } else if (ticksInPhase > TICKS_TO_WAIT_FOR_GODOT) {
                    session.stopEditorForTestRun();
                    throw failed("The editor did not quit when asked");
                }
            }
            case DONE -> {
            }
        }
    }

    /** Before each frame the camera is set again, so every picture and check sees the view it chose. */
    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!ENABLED || minecraft.player == null || phase.compareTo(Phase.SETTLING_IN_THE_WORLD) < 0 || phase == Phase.DONE) {
            return;
        }
        minecraft.player.setYRot(CAMERA_YAW);
        minecraft.player.setXRot(0f);
        minecraft.player.yRotO = CAMERA_YAW;
        minecraft.player.xRotO = 0f;
        minecraft.player.yHeadRot = CAMERA_YAW;
        minecraft.player.yHeadRotO = CAMERA_YAW;
        minecraft.player.yBodyRot = CAMERA_YAW;
        minecraft.player.yBodyRotO = CAMERA_YAW;
    }

    /** Saves the asked-for picture and keeps its centre pixel. */
    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Post event) {
        if (!ENABLED || pendingShot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        try (NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
            centrePixel = image.getPixelRGBA(image.getWidth() / 2, image.getHeight() / 2);
            Path file = minecraft.gameDirectory.toPath().resolve("screenshots").resolve(pendingShot);
            Files.createDirectories(file.getParent());
            image.writeToFile(file);
            LOGGER.info("[screenshots] Saved {}", file.getFileName());
        } catch (IOException e) {
            throw failed("Could not save " + pendingShot + ": " + e);
        }
        pendingShot = null;
    }

    /** Asks for a picture once the phase has settled, and tells when it is saved. */
    private static boolean shotSaved(String name) {
        if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
            pendingShot = name;
        }
        return ticksInPhase > TICKS_BEFORE_THE_SHOT && pendingShot == null;
    }

    private static boolean isDarkFace(int abgr) {
        for (int shift = 0; shift < 24; shift += 8) {
            if (Math.abs((abgr >> shift & 0xFF) - (EditorMonitor.FACE_COLOUR >> shift & 0xFF)) > COLOUR_TOLERANCE) {
                return false;
            }
        }
        return true;
    }

    /** A second player to the right, whose monitor floats in the middle of the picture, as the server would announce it. */
    private static void addWatchedOwner(Minecraft minecraft) {
        RemotePlayer owner = new RemotePlayer(minecraft.level, new GameProfile(WATCHED_OWNER, "Owner"));
        owner.moveTo(minecraft.player.getX() + OWNER_TO_THE_RIGHT, minecraft.player.getY(), minecraft.player.getZ() - OWNER_AHEAD, 0f, 0f);
        minecraft.level.addEntity(owner);
        watchedOwner = owner;
        // Minecraft's yaw points along (-sin, cos); from the Owner the panel lies left and ahead, toward negative x and z.
        double ahead = PANEL_AHEAD - OWNER_AHEAD;
        WatchedMonitors.shown(WATCHED_OWNER, new MonitorState(Math.toDegrees(Math.atan2(OWNER_TO_THE_RIGHT, -ahead)),
                MonitorPlacement.DEFAULT_WIDTH, Math.hypot(OWNER_TO_THE_RIGHT, ahead)));
    }

    /** Hands the second player's panel an update as the server would send it. */
    private static void feed(PictureSize size, List<Tile> tiles) {
        updatesBefore = WatchedMonitors.updatesHandled();
        tilesBefore = WatchedMonitors.tilesShown();
        WatchedMonitors.tiles(WATCHED_OWNER, size, tiles);
    }

    /** Whether the panel has handled the update fed last, failing the run when it showed other than {@code shown} tiles of it. */
    private static boolean handled(int shown, String what) {
        if (!waitUntil(WatchedMonitors.updatesHandled() > updatesBefore, "the second player's panel to handle " + what)) {
            return false;
        }
        int tiles = WatchedMonitors.tilesShown() - tilesBefore;
        if (tiles != shown) {
            throw failed("The second player's panel showed %d tiles of %s, not %d".formatted(tiles, what, shown));
        }
        return true;
    }

    /**
     * Lowers the server's limits as an edited toml would, and returns the credit the relay now sends, after its codec. The integrated
     * server shares this config with the client, and {@code set} leaves the file alone.
     */
    private static PictureCreditPayload lowerTheLimits() {
        ServerConfig.MAX_PICTURE_WIDTH.set(LOWERED.maxSize().width());
        ServerConfig.MAX_PICTURE_HEIGHT.set(LOWERED.maxSize().height());
        ServerConfig.MAX_PICTURE_KILOBYTES.set(LOWERED.maxBytes() / 1024);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        PictureCreditPayload.CODEC.encode(buffer, PictureCreditPayload.of(ServerConfig.limits()));
        PictureCreditPayload credit = PictureCreditPayload.CODEC.decode(buffer);
        if (!credit.equals(PictureCreditPayload.of(LOWERED)) || buffer.readableBytes() != 0) {
            throw failed("The lowered limits reached the credit as " + credit);
        }
        // As a modified server would send it: the Owner must not size its buffers by it.
        buffer.clear().writeVarInt(Integer.MAX_VALUE).writeVarInt(Integer.MAX_VALUE).writeVarInt(Integer.MAX_VALUE);
        PictureCreditPayload tooLarge = PictureCreditPayload.CODEC.decode(buffer);
        if (!tooLarge.equals(PictureCreditPayload.of(WatchLimits.CEILING))) {
            throw failed("A credit over the ceiling came through as " + tooLarge);
        }
        byte[] ceiling = new byte[WatchLimits.CEILING.maxBytes() / PictureTiles.COUNT];
        buffer.clear();
        MonitorTilesPayload.CODEC.encode(buffer, new MonitorTilesPayload(320, 180, List.of(new Tile(0, ceiling))));
        List<Tile> tiles = MonitorTilesPayload.CODEC.decode(buffer).tiles();
        if (tiles.size() != 1 || !Arrays.equals(ceiling, tiles.getFirst().jpeg())) {
            throw failed("A tile of its share of the ceiling changed through its codec");
        }
        byte[] overTheCeiling = new byte[ceiling.length + 1];
        try {
            MonitorTilesPayload.CODEC.encode(buffer.clear(), new MonitorTilesPayload(320, 180, List.of(new Tile(0, overTheCeiling))));
            throw failed("The codec wrote a tile over its share of the ceiling");
        } catch (EncoderException expected) {
            // A sending client stops here.
        }
        buffer.clear().writeVarInt(320).writeVarInt(180).writeVarInt(1).writeVarInt(0).writeByteArray(overTheCeiling);
        try {
            MonitorTilesPayload.CODEC.decode(buffer);
            throw failed("The codec read a tile over its share of the ceiling");
        } catch (DecoderException expected) {
            // The server ends that connection.
        }
        buffer.clear().writeVarInt(320).writeVarInt(180).writeVarInt(PictureTiles.COUNT + 1);
        try {
            MonitorTilesPayload.CODEC.decode(buffer);
            throw failed("The codec read more tiles than a picture has");
        } catch (DecoderException expected) {
            // The server ends that connection.
        }
        LOGGER.info("[screenshots] The lowered limits came through the credit's codec, a credit over the ceiling was clamped, and the tiles"
                + " codec takes tiles of {} bytes and no more, and {} tiles and no more", ceiling.length, PictureTiles.COUNT);
        return credit;
    }

    private static Path testProject() {
        return Path.of(System.getProperty("gdinmc.testProject"));
    }

    /** The test Godot's own project list, as its Project Manager writes it. */
    private static void writeProjectList(Path godot) {
        Path list = GodotProjects.listFile(godot);
        // Never the player's own list: the test Godot keeps its list next to it.
        if (!list.startsWith(godot.toAbsolutePath().getParent())) {
            throw failed("The test Godot is not self-contained, so its project list would be " + list);
        }
        String text = "[" + testProject().toAbsolutePath().toString().replace('\\', '/') + "]\n\nfavorite=false\n\n";
        try {
            Files.createDirectories(list.getParent());
            Files.writeString(list, text);
        } catch (IOException e) {
            throw failed("Could not write the test Godot's project list: " + e);
        }
    }

    /** Whether {@code condition} holds yet, failing the run once Godot has had its time. */
    private static boolean waitUntil(boolean condition, String what) {
        if (!condition && ticksInPhase > TICKS_TO_WAIT_FOR_GODOT) {
            Screen screen = Minecraft.getInstance().screen;
            throw failed("Waited in vain for " + what + ", the screen is " + (screen == null ? "none" : screen.getClass().getSimpleName()));
        }
        return condition;
    }

    /** The Bridge placed the editor window at Minecraft's size, so the picture covers the window 1:1. */
    private static boolean fitsTheWindow(Minecraft minecraft, FrameSize size) {
        return size != null && size.width() == minecraft.getWindow().getWidth() && size.height() == minecraft.getWindow().getHeight();
    }

    private static void enter(Phase next) {
        phase = next;
        ticksInPhase = 0;
    }

    /** A failed run crashes the game, so that the Gradle task and the CI job that run it fail too. */
    private static IllegalStateException failed(String reason) {
        phase = Phase.DONE;
        EditorSession session = EditorSessions.current();
        if (session != null) {
            session.stopEditorForTestRun();
        }
        return new IllegalStateException("[screenshots] " + reason);
    }

    private static void openTheWorld(Minecraft minecraft) {
        if (minecraft.getLevelSource().levelExists(WORLD_NAME)) {
            minecraft.createWorldOpenFlows().openWorld(WORLD_NAME, () -> {
            });
            return;
        }
        LevelSettings settings = new LevelSettings(WORLD_NAME, GameType.CREATIVE, false, Difficulty.PEACEFUL, true, new GameRules(),
                WorldDataConfiguration.DEFAULT);
        minecraft.createWorldOpenFlows().createFreshLevel(WORLD_NAME, settings, new WorldOptions(WORLD_SEED, false, false),
                registries -> registries.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT).value()
                        .createWorldDimensions(),
                new TitleScreen());
    }

    private static void setUpTheScene(Minecraft minecraft) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw failed("There is no integrated server to set the scene on");
        }
        server.execute(() -> {
            CommandSourceStack source = server.createCommandSourceStack().withSuppressedOutput();
            for (String command : SETUP_COMMANDS) {
                server.getCommands().performPrefixedCommand(source, command);
            }
        });
    }
}
