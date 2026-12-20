package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.BlockCells;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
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
import net.minecraft.core.BlockPos;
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
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

/**
 * A development tool that does nothing unless the game is started with {@code -Dgdinmc.screenshots=true} (the {@code runClientShots}
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in Focus on the Editor Monitor, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>A check that waits in vain takes a picture named after its phase, such as {@code failed_checking_the_origin.png}, before it fails
 * the run.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture arrives in Focus at the window's size. It grows the window to 1920x1080, counts the editor's pictures a second
 * there for 10 seconds and shrinks it back (#115). Then F5 in the editor starts the game (ADR 0006) in two instances,
 * as the test project's Run Instances asks. An F5 during the editor's first scan of the fresh project starts nothing, so the run
 * presses F5 again every 5 seconds until a game starts. It waits for the sample's Origin marker among the bodies of each game. The
 * marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the Editor Monitor's panel where
 * it floated at rest at Play, game 1's 16 blocks east of it. The run logs the bytes a second of game 0's 2D and its world's pictures
 * a second for 5 seconds, and the sample's HudLabel must show its orange over the screen with the sky round it, though the game
 * sends only the part of its window round its Controls (#161). The run holds every answer to a game's regions back 20 ticks, as a
 * slow Minecraft does, and the sample's FrontBall, Character and DropBall, which starts 5 blocks over the floor, must still come to
 * rest on the floor in both games (#164). Set on game 0's HighStep, the Owner sneaks to its edge and must stop there; set there again,
 * it walks off without sneaking (#101).
 *
 * <p>Then G brings Focus back, which does not pause the games. The run moves the Owner 600 blocks east and waits until game 0's blocks
 * have gone with their chunks, then moves the Owner back and waits until they come again with them (#103). Last it waits until the
 * server's chunk count holds still, since a chunk the server still makes at the stop keeps it from saving. With every other sound
 * source at 0, Minecraft's master volume goes to 1, where the sample's Quiet marker must be down in both games, then back to 0, where
 * it must rise (#157). At noon the sample's Dimmed marker must be down in both games, as their lit Environment has its whole
 * energy, and at midnight it must rise, as Minecraft's light at the camera falls under half (#156). F8 in Focus stops both
 * games and leaves no body or picture behind, and the game's autoload is gone from the project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The checks
 * of milestones 1 to 8 and of the work merged between them, and the questions to the Bridge's test probe, the pixel reads, the input
 * calls and the picture taking they use, are in the git history of this file and come back when that work changes.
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
            "gamerule doMobSpawning false", "time set noon", "weather clear",
            // The sample's games change the world in every run, so the run clears what earlier runs left: gold, emerald and pigs
            // in the two layers over the floor around the spawn, apples, effects and keepInventory.
            "kill @e[type=minecraft:pig]", "kill @e[type=minecraft:item]", "fill ~-24 ~ ~-12 ~24 ~1 ~4 minecraft:air",
            "effect clear @a", "item replace entity @a hotbar.8 with minecraft:air", "gamerule keepInventory false");
    private static final int TICKS_TO_WAIT_FOR_GODOT = 400;
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    /**
     * How often the run presses F5 again while the editor has not taken it. An F5 during the editor's first scan of the fresh project,
     * or while CI's editor still shows its loading dialog, starts no game and is not kept.
     */
    private static final int TICKS_BEFORE_PLAYING_AGAIN = 100;
    /** How long the run waits for the games after its first F5. CI's editor has shown its loading dialog 24 seconds after its first picture. */
    private static final int TICKS_TO_START_THE_GAMES = 2400;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /** The test project's Run Instances, which {@code prepareTestProject} in build.gradle writes. */
    private static final int GAMES = 2;
    /**
     * The scale of the Origin marker at the game's (0, 0, 0) in {@code bridge/sample/main.tscn}, which tells it from the other bodies.
     * The marker is a body with no shape, so the game sends its transform.
     */
    private static final float ORIGIN_SCALE = 0.28f;
    /** The field of view the run starts at: Minecraft's default. */
    private static final int RUN_FOV = 70;
    /** How near the panel's centre the game's origin must be. */
    private static final double ORIGIN_TOLERANCE = 1e-3;
    /** Facing north, the Owner's right is east, where game 1 sits this many blocks from game 0. */
    private static final int GAME_1_EAST = 16;
    /** How long the run holds back every answer to a game's regions, about as long as CI's Minecraft takes. */
    private static final int ANSWERS_HELD_TICKS = 20;
    /**
     * The sample's FrontBall, Character and DropBall, which starts 5 blocks over the floor and far from the others, so no other body's
     * region brings its floor: x and z in the game's space, then how high the body's origin rests over the floor.
     */
    private static final double[][] RESTING_BODIES = {{1.5, -2.5, 0.4}, {-1.5, -2.5, 0}, {-4.5, -9.5, 0.4}};
    /** How long the resting bodies must stay put, so a body falling past its resting height does not count. */
    private static final int TICKS_AT_REST = 20;
    /**
     * How long the run waits for the games' bodies and blocks. On CI's Forward+ the games make their GPU picture pools for 14 seconds
     * as the bodies start to fall, and the bodies of a game starved that long missed the default 20 seconds.
     */
    private static final int TICKS_TO_WAIT_FOR_THE_BLOCKS = 1200;
    /** The size of #115's count of the editor's pictures a second. */
    private static final int SPEED_WIDTH = 1920;
    private static final int SPEED_HEIGHT = 1080;
    private static final long NANOS_TO_COUNT_PICTURES = 10_000_000_000L;
    /** Where the run sets the Owner's feet in game 0, on the sample's HighStep, to sneak to its far edge at z 0. */
    private static final double[] ON_THE_HIGH_STEP = {6.5, 0.8, 0.5};
    private static final double HIGH_STEP_TOP = 0.8;
    private static final double HIGH_STEPS_FAR_FACE = 0;
    private static final double OWNER_HALF_WIDTH = 0.3;
    /** The mod places the Owner by its own sums on the game's float transforms, so close, but not to the last bit. */
    private static final double OWNER_PLACED = 0.01;
    private static final int TICKS_TO_WAIT_FOR_THE_OWNER = 600;
    /** How far east the chunk check moves the Owner: past the chunks the client keeps round the games at any render distance. */
    private static final int CHUNKS_AWAY = 600;
    /** How long the server's chunk count must hold still after the trip: its chunks there are made and gone. */
    private static final int TICKS_SETTLED = 40;
    /** How long the server may take to finish the chunks of the trip. CI's server makes them slowly beside its software rendering. */
    private static final int TICKS_TO_SETTLE_THE_SERVER = 2400;
    /** The sample's Quiet marker, which rises by 1 from QUIET_REST_Y while the game plays at -60 dB or lower. */
    private static final float QUIET_SCALE = 0.63f;
    private static final double QUIET_REST_Y = -20;
    /** The sample's Dimmed marker, which rises by 1 from the probe's height while Minecraft's light at the camera is under half. */
    private static final float DIMMED_SCALE = 0.64f;
    /** The height of the sample's MinecraftProbe, where its markers stand before they rise. */
    private static final double PROBE_Y = 2;
    private static final long NOON = 6000;
    /** The sample's probe sets midnight at the start of the run. */
    private static final long MIDNIGHT = 18000;
    private static final long NANOS_TO_COUNT_THE_2D = 5_000_000_000L;
    /** The middle of the sample's HudLabel, in the game's window and so in Minecraft's, and the label's background. */
    private static final int[] HUD_LABEL_MIDDLE = {72, 40};
    private static final int[] HUD_LABEL_RGB = {255, 136, 0};
    /** A pixel of sky far from the HUD, where the game sends no 2D, so the world must show there. */
    private static final int[] SKY_AWAY_FROM_THE_HUD = {1200, 60};
    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        GROWING_THE_WINDOW, COUNTING_THE_PICTURES, SHRINKING_THE_WINDOW, STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN,
        CHECKING_THE_BODIES_REST, GOING_ONTO_THE_HIGH_STEP, SNEAKING_TO_THE_EDGE, GOING_BACK_ONTO_THE_HIGH_STEP, WALKING_OFF_THE_EDGE,
        LEAVING_THE_CHUNKS,
        COMING_BACK_TO_THE_CHUNKS, SETTLING_THE_SERVER, FOCUS_TO_STOP,
        TURNING_THE_VOLUME_UP, TURNING_THE_VOLUME_DOWN, TURNING_TO_NOON, TURNING_TO_MIDNIGHT,
        COUNTING_THE_2D, CHECKING_THE_HUD,
        STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    /** The F5 presses that started the games, and whether project.godot held the game autoload when the run last looked. */
    private static int presses;
    private static boolean autoloadSeen;
    private static String pendingShot;
    /** Why the run fails, kept while it takes the picture of the failure. */
    private static String failure;
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    /** The centre of the Editor Monitor's panel where it floated at rest at Play. */
    private static double[] panelCentre;
    private static int ticksAtRest;
    private static long picturesAtCountStart;
    private static long nanosAtCountStart;
    private static int widthBeforeTheCount;
    private static int heightBeforeTheCount;
    private static double lastFeetZ;
    /** Where the Owner stood before the chunk check moved them, and how many of game 0's cells held a block there. */
    private static Vec3 beforeTheTrip;
    private static int cellsBeforeTheTrip;
    /** The server's chunk count as its thread last gave it, and how long it has held still. */
    private static volatile int serverChunks = -1;
    private static int lastServerChunks = -1;
    private static int ticksSettled;
    /** At the 2D count's start: the time, the 2D's bytes and the world's pictures so far. */
    private static long nanosAt2DCountStart;
    private static long bytesAtCountStart;
    private static long worldPicturesAtCountStart;
    /** The pixels of Minecraft's frame, counted from its top left, to read in the next frame, or null. */
    private static int[][] screenPixelsAt;
    /** The pixels read there, red in the low byte as NativeImage gives them, or null before they are read. */
    private static int[] screenPixels;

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
            // Every other source at 0 keeps the run silent while the volume check turns the master volume up.
            for (SoundSource source : SoundSource.values()) {
                options.getSoundSourceOptionInstance(source).set(0.0);
            }
            options.tutorialStep = TutorialSteps.NONE;
            // The sample's games set these through object paths in every run, and the options file keeps them.
            options.fov().set(RUN_FOV);
            options.advancedItemTooltips = false;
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
                if (minecraft.player != null && minecraft.player.isDeadOrDying()) {
                    // A failed run can leave the Owner dead in the kept world, and the death screen would hold the run.
                    minecraft.player.respawn();
                } else if (minecraft.level != null && minecraft.player != null && minecraft.screen == null) {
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
                // G opens the editor in Focus on the Editor Monitor, never on a screen of its own.
                if (session != null && minecraft.screen instanceof MonitorFocusScreen && EditorMonitor.isOut()
                        && fitsTheWindow(minecraft, session.latestFrameSize()) && session.latestFrameHasMoreThanOneColour()) {
                    LOGGER.info("[screenshots] The editor's picture arrived in Focus at {} after {} frames", session.latestFrameSize(),
                            session.framesReceived());
                    widthBeforeTheCount = minecraft.getWindow().getWidth();
                    heightBeforeTheCount = minecraft.getWindow().getHeight();
                    GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), SPEED_WIDTH, SPEED_HEIGHT);
                    enter(Phase.GROWING_THE_WINDOW);
                }
            }
            case GROWING_THE_WINDOW -> {
                // CI's window manager may keep a window on its 1920x1080 screen smaller than that, so any larger size counts.
                if (waitUntil(minecraft.getWindow().getWidth() > widthBeforeTheCount && fitsTheWindow(minecraft, session.latestFrameSize()),
                        "the editor's picture in the window grown to %dx%d".formatted(SPEED_WIDTH, SPEED_HEIGHT), TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    LOGGER.info("[screenshots] Counting the editor's pictures at {}", session.latestFrameSize());
                    picturesAtCountStart = session.framesReceived();
                    nanosAtCountStart = System.nanoTime();
                    enter(Phase.COUNTING_THE_PICTURES);
                }
            }
            case COUNTING_THE_PICTURES -> {
                long nanos = System.nanoTime() - nanosAtCountStart;
                if (nanos >= NANOS_TO_COUNT_PICTURES) {
                    LOGGER.info("[screenshots] At {} with {} pictures in flight, {} of the editor's pictures a second reached Minecraft",
                            session.latestFrameSize(), EditorSession.CREDITS_IN_FLIGHT, String.format(Locale.ROOT, "%.1f",
                                    (session.framesReceived() - picturesAtCountStart) * 1e9 / nanos));
                    GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), widthBeforeTheCount, heightBeforeTheCount);
                    enter(Phase.SHRINKING_THE_WINDOW);
                }
            }
            case SHRINKING_THE_WINDOW -> {
                if (waitUntil(minecraft.getWindow().getWidth() == widthBeforeTheCount && fitsTheWindow(minecraft, session.latestFrameSize()),
                        "the editor's picture at the window's size again", TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    GameBlocks.answersHeldTicks = ANSWERS_HELD_TICKS;
                    press(minecraft, GLFW.GLFW_KEY_F5);
                    presses = 1;
                    enter(Phase.STARTING_THE_GAMES);
                }
            }
            case STARTING_THE_GAMES -> {
                // The Bridge writes the game autoload at every Play the editor takes, so without it the editor dropped the key. A Play
                // that is still starting has it, and the run never restarts that one.
                if (ticksInPhase % TICKS_BEFORE_PLAYING_AGAIN == 0 && !GamePlay.playing()) {
                    autoloadSeen = projectHasTheGameAutoload();
                    if (!autoloadSeen && minecraft.screen instanceof MonitorFocusScreen) {
                        LOGGER.info("[screenshots] The editor did not take F5, so the run presses it again");
                        press(minecraft, GLFW.GLFW_KEY_F5);
                        presses++;
                    }
                }
                if (waitUntil(GamePlay.playing(), "the games to start after %d F5 presses, with %s game autoload in project.godot"
                        .formatted(presses, autoloadSeen ? "a" : "no"), TICKS_TO_START_THE_GAMES)) {
                    panelCentre = restingPanelCentre(minecraft);
                    enter(Phase.WAITING_FOR_THE_OBJECTS);
                }
            }
            case WAITING_FOR_THE_OBJECTS -> {
                if (waitUntil(gamesWithTheSample() == GAMES && GamePlay.bodies(GAMES) == null,
                        "the sample's Origin marker in exactly %d games".formatted(GAMES))) {
                    LOGGER.info("[screenshots] Both games sent the sample's Origin marker among {} and {} bodies", GamePlay.bodies(0).count(),
                            GamePlay.bodies(1).count());
                    enter(Phase.CHECKING_THE_ORIGIN);
                }
            }
            case CHECKING_THE_ORIGIN -> {
                if (waitUntil(originsAtThePanel(), "the Origin marker at the panel's centre in game 0 and %d blocks east of it in game 1"
                        .formatted(GAME_1_EAST))) {
                    LOGGER.info("[screenshots] Both games' origins sit at the panel's centre at Play, {}, game 1's {} blocks east of it",
                            at(panelCentre[0], panelCentre[1], panelCentre[2]), GAME_1_EAST);
                    nanosAt2DCountStart = System.nanoTime();
                    bytesAtCountStart = GameScreen.bytesShown(0);
                    worldPicturesAtCountStart = GameViewRenderer.picturesShown(0);
                    enter(Phase.COUNTING_THE_2D);
                }
            }
            case COUNTING_THE_2D -> {
                long nanos = System.nanoTime() - nanosAt2DCountStart;
                if (nanos >= NANOS_TO_COUNT_THE_2D) {
                    double seconds = nanos / 1e9;
                    LOGGER.info("[screenshots] Over {} seconds game 0's 2D brought {} bytes a second, and its world {} pictures a second",
                            String.format(Locale.ROOT, "%.1f", seconds), (long) ((GameScreen.bytesShown(0) - bytesAtCountStart) / seconds),
                            String.format(Locale.ROOT, "%.1f", (GameViewRenderer.picturesShown(0) - worldPicturesAtCountStart) / seconds));
                    enter(Phase.CHECKING_THE_HUD);
                }
            }
            case CHECKING_THE_HUD -> {
                if (GameScreen.showsOnScreen(0) && screenPixels == null && screenPixelsAt == null) {
                    screenPixelsAt = new int[][] {HUD_LABEL_MIDDLE, SKY_AWAY_FROM_THE_HUD};
                }
                int label = screenPixels == null ? -1 : screenPixels[0];
                int sky = screenPixels == null ? -1 : screenPixels[1];
                boolean shows = screenPixels != null && Math.abs(red(label) - HUD_LABEL_RGB[0]) <= 8
                        && Math.abs(green(label) - HUD_LABEL_RGB[1]) <= 8 && Math.abs(blue(label) - HUD_LABEL_RGB[2]) <= 8
                        && blue(sky) > red(sky) + 40;
                if (screenPixels != null && !shows) {
                    // Read again, as the first picture of the 2D may come before the world's.
                    screenPixels = null;
                }
                if (waitUntil(shows, ("the game's HudLabel over the screen with the sky showing round it, the label's pixel is %s and the"
                        + " sky's %s").formatted(colour(label), colour(sky)), TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    LOGGER.info("[screenshots] The game's HudLabel shows over the screen, {}, and the sky round it, {}", colour(label),
                            colour(sky));
                    pendingShot = "view_hud.png";
                    enter(Phase.CHECKING_THE_BODIES_REST);
                }
            }
            case CHECKING_THE_BODIES_REST -> {
                double feet = minecraft.player.getY();
                ticksAtRest = bodiesAtRest(0, feet) && bodiesAtRest(1, feet) ? ticksAtRest + 1 : 0;
                if (waitUntil(ticksAtRest >= TICKS_AT_REST, "FrontBall, Character and DropBall to rest on the floor in both games, with"
                        + " every answer %d ticks late, the bodies nearest are %s and %s".formatted(ANSWERS_HELD_TICKS, bodiesNear(0, feet),
                        bodiesNear(1, feet)), TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    LOGGER.info("[screenshots] With every answer {} ticks late, both games' FrontBall, Character and DropBall rest on the"
                            + " floor", ANSWERS_HELD_TICKS);
                    putTheOwnerOnTheHighStep(minecraft);
                    enter(Phase.GOING_ONTO_THE_HIGH_STEP);
                }
            }
            case GOING_ONTO_THE_HIGH_STEP, GOING_BACK_ONTO_THE_HIGH_STEP -> {
                double[] feet = ownerFeet(minecraft);
                if (waitUntil(minecraft.player.onGround() && near(feet, ON_THE_HIGH_STEP), "the Owner to stand on game 0's HighStep,"
                        + " its feet are at %.3f %.3f %.3f in the game".formatted(feet[0], feet[1], feet[2]), TICKS_TO_WAIT_FOR_THE_OWNER)) {
                    boolean sneaking = phase == Phase.GOING_ONTO_THE_HIGH_STEP;
                    KeyMapping.set(minecraft.options.keyShift.getKey(), sneaking);
                    KeyMapping.set(minecraft.options.keyUp.getKey(), true);
                    ticksAtRest = 0;
                    enter(sneaking ? Phase.SNEAKING_TO_THE_EDGE : Phase.WALKING_OFF_THE_EDGE);
                }
            }
            case SNEAKING_TO_THE_EDGE -> {
                double[] feet = ownerFeet(minecraft);
                // At the edge once the feet are past the far face while the Owner's box still overlaps the top.
                boolean atTheEdge = Math.abs(feet[1] - HIGH_STEP_TOP) < OWNER_PLACED && feet[2] < HIGH_STEPS_FAR_FACE
                        && feet[2] > HIGH_STEPS_FAR_FACE - OWNER_HALF_WIDTH;
                ticksAtRest = atTheEdge && feet[2] == lastFeetZ ? ticksAtRest + 1 : 0;
                lastFeetZ = feet[2];
                if (waitUntil(ticksAtRest >= TICKS_AT_REST, "the sneaking Owner to stop on the edge of game 0's HighStep, top 0.8 and far"
                        + " face at z 0, its feet are at y %.3f, z %.3f in the game".formatted(feet[1], feet[2]), TICKS_TO_WAIT_FOR_THE_OWNER)) {
                    KeyMapping.set(minecraft.options.keyUp.getKey(), false);
                    KeyMapping.set(minecraft.options.keyShift.getKey(), false);
                    LOGGER.info("[screenshots] Sneaking, the Owner stopped on the edge of game 0's HighStep, its feet at z {}",
                            String.format(Locale.ROOT, "%.3f", feet[2]));
                    putTheOwnerOnTheHighStep(minecraft);
                    enter(Phase.GOING_BACK_ONTO_THE_HIGH_STEP);
                }
            }
            case WALKING_OFF_THE_EDGE -> {
                double[] feet = ownerFeet(minecraft);
                if (waitUntil(feet[1] < HIGH_STEP_TOP - 1 && feet[2] < HIGH_STEPS_FAR_FACE - OWNER_HALF_WIDTH, "the Owner to walk off game"
                        + " 0's HighStep without sneaking, its feet are at y %.3f, z %.3f in the game".formatted(feet[1], feet[2]),
                        TICKS_TO_WAIT_FOR_THE_OWNER)) {
                    KeyMapping.set(minecraft.options.keyUp.getKey(), false);
                    LOGGER.info("[screenshots] Without sneaking, the Owner walked off game 0's HighStep");
                    // Play ended Focus, so G brings it back for F8.
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    beforeTheTrip = minecraft.player.position();
                    cellsBeforeTheTrip = GamePlay.blockCells(0).size();
                    moveTheOwner(minecraft, beforeTheTrip.add(CHUNKS_AWAY, 0, 0));
                    enter(Phase.LEAVING_THE_CHUNKS);
                }
            }
            case LEAVING_THE_CHUNKS -> {
                BlockCells cells = GamePlay.blockCells(0);
                String left = cells == null ? "no game" : String.valueOf(cells.size());
                if (waitUntil(cells != null && cells.size() == 0, "game 0's %d blocks to go with their chunks, %d blocks east of them, %s left"
                        .formatted(cellsBeforeTheTrip, CHUNKS_AWAY, left), TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    moveTheOwner(minecraft, beforeTheTrip);
                    enter(Phase.COMING_BACK_TO_THE_CHUNKS);
                }
            }
            case COMING_BACK_TO_THE_CHUNKS -> {
                // The bodies fell while their floor was gone, but the sample's LongRay asks for the same blocks the whole time.
                BlockCells cells = GamePlay.blockCells(0);
                if (waitUntil(cells != null && cells.size() > 0, "game 0's blocks to come back with their chunks",
                        TICKS_TO_WAIT_FOR_THE_BLOCKS)) {
                    LOGGER.info("[screenshots] Game 0's {} blocks went with their chunks {} blocks east of them, and {} came back with them",
                            cellsBeforeTheTrip, CHUNKS_AWAY, cells.size());
                    enter(Phase.SETTLING_THE_SERVER);
                }
            }
            case SETTLING_THE_SERVER -> {
                // Vanilla's stop waits for every chunk the server still makes, and one it never finishes held CI's run until its limit.
                IntegratedServer server = minecraft.getSingleplayerServer();
                server.execute(() -> serverChunks = server.overworld().getChunkSource().getLoadedChunksCount());
                int chunks = serverChunks;
                ticksSettled = chunks >= 0 && chunks == lastServerChunks ? ticksSettled + 1 : 0;
                lastServerChunks = chunks;
                if (waitUntil(ticksSettled >= TICKS_SETTLED, "the server's chunk count to hold still after the trip, at %d now"
                        .formatted(chunks), TICKS_TO_SETTLE_THE_SERVER)) {
                    LOGGER.info("[screenshots] The server's chunks settled at {} after the trip", chunks);
                    minecraft.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(1.0);
                    enter(Phase.TURNING_THE_VOLUME_UP);
                }
            }
            case TURNING_THE_VOLUME_UP -> {
                if (waitUntil(quiet(0) == Boolean.FALSE && quiet(1) == Boolean.FALSE, "both games to play aloud at Minecraft's master volume 1, their Quiet markers"
                        + " at %s and %s".formatted(quietHeight(0), quietHeight(1)))) {
                    LOGGER.info("[screenshots] At Minecraft's master volume 1 both games play aloud");
                    minecraft.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
                    enter(Phase.TURNING_THE_VOLUME_DOWN);
                }
            }
            case TURNING_THE_VOLUME_DOWN -> {
                if (waitUntil(quiet(0) == Boolean.TRUE && quiet(1) == Boolean.TRUE, "both games to fall quiet at Minecraft's master volume 0, their Quiet markers"
                        + " at %s and %s".formatted(quietHeight(0), quietHeight(1)))) {
                    LOGGER.info("[screenshots] At Minecraft's master volume 0 both games fall quiet");
                    setDayTime(minecraft, NOON);
                    enter(Phase.TURNING_TO_NOON);
                }
            }
            case TURNING_TO_NOON -> {
                if (waitUntil(dimmed(0) == Boolean.FALSE && dimmed(1) == Boolean.FALSE, "both games' lit Environment at full"
                        + " light at noon, their Dimmed markers at %s and %s".formatted(dimmedHeight(0), dimmedHeight(1)))) {
                    LOGGER.info("[screenshots] At noon both games light their Environment fully");
                    setDayTime(minecraft, MIDNIGHT);
                    enter(Phase.TURNING_TO_MIDNIGHT);
                }
            }
            case TURNING_TO_MIDNIGHT -> {
                if (waitUntil(dimmed(0) == Boolean.TRUE && dimmed(1) == Boolean.TRUE, "both games' lit Environment dimmed at"
                        + " midnight, their Dimmed markers at %s and %s".formatted(dimmedHeight(0), dimmedHeight(1)))) {
                    LOGGER.info("[screenshots] At midnight both games dim their Environment");
                    enter(Phase.FOCUS_TO_STOP);
                }
            }
            case FOCUS_TO_STOP -> {
                if (waitUntil(minecraft.screen instanceof MonitorFocusScreen, "Focus to stop the game")) {
                    press(minecraft, GLFW.GLFW_KEY_F8);
                    enter(Phase.STOPPING);
                }
            }
            case STOPPING -> {
                if (waitUntil(!GamePlay.playing() && GamePlay.bodies(0) == null && GamePlay.bodies(1) == null
                        && !GameViewRenderer.showing(0) && !GameViewRenderer.showing(1),
                        "F8 to stop both games and clear their bodies and pictures")) {
                    LOGGER.info("[screenshots] F8 stopped both games, and their bodies and pictures are gone");
                    enter(Phase.REMOVING_THE_AUTOLOAD);
                }
            }
            case REMOVING_THE_AUTOLOAD -> {
                if (waitUntil(!projectHasTheGameAutoload(), "the game's autoload to leave project.godot")) {
                    LOGGER.info("[screenshots] project.godot holds no game autoload after the Stop");
                    session.requestQuit();
                    enter(Phase.QUITTING);
                }
            }
            case QUITTING -> {
                if (session.state() == EditorSession.State.ENDED) {
                    // Focus is open, so the mod's frame credits may be unread when Godot exits.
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
            case FAILING -> {
                // A picture the screen never draws must not hold the failure back.
                if (pendingShot == null || ticksInPhase > TICKS_BEFORE_THE_SHOT) {
                    throw failed(failure);
                }
            }
            case DONE -> {
            }
        }
    }

    /** Holds the camera still for the whole run, so every picture and every Play's placement is the same from run to run. */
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
        if (!ENABLED) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (screenPixelsAt != null) {
            try (NativeImage frame = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                int[] read = new int[screenPixelsAt.length];
                for (int i = 0; i < read.length; i++) {
                    read[i] = frame.getPixelRGBA(Math.clamp(screenPixelsAt[i][0], 0, frame.getWidth() - 1),
                            Math.clamp(screenPixelsAt[i][1], 0, frame.getHeight() - 1));
                }
                screenPixels = read;
            }
            screenPixelsAt = null;
        }
        if (pendingShot == null) {
            return;
        }
        Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                message -> LOGGER.info("[screenshots] {}", message.getString()));
        pendingShot = null;
    }

    /** Whether the sample's Quiet marker in the game in {@code slot} has risen, as the game plays at -60 dB or lower, or null without it. */
    private static Boolean quiet(int slot) {
        double[] place = markerPlace(slot, QUIET_SCALE);
        return place == null ? null : place[1] - QUIET_REST_Y > 0.5;
    }

    /** How high the Quiet marker of the game in {@code slot} stands over its rest, or "none" without it. */
    private static String quietHeight(int slot) {
        double[] place = markerPlace(slot, QUIET_SCALE);
        return place == null ? "none" : String.format(Locale.ROOT, "%.2f", place[1] - QUIET_REST_Y);
    }

    /** Whether the sample's Dimmed marker in the game in {@code slot} has risen, as Minecraft's light is under half, or null without it. */
    private static Boolean dimmed(int slot) {
        double[] place = markerPlace(slot, DIMMED_SCALE);
        return place == null ? null : place[1] - PROBE_Y > 0.5;
    }

    private static String dimmedHeight(int slot) {
        double[] place = markerPlace(slot, DIMMED_SCALE);
        return place == null ? "none" : String.format(Locale.ROOT, "%.2f", place[1] - PROBE_Y);
    }

    /** Sets the time of day on the integrated server, which tells the client within a second. */
    private static void setDayTime(Minecraft minecraft, long time) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        server.execute(() -> server.overworld().setDayTime(time));
    }

    private static int red(int abgr) {
        return abgr & 0xFF;
    }

    private static int green(int abgr) {
        return abgr >> 8 & 0xFF;
    }

    private static int blue(int abgr) {
        return abgr >> 16 & 0xFF;
    }

    private static String colour(int abgr) {
        return "rgb(%d, %d, %d)".formatted(red(abgr), green(abgr), blue(abgr));
    }

    /** The placed marker body of {@code bridge/sample/main.tscn} with {@code scale} on all three axes, or -1. */
    private static int marker(GameBodies bodies, float scale) {
        for (int id = 0; id < bodies.capacity(); id++) {
            if (bodies.placed(id) && Math.abs(bodies.transform(id, 0) - scale) < 1e-4 && Math.abs(bodies.transform(id, 4) - scale) < 1e-4
                    && Math.abs(bodies.transform(id, 8) - scale) < 1e-4) {
                return id;
            }
        }
        return -1;
    }

    /** Whether a body of the game in {@code slot} rests at each of RESTING_BODIES' places, over the floor at {@code feet}. */
    private static boolean bodiesAtRest(int slot, double feet) {
        GameBodies bodies = GamePlay.bodies(slot);
        Placement placement = GamePlay.placement(slot);
        if (bodies == null || placement == null) {
            return false;
        }
        for (double[] resting : RESTING_BODIES) {
            boolean rests = false;
            for (int id = 0; id < bodies.capacity() && !rests; id++) {
                if (bodies.placed(id) && Math.abs(bodies.transform(id, 9) - resting[0]) < 0.25
                        && Math.abs(bodies.transform(id, 11) - resting[1]) < 0.25) {
                    double[] at = {bodies.transform(id, 9), bodies.transform(id, 10), bodies.transform(id, 11)};
                    placement.toWorld(at);
                    rests = Math.abs(at[1] - feet - resting[2]) < 0.1;
                }
            }
            if (!rests) {
                return false;
            }
        }
        return true;
    }

    /**
     * For a failed rest: how far the game in {@code slot} got, and the body nearest each of RESTING_BODIES' places, as game x, height
     * over {@code feet}, game z.
     */
    private static String bodiesNear(int slot, double feet) {
        GameBodies bodies = GamePlay.bodies(slot);
        Placement placement = GamePlay.placement(slot);
        if (bodies == null || placement == null) {
            return "none in game " + slot;
        }
        StringBuilder text = new StringBuilder("%d transform changes and %d pictures shown [".formatted(bodies.transformChanges(),
                GameViewRenderer.picturesShown(slot)));
        for (double[] resting : RESTING_BODIES) {
            int nearest = -1;
            double nearestDistance = Double.MAX_VALUE;
            for (int id = 0; id < bodies.capacity(); id++) {
                double distance = bodies.placed(id) ? Math.hypot(bodies.transform(id, 9) - resting[0], bodies.transform(id, 11) - resting[1])
                        : Double.MAX_VALUE;
                if (distance < nearestDistance) {
                    nearest = id;
                    nearestDistance = distance;
                }
            }
            if (nearest < 0) {
                text.append(" none");
                continue;
            }
            double[] at = {bodies.transform(nearest, 9), bodies.transform(nearest, 10), bodies.transform(nearest, 11)};
            placement.toWorld(at);
            text.append(" (%.2f, %.2f, %.2f)".formatted(bodies.transform(nearest, 9), at[1] - feet, bodies.transform(nearest, 11)));
        }
        return text.append(" ]").toString();
    }

    /** How many games have sent the sample's Origin marker, each in its own slot. */
    private static int gamesWithTheSample() {
        int games = 0;
        for (int slot = 0; slot < GAMES; slot++) {
            games += markerPlace(slot, ORIGIN_SCALE) != null ? 1 : 0;
        }
        return games;
    }

    /** Where the marker with {@code scale} stands in the game in {@code slot}, or null without it. */
    private static double[] markerPlace(int slot, float scale) {
        GameBodies bodies = GamePlay.bodies(slot);
        int marker = bodies == null ? -1 : marker(bodies, scale);
        return marker < 0 ? null : new double[] {bodies.transform(marker, 9), bodies.transform(marker, 10), bodies.transform(marker, 11)};
    }

    /** The centre of the Editor Monitor's panel where it floats at rest now, as the monitor draws it. Its size does not move it. */
    private static double[] restingPanelCentre(Minecraft minecraft) {
        Vec3 eyes = minecraft.player.getEyePosition();
        MonitorPanel panel = MonitorPanel.floating(eyes.x, eyes.y, eyes.z, EditorMonitor.anchorYaw(), ClientConfig.MONITOR_DISTANCE.get(),
                ClientConfig.MONITOR_WIDTH.get(), 9.0 / 16);
        return new double[] {panel.centreX(), panel.centreY(), panel.centreZ()};
    }

    /** Whether the Origin marker stands at the panel's centre at Play in game 0, and GAME_1_EAST east of it in game 1. */
    private static boolean originsAtThePanel() {
        for (int slot = 0; slot < GAMES; slot++) {
            double[] place = markerPlace(slot, ORIGIN_SCALE);
            if (place == null) {
                return false;
            }
            GamePlay.placement(slot).toWorld(place);
            double[] wanted = {panelCentre[0] + slot * GAME_1_EAST, panelCentre[1], panelCentre[2]};
            for (int i = 0; i < 3; i++) {
                if (Math.abs(place[i] - wanted[i]) >= ORIGIN_TOLERANCE) {
                    return false;
                }
            }
        }
        return true;
    }

    /** A command's coordinates, with a dot whatever the language. */
    private static String at(double x, double y, double z) {
        return String.format(Locale.ROOT, "%.3f %.3f %.3f", x, y, z);
    }

    /** Presses a key into Focus, which hands it to Godot. */
    private static void press(Minecraft minecraft, int key) {
        long window = minecraft.getWindow().getWindow();
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    private static boolean projectHasTheGameAutoload() {
        try {
            String text = Files.readString(testProject().resolve("project.godot"));
            return !ProjectGodotFile.withoutBridgeAutoload(text).equals(text);
        } catch (IOException e) {
            throw failed("Could not read the test project's project.godot: " + e);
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

    /** Whether {@code condition} holds yet. Once Godot has had its time, the run takes a picture named after the phase and fails. */
    private static boolean waitUntil(boolean condition, String what) {
        return waitUntil(condition, what, TICKS_TO_WAIT_FOR_GODOT);
    }

    /** {@link #waitUntil(boolean, String)} with its own limit, for what CI's software rendering makes slow. */
    private static boolean waitUntil(boolean condition, String what, int ticks) {
        if (!condition && ticksInPhase > ticks) {
            Screen screen = Minecraft.getInstance().screen;
            failure = "Waited in vain for " + what + ", the screen is " + (screen == null ? "none" : screen.getClass().getSimpleName());
            pendingShot = "failed_" + phase.name().toLowerCase(Locale.ROOT) + ".png";
            enter(Phase.FAILING);
            return false;
        }
        return condition;
    }

    /** The Bridge placed the editor window at Minecraft's size, and Focus asks for the picture at full size. */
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
        runCommands(minecraft, SETUP_COMMANDS);
        // A run that failed after moving the Owner saved them there, so every run puts them back at the world's spawn.
        IntegratedServer server = minecraft.getSingleplayerServer();
        server.execute(() -> {
            BlockPos spawn = server.overworld().getSharedSpawnPos();
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                    "tp @a %d.5 %d %d.5".formatted(spawn.getX(), spawn.getY(), spawn.getZ()));
        });
    }

    /** The Owner's feet in game 0's space. */
    private static double[] ownerFeet(Minecraft minecraft) {
        double[] feet = {minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ()};
        gameZero().toGame(feet);
        return feet;
    }

    private static boolean near(double[] feet, double[] target) {
        return Math.abs(feet[0] - target[0]) < OWNER_PLACED && Math.abs(feet[1] - target[1]) < OWNER_PLACED
                && Math.abs(feet[2] - target[2]) < OWNER_PLACED;
    }

    /** Sets the Owner's feet on game 0's HighStep, facing the game's -z, so walking ahead leaves the step by its far face. */
    private static void putTheOwnerOnTheHighStep(Minecraft minecraft) {
        double[] feet = ON_THE_HIGH_STEP.clone();
        double[] ahead = {0, 0, -1};
        gameZero().toWorld(feet);
        gameZero().turnToWorld(ahead);
        // Minecraft's yaw 0 faces +z and 90 faces -x.
        double yaw = Math.toDegrees(Math.atan2(-ahead[0], ahead[2]));
        runCommands(minecraft, List.of(String.format(Locale.ROOT, "tp @a %.4f %.4f %.4f %.1f 0", feet[0], feet[1], feet[2], yaw)));
    }

    private static Placement gameZero() {
        Placement placement = GamePlay.placement(0);
        if (placement == null) {
            throw failed("Game 0 is gone");
        }
        return placement;
    }

    /** Moves the Owner to {@code to}. The server's commands run at the spawn, so the place is written out, not relative to the Owner. */
    private static void moveTheOwner(Minecraft minecraft, Vec3 to) {
        runCommands(minecraft, List.of(String.format(Locale.ROOT, "tp @a %.3f %.3f %.3f", to.x, to.y, to.z)));
    }

    /** Runs {@code commands} on the integrated server, in order and without output. */
    private static void runCommands(Minecraft minecraft, List<String> commands) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        if (server == null) {
            throw failed("There is no integrated server to run commands on");
        }
        server.execute(() -> {
            CommandSourceStack source = server.createCommandSourceStack().withSuppressedOutput();
            for (String command : commands) {
                server.getCommands().performPrefixedCommand(source, command);
            }
        });
    }
}
