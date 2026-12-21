package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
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
import io.github.nimsolated.gdinmc.protocol.Messages.FrameShared;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import io.github.nimsolated.gdinmc.protocol.Messages.ShareState;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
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
 * editor's picture arrives in Focus at the window's size, read back from the Editor Monitor's texture. On Forward+ and Mobile the
 * editor must then share its pictures on the GPU, its first must read back right and the Editor Monitor must show them (#177). The run
 * grows the window to 1920x1080, counts the editor's pictures a second there for 10 seconds, none of which may come over the editor's
 * connection while it shares, and shrinks it back (#115). F9 makes the test probe stop keeping the editor busy, and once the editor
 * sends nothing, F10 changes the probe's text field: that one frame's picture must arrive, shared on a run that shares. A picture asked
 * for as Watching asks must then come over the connection and become JPEG tiles within the limit. Then F5 in the editor starts the
 * game (ADR 0006) in two instances,
 * as the test project's Run Instances asks. An F5 during the editor's first scan of the fresh project starts nothing, so the run
 * presses F5 again every 5 seconds until a game starts. It waits for the sample's Origin marker among the bodies of each game. The
 * marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the Editor Monitor's panel where
 * it floated at rest at Play, game 1's 16 blocks east of it. Each game must answer Minecraft's offer to share its pictures on the
 * GPU, and on Compatibility, which has no RenderingDevice, it must say so.
 *
 * <p>Both games' pictures must then show. On Forward+, unless {@code -Pgdinmc.share=off} holds the offer back, each game must share
 * them, and its first shared picture must read back right. Game 0's Origin marker must show its pink in front of a block behind it,
 * and a block in front of it must hide it. Then the run measures the pictures a second and the time from a VIEW to the frame that
 * shows its picture, and on Forward+ at least one picture in that time must have come shared. Before it measures, the sample's
 * HudLabel must show its orange over the screen, on Forward+ from a picture of game 0's 2D shared in its own pool, and the
 * measurement logs the 2D's shared pictures and the bytes it sent over the view link. A run that picks a renderer measures
 * again at 1920x1080. On Forward+ both games must first share at that size, in pools made for it, and again once the window is back
 * at 1280x720. Then the run kills game 0's process while it shows a shared picture: Minecraft must keep drawing, game 1 must keep
 * sharing, and only game 1's GL objects, its world's and its 2D's, and the editor's may be left.
 *
 * <p>With every other sound source at 0, Minecraft's master volume goes to 1, where the sample's Quiet marker must be down in both
 * games, then back to 0, where it must rise (#157). At noon the sample's Dimmed marker must be down in both games, as their lit
 * Environment has its whole energy, and at midnight it must rise, as Minecraft's light at the camera falls under half (#156). G
 * brings Focus back, which does not pause the games. F8 in Focus stops both games and leaves no body or picture behind, and the
 * game's autoload is gone from the project afterwards. Last, the run asks the editor to quit and checks that the connection ends
 * with a normal close. The checks of milestones 1 to 8, of milestone 9's merged work and of the work merged between them, and the
 * questions to the Bridge's test probe, the pixel reads, the input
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
    /**
     * How long the run waits for both games' first pictures. With CI's software rendering a game's first picture, which compiles its
     * shaders, came 18 seconds after its bodies once and took longer than 20 the next time.
     */
    private static final int TICKS_FOR_THE_FIRST_PICTURES = 1800;
    /** The measurement starts this many ticks into its phase, once a resize has settled. */
    private static final int TICKS_BEFORE_MEASURING = 20;
    private static final int TICKS_TO_MEASURE = 100;
    /** How long the run counts the editor's pictures a second at 1920x1080 (#115, #177). */
    private static final int TICKS_TO_COUNT_THE_EDITOR = 200;
    /** How long the editor must send no picture to count as idle. */
    private static final int TICKS_IDLE = 20;
    /** How much the marker's pixel must change, red, green and blue together, to count as something else. */
    private static final int OTHER_COLOUR = 90;
    /** The middle of the sample's HudLabel, in the game's window and so in Minecraft's, and the label's background. */
    private static final int[] HUD_LABEL_MIDDLE = {72, 40};
    private static final int[] HUD_LABEL_RGB = {255, 136, 0};
    /** How many shared pictures game 1 must show, and frames Minecraft must draw, after game 0 is killed. */
    private static final int AFTER_THE_KILL = 20;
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
    /**
     * How long the run waits for the games' bodies and blocks. On CI's Forward+ the games make their GPU picture pools for 14 seconds
     * as the bodies start to fall, and the bodies of a game starved that long missed the default 20 seconds.
     */
    private static final int TICKS_TO_WAIT_FOR_THE_BLOCKS = 1200;
    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_EDITOR_SHARE, GROWING_THE_EDITOR, COUNTING_THE_EDITOR_PICTURES, SHRINKING_THE_EDITOR, GOING_IDLE,
        CHECKING_THE_CHANGE, ENCODING_A_WATCHED_PICTURE,
        STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_SHARE, WAITING_FOR_THE_PICTURES,
        CHECKING_THE_PROOF, CHECKING_THE_MARKER_IN_FRONT, CHECKING_THE_BLOCK_IN_FRONT, CHECKING_THE_HUD, MEASURING,
        WAITING_FOR_A_SHARED_PICTURE,
        WAITING_FOR_THE_NEW_POOLS, KILLING_GAME_0, CHECKING_THE_KILL, FOCUS_TO_STOP, STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, FAILING,
        DONE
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
    private static long canvasSharedBefore;
    private static long canvasBytesBefore;
    /** A pixel of the window to read at the next frame, and the colour read there, or -1. */
    private static int @Nullable [] screenPixelAt;
    private static int screenPixel = -1;
    /** {@link GameViewRenderer#delayNanos} when the measuring began. */
    private static long delayBefore;
    private static boolean measuredLarge;
    /** The window's width before the run resized it, so the wait for new pools does not pass on the old ones. */
    private static int widthBeforeTheResize;
    private static boolean resizedBack;
    /** The editor's pictures, those of them that came over its connection, and the shared ones shown, when a check began. */
    private static long editorPicturesBefore;
    private static long editorBytesBefore;
    private static long editorSharedBefore;
    private static long countStartedAt;
    /** The tick of the phase since which the editor sent no picture. */
    private static int idleSince;
    private static PictureEncoder.@Nullable Picture encoded;
    private static final PictureEncoder WATCH_ENCODER = new PictureEncoder();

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
                        && fitsTheWindow(minecraft, session.latestFrameSize()) && monitorHasMoreThanOneColour(minecraft)) {
                    LOGGER.info("[screenshots] The editor's picture arrived in Focus at {} after {} frames", session.latestFrameSize(),
                            session.framesReceived());
                    if (sharesInThisRun()) {
                        enter(Phase.WAITING_FOR_THE_EDITOR_SHARE);
                    } else {
                        resizeTheEditor(minecraft, 1920, 1080, Phase.GROWING_THE_EDITOR);
                    }
                }
            }
            case WAITING_FOR_THE_EDITOR_SHARE -> {
                SharedPictures<FrameShared> share = EditorSessions.share();
                if (share != null && share.proof() == SharedPictures.Proof.FAILED) {
                    throw failed("The editor's shared pictures failed, the log says why");
                }
                if (waitUntil(share != null && share.proof() == SharedPictures.Proof.PASSED && share.picturesShared() > 0,
                        "the editor's first shared picture on the Editor Monitor")) {
                    LOGGER.info("[screenshots] The Editor Monitor shows the editor's shared pictures, and their first read back right");
                    pendingShot = "editor_shared.png";
                    resizeTheEditor(minecraft, 1920, 1080, Phase.GROWING_THE_EDITOR);
                }
            }
            case GROWING_THE_EDITOR -> {
                if (waitUntil(minecraft.getWindow().getWidth() == 1920 && fitsTheWindow(minecraft, session.latestFrameSize())
                        && editorSharesAtTheWindowsSize(minecraft), "the editor's picture at 1920x1080")) {
                    enter(Phase.COUNTING_THE_EDITOR_PICTURES);
                }
            }
            case COUNTING_THE_EDITOR_PICTURES -> {
                SharedPictures<FrameShared> share = EditorSessions.share();
                // The pictures sent over the connection while the new pool was proved arrive first.
                if (ticksInPhase == TICKS_BEFORE_MEASURING) {
                    editorPicturesBefore = session.framesReceived();
                    editorBytesBefore = session.bytePicturesReceived();
                    editorSharedBefore = share == null ? 0 : share.picturesShared();
                    countStartedAt = System.nanoTime();
                } else if (ticksInPhase == TICKS_BEFORE_MEASURING + TICKS_TO_COUNT_THE_EDITOR) {
                    double seconds = (System.nanoTime() - countStartedAt) / 1e9;
                    long bytes = session.bytePicturesReceived() - editorBytesBefore;
                    long shown = (share == null ? 0 : share.picturesShared()) - editorSharedBefore;
                    LOGGER.info("[screenshots] At {} on {}, {} of the editor's pictures a second reached Minecraft, {} of them over its"
                                    + " connection, and the Editor Monitor showed {} shared ones a second", session.latestFrameSize(), renderer(),
                            String.format(Locale.ROOT, "%.1f", (session.framesReceived() - editorPicturesBefore) / seconds), bytes,
                            String.format(Locale.ROOT, "%.1f", shown / seconds));
                    if (sharesInThisRun() && (bytes > 0 || shown == 0)) {
                        throw failed("While the editor shared its pictures, %d came over its connection and %d shared ones showed"
                                .formatted(bytes, shown));
                    }
                    resizeTheEditor(minecraft, 1280, 720, Phase.SHRINKING_THE_EDITOR);
                }
            }
            case SHRINKING_THE_EDITOR -> {
                if (waitUntil(minecraft.getWindow().getWidth() == 1280 && fitsTheWindow(minecraft, session.latestFrameSize()),
                        "the editor's picture back at 1280x720")) {
                    // The test probe stops keeping the editor busy.
                    press(minecraft, GLFW.GLFW_KEY_F9);
                    editorPicturesBefore = session.framesReceived();
                    idleSince = 0;
                    enter(Phase.GOING_IDLE);
                }
            }
            case GOING_IDLE -> {
                if (session.framesReceived() != editorPicturesBefore) {
                    editorPicturesBefore = session.framesReceived();
                    idleSince = ticksInPhase;
                }
                if (waitUntil(ticksInPhase - idleSince >= TICKS_IDLE, "the editor to go idle")) {
                    editorBytesBefore = session.bytePicturesReceived();
                    // The probe adds an x to its text field, and the editor draws that one frame.
                    press(minecraft, GLFW.GLFW_KEY_F10);
                    enter(Phase.CHECKING_THE_CHANGE);
                }
            }
            case CHECKING_THE_CHANGE -> {
                // Shared, its copy reaches the GPU only with the next frame, which the Bridge draws for an idle editor.
                if (waitUntil(session.framesReceived() > editorPicturesBefore, "the picture of a change on an idle editor")) {
                    boolean shared = session.bytePicturesReceived() == editorBytesBefore;
                    if (sharesInThisRun() && !shared) {
                        throw failed("The picture of a change on an idle editor came over its connection, not shared");
                    }
                    LOGGER.info("[screenshots] The picture of a change on an idle editor came {} within {} ticks",
                            shared ? "shared" : "over its connection", ticksInPhase);
                    press(minecraft, GLFW.GLFW_KEY_F9);
                    editorBytesBefore = session.bytePicturesReceived();
                    enter(Phase.ENCODING_A_WATCHED_PICTURE);
                }
            }
            case ENCODING_A_WATCHED_PICTURE -> {
                // As Watching does for Viewers: while the editor shares, it asks for one picture over the connection at a time.
                session.requestPictureBytes();
                if (encoded == null && session.bytePicturesReceived() > editorBytesBefore) {
                    WATCH_ENCODER.encode(session, WatchLimits.DEFAULT.maxSize(), WatchLimits.DEFAULT.maxBytes(), picture -> {
                        encoded = picture;
                        return true;
                    });
                }
                if (waitUntil(encoded != null, "the editor's picture as JPEG tiles for Viewers")) {
                    if (encoded.bytes() > WatchLimits.DEFAULT.maxBytes()) {
                        throw failed("The editor's JPEG tiles have %d bytes, over the limit".formatted(encoded.bytes()));
                    }
                    LOGGER.info("[screenshots] Viewers would get the editor's picture at {}x{} in {} tiles of {} bytes at quality {}",
                            encoded.size().width(), encoded.size().height(), encoded.tiles().size(), encoded.bytes(), encoded.quality());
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
                    enter(Phase.CHECKING_THE_SHARE);
                }
            }
            case CHECKING_THE_SHARE -> {
                if (waitUntil(answeredTheShare(0) && answeredTheShare(1), "both games' answers to the offer to share their pictures,"
                        + " on %s they are %s and %s".formatted(renderer(), shareState(0), shareState(1)))) {
                    LOGGER.info("[screenshots] Both games answered the offer to share their pictures as {} expects: {}", renderer(),
                            shareState(0));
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
                    // The games' 2D shows only with Minecraft's HUD.
                    minecraft.options.hideGui = false;
                    enter(Phase.CHECKING_THE_HUD);
                }
            }
            case CHECKING_THE_HUD -> {
                boolean ready = sharesInThisRun() ? GameScreen.showsSharedOnScreen(0) : GameScreen.showsOnScreen(0);
                boolean shows = ready && screenPixel != -1 && Math.abs(red(screenPixel) - HUD_LABEL_RGB[0]) <= 8
                        && Math.abs(green(screenPixel) - HUD_LABEL_RGB[1]) <= 8 && Math.abs(blue(screenPixel) - HUD_LABEL_RGB[2]) <= 8;
                if (waitUntil(shows, "game 0's HudLabel over the screen%s, the label's pixel is %s".formatted(
                        sharesInThisRun() ? " from a shared picture" : "", colour(screenPixel)))) {
                    LOGGER.info("[screenshots] Game 0's HudLabel shows over the screen{}, {}", sharesInThisRun() ? " from a shared picture" : "",
                            colour(screenPixel));
                    screenPixel = -1;
                    enter(Phase.MEASURING);
                } else if (ready) {
                    // Read again each tick until the label's orange shows, as the 2D's first picture may come before the world's.
                    screenPixelAt = HUD_LABEL_MIDDLE;
                }
            }
            case MEASURING -> {
                if (ticksInPhase == TICKS_BEFORE_MEASURING) {
                    if (!measuredLarge) {
                        pendingShot = "game_view_%s.png".formatted(sharesInThisRun() ? "shared" : "over_the_link");
                    }
                    picturesBefore = GameViewRenderer.picturesShown(0);
                    sharedBefore = GameViewRenderer.picturesShared(0);
                    canvasSharedBefore = GameScreen.picturesShared(0);
                    canvasBytesBefore = GameScreen.bytesShown(0);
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
                    LOGGER.info("[screenshots] Meanwhile game 0's 2D showed {} shared pictures and sent {} bytes over its view link",
                            GameScreen.picturesShared(0) - canvasSharedBefore, GameScreen.bytesShown(0) - canvasBytesBefore);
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
                int gameOnesObjects = GameViewRenderer.sharedObjects(1) + GameScreen.sharedObjects(1);
                if (waitUntil(GamePlay.view(0) == null && GameViewRenderer.sharedObjects(0) == 0 && GameScreen.sharedObjects(0) == 0
                        && SharedPictures.liveObjects() == gameOnesObjects + editorSharedObjects() && shared >= AFTER_THE_KILL
                        && framesDrawn - framesBefore >= AFTER_THE_KILL, "game 0 to end after its process was killed and leave only game"
                        + " 1's and the editor's GL objects, %d and %d of %d, while game 1 keeps sharing, %d pictures since".formatted(
                        gameOnesObjects, editorSharedObjects(), SharedPictures.liveObjects(), shared))) {
                    LOGGER.info("[screenshots] Game 0 ended when its process was killed, Minecraft drew {} frames since, game 1 shared {}"
                            + " pictures and holds {} GL objects, the editor's pool the other {}", framesDrawn - framesBefore, shared,
                            gameOnesObjects, editorSharedObjects());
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
                        && !GameViewRenderer.showing(0) && !GameViewRenderer.showing(1)
                        && SharedPictures.liveObjects() == editorSharedObjects(),
                        "F8 to stop both games and clear their bodies, pictures and %d shared GL objects".formatted(
                                SharedPictures.liveObjects() - editorSharedObjects()))) {
                    LOGGER.info("[screenshots] F8 stopped both games, and their bodies, pictures and shared GL objects are gone");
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
        } else if (screenPixelAt != null) {
            try (NativeImage frame = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                screenPixel = frame.getPixelRGBA(Math.clamp(screenPixelAt[0], 0, frame.getWidth() - 1),
                        Math.clamp(screenPixelAt[1], 0, frame.getHeight() - 1));
            }
            screenPixelAt = null;
        }
        if (pendingShot != null) {
            Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                    message -> LOGGER.info("[screenshots] {}", message.getString()));
            pendingShot = null;
        }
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

    /**
     * The game answered the offer to share. On Compatibility it said it has no RenderingDevice, and on Windows with D3D12 held back
     * that only D3D12 shares there.
     */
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
        if (renderer().equals("gl_compatibility")) {
            return !state.shared() && state.reason().startsWith("The game has no RenderingDevice");
        }
        return !d3d12HeldBack() || !state.shared() && state.reason().endsWith("only D3D12 shares on Windows");
    }

    /**
     * Whether the games must share their pictures: on Forward+ and Mobile the run's games draw with D3D12 on Windows, unless it is held
     * back, and with Vulkan on Linux, the drivers that share there, unless the offer is held back.
     */
    private static boolean sharesInThisRun() {
        String system = System.getProperty("os.name");
        return (renderer().equals("forward_plus") || renderer().equals("mobile")) && (system.startsWith("Windows") || system.startsWith("Linux"))
                && !"off".equals(System.getProperty("gdinmc.testShare")) && !d3d12HeldBack();
    }

    /** -Pgdinmc.d3d12=off starts the games on Windows with the test project's own driver, Vulkan. */
    private static boolean d3d12HeldBack() {
        return System.getProperty("os.name").startsWith("Windows") && "off".equals(System.getProperty("gdinmc.testD3D12"));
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
            // Play ended Focus, so G brings it back for F8.
            KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
            enter(Phase.FOCUS_TO_STOP);
        }
    }

    private static void resizeTheEditor(Minecraft minecraft, int width, int height, Phase next) {
        GLFW.glfwSetWindowSize(minecraft.getWindow().getWindow(), width, height);
        enter(next);
    }

    /** The GL objects of the editor's pool, which stays while the editor runs. */
    private static int editorSharedObjects() {
        SharedPictures<FrameShared> share = EditorSessions.share();
        return share == null ? 0 : share.objects();
    }

    /** Whether, on a run that shares, the editor shares in a pool made for the window's size. */
    private static boolean editorSharesAtTheWindowsSize(Minecraft minecraft) {
        SharedPictures<FrameShared> share = EditorSessions.share();
        return !sharesInThisRun() || share != null && share.proof() == SharedPictures.Proof.PASSED
                && share.poolWidth() >= minecraft.getMainRenderTarget().width && share.poolHeight() >= minecraft.getMainRenderTarget().height;
    }

    /**
     * Whether the Editor Monitor's texture holds more than one colour. Pictures over the connection and shared ones both end there, and a
     * shared editor sends no more of the first kind, so the run reads the texture back.
     */
    private static boolean monitorHasMoreThanOneColour(Minecraft minecraft) {
        EditorTexture texture = EditorSessions.texture(minecraft);
        if (texture.width() == 0) {
            return false;
        }
        try (NativeImage image = new NativeImage(texture.width(), texture.height(), false)) {
            RenderSystem.bindTexture(texture.getId());
            image.downloadTexture(0, false);
            int first = image.getPixelRGBA(0, 0);
            for (int y = 0; y < image.getHeight(); y++) {
                for (int x = 0; x < image.getWidth(); x++) {
                    if (image.getPixelRGBA(x, y) != first) {
                        return true;
                    }
                }
            }
            return false;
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

    private static @Nullable ShareState shareState(int slot) {
        GameLink.View view = GamePlay.view(slot);
        return view == null ? null : view.worldShare().shareState();
    }

    /** The test project's renderer, as -Pgdinmc.renderer sets it. */
    private static String renderer() {
        String renderer = System.getProperty("gdinmc.testRenderer", "");
        return renderer.isEmpty() ? "gl_compatibility" : renderer;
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
