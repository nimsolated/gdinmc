package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.GameObjects;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.IntPredicate;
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
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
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
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture fills the window. Then come the checks of the game link (ADR 0006): with the Editor Monitor out and the Owner turned
 * 50 degrees from it, F5 in the editor starts a game that closes the screen and hides the monitor. The game's origin is the block under
 * the monitor, and the game faces the monitor's way, not the Owner's. The sample's 23 Game Objects arrive, nine of them bodies and one
 * of them hidden. Minecraft's blocks are solid in the game: a ball in front lands on the ground and a character with
 * {@code move_and_slide} stands on it. The run takes the block from under the ball on the integrated server and waits for the ball to
 * rest one block lower, and for a third ball to rest on the Owner's head. With everything at rest, it takes the pictures from four
 * views. It finds the Spinner's blue at its centre and no magenta where the hidden box is. Minecraft's pause holds the Spinner still,
 * and it turns again after. In the Editor Screen, which pauses the game, F13 in the editor has the Bridge's test probe edit the
 * textured box's and the front ball's position through the debugger, as the Remote tree's inspector does, and both stay where the
 * edit put them. Then the game's bodies are solid to the Owner, which the run sets in place on the integrated server and walks with
 * the forward key: it stops short of a tilted box, rides a platform up and sideways, is pushed by a sliding wall, walks through an
 * Area3D and lands on a floor piece from three blocks up with no fall distance. In Focus, with the game running, F13 lifts the box
 * and the ball again. F5 in Focus restarts the game, F8 stops it and leaves no object,
 * buffer or texture behind, leaving the world stops it, and the game's autoload is gone from the project afterwards. Last, the run
 * asks the editor to quit and checks that the connection ends with a normal close. The checks of milestone 1, and the questions to the
 * Bridge's test probe, the input calls and the picture taking they use, are in the git history of this file and come back with the next
 * check: the project picker and Bridge prompt pictures, the picture's
 * size and the window stacking, the frame rate without focus, typing, clicks, F2 and Esc, Godot's mouse capture, a game window smaller than
 * Godot's smallest editor, the speed count at 1920x1080, the idle editor, the Release Key and the frames while the screen is closed. The
 * checks of the work merged after milestone 2 are there too: the picture of a change on an idle editor, Godot's pointer shapes on
 * Minecraft's pointer, the editor window kept behind Minecraft's and the real pointer after a raise, the monitor's size from the config,
 * and the editor's own window placement in the project's layout. So are milestone 3's: Watching's state on the integrated server
 * through {@code J}, {@code H}, the swing and Focus, no picture with nobody near, the editor's picture as a JPEG within the payload's
 * limit, a second player's panel dark, behind a block and with the picture, bad pictures refused, and every Watching payload through
 * its codec. So are the checks of the work merged after milestone 3: the half-size picture at rest, the Focus frame on a second player's
 * panel, hiding other players' monitors, the allow list through its codec, the Watching sign in the HUD and in Focus, the server's
 * lowered picture limits through the credit and the encoder, and the picture's tiles on a second player's panel.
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
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    private static final int TICKS_FOR_THE_FIRST_SCAN = 60;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /**
     * How far the Owner turns from the Editor Monitor before the Play: within the monitor's follow angle, so the monitor stays north,
     * and past half a quarter turn, so the Owner's own facing would round to east.
     */
    private static final float TURNED_FROM_THE_MONITOR = 50f;
    private static final int TICKS_TO_HOLD_STILL = 20;
    /** Where {@code bridge/sample/main.tscn} puts the Slider when it comes to rest and the Spinner, in the game's units. */
    private static final double[] SLIDER_REST = {1.5, 0.5, -5};
    private static final double[] SPINNER = {0, 1.5, -5};
    /**
     * Where the sample puts the textured box. F13 in the editor lifts it, and the front ball, one unit above where each started,
     * and one more each time, through the debugger as the Remote tree's inspector does.
     */
    private static final double[] TEXTURED_BOX = {-2, 0.5, -5};
    /** The front ball after the first F13: one unit above where the sample starts it, wherever it rests. */
    private static final double[] FRONT_BALL_LIFTED = {1.5, 4, -2.5};
    /**
     * Where the sample's bodies come to rest on the flat world, the ground being the game's 0. The front ball's radius is 0.4, the
     * character's mesh is centred half its height of 1 above its feet, and the Owner's box is 1.8 high. None of them is between the
     * Owner's eyes and the Spinner or the hidden box.
     */
    private static final double[] FRONT_BALL_REST = {1.5, 0.4, -2.5};
    private static final double[] CHARACTER_REST = {-1.5, 0.5, -2.5};
    private static final double[] FRONT_BALL_IN_THE_HOLE = {1.5, -0.6, -2.5};
    private static final double[] OVERHEAD_BALL_REST = {0.5, 2.2, 2.5};
    /**
     * The cell under the front ball from the Owner's block, in the world. Facing north, the game's axes are the world's, and the
     * game's origin is the block under the monitor, 2 blocks north of the Owner's.
     */
    private static final int[] HOLE = {1, -1, -5};
    private static final int OBJECTS = 23;
    /** An object placed by the game itself is exactly where it was put; one resting on a body sinks into it by Godot's margin. */
    private static final double EXACTLY = 1e-4;
    private static final double AT_REST = 0.05;
    /**
     * Where the run sets the Owner's feet for each check and where they must end, in the game's units, by the bodies of
     * {@code bridge/sample/main.tscn}. The Owner's box is 0.6 wide. The tilted box's nearest edge is at z -2.817: its centre's -3.5
     * plus its turned half sizes, 0.25 and 0.433. The platform's top is 0.1 above its origin, the sliding wall's face 0.1 from its
     * origin, the Area3D's far side at z 1 and the floor piece's top at y 1.
     */
    private static final double[] BEFORE_THE_TILTED_BOX = {4.5, 0, 1.5};
    private static final double[] AT_THE_TILTED_BOX = {4.5, 0, -2.517};
    private static final double[] ON_THE_PLATFORM = {4.5, 0.2, 3.5};
    private static final double[] PLATFORM_END = {5.5, 1.1, 3.5};
    /** The platform's end plus where the Owner stood on it, 0.1 above its origin. */
    private static final double[] RIDDEN_TO = {5.5, 1.2, 3.5};
    private static final double[] IN_THE_WALL_S_PATH = {-5.5, 0, 3.5};
    private static final double[] WALL_END = {-4.5, 1, 3.5};
    private static final double[] PUSHED_BY_THE_WALL = {-4.1, 0, 3.5};
    private static final double[] BEFORE_THE_AREA = {-2.5, 0, 3};
    private static final double PAST_THE_AREA = 0.5;
    private static final double[] ABOVE_THE_FLOOR_PIECE = {1.5, 4, 4.5};
    private static final double[] ON_THE_FLOOR_PIECE = {1.5, 1, 4.5};
    /** The mod places the Owner by its own sums on the game's float transforms, so close, but not to the last bit. */
    private static final double OWNER_PLACED = 0.01;
    /** The most the Owner may move in a tick and still count as stopped. */
    private static final double STILL = 1e-4;

    private record View(String shot, CameraType camera, float pitch) {
    }

    private static final List<View> ORIGIN_VIEWS = List.of(new View("01_origin_first_person.png", CameraType.FIRST_PERSON, 0f),
            new View("02_origin_third_person_front.png", CameraType.THIRD_PERSON_FRONT, 0f),
            new View("03_origin_third_person_back.png", CameraType.THIRD_PERSON_BACK, 0f),
            // Tilted, not straight down: straight down, the objects ahead would be out of the picture.
            new View("04_origin_from_above.png", CameraType.THIRD_PERSON_BACK, 45f));

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAME, GAME_STARTED, WAITING_FOR_THE_OBJECTS, WAITING_FOR_THE_BALLS, TAKING_THE_PICTURES,
        LOOKING_AT_THE_SPHERE,
        LOOKING_AT_THE_HIDDEN_BOX, PAUSING, RESUMING, EDITING_WHILE_PAUSED, GOING_TO_THE_TILTED_BOX, WALKING_TO_THE_TILTED_BOX, RIDING_THE_PLATFORM,
        STANDING_IN_THE_WALL_S_PATH, GOING_TO_THE_AREA, WALKING_THROUGH_THE_AREA, GOING_ABOVE_THE_FLOOR_PIECE, FALLING_ON_THE_FLOOR_PIECE,
        FOCUS_TO_RESTART, EDITING_IN_FOCUS, RESTARTING, FOCUS_TO_STOP, STOPPING, STARTING_TO_LEAVE,
        REMOVING_THE_AUTOLOAD, QUITTING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static String pendingShot;
    /** {@link GamePlay#starts()} before a Play, so a restart is told from the game that already ran. */
    private static int startsBefore;
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    private static int view;
    private static boolean pendingPixel;
    /** The window's centre pixel as {@link NativeImage#getPixelRGBA} gives it: red in the low byte. */
    private static int centrePixel;
    private static int hiddenBox;
    private static BlockPos hole;
    private static long heldChanges;
    private static int ticksHeld;
    private static double ownerZ;
    private static boolean frontBallSeenHigher;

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
                    enter(Phase.WAITING_FOR_THE_FIRST_SCAN);
                }
            }
            case WAITING_FOR_THE_FIRST_SCAN -> {
                // The editor's first scan of the fresh project can end after its first picture, and Play does nothing until then.
                if (ticksInPhase >= TICKS_FOR_THE_FIRST_SCAN) {
                    // Out before the Play, so the check sees the game hide it, and facing north while the Owner faces away from it.
                    EditorMonitor.show(minecraft);
                    yaw = START_YAW + TURNED_FROM_THE_MONITOR;
                    play(minecraft, GLFW.GLFW_KEY_F5);
                    enter(Phase.STARTING_THE_GAME);
                }
            }
            case STARTING_THE_GAME -> {
                if (waitUntil(GamePlay.playing(), "the game to start")) {
                    enter(Phase.GAME_STARTED);
                }
            }
            case GAME_STARTED -> {
                if (minecraft.screen != null || EditorMonitor.inWorld(minecraft)) {
                    throw failed("The game started, but it left " + (minecraft.screen != null ? "the screen open" : "the monitor in the world"));
                }
                Placement placement = placement();
                double[] origin = {0, 0, 0};
                placement.toWorld(origin);
                double[] underTheMonitor = {Math.floor(minecraft.player.getX()), Math.floor(minecraft.player.getY()),
                    Math.floor(minecraft.player.getZ() - ClientConfig.MONITOR_DISTANCE.get())};
                if (!Arrays.equals(origin, underTheMonitor) || placement.turns() != 2) {
                    throw failed("The game's origin should be %s under the monitor, facing north, but it is %s facing %d".formatted(
                            Arrays.toString(underTheMonitor), Arrays.toString(origin), placement.turns()));
                }
                LOGGER.info("[screenshots] The game's origin is under the Editor Monitor and faces its way, not the Owner's");
                yaw = START_YAW;
                enter(Phase.WAITING_FOR_THE_OBJECTS);
            }
            case WAITING_FOR_THE_OBJECTS -> {
                GameObjects objects = GameObjectRenderer.objects();
                if (waitUntil(objects.count() == OBJECTS && objectAt(objects, SLIDER_REST, EXACTLY) >= 0
                        && objectAt(objects, FRONT_BALL_REST, AT_REST) >= 0 && objectAt(objects, CHARACTER_REST, AT_REST) >= 0,
                        "the sample's 23 objects, the Slider, the front ball and the character at rest")) {
                    hiddenBox = hiddenObject(objects);
                    if (hiddenBox < 0) {
                        throw failed("None of the sample's objects is hidden");
                    }
                    setTheHole(minecraft, Blocks.AIR.defaultBlockState());
                    enter(Phase.WAITING_FOR_THE_BALLS);
                }
            }
            case WAITING_FOR_THE_BALLS -> {
                GameObjects objects = GameObjectRenderer.objects();
                if (waitUntil(objectAt(objects, FRONT_BALL_IN_THE_HOLE, AT_REST) >= 0 && objectAt(objects, OVERHEAD_BALL_REST, AT_REST) >= 0,
                        "the front ball to rest in the hole and the other ball on the Owner's head")) {
                    LOGGER.info("[screenshots] The game's bodies rest on Minecraft's blocks and the Owner, and fell when a block went");
                    view = 0;
                    enter(Phase.TAKING_THE_PICTURES);
                }
            }
            case TAKING_THE_PICTURES -> {
                camera = ORIGIN_VIEWS.get(view).camera();
                pitch = ORIGIN_VIEWS.get(view).pitch();
                if (!shotSaved(ORIGIN_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < ORIGIN_VIEWS.size()) {
                    enter(Phase.TAKING_THE_PICTURES);
                    return;
                }
                if (GameObjectRenderer.openBuffers() == 0 || GameObjectRenderer.openTextures() == 0) {
                    throw failed("The renderer holds no buffer or no texture for the sample's objects");
                }
                camera = CameraType.FIRST_PERSON;
                pitch = 0f;
                // The crosshair inverts the centre pixel, and the hand covers the view's corner.
                minecraft.options.hideGui = true;
                GameObjects objects = GameObjectRenderer.objects();
                lookAt(minecraft, worldOrigin(objects, objectAt(objects, SPINNER, EXACTLY)));
                enter(Phase.LOOKING_AT_THE_SPHERE);
            }
            case LOOKING_AT_THE_SPHERE -> {
                if (pixelRead()) {
                    float hue = hue(centrePixel);
                    if (hue < 200 || hue > 250) {
                        throw failed("The Spinner's centre should be the sample's blue, hue 225, but it is %08x, hue %.0f".formatted(centrePixel, hue));
                    }
                    lookAt(minecraft, worldOrigin(GameObjectRenderer.objects(), hiddenBox));
                    enter(Phase.LOOKING_AT_THE_HIDDEN_BOX);
                }
            }
            case LOOKING_AT_THE_HIDDEN_BOX -> {
                if (pixelRead()) {
                    float hue = hue(centrePixel);
                    if (hue >= 280 && hue <= 320) {
                        throw failed("The hidden box is drawn: its centre is magenta, %08x".formatted(centrePixel));
                    }
                    LOGGER.info("[screenshots] The Spinner shows its blue and the hidden box is not drawn");
                    minecraft.options.hideGui = false;
                    yaw = START_YAW;
                    pitch = 0f;
                    minecraft.pauseGame(false);
                    heldChanges = GameObjectRenderer.objects().transformChanges();
                    ticksHeld = 0;
                    enter(Phase.PAUSING);
                }
            }
            case PAUSING -> {
                long changes = GameObjectRenderer.objects().transformChanges();
                ticksHeld = changes == heldChanges ? ticksHeld + 1 : 0;
                heldChanges = changes;
                if (waitUntil(ticksHeld >= TICKS_TO_HOLD_STILL, "the Spinner to stop in Minecraft's pause")) {
                    minecraft.setScreen(null);
                    enter(Phase.RESUMING);
                }
            }
            case RESUMING -> {
                if (waitUntil(GameObjectRenderer.objects().transformChanges() != heldChanges, "the Spinner to turn again after the pause")) {
                    LOGGER.info("[screenshots] The game held still in Minecraft's pause and went on after it");
                    if (objectAt(GameObjectRenderer.objects(), TEXTURED_BOX, EXACTLY) < 0) {
                        throw failed("The textured box is not where the sample puts it");
                    }
                    // The plain Editor Screen, as G opens it with no monitor out: it pauses the world, and so the game.
                    minecraft.setScreen(new EditorScreen(session, EditorSessions.texture(minecraft)));
                    enter(Phase.EDITING_WHILE_PAUSED);
                }
            }
            case EDITING_WHILE_PAUSED -> {
                // The game's suspend goes to the editor before F13 does, on the same connection.
                if (ticksInPhase == 5) {
                    press(minecraft, GLFW.GLFW_KEY_F13);
                    ticksHeld = 0;
                }
                GameObjects objects = GameObjectRenderer.objects();
                // In the suspended game the ball stays where the edit put it, which a running game's gravity would not let it do.
                boolean lifted = objectAt(objects, lifted(1), EXACTLY) >= 0 && objectAt(objects, FRONT_BALL_LIFTED, AT_REST) >= 0;
                ticksHeld = lifted ? ticksHeld + 1 : 0;
                if (waitUntil(ticksHeld >= TICKS_TO_HOLD_STILL, "an edit through the debugger to lift the textured box and the front ball "
                        + "in the paused game")) {
                    LOGGER.info("[screenshots] An edit through the debugger lifted a mesh and a RigidBody3D while the game was paused");
                    minecraft.setScreen(null);
                    teleport(minecraft, BEFORE_THE_TILTED_BOX);
                    enter(Phase.GOING_TO_THE_TILTED_BOX);
                }
            }
            case GOING_TO_THE_TILTED_BOX -> {
                if (waitUntil(near(ownerFeet(minecraft), BEFORE_THE_TILTED_BOX), "the Owner to stand before the tilted box")) {
                    holdForward(minecraft, true);
                    ownerZ = BEFORE_THE_TILTED_BOX[2];
                    ticksHeld = 0;
                    enter(Phase.WALKING_TO_THE_TILTED_BOX);
                }
            }
            case WALKING_TO_THE_TILTED_BOX -> {
                double[] feet = ownerFeet(minecraft);
                ticksHeld = Math.abs(feet[2] - ownerZ) < STILL ? ticksHeld + 1 : 0;
                ownerZ = feet[2];
                if (waitUntil(ticksHeld >= TICKS_TO_HOLD_STILL, "the Owner to stop at the tilted box")) {
                    holdForward(minecraft, false);
                    if (!near(feet, AT_THE_TILTED_BOX)) {
                        throw failed("Walking at the tilted box, the Owner stopped at z %.3f in the game, not at %.3f".formatted(feet[2],
                                AT_THE_TILTED_BOX[2]));
                    }
                    LOGGER.info("[screenshots] The Owner walked up to the tilted box and stopped short of it");
                    teleport(minecraft, ON_THE_PLATFORM);
                    enter(Phase.RIDING_THE_PLATFORM);
                }
            }
            case RIDING_THE_PLATFORM -> {
                if (waitUntil(objectAt(GameObjectRenderer.objects(), PLATFORM_END, EXACTLY) >= 0 && near(ownerFeet(minecraft), RIDDEN_TO),
                        "the platform to carry the Owner to its end")) {
                    LOGGER.info("[screenshots] The platform carried the Owner up and sideways to its end");
                    teleport(minecraft, IN_THE_WALL_S_PATH);
                    enter(Phase.STANDING_IN_THE_WALL_S_PATH);
                }
            }
            case STANDING_IN_THE_WALL_S_PATH -> {
                if (waitUntil(objectAt(GameObjectRenderer.objects(), WALL_END, EXACTLY) >= 0 && near(ownerFeet(minecraft), PUSHED_BY_THE_WALL),
                        "the sliding wall to push the Owner to its end")) {
                    LOGGER.info("[screenshots] The sliding wall pushed the Owner to its end");
                    teleport(minecraft, BEFORE_THE_AREA);
                    enter(Phase.GOING_TO_THE_AREA);
                }
            }
            case GOING_TO_THE_AREA -> {
                if (waitUntil(near(ownerFeet(minecraft), BEFORE_THE_AREA), "the Owner to stand before the Area3D")) {
                    holdForward(minecraft, true);
                    enter(Phase.WALKING_THROUGH_THE_AREA);
                }
            }
            case WALKING_THROUGH_THE_AREA -> {
                if (waitUntil(ownerFeet(minecraft)[2] < PAST_THE_AREA, "the Owner to walk through the Area3D")) {
                    holdForward(minecraft, false);
                    LOGGER.info("[screenshots] The Owner walked through the Area3D");
                    teleport(minecraft, ABOVE_THE_FLOOR_PIECE);
                    enter(Phase.GOING_ABOVE_THE_FLOOR_PIECE);
                }
            }
            case GOING_ABOVE_THE_FLOOR_PIECE -> {
                double[] feet = ownerFeet(minecraft);
                // The Owner falls in the tick the teleport lands in, so it is seen just under where it was set.
                if (waitUntil(feet[1] > ON_THE_FLOOR_PIECE[1] + 2 && Math.abs(feet[0] - ABOVE_THE_FLOOR_PIECE[0]) < OWNER_PLACED
                        && Math.abs(feet[2] - ABOVE_THE_FLOOR_PIECE[2]) < OWNER_PLACED, "the Owner to fall from above the floor piece")) {
                    enter(Phase.FALLING_ON_THE_FLOOR_PIECE);
                }
            }
            case FALLING_ON_THE_FLOOR_PIECE -> {
                if (waitUntil(minecraft.player.onGround(), "the Owner to land")) {
                    double[] feet = ownerFeet(minecraft);
                    if (!near(feet, ON_THE_FLOOR_PIECE) || minecraft.player.fallDistance != 0) {
                        throw failed("Falling on the floor piece, the Owner landed at y %.3f in the game with a fall distance of %.2f".formatted(
                                feet[1], minecraft.player.fallDistance));
                    }
                    LOGGER.info("[screenshots] The Owner fell three blocks onto the floor piece and stands on it with no fall distance");
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.FOCUS_TO_RESTART);
                }
            }
            case FOCUS_TO_RESTART -> {
                if (waitUntil(minecraft.screen instanceof MonitorFocusScreen, "Focus during the game")) {
                    if (!EditorMonitor.inWorld(minecraft)) {
                        throw failed("Focus opened, but the monitor the game hid is still hidden");
                    }
                    press(minecraft, GLFW.GLFW_KEY_F13);
                    enter(Phase.EDITING_IN_FOCUS);
                }
            }
            case EDITING_IN_FOCUS -> {
                GameObjects objects = GameObjectRenderer.objects();
                // The running game's gravity pulls the ball down at once, so it only has to be seen above where the first edit put it.
                frontBallSeenHigher |= firstObject(objects, id -> Math.abs(objects.transform(id, 9) - FRONT_BALL_LIFTED[0]) < AT_REST
                        && objects.transform(id, 10) > FRONT_BALL_LIFTED[1] + 0.5
                        && Math.abs(objects.transform(id, 11) - FRONT_BALL_LIFTED[2]) < AT_REST) >= 0;
                if (waitUntil(objectAt(objects, lifted(2), EXACTLY) >= 0 && frontBallSeenHigher,
                        "an edit through the debugger to lift the textured box and the front ball in the running game")) {
                    LOGGER.info("[screenshots] An edit through the debugger lifted a mesh and a RigidBody3D while the game ran");
                    play(minecraft, GLFW.GLFW_KEY_F5);
                    enter(Phase.RESTARTING);
                }
            }
            case RESTARTING -> {
                if (waitUntil(GamePlay.starts() > startsBefore && GamePlay.playing(), "the game to start again")) {
                    LOGGER.info("[screenshots] F5 in Focus restarted the game");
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
                if (waitUntil(!GamePlay.playing() && GameObjectRenderer.objects().count() == 0 && GameObjectRenderer.openBuffers() == 0
                        && GameObjectRenderer.openTextures() == 0, "F8 to stop the game and clear its objects")) {
                    LOGGER.info("[screenshots] F8 stopped the game, and its objects, buffers and textures are gone");
                    // Focus stays open after a Stop, so the next F5 goes to the editor too.
                    play(minecraft, GLFW.GLFW_KEY_F5);
                    enter(Phase.STARTING_TO_LEAVE);
                }
            }
            case STARTING_TO_LEAVE -> {
                if (waitUntil(GamePlay.starts() > startsBefore && GamePlay.playing(), "the game to start before leaving")) {
                    // The path that leaving the world or the dimension takes.
                    GamePlay.end();
                    enter(Phase.REMOVING_THE_AUTOLOAD);
                }
            }
            case REMOVING_THE_AUTOLOAD -> {
                if (waitUntil(!projectHasTheGameAutoload(), "the game's autoload to leave project.godot")) {
                    LOGGER.info("[screenshots] Leaving the world stopped the game, and project.godot holds no game autoload");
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
        if (!ENABLED || (pendingShot == null && !pendingPixel)) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (pendingShot != null) {
            Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                    message -> LOGGER.info("[screenshots] {}", message.getString()));
            pendingShot = null;
        }
        if (pendingPixel) {
            try (NativeImage image = Screenshot.takeScreenshot(minecraft.getMainRenderTarget())) {
                centrePixel = image.getPixelRGBA(image.getWidth() / 2, image.getHeight() / 2);
            }
            pendingPixel = false;
        }
    }

    /** Asks for a picture once the phase has settled, and tells when it is saved. */
    private static boolean shotSaved(String name) {
        if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
            pendingShot = name;
        }
        return ticksInPhase > TICKS_BEFORE_THE_SHOT && pendingShot == null;
    }

    /** Asks for the window's centre pixel once the phase has settled, and tells when {@link #centrePixel} holds it. */
    private static boolean pixelRead() {
        if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
            pendingPixel = true;
        }
        return ticksInPhase > TICKS_BEFORE_THE_SHOT && !pendingPixel;
    }

    /** The hue of a pixel in degrees, or -1 for a pixel too grey to have one. */
    private static float hue(int pixel) {
        int red = pixel & 0xFF;
        int green = pixel >> 8 & 0xFF;
        int blue = pixel >> 16 & 0xFF;
        int max = Math.max(red, Math.max(green, blue));
        float range = max - Math.min(red, Math.min(green, blue));
        if (range < max / 2f) {
            return -1;
        }
        float sixths = max == red ? (green - blue) / range : max == green ? 2 + (blue - red) / range : 4 + (red - green) / range;
        return (sixths * 60 + 360) % 360;
    }

    /** Turns the camera to look at {@code target} from the player's eyes. */
    private static void lookAt(Minecraft minecraft, Vec3 target) {
        minecraft.player.lookAt(EntityAnchorArgument.Anchor.EYES, target);
        yaw = minecraft.player.getYRot();
        pitch = minecraft.player.getXRot();
    }

    /** The live object whose origin is within {@code within} of {@code point} on each axis in the game, or -1. */
    private static int objectAt(GameObjects objects, double[] point, double within) {
        return firstObject(objects, id -> Math.abs(objects.transform(id, 9) - point[0]) < within
                && Math.abs(objects.transform(id, 10) - point[1]) < within && Math.abs(objects.transform(id, 11) - point[2]) < within);
    }

    /** Where the textured box is after {@code edits} edits through the debugger. */
    private static double[] lifted(int edits) {
        return new double[] {TEXTURED_BOX[0], TEXTURED_BOX[1] + edits, TEXTURED_BOX[2]};
    }

    /** A body is never drawn, so the hidden object is the one invisible object that is not a body. */
    private static int hiddenObject(GameObjects objects) {
        return firstObject(objects, id -> !objects.visible(id) && objects.body(id) == null);
    }

    /** The first live object that passes {@code test}, or -1. */
    private static int firstObject(GameObjects objects, IntPredicate test) {
        for (int id = 0; id < objects.capacity(); id++) {
            if (objects.live(id) && test.test(id)) {
                return id;
            }
        }
        return -1;
    }

    /** Where in the world the game puts object {@code id}'s origin. */
    private static Vec3 worldOrigin(GameObjects objects, int id) {
        Placement placement = GamePlay.placement();
        if (id < 0 || placement == null) {
            throw failed("The game or the object to look at is gone");
        }
        double[] point = {objects.transform(id, 9), objects.transform(id, 10), objects.transform(id, 11)};
        placement.toWorld(point);
        return new Vec3(point[0], point[1], point[2]);
    }

    /** Where the Owner's feet are in the game. */
    private static double[] ownerFeet(Minecraft minecraft) {
        double[] feet = {minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ()};
        placement().toGame(feet);
        return feet;
    }

    private static boolean near(double[] feet, double[] target) {
        return Math.abs(feet[0] - target[0]) < OWNER_PLACED && Math.abs(feet[1] - target[1]) < OWNER_PLACED
                && Math.abs(feet[2] - target[2]) < OWNER_PLACED;
    }

    /** Sets the Owner's feet at a game point on the integrated server's thread, so the client hears of it as of any teleport. */
    private static void teleport(Minecraft minecraft, double[] feet) {
        double[] point = feet.clone();
        placement().toWorld(point);
        IntegratedServer server = minecraft.getSingleplayerServer();
        UUID owner = minecraft.player.getUUID();
        server.execute(() -> server.getPlayerList().getPlayer(owner).teleportTo(point[0], point[1], point[2]));
    }

    /** Holds or lets go of the forward key the way the keyboard handler does, so the Owner walks as a player's key makes it. */
    private static void holdForward(Minecraft minecraft, boolean held) {
        KeyMapping.set(minecraft.options.keyUp.getKey(), held);
    }

    private static Placement placement() {
        Placement placement = GamePlay.placement();
        if (placement == null) {
            throw failed("The game is gone");
        }
        return placement;
    }

    /** Presses a key into the open Editor Screen, which hands it to Godot. */
    private static void press(Minecraft minecraft, int key) {
        long window = minecraft.getWindow().getWindow();
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
        minecraft.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    /** Presses a Play key, and keeps the count of games so far to tell the new game by. */
    private static void play(Minecraft minecraft, int key) {
        startsBefore = GamePlay.starts();
        press(minecraft, key);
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
        // The world stays from run to run, so the block an earlier run took away comes back.
        hole = minecraft.player.blockPosition().offset(HOLE[0], HOLE[1], HOLE[2]);
        setTheHole(minecraft, Blocks.GRASS_BLOCK.defaultBlockState());
    }

    /** Sets the block under the front ball on the integrated server, on its own thread, so the client hears of it as of a player's change. */
    private static void setTheHole(Minecraft minecraft, BlockState state) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        var dimension = minecraft.level.dimension();
        server.execute(() -> server.getLevel(dimension).setBlockAndUpdate(hole, state));
    }
}
