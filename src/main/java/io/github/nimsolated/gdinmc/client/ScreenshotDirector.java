package io.github.nimsolated.gdinmc.client;

import com.mojang.authlib.GameProfile;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.server.WatchRelay;
import io.github.nimsolated.gdinmc.watch.MonitorState;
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
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.block.Blocks;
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
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture fills the window. Then it checks Watching, the work in progress:
 * <ul>
 * <li>with the monitor out, {@code J} turns Watching on, and the integrated server gets the monitor's direction through the real
 * payload;</li>
 * <li>the server's direction follows the monitor's swing, it is gone while {@code H} hides the monitor, it stays in Focus, and
 * {@code J} takes it away again;</li>
 * <li>a second player's panel, fed in by hand, shows as a dark face, and a block between it and the camera hides it.</li>
 * </ul>
 * Last it opens the Editor Screen, asks the editor to quit and checks that the connection ends with a normal close.
 *
 * <p>The checks of milestone 1, and the questions to the Bridge's test probe and the input calls they use, are in the git history of
 * this file: the project picker and Bridge prompt pictures, the picture's
 * size and the window stacking, the frame rate without focus, typing, clicks, F2 and Esc, Godot's mouse capture, a game window smaller than
 * Godot's smallest editor, the speed count at 1920x1080, the idle editor, the Release Key and the frames while the screen is closed. The
 * checks of the work merged after milestone 2 are there too: the picture of a change on an idle editor, Godot's pointer shapes on
 * Minecraft's pointer, the editor window kept behind Minecraft's and the real pointer after a raise, the monitor's size from the config,
 * and the editor's own window placement in the project's layout.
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
    /** Every run stands on the same spot, so the block the checks place lands in the same place, and the setup can clear it. */
    private static final BlockPos STANDING_AT = new BlockPos(0, -60, 0);
    /** The picture waits until the view has surely been drawn with this phase's camera. */
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    private static final float START_YAW = 180f;
    private static final float LARGE_TURN = 100f;
    /** How close the server's direction must come to the player's after the swing, in degrees. */
    private static final double SWUNG_BACK = 2.0;
    private static final int TICKS_IN_FOCUS = 20;
    /** The second player stands this many blocks ahead, with their monitor floating toward the camera. */
    private static final double WATCHED_OWNER_AHEAD = 5.0;
    private static final UUID WATCHED_OWNER = new UUID(0x6764696e6d63L, 1L);
    /** How far a picture's channel may be from the dark face's. */
    private static final int COLOUR_TOLERANCE = 8;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        STARTING_WATCHING, TURNING_AWAY, HIDING_THE_MONITOR, SHOWING_THE_MONITOR, FOCUSING, IN_FOCUS, STOPPING_WATCHING,
        SHOWING_A_WATCHED_PANEL, PLACING_A_BLOCK, SHOWING_THE_BLOCK, OPENING_THE_EDITOR_SCREEN, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static @Nullable String pendingShot;
    /** The window's centre pixel in the last picture, as {@link NativeImage} gives it: alpha, blue, green, red. */
    private static int centrePixel;
    /** The camera every frame is drawn with, so the real mouse cannot turn the player during the checks. */
    private static float yaw = START_YAW;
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
                    minecraft.setScreen(null);
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    KeyMapping.click(KeyMappings.TOGGLE_WATCHING.getKey());
                    enter(Phase.STARTING_WATCHING);
                }
            }
            case STARTING_WATCHING -> {
                MonitorState state = serverState(minecraft);
                if (waitUntil(Watching.isOn() && EditorMonitor.isOut() && state != null
                        && Math.abs(MonitorPlacement.wrapDegrees(state.anchorYaw() - EditorMonitor.anchorYaw())) < 0.01,
                        "J to send the monitor's direction to the server, which has " + state)) {
                    LOGGER.info("[screenshots] Watching is on, and the server has the monitor at {} degrees", state.anchorYaw());
                    yaw = START_YAW + LARGE_TURN;
                    enter(Phase.TURNING_AWAY);
                }
            }
            case TURNING_AWAY -> {
                MonitorState state = serverState(minecraft);
                if (waitUntil(state != null && Math.abs(MonitorPlacement.wrapDegrees(state.anchorYaw() - yaw)) < SWUNG_BACK,
                        "the server's direction to follow the swing, it has " + state)) {
                    LOGGER.info("[screenshots] The server's direction followed the swing after {} ticks", ticksInPhase);
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    enter(Phase.HIDING_THE_MONITOR);
                }
            }
            case HIDING_THE_MONITOR -> {
                if (waitUntil(serverState(minecraft) == null, "the server to drop the hidden monitor")) {
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    enter(Phase.SHOWING_THE_MONITOR);
                }
            }
            case SHOWING_THE_MONITOR -> {
                if (waitUntil(serverState(minecraft) != null, "the server to get the monitor back once H showed it")) {
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.FOCUSING);
                }
            }
            case FOCUSING -> {
                if (waitUntil(minecraft.screen instanceof MonitorFocusScreen && EditorMonitor.inFullFocus(), "G to give the monitor Focus")) {
                    enter(Phase.IN_FOCUS);
                }
            }
            case IN_FOCUS -> {
                if (ticksInPhase == TICKS_IN_FOCUS) {
                    if (serverState(minecraft) == null) {
                        throw failed("Viewers must keep seeing the monitor at rest while the Owner is in Focus");
                    }
                    long window = minecraft.getWindow().getWindow();
                    minecraft.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_RIGHT_CONTROL, 0, GLFW.GLFW_PRESS, GLFW.GLFW_MOD_CONTROL);
                    minecraft.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_RIGHT_CONTROL, 0, GLFW.GLFW_RELEASE, 0);
                    if (minecraft.screen != null) {
                        throw failed("The Release Key did not end Focus, the screen is " + minecraft.screen);
                    }
                    KeyMapping.click(KeyMappings.TOGGLE_WATCHING.getKey());
                    enter(Phase.STOPPING_WATCHING);
                }
            }
            case STOPPING_WATCHING -> {
                if (waitUntil(!Watching.isOn() && serverState(minecraft) == null, "J to turn Watching off")) {
                    LOGGER.info("[screenshots] Watching followed H and Focus, and J turned it off");
                    // The player's own monitor would cover the other player's panel.
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    yaw = START_YAW;
                    minecraft.options.hideGui = true;
                    addWatchedOwner(minecraft);
                    enter(Phase.SHOWING_A_WATCHED_PANEL);
                }
            }
            case SHOWING_A_WATCHED_PANEL -> {
                if (shotSaved("01_watched_panel.png")) {
                    if (EditorMonitor.isOut() || !isDarkFace(centrePixel)) {
                        throw failed("The window's centre must show the second player's dark panel: own monitor out %s, pixel %08x"
                                .formatted(EditorMonitor.isOut(), centrePixel));
                    }
                    runCommand(minecraft, "setblock %d %d %d stone".formatted(blockAhead().getX(), blockAhead().getY(), blockAhead().getZ()));
                    enter(Phase.PLACING_A_BLOCK);
                }
            }
            case PLACING_A_BLOCK -> {
                if (waitUntil(minecraft.level.getBlockState(blockAhead()).is(Blocks.STONE), "the block between the camera and the panel")) {
                    enter(Phase.SHOWING_THE_BLOCK);
                }
            }
            case SHOWING_THE_BLOCK -> {
                if (shotSaved("02_watched_panel_behind_block.png")) {
                    if (isDarkFace(centrePixel)) {
                        throw failed("A block between the camera and the second player's panel must hide the panel");
                    }
                    runCommand(minecraft, "setblock %d %d %d air".formatted(blockAhead().getX(), blockAhead().getY(), blockAhead().getZ()));
                    WatchedMonitors.hidden(WATCHED_OWNER);
                    minecraft.level.removeEntity(watchedOwner.getId(), Entity.RemovalReason.DISCARDED);
                    if (WatchedMonitors.count() != 0) {
                        throw failed("The second player's panel is still there once hidden");
                    }
                    LOGGER.info("[screenshots] The second player's panel showed, and a block hid it");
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

    /** Before each frame the camera is set again, so every picture and check sees the view it chose. */
    @SubscribeEvent
    public static void onRenderFramePre(RenderFrameEvent.Pre event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!ENABLED || minecraft.player == null || phase.compareTo(Phase.SETTLING_IN_THE_WORLD) < 0 || phase == Phase.DONE) {
            return;
        }
        minecraft.player.setYRot(yaw);
        minecraft.player.setXRot(0f);
        minecraft.player.yRotO = yaw;
        minecraft.player.xRotO = 0f;
        minecraft.player.yHeadRot = yaw;
        minecraft.player.yHeadRotO = yaw;
        minecraft.player.yBodyRot = yaw;
        minecraft.player.yBodyRotO = yaw;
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

    /** What the integrated server holds for this player, read on the server thread. */
    private static @Nullable MonitorState serverState(Minecraft minecraft) {
        UUID player = minecraft.player.getUUID();
        return minecraft.getSingleplayerServer().submit(() -> WatchRelay.watchedState(player)).join();
    }

    /** A second player ahead, whose monitor floats toward the camera, as the server would announce it. */
    private static void addWatchedOwner(Minecraft minecraft) {
        RemotePlayer owner = new RemotePlayer(minecraft.level, new GameProfile(WATCHED_OWNER, "Owner"));
        owner.moveTo(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ() - WATCHED_OWNER_AHEAD, 0f, 0f);
        minecraft.level.addEntity(owner);
        watchedOwner = owner;
        // A yaw of 0 faces south, back toward the camera.
        WatchedMonitors.shown(WATCHED_OWNER, new MonitorState(0, MonitorPlacement.DEFAULT_WIDTH, MonitorPlacement.DEFAULT_DISTANCE));
    }

    /** Between the camera and the second player's panel, at eye height. The player looks north, toward negative z. */
    private static BlockPos blockAhead() {
        return STANDING_AT.above(1).north(2);
    }

    private static void runCommand(Minecraft minecraft, String command) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        server.execute(() -> server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), command));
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
            server.getCommands().performPrefixedCommand(source, "tp @p %d.5 %d %d.5 %.0f 0".formatted(STANDING_AT.getX(), STANDING_AT.getY(),
                    STANDING_AT.getZ(), START_YAW));
            // A failed run may have left the checks' block.
            BlockPos block = blockAhead();
            server.getCommands().performPrefixedCommand(source, "setblock %d %d %d air".formatted(block.getX(), block.getY(), block.getZ()));
        });
    }
}
