package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.GameMessages.Sprite;
import io.github.nimsolated.gdinmc.game.GameObjects;
import io.github.nimsolated.gdinmc.game.Placement;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
 * Gradle task). It opens a flat test world by itself, opens a real Godot editor in the Editor Screen, runs the checks of the work in
 * progress and closes the game, so a change is checked by what the real client does and by its pictures instead of by hand.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture fills the window. Then come the checks of the game link (ADR 0006): with the Editor Monitor out, F5 in the editor starts
 * a game that closes the screen and hides the monitor. The sample's 34 Game Objects arrive, bodies and one hidden box among them, with
 * meshes, a CSG shape, a MultiMesh, a GridMap's two cells and two sprites. Once the Slider is at rest and the AnimatedSprite3D shows
 * its second frame, the run takes their pictures from four views, finds the Spinner's blue at its centre and no magenta where the hidden box is.
 * It finds the opaque box through the half-transparent one, the sprite's yellow centre, the world through the sprite's transparent
 * corner, and the box with a ShaderMaterial white. Minecraft's pause holds the Spinner still, and it turns again after. F5 in Focus
 * restarts the game, F8 stops it and leaves no object, buffer or texture behind, leaving the world stops it, and the game's
 * autoload is gone from the project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal
 * close. The checks of milestone 1, and the questions to the Bridge's test probe, the input calls and the picture taking they
 * use, are in the git history of this file and come back with the next check: the project picker and Bridge prompt pictures, the picture's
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
    private static final int TICKS_TO_HOLD_STILL = 20;
    /** Where {@code bridge/sample/main.tscn} puts the Slider when it comes to rest and the Spinner, in the game's units. */
    private static final double[] SLIDER_REST = {1.5, 0.5, -5};
    private static final double[] SPINNER = {0, 1.5, -5};
    /** Every object main.tscn sends, bodies too: the CSG root and the GridMap send a body each beside what they draw. */
    private static final int SAMPLE_OBJECTS = 34;
    /** The rest of the sample's objects the run looks at, each where main.tscn puts it, in the game's units. */
    private static final double[] SEE_THROUGH_BOX = {4.5, 0.5, -8};
    private static final double[] SPRITE = {-2, 3, -9};
    /** Inside the sprite's quad, near its top left corner, where its round texture has faded out. */
    private static final double[] SPRITE_CORNER = {-2.4, 3.4, -9};
    private static final double[] ANIMATED_SPRITE = {-5.5, 2.5, -9};
    /** Lifted, so the tilted box in front of the player does not hide it. */
    private static final double[] SHADER_BOX = {7, 2.5, -9};

    private record View(String shot, CameraType camera, float pitch) {
    }

    private static final List<View> OBJECT_VIEWS = List.of(new View("01_kinds_first_person.png", CameraType.FIRST_PERSON, 0f),
            new View("02_kinds_third_person_front.png", CameraType.THIRD_PERSON_FRONT, 0f),
            new View("03_kinds_third_person_back.png", CameraType.THIRD_PERSON_BACK, 0f),
            // Tilted, not straight down: straight down, the objects five blocks ahead would be out of the picture.
            new View("04_kinds_from_above.png", CameraType.THIRD_PERSON_BACK, 45f));

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAME, GAME_STARTED, WAITING_FOR_THE_OBJECTS, TAKING_THE_OBJECT_PICTURES, LOOKING_AT_THE_SPHERE,
        LOOKING_AT_THE_HIDDEN_BOX, LOOKING_THROUGH_THE_SEE_THROUGH_BOX, LOOKING_AT_THE_SPRITE, LOOKING_AT_THE_SPRITE_CORNER,
        LOOKING_AT_THE_SHADER_BOX, PAUSING, RESUMING, FOCUS_TO_RESTART, RESTARTING, FOCUS_TO_STOP, STOPPING, STARTING_TO_LEAVE,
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
    private static long heldChanges;
    private static int ticksHeld;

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
                    // Out before the Play, so the check sees the game hide it.
                    EditorMonitor.show(minecraft);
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
                enter(Phase.WAITING_FOR_THE_OBJECTS);
            }
            case WAITING_FOR_THE_OBJECTS -> {
                GameObjects objects = GameObjectRenderer.objects();
                if (waitUntil(objects.count() == SAMPLE_OBJECTS && objectAt(objects, SLIDER_REST) >= 0 && onItsSecondFrame(objects),
                        "the sample's objects, the Slider at rest and the AnimatedSprite3D on its second frame")) {
                    hiddenBox = hiddenObject(objects);
                    if (hiddenBox < 0) {
                        throw failed("None of the sample's objects is hidden");
                    }
                    view = 0;
                    enter(Phase.TAKING_THE_OBJECT_PICTURES);
                }
            }
            case TAKING_THE_OBJECT_PICTURES -> {
                camera = OBJECT_VIEWS.get(view).camera();
                pitch = OBJECT_VIEWS.get(view).pitch();
                if (!shotSaved(OBJECT_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < OBJECT_VIEWS.size()) {
                    enter(Phase.TAKING_THE_OBJECT_PICTURES);
                    return;
                }
                if (GameObjectRenderer.openBuffers() == 0 || GameObjectRenderer.openTextures() == 0) {
                    throw failed("The renderer holds no buffer or no texture for the sample's objects");
                }
                // The crosshair inverts the centre pixel, and the hand covers the view's corner.
                minecraft.options.hideGui = true;
                camera = CameraType.FIRST_PERSON;
                lookAt(minecraft, worldOrigin(GameObjectRenderer.objects(), objectAt(GameObjectRenderer.objects(), SPINNER)));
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
                    lookAt(minecraft, worldPoint(SEE_THROUGH_BOX));
                    enter(Phase.LOOKING_THROUGH_THE_SEE_THROUGH_BOX);
                }
            }
            case LOOKING_THROUGH_THE_SEE_THROUGH_BOX -> {
                if (pixelRead()) {
                    // Half red over the green box behind: 60, yellow. All red or all green would be 0 or 120.
                    float hue = hue(centrePixel);
                    if (hue < 30 || hue > 90) {
                        throw failed("The green box should show through the half-transparent red one, a mix of hue 60, but the centre is "
                                + "%08x, hue %.0f".formatted(centrePixel, hue));
                    }
                    lookAt(minecraft, worldPoint(SPRITE));
                    enter(Phase.LOOKING_AT_THE_SPRITE);
                }
            }
            case LOOKING_AT_THE_SPRITE -> {
                if (pixelRead()) {
                    float hue = hue(centrePixel);
                    if (hue < 40 || hue > 80) {
                        throw failed("The sprite's centre should be its yellow, hue 60, but it is %08x, hue %.0f".formatted(centrePixel, hue));
                    }
                    lookAt(minecraft, worldPoint(SPRITE_CORNER));
                    enter(Phase.LOOKING_AT_THE_SPRITE_CORNER);
                }
            }
            case LOOKING_AT_THE_SPRITE_CORNER -> {
                if (pixelRead()) {
                    // The sky is bluer than it is red; the faded corner's colour is red.
                    if ((centrePixel >> 16 & 0xFF) <= (centrePixel & 0xFF)) {
                        throw failed("The sprite's transparent corner should show the sky, but it is %08x".formatted(centrePixel));
                    }
                    lookAt(minecraft, worldPoint(SHADER_BOX));
                    enter(Phase.LOOKING_AT_THE_SHADER_BOX);
                }
            }
            case LOOKING_AT_THE_SHADER_BOX -> {
                if (pixelRead()) {
                    int red = centrePixel & 0xFF;
                    int green = centrePixel >> 8 & 0xFF;
                    int blue = centrePixel >> 16 & 0xFF;
                    int least = Math.min(red, Math.min(green, blue));
                    // Lit white is a light grey; the shader's own colour, which the mod does not run, is green.
                    if (least < 100 || Math.max(red, Math.max(green, blue)) - least > 40) {
                        throw failed("The box with a ShaderMaterial should be white, but it is %08x".formatted(centrePixel));
                    }
                    LOGGER.info("[screenshots] The green box shows through the red one, the sprite's corner is see-through and the shader "
                            + "box is white");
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
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.FOCUS_TO_RESTART);
                }
            }
            case FOCUS_TO_RESTART -> {
                if (waitUntil(minecraft.screen instanceof MonitorFocusScreen, "Focus during the game")) {
                    if (!EditorMonitor.inWorld(minecraft)) {
                        throw failed("Focus opened, but the monitor the game hid is still hidden");
                    }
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

    /** The live object whose origin is at {@code point} in the game, or -1. */
    private static int objectAt(GameObjects objects, double[] point) {
        return firstObject(objects, id -> Math.abs(objects.transform(id, 9) - point[0]) < 1e-4
                && Math.abs(objects.transform(id, 10) - point[1]) < 1e-4 && Math.abs(objects.transform(id, 11) - point[2]) < 1e-4);
    }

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
        if (id < 0) {
            throw failed("The object to look at is gone");
        }
        return worldPoint(new double[] {objects.transform(id, 9), objects.transform(id, 10), objects.transform(id, 11)});
    }

    /** Where in the world the game puts its point {@code gamePoint}. */
    private static Vec3 worldPoint(double[] gamePoint) {
        Placement placement = GamePlay.placement();
        if (placement == null) {
            throw failed("The game is gone");
        }
        double[] point = gamePoint.clone();
        placement.toWorld(point);
        return new Vec3(point[0], point[1], point[2]);
    }

    /** Whether the AnimatedSprite3D shows its second frame: the 64 pixel one, one block wide at the sample's pixel size. */
    private static boolean onItsSecondFrame(GameObjects objects) {
        int id = objectAt(objects, ANIMATED_SPRITE);
        Sprite sprite = id >= 0 ? objects.sprite(id) : null;
        return sprite != null && Math.abs(sprite.rect()[2] - 1f) < 1e-4f;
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
    }
}
