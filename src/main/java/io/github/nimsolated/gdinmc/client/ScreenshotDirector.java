package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPlacement;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.NarratorStatus;
import net.minecraft.client.Screenshot;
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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor, runs the checks of the work in progress and closes the
 * game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>The run gives the test Godot ({@code gdinmc.testGodot}) a project list with the sample project ({@code gdinmc.testProject}) and
 * presses {@code H}, the Editor Monitor's key. The checks of the work in progress, the Editor Monitor:
 * <ol>
 * <li>{@code H} with no editor opens the project picker, and after the pick and the Bridge prompt no screen is open, the world runs
 * and the monitor is out;</li>
 * <li>pictures of the monitor in first person, third person from behind and from the front, and from above;</li>
 * <li>the monitor stays where it is while the player turns 40 degrees, and swings back in front after a turn of 100;</li>
 * <li>frames stop while the player looks away from the monitor and while it is hidden, and come again when it is back in view;</li>
 * <li>with the monitor hidden, {@code G} opens the Editor Screen.</li>
 * </ol>
 * The run ends by asking the editor to quit. Milestone 1's checks are in the git history of this file.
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
    private static final int TICKS_TO_COUNT_FRAMES = 100;
    /** Long enough for a swing to have begun and ended, had it started. */
    private static final int TICKS_AFTER_A_SMALL_TURN = 40;
    private static final float START_YAW = 180f;
    private static final float SMALL_TURN = 40f;
    private static final float LARGE_TURN = 100f;
    /** How close the swing must bring the monitor back in front, in degrees. */
    private static final double SWUNG_BACK = 2.0;

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        SHOWING_FIRST_PERSON, SHOWING_THIRD_PERSON_BACK, SHOWING_THIRD_PERSON_FRONT, SHOWING_FROM_ABOVE, TURNING_A_LITTLE, TURNING_AWAY,
        LOOKING_UP, LOOKING_AHEAD, HIDING, OPENING_THE_EDITOR_SCREEN, SHOWING_AGAIN, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static String pendingShot;
    /** The camera every frame is drawn with, so the real mouse cannot turn the player during the checks. */
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    private static long framesAtCountStart;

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
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    enter(Phase.PICKING_THE_PROJECT);
                }
            }
            case PICKING_THE_PROJECT -> {
                if (waitUntil(minecraft.screen instanceof ProjectPickerScreen, "the project picker after H")) {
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
                    if (minecraft.screen != null) {
                        throw failed("The editor started from H opened " + minecraft.screen.getClass().getSimpleName());
                    }
                    enter(Phase.WAITING_FOR_THE_PICTURE);
                }
            }
            case WAITING_FOR_THE_PICTURE -> {
                if (minecraft.screen != null || !EditorMonitor.isOut()) {
                    throw failed("While the editor starts from H no screen may open and the monitor must be out: screen %s, out %s"
                            .formatted(minecraft.screen, EditorMonitor.isOut()));
                }
                if (session != null && fitsTheWindow(minecraft, session.latestFrameSize()) && session.latestFrameHasMoreThanOneColour()) {
                    // Checked only now: Minecraft sets its pause after drawing a frame, and a slow frame runs several ticks first.
                    if (minecraft.isPaused()) {
                        throw failed("The world is paused while the editor started from H shows on the monitor");
                    }
                    LOGGER.info("[screenshots] The monitor's picture arrived at {} after {} frames", session.latestFrameSize(),
                            session.framesReceived());
                    enter(Phase.SHOWING_FIRST_PERSON);
                }
            }
            case SHOWING_FIRST_PERSON -> {
                if (shotSaved("01_monitor_first_person.png")) {
                    camera = CameraType.THIRD_PERSON_BACK;
                    enter(Phase.SHOWING_THIRD_PERSON_BACK);
                }
            }
            case SHOWING_THIRD_PERSON_BACK -> {
                if (shotSaved("02_monitor_third_person_back.png")) {
                    camera = CameraType.THIRD_PERSON_FRONT;
                    enter(Phase.SHOWING_THIRD_PERSON_FRONT);
                }
            }
            case SHOWING_THIRD_PERSON_FRONT -> {
                if (shotSaved("03_monitor_third_person_front.png")) {
                    // Third person behind a player looking straight down puts the camera above them.
                    camera = CameraType.THIRD_PERSON_BACK;
                    pitch = 90f;
                    enter(Phase.SHOWING_FROM_ABOVE);
                }
            }
            case SHOWING_FROM_ABOVE -> {
                if (shotSaved("04_monitor_from_above.png")) {
                    camera = CameraType.FIRST_PERSON;
                    pitch = 0f;
                    yaw = START_YAW + SMALL_TURN;
                    enter(Phase.TURNING_A_LITTLE);
                }
            }
            case TURNING_A_LITTLE -> {
                if (Math.abs(MonitorPlacement.wrapDegrees(EditorMonitor.anchorYaw() - START_YAW)) > 0.01) {
                    throw failed("The monitor moved to %.1f when the player turned only %.0f degrees".formatted(EditorMonitor.anchorYaw(),
                            SMALL_TURN));
                }
                if (ticksInPhase >= TICKS_AFTER_A_SMALL_TURN) {
                    yaw = START_YAW + LARGE_TURN;
                    enter(Phase.TURNING_AWAY);
                }
            }
            case TURNING_AWAY -> {
                double away = MonitorPlacement.wrapDegrees(EditorMonitor.anchorYaw() - yaw);
                if (waitUntil(Math.abs(away) < SWUNG_BACK, "the monitor to swing back in front, it is %.1f degrees away".formatted(away))) {
                    LOGGER.info("[screenshots] The monitor swung back in front after {} ticks", ticksInPhase);
                    pitch = -90f;
                    enter(Phase.LOOKING_UP);
                }
            }
            case LOOKING_UP -> {
                if (framesStayedAway(session, "while the player looked away from the monitor")) {
                    pitch = 0f;
                    enter(Phase.LOOKING_AHEAD);
                }
            }
            case LOOKING_AHEAD -> {
                if (framesCame(session, "once the monitor was back in view")) {
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    enter(Phase.HIDING);
                }
            }
            case HIDING -> {
                if (ticksInPhase == 2 && EditorMonitor.isOut()) {
                    throw failed("H did not hide the monitor");
                }
                if (framesStayedAway(session, "while the monitor was hidden")) {
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.OPENING_THE_EDITOR_SCREEN);
                }
            }
            case OPENING_THE_EDITOR_SCREEN -> {
                if (waitUntil(minecraft.screen != null && minecraft.screen.getClass() == EditorScreen.class,
                        "G to open the Editor Screen while the monitor is hidden")) {
                    minecraft.setScreen(null);
                    KeyMapping.click(KeyMappings.TOGGLE_MONITOR.getKey());
                    enter(Phase.SHOWING_AGAIN);
                }
            }
            case SHOWING_AGAIN -> {
                if (framesCame(session, "once H showed the monitor again")) {
                    session.requestQuit();
                    enter(Phase.QUITTING);
                }
            }
            case QUITTING -> {
                if (session.state() == EditorSession.State.ENDED) {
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
        minecraft.options.setCameraType(camera);
        minecraft.player.setYRot(yaw);
        minecraft.player.setXRot(pitch);
        minecraft.player.yRotO = yaw;
        minecraft.player.xRotO = pitch;
        minecraft.player.yHeadRot = yaw;
        minecraft.player.yHeadRotO = yaw;
        minecraft.player.yBodyRot = yaw;
        minecraft.player.yBodyRotO = yaw;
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

    /** Whether the count is over with no more frames than the credits already given could bring. Fails the run otherwise. */
    private static boolean framesStayedAway(EditorSession session, String when) {
        if (ticksInPhase == 1) {
            framesAtCountStart = session.framesReceived();
        }
        if (ticksInPhase < TICKS_TO_COUNT_FRAMES) {
            return false;
        }
        long frames = session.framesReceived() - framesAtCountStart;
        if (frames > EditorSession.CREDITS_IN_FLIGHT) {
            throw failed("%d frames arrived %s".formatted(frames, when));
        }
        LOGGER.info("[screenshots] {} frames arrived in {} ticks {}", frames, TICKS_TO_COUNT_FRAMES, when);
        return true;
    }

    /** Whether more frames came than the credits given before this phase could bring. */
    private static boolean framesCame(EditorSession session, String when) {
        if (ticksInPhase == 1) {
            framesAtCountStart = session.framesReceived();
        }
        return waitUntil(session.framesReceived() - framesAtCountStart > EditorSession.CREDITS_IN_FLIGHT, "frames " + when);
    }

    /** Asks for a picture once the phase has settled, and tells when it is saved. */
    private static boolean shotSaved(String name) {
        if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
            pendingShot = name;
        }
        return ticksInPhase > TICKS_BEFORE_THE_SHOT && pendingShot == null;
    }

    private static Path testProject() {
        return Path.of(System.getProperty("gdinmc.testProject"));
    }

    /** The test Godot's own project list, as its Project Manager writes it. */
    private static void writeProjectList(Path godot) {
        Path list = GodotProjects.listFile(godot, Path.of(System.getProperty("user.home")));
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
