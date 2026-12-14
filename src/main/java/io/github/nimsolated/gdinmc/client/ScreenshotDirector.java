package io.github.nimsolated.gdinmc.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.network.WatchPayloads.MonitorStatePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.ViewerPreferencePayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchAllowListPayload;
import io.github.nimsolated.gdinmc.network.WatchPayloads.WatchedMonitorPayload;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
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
import net.neoforged.neoforge.network.connection.ConnectionType;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture fills the window. Then it shows a second player's panel as the server would, in Focus and out of it, and checks that
 * the window's middle row crosses the panel's Focus frame only in Focus, and it puts the two state payloads through their codecs. It turns
 * Show other players' Editor Monitors off and checks that the panel goes and a late one from the server stays away, and it puts
 * the Owner's allow list through its codec. Last it
 * opens the Editor Screen again, asks the editor to quit and checks that the connection ends with a normal close. The checks of
 * milestone 1, and the questions to the Bridge's test probe and the input calls they use, are in the git history of this file and come
 * back with the next check that needs them: the project picker and Bridge prompt pictures, the picture's
 * size and the window stacking, the frame rate without focus, typing, clicks, F2 and Esc, Godot's mouse capture, a game window smaller than
 * Godot's smallest editor, the speed count at 1920x1080, the idle editor, the Release Key and the frames while the screen is closed. The
 * checks of the work merged after milestone 2 are there too: the picture of a change on an idle editor, Godot's pointer shapes on
 * Minecraft's pointer, the editor window kept behind Minecraft's and the real pointer after a raise, the monitor's size from the config,
 * and the editor's own window placement in the project's layout. So are milestone 3's: Watching's state on the integrated server
 * through {@code J}, {@code H}, the swing and Focus, no picture with nobody near, the editor's picture as a JPEG within the payload's
 * limit, a second player's panel dark, behind a block and with the picture, bad pictures refused, and every Watching payload through
 * its codec.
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
    /** The picture waits until the view has surely been drawn with this phase's camera. */
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    /** North, toward negative z. */
    private static final float YAW = 180f;
    /** The second player stands this many blocks ahead, with their monitor floating toward the camera. */
    private static final double WATCHED_OWNER_AHEAD = 5.0;
    private static final UUID WATCHED_OWNER = new UUID(0x6764696e6d63L, 1L);
    /** A yaw of 0 faces south, back toward the camera, which sees the panel's dark back. */
    private static final MonitorState WATCHED_STATE = new MonitorState(0, MonitorPlacement.DEFAULT_WIDTH,
            MonitorPlacement.DEFAULT_DISTANCE);
    /** How far a pixel's channel may be from the colour looked for. */
    private static final int COLOUR_TOLERANCE = 8;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        SHOWING_A_PANEL_IN_FOCUS, SHOWING_A_PANEL_OUT_OF_FOCUS, HIDING_OTHER_MONITORS, OPENING_THE_EDITOR_SCREEN, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static @Nullable String pendingShot;
    /** The window's centre pixel in the last picture, as {@link NativeImage} gives it: alpha, blue, green, red. */
    private static int centrePixel;
    /** The pixels of the Focus frame's colour in the last picture's middle row. */
    private static int framePixels;
    private static @Nullable RemotePlayer watchedOwner;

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
                    // The Editor Screen would cover the world, and the crosshair the window's middle.
                    minecraft.setScreen(null);
                    minecraft.options.hideGui = true;
                    addWatchedOwner(minecraft);
                    enter(Phase.SHOWING_A_PANEL_IN_FOCUS);
                }
            }
            case SHOWING_A_PANEL_IN_FOCUS -> {
                if (shotSaved("01_watched_panel_in_focus.png")) {
                    if (EditorMonitor.isOut() || !isColour(centrePixel, EditorMonitor.FACE_COLOUR) || framePixels == 0) {
                        throw failed("The window's middle row must cross the second player's dark panel and its Focus frame: own monitor "
                                + "out %s, centre pixel %08x, %d frame pixels".formatted(EditorMonitor.isOut(), centrePixel, framePixels));
                    }
                    LOGGER.info("[screenshots] In Focus, the window's middle row crosses {} pixels of the panel's frame", framePixels);
                    WatchedMonitors.shown(WATCHED_OWNER, WATCHED_STATE);
                    enter(Phase.SHOWING_A_PANEL_OUT_OF_FOCUS);
                }
            }
            case SHOWING_A_PANEL_OUT_OF_FOCUS -> {
                if (shotSaved("02_watched_panel_out_of_focus.png")) {
                    if (!isColour(centrePixel, EditorMonitor.FACE_COLOUR) || framePixels != 0) {
                        throw failed("Out of Focus the panel must have no frame: centre pixel %08x, %d frame pixels".formatted(centrePixel,
                                framePixels));
                    }
                    LOGGER.info("[screenshots] Out of Focus, the panel has no frame");
                    checkTheCodecs(minecraft);
                    ClientConfig.SHOW_OTHER_MONITORS.set(false);
                    enter(Phase.HIDING_OTHER_MONITORS);
                }
            }
            case HIDING_OTHER_MONITORS -> {
                if (waitUntil(WatchedMonitors.count() == 0, "the second player's panel to go with other players' monitors off")) {
                    if (!minecraft.getConnection().hasChannel(ViewerPreferencePayload.TYPE)) {
                        throw failed("The integrated server has no channel for the Viewer's choice");
                    }
                    roundTrip(minecraft, ViewerPreferencePayload.CODEC, new ViewerPreferencePayload(false));
                    if (!minecraft.getConnection().hasChannel(WatchAllowListPayload.TYPE)) {
                        throw failed("The integrated server has no channel for the Owner's allow list");
                    }
                    roundTrip(minecraft, WatchAllowListPayload.CODEC, new WatchAllowListPayload(List.of("Viewer", "Other_2")));
                    LOGGER.info("[screenshots] The allow list came back through its codec");
                    WatchedMonitors.received(WatchedMonitorPayload.shown(WATCHED_OWNER, WATCHED_STATE));
                    if (WatchedMonitors.count() != 0) {
                        throw failed("With other players' monitors off, a panel the server sent before it read the choice still shows");
                    }
                    LOGGER.info("[screenshots] With other players' monitors off, the second player's panel went and stays away");
                    ClientConfig.SHOW_OTHER_MONITORS.set(true);
                    minecraft.level.removeEntity(watchedOwner.getId(), Entity.RemovalReason.DISCARDED);
                    minecraft.options.hideGui = false;
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.OPENING_THE_EDITOR_SCREEN);
                }
            }
            case OPENING_THE_EDITOR_SCREEN -> {
                if (waitUntil(minecraft.screen != null && minecraft.screen.getClass() == EditorScreen.class, "G to open the Editor Screen")) {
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

    /** Before each frame the camera is set again, so the real mouse cannot turn the player during the checks. */
    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!ENABLED || minecraft.player == null || phase.compareTo(Phase.SETTLING_IN_THE_WORLD) < 0 || phase == Phase.DONE) {
            return;
        }
        minecraft.player.setYRot(YAW);
        minecraft.player.setXRot(0f);
        minecraft.player.yRotO = YAW;
        minecraft.player.xRotO = 0f;
        minecraft.player.yHeadRot = YAW;
        minecraft.player.yHeadRotO = YAW;
        minecraft.player.yBodyRot = YAW;
        minecraft.player.yBodyRotO = YAW;
    }

    /** Saves the asked-for picture and keeps its centre pixel and the frame pixels in its middle row. */
    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Post event) {
        if (!ENABLED || pendingShot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        try (NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
            int middle = image.getHeight() / 2;
            centrePixel = image.getPixelRGBA(image.getWidth() / 2, middle);
            framePixels = 0;
            for (int x = 0; x < image.getWidth(); x++) {
                if (isColour(image.getPixelRGBA(x, middle), WatchedMonitors.FOCUS_FRAME_COLOUR)) {
                    framePixels++;
                }
            }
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

    /** Whether a pixel as {@link NativeImage} gives it, alpha, blue, green, red, is near an ARGB colour. */
    private static boolean isColour(int abgr, int argb) {
        return Math.abs((abgr & 0xFF) - (argb >> 16 & 0xFF)) <= COLOUR_TOLERANCE
                && Math.abs((abgr >> 8 & 0xFF) - (argb >> 8 & 0xFF)) <= COLOUR_TOLERANCE
                && Math.abs((abgr >> 16 & 0xFF) - (argb & 0xFF)) <= COLOUR_TOLERANCE;
    }

    /** A second player ahead, whose monitor floats toward the camera in Focus, as the server would announce it. */
    private static void addWatchedOwner(Minecraft minecraft) {
        RemotePlayer owner = new RemotePlayer(minecraft.level, new GameProfile(WATCHED_OWNER, "Owner"));
        owner.moveTo(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ() - WATCHED_OWNER_AHEAD, 0f, 0f);
        minecraft.level.addEntity(owner);
        watchedOwner = owner;
        WatchedMonitors.shown(WATCHED_OWNER, new MonitorState(WATCHED_STATE.anchorYaw(), WATCHED_STATE.width(), WATCHED_STATE.distance(),
                true));
    }

    private static void checkTheCodecs(Minecraft minecraft) {
        roundTrip(minecraft, MonitorStatePayload.CODEC, new MonitorStatePayload(true, 12.5, 2.5, 2.0, true));
        roundTrip(minecraft, WatchedMonitorPayload.CODEC, WatchedMonitorPayload.shown(WATCHED_OWNER, new MonitorState(-30, 3, 4, true)));
        LOGGER.info("[screenshots] Both state payloads came back through their codecs with Focus");
    }

    private static <T> void roundTrip(Minecraft minecraft, StreamCodec<? super RegistryFriendlyByteBuf, T> codec, T payload) {
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), minecraft.level.registryAccess(),
                ConnectionType.NEOFORGE);
        try {
            codec.encode(buffer, payload);
            T back = codec.decode(buffer);
            if (!payload.equals(back) || buffer.readableBytes() != 0) {
                throw failed("%s changed through its codec into %s".formatted(payload, back));
            }
        } finally {
            buffer.release();
        }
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
