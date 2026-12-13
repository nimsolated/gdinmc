package io.github.nimsolated.gdinmc.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.Window;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.protocol.Messages;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. Its checks now: the picture of a change on an idle editor,
 * Godot's pointer shapes, the editor window kept behind Minecraft's, the real pointer, the monitor's size from the config, a normal close,
 * and the editor's own window placement. The run gives the test Godot ({@code gdinmc.testGodot}) a project list with the sample project
 * ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked, waits until the editor's picture fills the window and
 * asks the editor to quit. That is what the CI job needs to catch a crash while the client starts or draws the editor, and the next check
 * starts from that open editor. The checks of milestone 1, and the questions to the Bridge's test probe, the input calls and the picture
 * taking they use, are in the git history of this file and come back with the next check: the project picker and Bridge prompt pictures,
 * the picture's size and the window stacking, the frame rate without focus, typing, clicks, F2 and Esc, Godot's mouse capture, a game
 * window smaller than Godot's smallest editor, the speed count at 1920x1080, the idle editor, the Release Key and the frames while the
 * screen is closed.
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
    /** The editor window's own placement in the test project's layout, as a player's Godot would have saved it. */
    private static final List<String> OWN_EDITOR_WINDOW = List.of("screen=0", "mode=\"windowed\"", "size=Vector2i(800, 600)",
            "position=Vector2i(40, 60)");
    private static final int TICKS_BETWEEN_QUESTIONS = 10;
    /** Long enough for the editor to draw its last frame, so it has nothing left to draw. */
    private static final int TICKS_TO_GO_IDLE = 40;
    /** Godot's DisplayServer.CURSOR_IBEAM. */
    private static final int GODOT_IBEAM = 1;

    /** Values unlike the defaults, so the check sees the config reach the panel. */
    private static final double MONITOR_WIDTH = 4.0;
    private static final double MONITOR_DISTANCE = 3.0;
    private static final int TICKS_TO_DRAW_THE_MONITOR = 5;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        GOING_IDLE, CHECKING_THE_CHANGE, POINTING_AT_THE_TEXT_FIELD, CHECKING_THE_TEXT_BEAM, CHECKING_THE_ARROW, CHECKING_THE_STACKING,
        CHECKING_THE_RESTACK, CHECKING_THE_POINTER, CHECKING_THE_MONITOR_SIZE, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static long framesBeforeTheChange;
    private static int restacksBeforeTheRaise;
    private static @Nullable JsonObject lastAnswer;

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
                    writeOwnEditorWindow();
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
                    session.sendTestCommand("idle");
                    enter(Phase.GOING_IDLE);
                }
            }
            case GOING_IDLE -> {
                if (ticksInPhase == TICKS_TO_GO_IDLE) {
                    framesBeforeTheChange = session.framesReceived();
                    session.sendTestCommand("change_text");
                    enter(Phase.CHECKING_THE_CHANGE);
                }
            }
            case CHECKING_THE_CHANGE -> {
                // On Forward+ the Bridge reads pictures asynchronously, and a read comes back only after more frames are drawn.
                if (session.framesReceived() > framesBeforeTheChange && godotReports(session,
                        state -> "x".equals(state.get("text").getAsString()) && state.get("pending_reads").getAsInt() == 0,
                        "the changed text with no picture reads left waiting")) {
                    LOGGER.info("[screenshots] The picture of a change on an idle editor went out within {} ticks", ticksInPhase);
                    enter(Phase.POINTING_AT_THE_TEXT_FIELD);
                }
            }
            case POINTING_AT_THE_TEXT_FIELD -> {
                if (godotReports(session, state -> state.has("text_field_centre"), "where its text field is")) {
                    JsonArray centre = lastAnswer.getAsJsonArray("text_field_centre");
                    session.send(Messages.encodeMouseMotion(new Messages.MouseMotion(0, centre.get(0).getAsInt(), centre.get(1).getAsInt())));
                    enter(Phase.CHECKING_THE_TEXT_BEAM);
                }
            }
            case CHECKING_THE_TEXT_BEAM -> {
                if (waitUntil(EditorCursor.shown() == GODOT_IBEAM, "Godot's text beam on Minecraft's pointer")) {
                    // The 3D view fills the picture's middle.
                    session.send(Messages.encodeMouseMotion(new Messages.MouseMotion(0, minecraft.getWindow().getWidth() / 2,
                            minecraft.getWindow().getHeight() / 2)));
                    enter(Phase.CHECKING_THE_ARROW);
                }
            }
            case CHECKING_THE_ARROW -> {
                if (waitUntil(EditorCursor.shown() == EditorCursor.ARROW, "Godot's arrow again over the 3D view")) {
                    LOGGER.info("[screenshots] Minecraft's pointer took Godot's text beam over the text field and its arrow over the 3D view");
                    enter(Phase.CHECKING_THE_STACKING);
                }
            }
            case CHECKING_THE_STACKING -> {
                long editorWindow = session.editorWindow();
                boolean active = minecraft.isWindowActive();
                boolean behind = WindowStacking.isBehind(minecraft.getWindow().getWindow(), editorWindow);
                if (waitUntil(active && behind, "Minecraft's window to be active (%s) with the editor's behind it (%s)".formatted(active,
                        behind))) {
                    restacksBeforeTheRaise = WindowStacking.restacksForTestRun();
                    WindowStacking.raiseEditorForTestRun(editorWindow);
                    enter(Phase.CHECKING_THE_RESTACK);
                }
            }
            case CHECKING_THE_RESTACK -> {
                int restacks = WindowStacking.restacksForTestRun() - restacksBeforeTheRaise;
                boolean behind = WindowStacking.isBehind(minecraft.getWindow().getWindow(), session.editorWindow());
                String state = "%d restacks, behind: %s, active: %s".formatted(restacks, behind, minecraft.isWindowActive());
                if (waitUntil(restacks > 0 && behind, "the raised editor window to go back behind Minecraft's (" + state + ")")) {
                    LOGGER.info("[screenshots] Minecraft's window is active, and the raised editor window went back behind it within {} "
                            + "ticks", ticksInPhase);
                    enter(Phase.CHECKING_THE_POINTER);
                }
            }
            case CHECKING_THE_POINTER -> {
                Window window = minecraft.getWindow();
                double[] x = new double[1];
                double[] y = new double[1];
                GLFW.glfwGetCursorPos(window.getWindow(), x, y);
                int[] pointer = WindowStacking.pointer();
                // GLFW gives the pointer from the window's top left, in the same screen coordinates.
                if (waitUntil(pointer != null && Math.abs(pointer[0] - window.getX() - x[0]) <= 1
                        && Math.abs(pointer[1] - window.getY() - y[0]) <= 1, "the real pointer to match GLFW's")) {
                    LOGGER.info("[screenshots] The real pointer at {},{} matches GLFW's {},{} in the window at {},{}", pointer[0],
                            pointer[1], x[0], y[0], window.getX(), window.getY());
                    minecraft.setScreen(null);
                    ClientConfig.MONITOR_WIDTH.set(MONITOR_WIDTH);
                    ClientConfig.MONITOR_DISTANCE.set(MONITOR_DISTANCE);
                    EditorMonitor.show(minecraft);
                    enter(Phase.CHECKING_THE_MONITOR_SIZE);
                }
            }
            case CHECKING_THE_MONITOR_SIZE -> {
                MonitorPanel panel = EditorMonitor.lastPanel();
                if (waitUntil(panel != null && ticksInPhase > TICKS_TO_DRAW_THE_MONITOR, "the Editor Monitor's panel")) {
                    Vec3 eyes = minecraft.player.getEyePosition(1f);
                    double distance = eyes.distanceTo(new Vec3(panel.centreX(), panel.centreY(), panel.centreZ()));
                    if (Math.abs(panel.width() - MONITOR_WIDTH) > 0.01 || Math.abs(distance - MONITOR_DISTANCE) > 0.01) {
                        throw failed("The monitor is %.2f blocks wide and %.2f away, not the config's %.2f and %.2f"
                                .formatted(panel.width(), distance, MONITOR_WIDTH, MONITOR_DISTANCE));
                    }
                    LOGGER.info("[screenshots] The monitor is {} blocks wide and {} away, as the config says", MONITOR_WIDTH,
                            MONITOR_DISTANCE);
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
                    List<String> saved = editorWindowSection();
                    if (!Set.copyOf(saved).equals(Set.copyOf(OWN_EDITOR_WINDOW))) {
                        throw failed("Godot saved its window as %s, not its own placement %s".formatted(saved, OWN_EDITOR_WINDOW));
                    }
                    LOGGER.info("[screenshots] Godot saved its own window placement, not Minecraft's");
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

    private static Path editorLayout() {
        return testProject().resolve(".godot").resolve("editor").resolve("editor_layout.cfg");
    }

    private static void writeOwnEditorWindow() {
        try {
            Files.createDirectories(editorLayout().getParent());
            Files.writeString(editorLayout(), "[EditorWindow]\n\n" + String.join("\n", OWN_EDITOR_WINDOW) + "\n");
        } catch (IOException e) {
            throw failed("Could not write the test project's editor layout: " + e);
        }
    }

    /** The lines of the layout's EditorWindow section, without blank ones. */
    private static List<String> editorWindowSection() {
        List<String> lines = new ArrayList<>();
        try {
            boolean inside = false;
            for (String line : Files.readAllLines(editorLayout())) {
                if (line.startsWith("[")) {
                    inside = line.equals("[EditorWindow]");
                } else if (inside && !line.isBlank()) {
                    lines.add(line);
                }
            }
        } catch (IOException e) {
            throw failed("Could not read the test project's editor layout: " + e);
        }
        return lines;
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

    private static boolean godotReports(EditorSession session, Predicate<JsonObject> check, String what) {
        JsonObject state = testState(session);
        if (state != null) {
            lastAnswer = state;
            if (check.test(state)) {
                return true;
            }
        }
        if (ticksInPhase > TICKS_TO_WAIT_FOR_GODOT) {
            throw failed("Godot never reported %s. It last reported %s".formatted(what, lastAnswer));
        }
        if (ticksInPhase % TICKS_BETWEEN_QUESTIONS == 0) {
            session.sendTestCommand("state");
        }
        return false;
    }

    private static @Nullable JsonObject testState(EditorSession session) {
        String state = session.testState();
        return state == null ? null : JsonParser.parseString(state).getAsJsonObject();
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
