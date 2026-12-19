package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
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
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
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
 * editor's picture arrives in Focus at the window's size. Then F5 in the editor starts the game (ADR 0006) in two instances,
 * as the test project's Run Instances asks. An F5 during the editor's first scan of the fresh project starts nothing, so the run
 * presses F5 again every 5 seconds until a game starts. It waits for the sample's Origin marker among the bodies of each game. The
 * marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the Editor Monitor's panel where
 * it floated at rest at Play, game 1's 16 blocks east of it. The run holds each game's first blocks back 25 ticks, as a slow
 * Minecraft does, and the sample's FrontBall and Character must still come to rest on the floor in both games.
 *
 * <p>Then it checks the games' own pictures in the world (ADR 0008), with the GUI hidden so no crosshair or hand covers them. The
 * sample's ShaderBox, which only Godot can draw, must show its shader's green. The TiltedBox's left face, which no light of the
 * sample reaches, must be lit as plain Godot lights a world with no Environment. The Origin marker must show in front of a block behind
 * it, hide behind a block placed in front of it, show again once that block is gone, and hide behind a pig in front of it, so
 * Minecraft's depth and the game's meet. The sample's sound probe plays a tone from the Owner's right and tells which ear hears it
 * louder: the right, and the left once the Owner turns round. Then it takes pictures from four views ({@code view_*.png}) and logs
 * how many pictures a second arrive and how far behind the camera they are. A local run on another renderer measures 1080p too.
 * From 48 blocks back the games must be asked for no picture while out of view, and for a small part of the screen once in view.
 *
 * <p>With the GUI shown, the sample's HudLabel must show its orange over the screen with the sky round it. Then K hands the keys to the
 * games: R must raise the sample's key marker and a click on its RaiseButton its click marker, in both games, and the Release Key
 * must give the keys back to Minecraft.
 *
 * <p>Then F8 in Focus stops both games and leaves no object, buffer or texture behind, and the game's autoload is gone from the
 * project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The checks of
 * milestones 1 to 5 and of the work merged between them, and the questions to the Bridge's test probe, the input calls and the
 * picture taking they use, are in the git history of this file and come back when that work changes.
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
    /**
     * How long the run waits for both games' first pictures. With CI's software rendering a game's first picture, which compiles its
     * shaders, came 18 seconds after its bodies once and took longer than 20 the next time.
     */
    private static final int TICKS_FOR_THE_FIRST_PICTURES = 1800;
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    private static final int TICKS_FOR_THE_FIRST_SCAN = 60;
    /** How long the run waits for a game after F5 before it presses F5 again. A game connects about 1.5 seconds after F5 on CI. */
    private static final int TICKS_BEFORE_PLAYING_AGAIN = 100;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /** The test project's Run Instances, which {@code prepareTestProject} in build.gradle writes. */
    private static final int GAMES = 2;
    /**
     * The scale of the Origin marker at the game's (0, 0, 0) in {@code bridge/sample/main.tscn}, which tells it from the other bodies.
     * The marker is a body with no shape, so the game sends its transform.
     */
    private static final float ORIGIN_SCALE = 0.28f;
    /** How near the panel's centre the game's origin must be. */
    private static final double ORIGIN_TOLERANCE = 1e-3;
    /** Facing north, the Owner's right is east, where game 1 sits this many blocks from game 0. */
    private static final int GAME_1_EAST = 16;
    /** The centre of the front face of the sample's ShaderBox, in the game's space, with only sky behind it from the Owner's eyes. */
    private static final double[] SHADER_BOX_FRONT = {-5, 4, -8.5};
    /** The centre of the TiltedBox's left face, in the game's space. No light of the sample's reaches it. */
    private static final double[] SHADED_FACE = {4, 0.683013, -3.5};
    /** The scales sound_probe.gd gives its body when the left or the right ear hears its tone louder. */
    private static final float LEFT_LOUDER = 0.61f;
    private static final float RIGHT_LOUDER = 0.62f;
    /** How many pictures must arrive after the camera moved before a view's picture is taken. */
    private static final int PICTURES_TO_CATCH_UP = 4;
    /** The measurement starts this many ticks into its phase, once a resize has settled. */
    private static final int TICKS_BEFORE_MEASURING = 20;
    private static final int TICKS_TO_MEASURE = 100;
    /** How much the marker's pixel must change, red, green and blue together, to count as something else. */
    private static final int OTHER_COLOUR = 90;
    /**
     * How far the Owner turns right and steps east while the games' pictures are held, to check their reprojection. The marker is about
     * 2 blocks away, so the step moves it about 28 degrees left and the turn left keeps it in view.
     */
    private static final float HELD_TURN = -20f;
    private static final double HELD_STEP_EAST = 1;
    /** How long the run holds back each game's first blocks after its first regions, as a slow Minecraft does on CI. */
    private static final int FIRST_BLOCKS_HELD_TICKS = 25;
    /** The sample's FrontBall and Character: x and z in the game's space, then how high the body's origin rests over the floor. */
    private static final double[][] RESTING_BODIES = {{1.5, -2.5, 0.4}, {-1.5, -2.5, 0}};
    /** How long the resting bodies must stay put, so a body falling past its resting height does not count. */
    private static final int TICKS_AT_REST = 20;
    /** How far the Owner steps back from where it started, along the games' +Z, to look away from them and then see them small. */
    private static final double FAR_AWAY = 48;
    /** Frames that must pass with no VIEW asking for a picture while the games are behind the camera. */
    private static final int FRAMES_LOOKING_AWAY = 20;
    /** From afar, the sample shows in a small part of the screen, and its picture must cover less than this share of the full one. */
    private static final double MAX_SHARE_FROM_AFAR = 0.25;
    /** The middle of the sample's HudLabel, in the game's window and so in Minecraft's, and the label's background. */
    private static final int[] HUD_LABEL_MIDDLE = {72, 40};
    private static final int[] HUD_LABEL_RGB = {255, 136, 0};
    /** A pixel of sky, where the game's 2D is clear, so the world must show through it. */
    private static final int[] SKY_UNDER_THE_HUD = {1200, 60};
    /** The sample's markers that its R key and its RaiseButton raise a block each, found by their scale like the Origin marker. */
    private static final float KEY_MARKER_SCALE = 0.26f;
    private static final float CLICK_MARKER_SCALE = 0.24f;
    /** The middle of the sample's RaiseButton, in the game's window and so in Minecraft's. */
    private static final int[] RAISE_BUTTON_MIDDLE = {72, 88};
    /** How far a marker must rise to count as raised: a block, less a margin for the transform's rounding. */
    private static final double RAISED = 0.5;
    /**
     * How many pixels the Origin marker's left, top and bottom edge in the held picture may sit from where the game draws them from the
     * new place. Its right edge borders the east face the step shows, which the held picture never saw.
     */
    private static final int REPROJECTION_TOLERANCE = 2;

    private record View(String name, CameraType camera, float pitch) {
    }

    private static final List<View> VIEWS = List.of(new View("first_person", CameraType.FIRST_PERSON, 0),
            new View("third_person_back", CameraType.THIRD_PERSON_BACK, 0), new View("third_person_front", CameraType.THIRD_PERSON_FRONT, 0),
            new View("from_above", CameraType.THIRD_PERSON_BACK, 45));

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_BODIES_REST,
        WAITING_FOR_THE_PICTURES,
        CHECKING_THE_SHADER_BOX, CHECKING_THE_SHADE, CHECKING_THE_MARKER_IN_FRONT, CHECKING_THE_BLOCK_IN_FRONT, CHECKING_THE_MARKER_AGAIN,
        CHECKING_THE_ENTITY_IN_FRONT, HOLDING_THE_VIEWS, CHECKING_THE_HELD_PICTURE, CHECKING_THE_NEW_PICTURE, STEPPING_BACK,
        HEARING_THE_RIGHT, HEARING_THE_LEFT, SHOOTING_THE_VIEWS, MEASURING, LOOKING_AWAY, SEEING_NO_VIEWS, FACING_FROM_AFAR, LEAVING_AFAR,
        CHECKING_THE_HUD, LEAVING_THE_HUD, TAKING_CONTROL, PRESSING_THE_KEY, CLICKING_THE_BUTTON, RELEASING_CONTROL, FOCUS_TO_STOP,
        STOPPING,
        REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static String pendingShot;
    /** Why the run fails, kept while it takes the picture of the failure. */
    private static String failure;
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    /** The centre of the Editor Monitor's panel where it floated at rest at Play. */
    private static double[] panelCentre;
    /** The world point whose pixel the next frame reads, or null. */
    private static double[] pixelAt;
    /** The last pixel read, red in the low byte as NativeImage gives it, or -1 before the first. */
    private static int pixel = -1;
    /** Per game, the key marker's and the click marker's height before the run controls the game. */
    private static final double[][] MARKER_HEIGHTS = new double[GAMES][2];
    /** The pixels of Minecraft's frame, counted from its top left, to read in the next frame, or null. */
    private static int[][] screenPixelsAt;
    /** The pixels read there, as {@link #pixel} holds one, or null before they are read. */
    private static int[] screenPixels;
    /** The Origin marker's pixel with only a block behind it. */
    private static int markerColour;
    /** The world point whose marker the next frame measures, or null. */
    private static double[] spanAt;
    /** The left, right, top and bottom pixel of the marker the last frame measured, or null when none showed at the point. */
    private static int[] markerSpan;
    private static int[] heldSpan;
    private static int[] spanBeforeTheMove;
    /** Where the Owner stood before the held picture's move, to go back to. */
    private static Vec3 placeBeforeTheMove;
    private static int viewShot;
    private static boolean viewShotTaken;
    private static long picturesBefore;
    private static long framesDrawn;
    private static long framesBefore;
    private static int viewsBefore;
    /** {@link GameViewRenderer#delayNanos} when the measuring began. */
    private static long delayBefore;
    private static boolean measuredLarge;
    private static int ticksAtRest;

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
                    enter(Phase.WAITING_FOR_THE_FIRST_SCAN);
                }
            }
            case WAITING_FOR_THE_FIRST_SCAN -> {
                // The editor's first scan of the fresh project can end after its first picture, and Play does nothing until then.
                if (ticksInPhase >= TICKS_FOR_THE_FIRST_SCAN) {
                    GameBlocks.firstBlocksHeldTicks = FIRST_BLOCKS_HELD_TICKS;
                    press(minecraft, GLFW.GLFW_KEY_F5);
                    enter(Phase.STARTING_THE_GAMES);
                }
            }
            case STARTING_THE_GAMES -> {
                // On CI the first scan can outlast TICKS_FOR_THE_FIRST_SCAN, and an F5 inside it starts no game and is not kept.
                if (!GamePlay.playing() && ticksInPhase % TICKS_BEFORE_PLAYING_AGAIN == 0 && minecraft.screen instanceof MonitorFocusScreen) {
                    LOGGER.info("[screenshots] No game started {} ticks after F5, so the run presses it again", TICKS_BEFORE_PLAYING_AGAIN);
                    press(minecraft, GLFW.GLFW_KEY_F5);
                }
                if (waitUntil(GamePlay.playing(), "the games to start")) {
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
                    minecraft.options.hideGui = true;
                    enter(Phase.CHECKING_THE_BODIES_REST);
                }
            }
            case CHECKING_THE_BODIES_REST -> {
                double feet = minecraft.player.getY();
                ticksAtRest = bodiesAtRest(0, feet) && bodiesAtRest(1, feet) ? ticksAtRest + 1 : 0;
                if (waitUntil(ticksAtRest >= TICKS_AT_REST, "FrontBall and Character to rest on the floor in both games, with their first"
                        + " blocks %d ticks late, the bodies nearest are %s and %s".formatted(FIRST_BLOCKS_HELD_TICKS, bodiesNear(0, feet),
                        bodiesNear(1, feet)))) {
                    LOGGER.info("[screenshots] With their first blocks {} ticks late, both games' FrontBall and Character rest on the floor",
                            FIRST_BLOCKS_HELD_TICKS);
                    enter(Phase.WAITING_FOR_THE_PICTURES);
                }
            }
            case WAITING_FOR_THE_PICTURES -> {
                if (waitUntil(GameViewRenderer.showing(0) && GameViewRenderer.showing(1), "both games' first pictures",
                        TICKS_FOR_THE_FIRST_PICTURES)) {
                    LOGGER.info("[screenshots] Both games' pictures arrived after {} ticks", ticksInPhase);
                    enter(Phase.CHECKING_THE_SHADER_BOX);
                }
            }
            case CHECKING_THE_SHADER_BOX -> {
                double[] front = SHADER_BOX_FRONT.clone();
                GamePlay.placement(0).toWorld(front);
                pixelAt = front;
                if (waitUntil(pixel != -1 && green(pixel) > red(pixel) + 40 && green(pixel) > blue(pixel) + 40,
                        "the ShaderBox in its shader's green, the pixel is %s".formatted(colour(pixel)))) {
                    LOGGER.info("[screenshots] The ShaderBox shows its shader's green, {}", colour(pixel));
                    enter(Phase.CHECKING_THE_SHADE);
                }
            }
            case CHECKING_THE_SHADE -> {
                double[] face = SHADED_FACE.clone();
                GamePlay.placement(0).toWorld(face);
                pixelAt = face;
                // The sample has no Environment. Plain Godot then lights it with the project's clear colour on Forward+ and
                // Mobile, and with no ambient light on Compatibility, the test project's renderer.
                boolean ambientLight = !System.getProperty("gdinmc.testRenderer", "").isEmpty()
                        && !System.getProperty("gdinmc.testRenderer").equals("gl_compatibility");
                boolean black = red(pixel) + green(pixel) + blue(pixel) < 30;
                if (waitUntil(pixel != -1 && black != ambientLight, "the TiltedBox's unlit face %s, as plain Godot draws it, the pixel is %s"
                        .formatted(ambientLight ? "in the clear colour's light" : "black", colour(pixel)))) {
                    LOGGER.info("[screenshots] The TiltedBox's unlit face is lit as in plain Godot, {}", colour(pixel));
                    runCommands(minecraft, List.of("setblock %s minecraft:white_concrete".formatted(markerBlock(2))));
                    enter(Phase.CHECKING_THE_MARKER_IN_FRONT);
                }
            }
            case CHECKING_THE_MARKER_IN_FRONT -> {
                pixelAt = panelCentre;
                if (waitUntil(pixel != -1 && red(pixel) > green(pixel) + 60 && blue(pixel) > green(pixel) + 30,
                        "the Origin marker's pink in front of a block, the pixel is %s".formatted(colour(pixel)))) {
                    markerColour = pixel;
                    LOGGER.info("[screenshots] The Origin marker shows in front of a block behind it, {}", colour(pixel));
                    runCommands(minecraft, List.of("setblock %s minecraft:blue_concrete".formatted(markerBlock(-1))));
                    enter(Phase.CHECKING_THE_BLOCK_IN_FRONT);
                }
            }
            case CHECKING_THE_BLOCK_IN_FRONT -> {
                pixelAt = panelCentre;
                if (waitUntil(otherThanTheMarker(), "a block in front of the Origin marker to hide it, the pixel is %s"
                        .formatted(colour(pixel)))) {
                    LOGGER.info("[screenshots] A block in front of the Origin marker hides it, {}", colour(pixel));
                    runCommands(minecraft, List.of("setblock %s minecraft:air".formatted(markerBlock(-1))));
                    enter(Phase.CHECKING_THE_MARKER_AGAIN);
                }
            }
            case CHECKING_THE_MARKER_AGAIN -> {
                pixelAt = panelCentre;
                if (waitUntil(pixel != -1 && !otherThanTheMarker(), "the Origin marker once the block in front is gone, the pixel is %s"
                        .formatted(colour(pixel)))) {
                    // A pig at eye height between the eyes and the marker, which stays put and makes no sound.
                    runCommands(minecraft, List.of("summon minecraft:pig %s {NoAI:1b,Invulnerable:1b,Silent:1b,NoGravity:1b}"
                            .formatted(at(panelCentre[0], panelCentre[1] - 0.6, panelCentre[2] + 1))));
                    enter(Phase.CHECKING_THE_ENTITY_IN_FRONT);
                }
            }
            case CHECKING_THE_ENTITY_IN_FRONT -> {
                pixelAt = panelCentre;
                if (waitUntil(otherThanTheMarker(), "a pig in front of the Origin marker to hide it, the pixel is %s"
                        .formatted(colour(pixel)))) {
                    LOGGER.info("[screenshots] A pig in front of the Origin marker hides it, {}", colour(pixel));
                    pixelAt = null;
                    runCommands(minecraft, List.of("setblock %s minecraft:air".formatted(markerBlock(2))));
                    // Discarded, not killed, so no dying pig lies in the view pictures.
                    IntegratedServer server = minecraft.getSingleplayerServer();
                    server.execute(() -> server.overworld().getEntities(EntityType.PIG, pig -> true).forEach(Entity::discard));
                    enter(Phase.HOLDING_THE_VIEWS);
                }
            }
            case HOLDING_THE_VIEWS -> {
                GameViewRenderer.holdViews(true);
                spanAt = panelCentre;
                // The shown picture must answer the last VIEW before the hold, so the move is all it has to make up for.
                if (waitUntil(GameViewRenderer.viewsBehind(0) == 0 && markerSpan != null,
                        "the game to answer every VIEW sent before the hold, with the Origin marker in view")) {
                    spanBeforeTheMove = markerSpan;
                    placeBeforeTheMove = minecraft.player.position();
                    yaw += HELD_TURN;
                    minecraft.player.moveTo(placeBeforeTheMove.x + HELD_STEP_EAST, placeBeforeTheMove.y, placeBeforeTheMove.z, yaw, pitch);
                    enter(Phase.CHECKING_THE_HELD_PICTURE);
                }
            }
            case CHECKING_THE_HELD_PICTURE -> {
                // A few frames, so the frame measured is drawn from the new place.
                if (ticksInPhase >= 3) {
                    spanAt = panelCentre;
                }
                if (waitUntil(markerSpan != null, "the Origin marker in the held picture once the Owner turned and stepped east")) {
                    heldSpan = markerSpan;
                    pendingShot = "view_held.png";
                    enter(Phase.CHECKING_THE_NEW_PICTURE);
                }
            }
            case CHECKING_THE_NEW_PICTURE -> {
                // The pictures stay held until the frame has taken the held one's shot.
                if (pendingShot == null && GameViewRenderer.viewsHeld()) {
                    picturesBefore = GameViewRenderer.picturesShown(0);
                    GameViewRenderer.holdViews(false);
                } else if (!GameViewRenderer.viewsHeld() && GameViewRenderer.picturesShown(0) >= picturesBefore + PICTURES_TO_CATCH_UP) {
                    spanAt = panelCentre;
                }
                if (waitUntil(markerSpan != null, "the Origin marker in the game's pictures from the new place")) {
                    int worst = Math.max(Math.abs(heldSpan[0] - markerSpan[0]),
                            Math.max(Math.abs(heldSpan[2] - markerSpan[2]), Math.abs(heldSpan[3] - markerSpan[3])));
                    String spans = "left, right, top and bottom %s held, %s drawn there, %s before the move".formatted(
                            Arrays.toString(heldSpan), Arrays.toString(markerSpan), Arrays.toString(spanBeforeTheMove));
                    if (worst > REPROJECTION_TOLERANCE) {
                        throw failed("The held picture, moved to the new camera, puts the Origin marker's left, top or bottom edge %d pixels off: %s"
                                .formatted(worst, spans));
                    }
                    LOGGER.info("[screenshots] Turned {} degrees left and a block east, from {} to {}, the held picture puts the Origin marker's "
                            + "left, top and bottom edge within {} pixels of the game's own, its right edge {} pixels over the east face: {}",
                            (int) -HELD_TURN, placeBeforeTheMove, minecraft.player.position(), worst, heldSpan[1] - markerSpan[1], spans);
                    pendingShot = "view_moved.png";
                    enter(Phase.STEPPING_BACK);
                }
            }
            case STEPPING_BACK -> {
                if (pendingShot == null) {
                    yaw -= HELD_TURN;
                    minecraft.player.moveTo(placeBeforeTheMove.x, placeBeforeTheMove.y, placeBeforeTheMove.z, yaw, pitch);
                    enter(Phase.HEARING_THE_RIGHT);
                }
            }
            case HEARING_THE_RIGHT -> {
                if (waitUntil(markerPlace(0, RIGHT_LOUDER) != null, "the tone on the Owner's right to be louder on the right")) {
                    LOGGER.info("[screenshots] The tone on the Owner's right is louder on the right");
                    yaw = START_YAW - 180;
                    enter(Phase.HEARING_THE_LEFT);
                }
            }
            case HEARING_THE_LEFT -> {
                if (waitUntil(markerPlace(0, LEFT_LOUDER) != null, "the tone to be louder on the left once the Owner turned round")) {
                    LOGGER.info("[screenshots] Turned round, the Owner hears the tone louder on the left");
                    yaw = START_YAW;
                    viewShot = 0;
                    showView(VIEWS.get(0));
                    enter(Phase.SHOOTING_THE_VIEWS);
                }
            }
            case SHOOTING_THE_VIEWS -> {
                if (pendingShot != null) {
                    // The camera stays until the frame has taken the picture.
                } else if (viewShotTaken) {
                    viewShotTaken = false;
                    viewShot++;
                    if (viewShot < VIEWS.size()) {
                        showView(VIEWS.get(viewShot));
                        ticksInPhase = 0;
                    } else {
                        showView(VIEWS.get(0));
                        enter(Phase.MEASURING);
                    }
                } else if (waitUntil(GameViewRenderer.picturesShown(0) >= picturesBefore + PICTURES_TO_CATCH_UP,
                        "the game's pictures to follow the camera to " + VIEWS.get(viewShot).name())) {
                    pendingShot = "view_" + VIEWS.get(viewShot).name() + ".png";
                    viewShotTaken = true;
                }
            }
            case MEASURING -> {
                if (ticksInPhase == TICKS_BEFORE_MEASURING) {
                    picturesBefore = GameViewRenderer.picturesShown(0);
                    framesBefore = framesDrawn;
                    delayBefore = GameViewRenderer.delayNanos(0);
                } else if (ticksInPhase == TICKS_BEFORE_MEASURING + TICKS_TO_MEASURE) {
                    var target = minecraft.getMainRenderTarget();
                    String renderer = System.getProperty("gdinmc.testRenderer", "");
                    double seconds = TICKS_TO_MEASURE / 20.0;
                    long pictures = GameViewRenderer.picturesShown(0) - picturesBefore;
                    LOGGER.info("[screenshots] At {}x{} on {}: {} pictures a second, {} frames a second, the shown picture {} VIEWs behind, {} ms"
                                    + " from a VIEW to its picture's upload",
                            target.width, target.height, renderer.isEmpty() ? "the project's renderer" : renderer,
                            String.format(Locale.ROOT, "%.1f", pictures / seconds),
                            String.format(Locale.ROOT, "%.1f", (framesDrawn - framesBefore) / seconds), GameViewRenderer.viewsBehind(0),
                            String.format(Locale.ROOT, "%.1f", (GameViewRenderer.delayNanos(0) - delayBefore) / 1e6 / Math.max(1, pictures)));
                    if (!measuredLarge && !renderer.isEmpty()) {
                        // Only a local run picks a renderer, and only there is 1080p worth its time.
                        measuredLarge = true;
                        GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), 1920, 1080);
                        enter(Phase.MEASURING);
                    } else {
                        placeBeforeTheMove = minecraft.player.position();
                        double[] back = {0, 0, 1};
                        GamePlay.placement(0).turnToWorld(back);
                        minecraft.player.moveTo(placeBeforeTheMove.x + back[0] * FAR_AWAY, placeBeforeTheMove.y,
                                placeBeforeTheMove.z + back[2] * FAR_AWAY, yaw, pitch);
                        yaw = START_YAW - 180;
                        enter(Phase.LOOKING_AWAY);
                    }
                }
            }
            case LOOKING_AWAY -> {
                if (waitUntil(!GameViewRenderer.drawing(0) && !GameViewRenderer.drawing(1), "both games to be out of view")) {
                    viewsBefore = GameViewRenderer.viewsSent(0);
                    framesBefore = framesDrawn;
                    enter(Phase.SEEING_NO_VIEWS);
                }
            }
            case SEEING_NO_VIEWS -> {
                if (GameViewRenderer.viewsSent(0) != viewsBefore || GameViewRenderer.showing(0)) {
                    throw failed("Game 0 was asked for a picture, or showed one, while it was behind the camera");
                }
                if (waitUntil(framesDrawn >= framesBefore + FRAMES_LOOKING_AWAY, "frames while looking away from the games")) {
                    LOGGER.info("[screenshots] Looking away from both games {} blocks back, game 0 was asked for no picture in {} frames",
                            (int) FAR_AWAY, FRAMES_LOOKING_AWAY);
                    yaw = START_YAW;
                    picturesBefore = GameViewRenderer.picturesShown(0);
                    enter(Phase.FACING_FROM_AFAR);
                }
            }
            case FACING_FROM_AFAR -> {
                // Waited for, not read once: a body the Owner pushed, or a probe marker that follows the Owner, may pass near the
                // camera for a while, and the game then rightly asks for more of the picture.
                double share = GameViewRenderer.lastPictureShare(0);
                if (waitUntil(GameViewRenderer.showing(0) && GameViewRenderer.picturesShown(0) >= picturesBefore + PICTURES_TO_CATCH_UP
                        && share < MAX_SHARE_FROM_AFAR, "game 0 to ask for less than %.0f%% of the full picture from %d blocks back, it"
                        .formatted(MAX_SHARE_FROM_AFAR * 100, (int) FAR_AWAY) + " asked for %.0f%%: %s".formatted(share * 100,
                        GameViewRenderer.lastAsk(0)))) {
                    LOGGER.info("[screenshots] From {} blocks back, game 0 asks for {}% of the full picture: {}", (int) FAR_AWAY,
                            String.format(Locale.ROOT, "%.1f", share * 100), GameViewRenderer.lastAsk(0));
                    pendingShot = "view_far.png";
                    enter(Phase.LEAVING_AFAR);
                }
            }
            case LEAVING_AFAR -> {
                if (pendingShot == null) {
                    minecraft.player.moveTo(placeBeforeTheMove.x, placeBeforeTheMove.y, placeBeforeTheMove.z, yaw, pitch);
                    minecraft.options.hideGui = false;
                    screenPixels = null;
                    enter(Phase.CHECKING_THE_HUD);
                }
            }
            case CHECKING_THE_HUD -> {
                if (GameScreen.showsOnScreen(0) && screenPixels == null && screenPixelsAt == null) {
                    screenPixelsAt = new int[][] {HUD_LABEL_MIDDLE, SKY_UNDER_THE_HUD};
                }
                int label = screenPixels == null ? -1 : screenPixels[0];
                int sky = screenPixels == null ? -1 : screenPixels[1];
                boolean labelShows = label != -1 && Math.abs(red(label) - HUD_LABEL_RGB[0]) <= 8
                        && Math.abs(green(label) - HUD_LABEL_RGB[1]) <= 8 && Math.abs(blue(label) - HUD_LABEL_RGB[2]) <= 8;
                if (screenPixels != null && !(labelShows && blue(sky) > red(sky) + 40)) {
                    // Read again, as a picture of the 2D may have come from before the camera settled.
                    screenPixels = null;
                }
                if (waitUntil(labelShows && blue(sky) > red(sky) + 40, "the game's HudLabel over the screen with the sky showing round it,"
                        + " the label's pixel is %s and the sky's %s".formatted(colour(label), colour(sky)))) {
                    LOGGER.info("[screenshots] The game's HudLabel shows over the screen, {}, and the sky round it, {}", colour(label),
                            colour(sky));
                    pendingShot = "view_hud.png";
                    enter(Phase.LEAVING_THE_HUD);
                }
            }
            case LEAVING_THE_HUD -> {
                if (pendingShot == null) {
                    press(minecraft, KeyMappings.CONTROL_GAME.getKey().getValue());
                    enter(Phase.TAKING_CONTROL);
                }
            }
            case TAKING_CONTROL -> {
                if (waitUntil(minecraft.screen instanceof GameControlScreen && keepMarkerHeights(), "the Control the Game key to hand the"
                        + " keys to the games, with the key and click markers in both")) {
                    press(minecraft, GLFW.GLFW_KEY_R);
                    enter(Phase.PRESSING_THE_KEY);
                }
            }
            case PRESSING_THE_KEY -> {
                if (waitUntil(raised(0, KEY_MARKER_SCALE), "R to raise the key marker in both games")) {
                    LOGGER.info("[screenshots] R, pressed while the run controls the games, raised the key marker in both");
                    Window window = minecraft.getWindow();
                    double x = RAISE_BUTTON_MIDDLE[0] * (double) window.getGuiScaledWidth() / window.getWidth();
                    double y = RAISE_BUTTON_MIDDLE[1] * (double) window.getGuiScaledHeight() / window.getHeight();
                    // As MouseHandler hands them to a screen, in GUI coordinates.
                    minecraft.screen.mouseMoved(x, y);
                    minecraft.screen.mouseClicked(x, y, GLFW.GLFW_MOUSE_BUTTON_LEFT);
                    minecraft.screen.mouseReleased(x, y, GLFW.GLFW_MOUSE_BUTTON_LEFT);
                    enter(Phase.CLICKING_THE_BUTTON);
                }
            }
            case CLICKING_THE_BUTTON -> {
                if (waitUntil(raised(1, CLICK_MARKER_SCALE), "a click on the RaiseButton to raise the click marker in both games")) {
                    LOGGER.info("[screenshots] A click on the RaiseButton over the screen raised the click marker in both games");
                    press(minecraft, KeyMappings.RELEASE_EDITOR.getKey().getValue());
                    enter(Phase.RELEASING_CONTROL);
                }
            }
            case RELEASING_CONTROL -> {
                if (waitUntil(minecraft.screen == null, "the Release Key to give the keys back to Minecraft")) {
                    LOGGER.info("[screenshots] The Release Key gave the keys back to Minecraft");
                    // Play ended Focus, so G brings it back for F8.
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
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
        framesDrawn++;
        Minecraft minecraft = Minecraft.getInstance();
        if (pixelAt != null) {
            int[] at = new int[2];
            if (GameViewRenderer.screenPixel(pixelAt[0], pixelAt[1], pixelAt[2], at)) {
                try (NativeImage frame = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                    pixel = frame.getPixelRGBA(Math.clamp(at[0], 0, frame.getWidth() - 1), Math.clamp(at[1], 0, frame.getHeight() - 1));
                }
            }
            // One read a tick: a whole frame's readback is slow under CI's software rendering.
            pixelAt = null;
        } else if (screenPixelsAt != null) {
            try (NativeImage frame = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                int[] read = new int[screenPixelsAt.length];
                for (int i = 0; i < read.length; i++) {
                    read[i] = frame.getPixelRGBA(Math.clamp(screenPixelsAt[i][0], 0, frame.getWidth() - 1),
                            Math.clamp(screenPixelsAt[i][1], 0, frame.getHeight() - 1));
                }
                screenPixels = read;
            }
            screenPixelsAt = null;
        } else if (spanAt != null) {
            int[] at = new int[2];
            markerSpan = null;
            if (GameViewRenderer.screenPixel(spanAt[0], spanAt[1], spanAt[2], at)) {
                try (NativeImage frame = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                    markerSpan = markerSpan(frame, at[0], at[1]);
                }
            }
            spanAt = null;
        }
        if (pendingShot != null) {
            Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                    message -> LOGGER.info("[screenshots] {}", message.getString()));
            pendingShot = null;
        }
    }

    /**
     * The left, right, top and bottom pixel of the marker's face around x, y in {@code frame}: the run of pixels like the one there along
     * its row and column. Null when x, y is off the frame or shows no marker.
     */
    private static int[] markerSpan(NativeImage frame, int x, int y) {
        if (x < 0 || y < 0 || x >= frame.getWidth() || y >= frame.getHeight()) {
            return null;
        }
        int face = frame.getPixelRGBA(x, y);
        if (colourDistance(face, markerColour) >= OTHER_COLOUR) {
            return null;
        }
        int left = x;
        while (left > 0 && colourDistance(frame.getPixelRGBA(left - 1, y), face) < OTHER_COLOUR) {
            left--;
        }
        int right = x;
        while (right < frame.getWidth() - 1 && colourDistance(frame.getPixelRGBA(right + 1, y), face) < OTHER_COLOUR) {
            right++;
        }
        int top = y;
        while (top > 0 && colourDistance(frame.getPixelRGBA(x, top - 1), face) < OTHER_COLOUR) {
            top--;
        }
        int bottom = y;
        while (bottom < frame.getHeight() - 1 && colourDistance(frame.getPixelRGBA(x, bottom + 1), face) < OTHER_COLOUR) {
            bottom++;
        }
        return new int[] {left, right, top, bottom};
    }

    private static void showView(View view) {
        camera = view.camera();
        pitch = view.pitch();
        picturesBefore = GameViewRenderer.picturesShown(0);
    }

    /** The block {@code north} blocks north of the Origin marker's, so behind it for the Owner, who faces north. */
    private static String markerBlock(int north) {
        return "%d %d %d".formatted((int) Math.floor(panelCentre[0]), (int) Math.floor(panelCentre[1]),
                (int) Math.floor(panelCentre[2]) - north);
    }

    private static int colourDistance(int one, int other) {
        return Math.abs(red(one) - red(other)) + Math.abs(green(one) - green(other)) + Math.abs(blue(one) - blue(other));
    }

    private static boolean otherThanTheMarker() {
        int distance = colourDistance(pixel, markerColour);
        return pixel != -1 && distance > OTHER_COLOUR;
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

    /** Keeps each game's key and click marker heights, if every game has both. */
    private static boolean keepMarkerHeights() {
        for (int slot = 0; slot < GAMES; slot++) {
            double[] key = markerPlace(slot, KEY_MARKER_SCALE);
            double[] click = markerPlace(slot, CLICK_MARKER_SCALE);
            if (key == null || click == null) {
                return false;
            }
            MARKER_HEIGHTS[slot][0] = key[1];
            MARKER_HEIGHTS[slot][1] = click[1];
        }
        return true;
    }

    /** Whether the marker with {@code scale}, the key marker (0) or the click marker (1), stands a block higher in every game. */
    private static boolean raised(int which, float scale) {
        for (int slot = 0; slot < GAMES; slot++) {
            double[] place = markerPlace(slot, scale);
            if (place == null || place[1] < MARKER_HEIGHTS[slot][which] + RAISED) {
                return false;
            }
        }
        return true;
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
        // Each check reads its own pixel, never one read for the phase before, also not in the frame after this tick.
        pixelAt = null;
        pixel = -1;
        spanAt = null;
        markerSpan = null;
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
