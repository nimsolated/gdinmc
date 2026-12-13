package io.github.nimsolated.gdinmc.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.Window;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.File;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.client.tutorial.TutorialSteps;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.registries.Registries;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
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
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, runs the checks of the work in progress against a real Godot editor and closes the
 * game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>The open key starts Godot on the sample project (the test run's own Godot from {@code gdinmc.testGodot}, on
 * {@code gdinmc.testProject}). The checks then ask the Bridge's test probe what reached the editor:
 * <ol>
 * <li>the editor's picture and its UI are the size of Minecraft's window, and the screen pauses the world;</li>
 * <li>frames arrive as fast after the editor loses focus as before;</li>
 * <li>typed keys and characters fill the probe's text field ({@code 01_editor_input.png});</li>
 * <li>F2 and Esc reach Godot instead of taking a Minecraft screenshot or closing the screen;</li>
 * <li>a click reaches Godot at the window pixel it was made at;</li>
 * <li>the Release Key closes the screen without reaching Godot, and the frames stop.</li>
 * </ol>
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
    /** How long frames are counted for, before and after the editor loses focus. */
    private static final int TICKS_TO_COUNT_FRAMES = 100;
    /** The test probe is asked again this often until it reports what a check waits for. */
    private static final int TICKS_BETWEEN_QUESTIONS = 10;
    private static final int TICKS_TO_WAIT_FOR_GODOT = 400;
    /** Godot drew the typed text a frame or two before it reported it; the shot waits until it is surely on screen. */
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    /** With the screen closed, the one credit already given may still bring a frame, and nothing after it. */
    private static final int TICKS_WITH_THE_SCREEN_CLOSED = 100;
    private static final int TICKS_TO_FINISH_WRITING = 40;
    private static final String TYPED_TEXT = "abc";
    /** Larger than the editor's smallest window, 1024x600. */
    private static final int RESIZED_WIDTH = 1200;
    private static final int RESIZED_HEIGHT = 700;
    private static final boolean WINDOWS = Util.getPlatform() == Util.OS.WINDOWS;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, WAITING_FOR_THE_PICTURE, CHECKING_THE_SIZE, CHECKING_THE_STACKING,
        COUNTING_FOCUSED_FRAMES, LOSING_FOCUS, COUNTING_UNFOCUSED_FRAMES, FOCUSING_THE_TEXT_FIELD, TYPING, SHOWING_THE_TEXT,
        PRESSING_MINECRAFT_KEYS, CLICKING, CAPTURING, MOVING_WHILE_CAPTURED, UNCAPTURING, RESIZING, CHECKING_THE_NEW_SIZE, RELEASING,
        SCREEN_CLOSED, FINISHING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static long framesAtCountStart;
    private static long focusedFrames;
    private static int minecraftScreenshotsBefore;
    private static int clickX;
    private static int clickY;
    private static long framesWhenClosed;
    private static String pendingShot;
    /** For the failure message: a new question clears the answer it replaces. */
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
        if (session != null && session.state() == EditorSession.State.ENDED && phase.compareTo(Phase.FINISHING) < 0) {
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
                    ClientConfig.GODOT_EXECUTABLE.set(System.getProperty("gdinmc.testGodot"));
                    ClientConfig.PROJECT_PATH.set(System.getProperty("gdinmc.testProject"));
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.WAITING_FOR_THE_PICTURE);
                }
            }
            case WAITING_FOR_THE_PICTURE -> {
                if (session != null && fitsTheWindow(minecraft, session.latestFrameSize()) && session.latestFrameHasMoreThanOneColour()) {
                    LOGGER.info("[screenshots] The editor's picture arrived at {} after {} frames", session.latestFrameSize(),
                            session.framesReceived());
                    enter(Phase.CHECKING_THE_SIZE);
                }
            }
            case CHECKING_THE_SIZE -> {
                if (!(minecraft.screen instanceof EditorScreen)) {
                    throw failed("The Editor Screen is not open");
                }
                if (!minecraft.isPaused()) {
                    throw failed("The Editor Screen did not pause the singleplayer world");
                }
                Window window = minecraft.getWindow();
                JsonArray windowSize = pair(window.getWidth(), window.getHeight());
                if (godotReports(session, state -> windowSize.equals(pairOf(state.get("window_size")))
                        && windowSize.equals(pairOf(state.get("ui_size"))), "its window and UI at Minecraft's size " + windowSize)) {
                    enter(Phase.CHECKING_THE_STACKING);
                }
            }
            case CHECKING_THE_STACKING -> {
                long editorWindow = session.editorWindow();
                if (editorWindow == 0) {
                    throw failed("The Bridge sent no window handle");
                }
                // On Windows the editor window sits behind Minecraft's while Minecraft's is active (ADR 0005). Whether Minecraft gets
                // focus back is up to Windows: it allows that after real input to Minecraft, which this run has none of.
                long minecraftWindow = minecraft.getWindow().getWindow();
                if (!WINDOWS || waitUntil(!minecraft.isWindowActive() || WindowStacking.isBehind(minecraftWindow, editorWindow),
                        "the editor window to sit behind Minecraft's")) {
                    LOGGER.info("[screenshots] Minecraft's window is {}active, the editor's {}", minecraft.isWindowActive() ? "" : "not ",
                            WINDOWS ? (WindowStacking.editorHasFocus(editorWindow) ? "has focus" : "has no focus") : "is not checked");
                    framesAtCountStart = session.framesReceived();
                    enter(Phase.COUNTING_FOCUSED_FRAMES);
                }
            }
            case COUNTING_FOCUSED_FRAMES -> {
                if (ticksInPhase == TICKS_TO_COUNT_FRAMES) {
                    focusedFrames = session.framesReceived() - framesAtCountStart;
                    session.sendTestCommand("lose_focus");
                    enter(Phase.LOSING_FOCUS);
                }
            }
            case LOSING_FOCUS -> {
                // The editor drops to its unfocused speed limit, and the Bridge puts the focused one back.
                if (godotReports(session, state -> state.get("sleep_usec").getAsLong() == state.get("focused_sleep_usec").getAsLong(),
                        "its focused speed limit after losing focus")) {
                    framesAtCountStart = session.framesReceived();
                    enter(Phase.COUNTING_UNFOCUSED_FRAMES);
                }
            }
            case COUNTING_UNFOCUSED_FRAMES -> {
                if (ticksInPhase == TICKS_TO_COUNT_FRAMES) {
                    long unfocusedFrames = session.framesReceived() - framesAtCountStart;
                    LOGGER.info("[screenshots] {} frames in {} ticks with focus, {} without", focusedFrames, TICKS_TO_COUNT_FRAMES,
                            unfocusedFrames);
                    if (unfocusedFrames * 2 < focusedFrames) {
                        throw failed("Frames slowed from %d to %d after the editor lost focus".formatted(focusedFrames, unfocusedFrames));
                    }
                    enter(Phase.FOCUSING_THE_TEXT_FIELD);
                }
            }
            case FOCUSING_THE_TEXT_FIELD -> {
                if (ticksInPhase == 1) {
                    session.sendTestCommand("focus_text_field");
                } else if (godotReports(session, state -> state.get("text_field_focused").getAsBoolean(), "focus on its text field")) {
                    type(minecraft, TYPED_TEXT);
                    enter(Phase.TYPING);
                }
            }
            case TYPING -> {
                if (godotReports(session, state -> TYPED_TEXT.equals(state.get("text").getAsString()), "the typed text")) {
                    enter(Phase.SHOWING_THE_TEXT);
                }
            }
            case SHOWING_THE_TEXT -> {
                if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
                    pendingShot = "01_editor_input.png";
                } else if (ticksInPhase > TICKS_BEFORE_THE_SHOT && pendingShot == null) {
                    enter(Phase.PRESSING_MINECRAFT_KEYS);
                }
            }
            case PRESSING_MINECRAFT_KEYS -> {
                if (ticksInPhase == 1) {
                    minecraftScreenshotsBefore = minecraftScreenshots(minecraft);
                    press(minecraft, GLFW.GLFW_KEY_F2);
                    press(minecraft, GLFW.GLFW_KEY_ESCAPE);
                } else if (godotReports(session, state -> keys(state).containsAll(List.of("F2", "Escape")), "F2 and Escape")) {
                    if (!(minecraft.screen instanceof EditorScreen)) {
                        throw failed("Escape closed the Editor Screen");
                    }
                    if (minecraftScreenshots(minecraft) != minecraftScreenshotsBefore) {
                        throw failed("F2 took a Minecraft screenshot");
                    }
                    enter(Phase.CLICKING);
                }
            }
            case CLICKING -> {
                if (ticksInPhase == 1) {
                    clickX = minecraft.getWindow().getWidth() / 2;
                    clickY = minecraft.getWindow().getHeight() / 2;
                    click(minecraft, clickX, clickY);
                } else if (godotReports(session, state -> pair(clickX, clickY).equals(pairOf(state.get("last_click"))),
                        "a click at " + clickX + "," + clickY)) {
                    enter(Phase.CAPTURING);
                }
            }
            case CAPTURING -> {
                if (ticksInPhase == 1) {
                    session.sendTestCommand("capture");
                } else if (waitUntil(cursorMode(minecraft) == GLFW.GLFW_CURSOR_DISABLED, "Minecraft to lock its pointer for Godot's capture")) {
                    // The first move goes from wherever the lock found the real pointer.
                    move(minecraft, clickX + 7, clickY + 7);
                    enter(Phase.MOVING_WHILE_CAPTURED);
                }
            }
            case MOVING_WHILE_CAPTURED -> {
                if (ticksInPhase == 5) {
                    // A tick later, so Godot does not add the two moves up into one event.
                    move(minecraft, clickX + 47, clickY + 27);
                } else if (ticksInPhase > 5 && godotReports(session, state -> pair(40, 20).equals(pairOf(state.get("last_captured_motion"))),
                        "a move of 40,20 while it captures the mouse")) {
                    session.sendTestCommand("release");
                    enter(Phase.UNCAPTURING);
                }
            }
            case UNCAPTURING -> {
                if (waitUntil(cursorMode(minecraft) == GLFW.GLFW_CURSOR_NORMAL, "Minecraft to unlock its pointer")) {
                    GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), RESIZED_WIDTH, RESIZED_HEIGHT);
                    enter(Phase.RESIZING);
                }
            }
            case RESIZING -> {
                Window window = minecraft.getWindow();
                if (waitUntil(window.getWidth() == RESIZED_WIDTH && window.getHeight() == RESIZED_HEIGHT
                        && fitsTheWindow(minecraft, session.latestFrameSize()), "a picture at the new window size")) {
                    enter(Phase.CHECKING_THE_NEW_SIZE);
                }
            }
            case CHECKING_THE_NEW_SIZE -> {
                JsonArray size = pair(RESIZED_WIDTH, RESIZED_HEIGHT);
                if (godotReports(session, state -> size.equals(pairOf(state.get("window_size"))) && size.equals(pairOf(state.get("ui_size"))),
                        "its window and UI at the new size " + size)) {
                    enter(Phase.RELEASING);
                }
            }
            case RELEASING -> {
                if (ticksInPhase == 1) {
                    long window = minecraft.getWindow().getWindow();
                    minecraft.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_RIGHT_CONTROL, 0, GLFW.GLFW_PRESS, GLFW.GLFW_MOD_CONTROL);
                    if (minecraft.screen instanceof EditorScreen) {
                        throw failed("The Release Key did not close the Editor Screen");
                    }
                    minecraft.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_RIGHT_CONTROL, 0, GLFW.GLFW_RELEASE, 0);
                    framesWhenClosed = session.framesReceived();
                } else if (ticksInPhase == TICKS_BETWEEN_QUESTIONS) {
                    // Asked once Godot has surely handled any key it got, so the answer cannot be from before the press.
                    session.sendTestCommand("state");
                } else if (ticksInPhase > TICKS_BETWEEN_QUESTIONS && godotReports(session, state -> true, "its state")) {
                    if (keys(testState(session)).contains("Ctrl")) {
                        throw failed("The Release Key reached Godot");
                    }
                    enter(Phase.SCREEN_CLOSED);
                }
            }
            case SCREEN_CLOSED -> {
                if (ticksInPhase == TICKS_WITH_THE_SCREEN_CLOSED) {
                    long extraFrames = session.framesReceived() - framesWhenClosed;
                    if (extraFrames > 1) {
                        throw failed("%d frames arrived while the Editor Screen was closed".formatted(extraFrames));
                    }
                    LOGGER.info("[screenshots] {} frames arrived while the Editor Screen was closed", extraFrames);
                    session.stopEditorForTestRun();
                    enter(Phase.FINISHING);
                }
            }
            case FINISHING -> {
                if (ticksInPhase >= TICKS_TO_FINISH_WRITING) {
                    LOGGER.info("[screenshots] Done");
                    phase = Phase.DONE;
                    minecraft.stop();
                }
            }
            case DONE -> {
            }
        }
    }

    @SubscribeEvent
    public static void onRenderFrame(RenderFrameEvent.Post event) {
        if (!ENABLED || pendingShot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                message -> LOGGER.info("[screenshots] {}", message.getString()));
        pendingShot = null;
    }

    /**
     * Whether the Bridge's test probe reports what {@code check} wants. Asks it again every few ticks, because Godot handles input on
     * its next frame, and fails the run if it never does.
     */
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

    private static List<String> keys(@Nullable JsonObject state) {
        return state == null ? List.of() : state.getAsJsonArray("keys").asList().stream().map(JsonElement::getAsString).toList();
    }

    private static JsonArray pair(int first, int second) {
        JsonArray pair = new JsonArray();
        pair.add(first);
        pair.add(second);
        return pair;
    }

    /** The first two numbers of a JSON array as whole numbers: Godot's JSON writes every number as a float. */
    private static JsonArray pairOf(@Nullable JsonElement values) {
        if (values == null || !values.isJsonArray() || values.getAsJsonArray().size() < 2) {
            return new JsonArray();
        }
        JsonArray array = values.getAsJsonArray();
        return pair(array.get(0).getAsInt(), array.get(1).getAsInt());
    }

    /** Through the calls GLFW's callbacks lead to: the key press, then the character, then the release. */
    private static void type(Minecraft minecraft, String text) {
        long window = minecraft.getWindow().getWindow();
        for (char character : text.toCharArray()) {
            int key = GLFW.GLFW_KEY_A + (character - 'a');
            minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
            minecraft.screen.charTyped(character, 0);
            minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
        }
    }

    private static void press(Minecraft minecraft, int key) {
        long window = minecraft.getWindow().getWindow();
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    /** At a window pixel, given to the screen in GUI coordinates as MouseHandler gives them. */
    private static void click(Minecraft minecraft, int x, int y) {
        move(minecraft, x, y);
        minecraft.screen.mouseClicked(guiX(minecraft, x), guiY(minecraft, y), GLFW.GLFW_MOUSE_BUTTON_LEFT);
        minecraft.screen.mouseReleased(guiX(minecraft, x), guiY(minecraft, y), GLFW.GLFW_MOUSE_BUTTON_LEFT);
    }

    private static void move(Minecraft minecraft, int x, int y) {
        minecraft.screen.mouseMoved(guiX(minecraft, x), guiY(minecraft, y));
    }

    /** The middle of the pixel, so rounding on the way back lands on it. */
    private static double guiX(Minecraft minecraft, int x) {
        return (x + 0.5) * minecraft.getWindow().getGuiScaledWidth() / minecraft.getWindow().getWidth();
    }

    private static double guiY(Minecraft minecraft, int y) {
        return (y + 0.5) * minecraft.getWindow().getGuiScaledHeight() / minecraft.getWindow().getHeight();
    }

    private static int cursorMode(Minecraft minecraft) {
        return GLFW.glfwGetInputMode(minecraft.getWindow().getWindow(), GLFW.GLFW_CURSOR);
    }

    /** Whether {@code condition} holds yet, failing the run once Godot has had its time. */
    private static boolean waitUntil(boolean condition, String what) {
        if (!condition && ticksInPhase > TICKS_TO_WAIT_FOR_GODOT) {
            throw failed("Waited in vain for " + what);
        }
        return condition;
    }

    /** Minecraft names its own screenshots by date; the run's shots start with their number. */
    private static int minecraftScreenshots(Minecraft minecraft) {
        File[] shots = new File(minecraft.gameDirectory, Screenshot.SCREENSHOT_DIR).listFiles((dir, name) -> !name.startsWith("0"));
        return shots == null ? 0 : shots.length;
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
