package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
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
import org.jetbrains.annotations.Nullable;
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
 * it floated at rest at Play, game 1's 16 blocks east of it. Each game must answer Minecraft's offer to share its pictures on the
 * GPU, and on Compatibility, which has no RenderingDevice, it must say so. The run holds each game's first blocks back 25 ticks, as
 * a slow Minecraft does, and the sample's FrontBall and Character must still come to rest on the floor in both games.
 *
 * <p>Both games' pictures must then show. On Forward+ on Windows, unless {@code -Pgdinmc.share=off} holds the offer back, each game
 * must share them, and its first shared picture must read back right. Game 0's Origin marker must show its pink in front of a block
 * behind it, and a block in front of it must hide it. Last, the run measures the pictures a second and the time from a VIEW to the
 * frame that shows its picture, and on Forward+ at least one picture in that time must have come shared. A run that picks a renderer
 * measures again at 1920x1080. On Forward+ on Windows both games must first share at that size, in pools made for it, and again once
 * the window is back at 1280x720. Then the run kills game 0's process while it shows a shared picture: Minecraft must keep drawing,
 * game 1 must keep sharing, and only game 1's GL objects may be left.
 *
 * <p>Then G brings Focus back, F8 in it stops both games and leaves no body or picture behind, and the game's autoload is gone from
 * the project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The resting
 * check stays while #165 is open. The checks of milestones 1 to 6 and of the work merged between them, and the questions to the
 * Bridge's test probe, the pixel reads, the input calls and the picture taking they use, are in the git history of this file and come
 * back when that work changes.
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
    /** The measurement starts this many ticks into its phase, once a resize has settled. */
    private static final int TICKS_BEFORE_MEASURING = 20;
    private static final int TICKS_TO_MEASURE = 100;
    /** How much the marker's pixel must change, red, green and blue together, to count as something else. */
    private static final int OTHER_COLOUR = 90;
    /** How many shared pictures game 1 must show, and frames Minecraft must draw, after game 0 is killed. */
    private static final int AFTER_THE_KILL = 20;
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
    /** How long the run holds back each game's first blocks after its first regions, as a slow Minecraft does on CI. */
    private static final int FIRST_BLOCKS_HELD_TICKS = 25;
    /** The sample's FrontBall and Character: x and z in the game's space, then how high the body's origin rests over the floor. */
    private static final double[][] RESTING_BODIES = {{1.5, -2.5, 0.4}, {-1.5, -2.5, 0}};
    /** How long the resting bodies must stay put, so a body falling past its resting height does not count. */
    private static final int TICKS_AT_REST = 20;
    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_SHARE, CHECKING_THE_BODIES_REST,
        WAITING_FOR_THE_PICTURES, CHECKING_THE_PROOF, CHECKING_THE_MARKER_IN_FRONT, CHECKING_THE_BLOCK_IN_FRONT, MEASURING,
        WAITING_FOR_A_SHARED_PICTURE, WAITING_FOR_THE_NEW_POOLS, KILLING_GAME_0, CHECKING_THE_KILL, FOCUS_TO_STOP, STOPPING, PLAYING_AGAIN, REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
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
    private static int ticksAtRest;
    /** The world point whose pixel the next frame reads, or null. */
    private static double @Nullable [] pixelAt;
    /** The last pixel read, red in the low byte as NativeImage gives it, or -1 before the first. */
    private static int pixel = -1;
    /** The Origin marker's pixel with only a block behind it. */
    private static int markerColour;
    private static long framesDrawn;
    private static long framesBefore;
    private static long picturesBefore;
    private static long sharedBefore;
    /** {@link GameViewRenderer#delayNanos} when the measuring began. */
    private static long delayBefore;
    private static boolean measuredLarge;
    /** The window's width before the run resized it, so the wait for new pools does not pass on the old ones. */
    private static int widthBeforeTheResize;
    private static boolean resizedBack;
    private static boolean playedAgain;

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
                    enter(Phase.CHECKING_THE_SHARE);
                }
            }
            case CHECKING_THE_SHARE -> {
                if (waitUntil(answeredTheShare(0) && answeredTheShare(1), "both games' answers to the offer to share their pictures,"
                        + " on %s they are %s and %s".formatted(renderer(), shareState(0), shareState(1)))) {
                    LOGGER.info("[screenshots] Both games answered the offer to share their pictures as {} expects: {}", renderer(),
                            shareState(0));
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
                    // The crosshair would cover the marker's pixel at the screen's centre.
                    minecraft.options.hideGui = true;
                    enter(Phase.WAITING_FOR_THE_PICTURES);
                }
            }
            case WAITING_FOR_THE_PICTURES -> {
                if (waitUntil(GameViewRenderer.showing(0) && GameViewRenderer.showing(1), "both games' first pictures",
                        TICKS_FOR_THE_FIRST_PICTURES)) {
                    LOGGER.info("[screenshots] Both games' pictures arrived after {} ticks", ticksInPhase);
                    enter(Phase.CHECKING_THE_PROOF);
                }
            }
            case CHECKING_THE_PROOF -> {
                SharedPictures.Proof first = GameViewRenderer.shareProof(0);
                SharedPictures.Proof second = GameViewRenderer.shareProof(1);
                if (sharesInThisRun() && (first == SharedPictures.Proof.FAILED || second == SharedPictures.Proof.FAILED)) {
                    throw failed("A game's shared pictures failed, the log says why");
                }
                if (!sharesInThisRun() || waitUntil(first == SharedPictures.Proof.PASSED && second == SharedPictures.Proof.PASSED,
                        "both games' first shared pictures to read back right, they are %s and %s".formatted(first, second))) {
                    if (sharesInThisRun()) {
                        LOGGER.info("[screenshots] Both games share their pictures, and their first ones read back right");
                    }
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
                if (waitUntil(pixel != -1 && colourDistance(pixel, markerColour) > OTHER_COLOUR,
                        "a block in front of the Origin marker to hide it, the pixel is %s".formatted(colour(pixel)))) {
                    LOGGER.info("[screenshots] A block in front of the Origin marker hides it, {}", colour(pixel));
                    pixelAt = null;
                    runCommands(minecraft, List.of("setblock %s minecraft:air".formatted(markerBlock(-1)),
                            "setblock %s minecraft:air".formatted(markerBlock(2))));
                    enter(Phase.MEASURING);
                }
            }
            case MEASURING -> {
                if (ticksInPhase == TICKS_BEFORE_MEASURING) {
                    if (!measuredLarge) {
                        pendingShot = "game_view_%s.png".formatted(sharesInThisRun() ? "shared" : "over_the_link");
                    }
                    picturesBefore = GameViewRenderer.picturesShown(0);
                    sharedBefore = GameViewRenderer.picturesShared(0);
                    framesBefore = framesDrawn;
                    delayBefore = GameViewRenderer.delayNanos(0);
                } else if (ticksInPhase == TICKS_BEFORE_MEASURING + TICKS_TO_MEASURE) {
                    var target = minecraft.getMainRenderTarget();
                    double seconds = TICKS_TO_MEASURE / 20.0;
                    long pictures = GameViewRenderer.picturesShown(0) - picturesBefore;
                    long shared = GameViewRenderer.picturesShared(0) - sharedBefore;
                    LOGGER.info("[screenshots] At {}x{} on {}: {} pictures a second, {} of them shared, {} frames a second, {} ms from a"
                                    + " VIEW to the frame that shows its picture", target.width, target.height, renderer(),
                            String.format(Locale.ROOT, "%.1f", pictures / seconds), shared,
                            String.format(Locale.ROOT, "%.1f", (framesDrawn - framesBefore) / seconds),
                            String.format(Locale.ROOT, "%.1f", (GameViewRenderer.delayNanos(0) - delayBefore) / 1e6 / Math.max(1, pictures)));
                    if (sharesInThisRun() && shared == 0) {
                        // CI's software rendering can starve the games for the whole measurement, so the run waits for one.
                        enter(Phase.WAITING_FOR_A_SHARED_PICTURE);
                    } else {
                        afterMeasuring(minecraft);
                    }
                }
            }
            case WAITING_FOR_A_SHARED_PICTURE -> {
                if (waitUntil(GameViewRenderer.picturesShared(0) > sharedBefore, "a shared picture of game 0 to show",
                        TICKS_FOR_THE_FIRST_PICTURES)) {
                    LOGGER.info("[screenshots] A shared picture of game 0 showed {} ticks after the measurement", ticksInPhase);
                    afterMeasuring(minecraft);
                }
            }
            case WAITING_FOR_THE_NEW_POOLS -> {
                int width = minecraft.getMainRenderTarget().width;
                if (waitUntil(width != widthBeforeTheResize && sharesAt(0, width) && sharesAt(1, width), "both games to share again in pools"
                        + " for a %d-pixel wide window, their pools are %d and %d wide and %s and %s".formatted(width,
                        GameViewRenderer.sharedPoolWidth(0), GameViewRenderer.sharedPoolWidth(1), GameViewRenderer.shareProof(0),
                        GameViewRenderer.shareProof(1)))) {
                    LOGGER.info("[screenshots] Both games share again in pools {} pixels wide after the resize", GameViewRenderer.sharedPoolWidth(0));
                    enter(resizedBack ? Phase.KILLING_GAME_0 : Phase.MEASURING);
                }
            }
            case KILLING_GAME_0 -> {
                if (waitUntil(GameViewRenderer.showsShared(0) && GameViewRenderer.showsShared(1), "both games to show a shared picture")) {
                    GameLink.View view = GamePlay.view(0);
                    if (view == null || !ProcessHandle.of(view.process()).map(ProcessHandle::destroyForcibly).orElse(false)) {
                        throw failed("The run could not kill game 0's process");
                    }
                    framesBefore = framesDrawn;
                    sharedBefore = GameViewRenderer.picturesShared(1);
                    enter(Phase.CHECKING_THE_KILL);
                }
            }
            case CHECKING_THE_KILL -> {
                long shared = GameViewRenderer.picturesShared(1) - sharedBefore;
                if (waitUntil(GamePlay.view(0) == null && GameViewRenderer.sharedObjects(0) == 0
                        && SharedPictures.liveObjects() == GameViewRenderer.sharedObjects(1) && shared >= AFTER_THE_KILL
                        && framesDrawn - framesBefore >= AFTER_THE_KILL, "game 0 to end after its process was killed and leave only game"
                        + " 1's GL objects, %d of %d, while game 1 keeps sharing, %d pictures since".formatted(
                        GameViewRenderer.sharedObjects(1), SharedPictures.liveObjects(), shared))) {
                    LOGGER.info("[screenshots] Game 0 ended when its process was killed, Minecraft drew {} frames since, game 1 shared {}"
                            + " pictures and holds the only {} GL objects left", framesDrawn - framesBefore, shared, SharedPictures.liveObjects());
                    minecraft.options.hideGui = false;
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
                        && !GameViewRenderer.showing(0) && !GameViewRenderer.showing(1) && SharedPictures.liveObjects() == 0,
                        "F8 to stop both games and clear their bodies, pictures and %d shared GL objects".formatted(
                                SharedPictures.liveObjects()))) {
                    LOGGER.info("[screenshots] F8 stopped both games, and their bodies, pictures and shared GL objects are gone");
                    if (sharesInThisRun() && !playedAgain) {
                        playedAgain = true;
                        enter(Phase.PLAYING_AGAIN);
                    } else {
                        enter(Phase.REMOVING_THE_AUTOLOAD);
                    }
                }
            }
            case PLAYING_AGAIN -> {
                if (!GamePlay.playing() && ticksInPhase % TICKS_BEFORE_PLAYING_AGAIN == 0 && minecraft.screen instanceof MonitorFocusScreen) {
                    press(minecraft, GLFW.GLFW_KEY_F5);
                }
                if (waitUntil(GamePlay.playing() && GameViewRenderer.shareProof(0) == SharedPictures.Proof.PASSED
                        && GameViewRenderer.shareProof(1) == SharedPictures.Proof.PASSED, "both games of the next Play to share their pictures",
                        TICKS_FOR_THE_FIRST_PICTURES)) {
                    LOGGER.info("[screenshots] Both games of the next Play share their pictures again");
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.FOCUS_TO_STOP);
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
        }
        if (pendingShot != null) {
            Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                    message -> LOGGER.info("[screenshots] {}", message.getString()));
            pendingShot = null;
        }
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
    /** The game answered the offer to share, and on Compatibility it said it has no RenderingDevice. */
    private static boolean answeredTheShare(int slot) {
        if ("off".equals(System.getProperty("gdinmc.testShare"))) {
            // No offer went out.
            return true;
        }
        ShareState state = shareState(slot);
        if (state == null) {
            return false;
        }
        if (sharesInThisRun()) {
            return state.shared();
        }
        return !renderer().equals("gl_compatibility") || !state.shared() && state.reason().startsWith("The game has no RenderingDevice");
    }

    /**
     * Whether the games must share their pictures: on Forward+ the run's games draw with D3D12 on Windows and with Vulkan on Linux, the
     * drivers that share there, unless the offer is held back.
     */
    private static boolean sharesInThisRun() {
        String system = System.getProperty("os.name");
        return renderer().equals("forward_plus") && (system.startsWith("Windows") || system.startsWith("Linux"))
                && !"off".equals(System.getProperty("gdinmc.testShare"));
    }

    private static void afterMeasuring(Minecraft minecraft) {
        if (!measuredLarge && !System.getProperty("gdinmc.testRenderer", "").isEmpty()) {
            // The Compatibility run in CI skips it, as its pictures always go over the view links.
            measuredLarge = true;
            resize(minecraft, 1920, 1080);
        } else if (sharesInThisRun()) {
            resizedBack = true;
            resize(minecraft, 1280, 720);
        } else {
            minecraft.options.hideGui = false;
            // Play ended Focus, so G brings it back for F8.
            KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
            enter(Phase.FOCUS_TO_STOP);
        }
    }

    private static void resize(Minecraft minecraft, int width, int height) {
        widthBeforeTheResize = minecraft.getMainRenderTarget().width;
        GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), width, height);
        enter(sharesInThisRun() ? Phase.WAITING_FOR_THE_NEW_POOLS : Phase.MEASURING);
    }

    /** Whether the game in {@code slot} shares its pictures in a pool made for a window {@code width} pixels wide. */
    private static boolean sharesAt(int slot, int width) {
        return GameViewRenderer.sharedPoolWidth(slot) == GameViewRenderer.fullPictureSize(width)
                && GameViewRenderer.shareProof(slot) == SharedPictures.Proof.PASSED;
    }

    /** The block {@code north} blocks north of the panel's centre, where the Origin marker shows, as a command takes it. */
    private static String markerBlock(int north) {
        return "%d %d %d".formatted((int) Math.floor(panelCentre[0]), (int) Math.floor(panelCentre[1]),
                (int) Math.floor(panelCentre[2]) - north);
    }

    private static int colourDistance(int one, int other) {
        return Math.abs(red(one) - red(other)) + Math.abs(green(one) - green(other)) + Math.abs(blue(one) - blue(other));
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

    private static @Nullable ShareState shareState(int slot) {
        GameLink.View view = GamePlay.view(slot);
        return view == null ? null : view.shareState();
    }

    /** The test project's renderer, as -Pgdinmc.renderer sets it. */
    private static String renderer() {
        String renderer = System.getProperty("gdinmc.testRenderer", "");
        return renderer.isEmpty() ? "gl_compatibility" : renderer;
    }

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
