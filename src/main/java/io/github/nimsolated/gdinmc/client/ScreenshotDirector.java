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
 * editor's picture fills the window. Then, with the Editor Monitor out, F5 in the editor starts a game (ADR 0006) and the run waits for
 * the sample's 45 Game Objects. It watches the Spinner turn for five seconds. Each drawn turn must be close to its newest transform,
 * and once three gaps between its transforms have had two or more frames drawn in them, the frames of at least one gap must differ.
 * It logs how often it could tell, since a slow machine draws too few frames, and takes pictures of the turning sample from four
 * views. F8 in Focus stops the game and leaves no object, buffer or texture behind, and the game's autoload is gone from the project
 * afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The
 * checks of milestones 1 to 4 and of the work merged between them, and the questions to the Bridge's test probe, the input calls and the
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
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    private static final int TICKS_FOR_THE_FIRST_SCAN = 60;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /** Every object main.tscn sends, bodies too: the CSG root and the GridMap send a body each beside what they draw. */
    private static final int SAMPLE_OBJECTS = 45;
    /** Where {@code bridge/sample/main.tscn} puts the Spinner, in the game's units. It turns in place, so its origin finds it. */
    private static final double[] SPINNER = {0, 1.5, -5};
    private static final int TICKS_TO_WATCH_THE_SPINNER = 100;
    private record View(String shot, CameraType camera, float pitch) {
    }

    /** The four views every new kind of picture is taken from, named after its {@code topic}. */
    private static List<View> views(String topic) {
        return List.of(new View("01_" + topic + "_first_person.png", CameraType.FIRST_PERSON, 0f),
                new View("02_" + topic + "_third_person_front.png", CameraType.THIRD_PERSON_FRONT, 0f),
                new View("03_" + topic + "_third_person_back.png", CameraType.THIRD_PERSON_BACK, 0f),
                // Tilted, not straight down: straight down, the objects five blocks ahead would be out of the picture.
                new View("04_" + topic + "_from_above.png", CameraType.THIRD_PERSON_BACK, 45f));
    }

    private static final List<View> SMOOTH_VIEWS = views("smooth");

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAME, WAITING_FOR_THE_OBJECTS, WATCHING_THE_SPINNER, TAKING_THE_SMOOTH_PICTURES,
        FOCUS_TO_STOP, STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, DONE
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
    private static @Nullable SpinnerWatch spinnerWatch;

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
                    enter(Phase.WAITING_FOR_THE_OBJECTS);
                }
            }
            case WAITING_FOR_THE_OBJECTS -> {
                GameObjects objects = GameObjectRenderer.objects();
                if (waitUntil(objects.count() == SAMPLE_OBJECTS, "the sample's objects")) {
                    int spinner = objectAt(objects, SPINNER);
                    if (spinner < 0) {
                        throw failed("No object is where main.tscn puts the Spinner");
                    }
                    spinnerWatch = new SpinnerWatch(spinner);
                    enter(Phase.WATCHING_THE_SPINNER);
                }
            }
            case WATCHING_THE_SPINNER -> {
                if (ticksInPhase >= TICKS_TO_WATCH_THE_SPINNER) {
                    SpinnerWatch watch = spinnerWatch;
                    spinnerWatch = null;
                    LOGGER.info("[screenshots] The Spinner's transform came {} times. {} gaps between two had 2 or more frames drawn soon "
                            + "after a blended one, and in {} of them the frames drew different turns", watch.arrivals, watch.judged,
                            watch.differ);
                    if (watch.judged >= 3 && watch.differ == 0) {
                        throw failed("The Spinner is drawn in steps: in none of %d gaps with 2 or more frames did its turn change"
                                .formatted(watch.judged));
                    }
                    view = 0;
                    enter(Phase.TAKING_THE_SMOOTH_PICTURES);
                }
            }
            case TAKING_THE_SMOOTH_PICTURES -> {
                camera = SMOOTH_VIEWS.get(view).camera();
                pitch = SMOOTH_VIEWS.get(view).pitch();
                if (!shotSaved(SMOOTH_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < SMOOTH_VIEWS.size()) {
                    enter(Phase.TAKING_THE_SMOOTH_PICTURES);
                    return;
                }
                camera = CameraType.FIRST_PERSON;
                pitch = 0;
                KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                enter(Phase.FOCUS_TO_STOP);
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
        if (ENABLED && spinnerWatch != null) {
            spinnerWatch.drawn(GameObjectRenderer.objects());
        }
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

    /** What the run sees of the Spinner's drawn turns, frame by frame, between the arrivals of its transforms. */
    private static final class SpinnerWatch {

        /**
         * The longest gap between two arrivals, as the run sees them up to a frame late, after which it judges the next gap. The store
         * jumps instead of blending after 100 ms, and a gap seen as this long, in a gap whose frames came this close too, was shorter.
         */
        private static final long BLENDED_GAP_NANOS = 50_000_000L;
        /** How far a float of the drawn turn may lag the newest transform; a blend gone wrong is far off, a turned axis by 2. */
        private static final float MOST_LAG = 0.25f;

        private final int id;
        private final float[] target = new float[12];
        private final float[] firstDrawn = new float[12];
        private final float[] drawn = new float[12];
        /** The Spinner is no billboard, so its placement never reads the camera. */
        private final float[] noCamera = new float[9];
        private long arrivedAt;
        private long gapBefore = Long.MAX_VALUE;
        private int frames;
        private boolean framesDiffer;
        int arrivals;
        /** The gaps with two or more frames drawn in them, soon after a blended arrival, and those whose frames drew different turns. */
        int judged;
        int differ;

        SpinnerWatch(int id) {
            this.id = id;
        }

        /** Takes the frame just drawn. A new transform came before it when the newest one changed: the Spinner turns every time. */
        void drawn(GameObjects objects) {
            if (!objects.live(id)) {
                throw failed("The Spinner is gone");
            }
            long now = System.nanoTime();
            boolean arrived = false;
            for (int i = 0; i < 12; i++) {
                arrived |= objects.transform(id, i) != target[i];
                target[i] = objects.transform(id, i);
            }
            if (arrived) {
                if (frames >= 2 && gapBefore <= BLENDED_GAP_NANOS && now - arrivedAt <= BLENDED_GAP_NANOS) {
                    judged++;
                    differ += framesDiffer ? 1 : 0;
                }
                gapBefore = now - arrivedAt;
                arrivedAt = now;
                arrivals++;
                frames = 0;
                framesDiffer = false;
            }
            objects.placement(id, noCamera, drawn);
            for (int i = 0; i < 12; i++) {
                if (Math.abs(drawn[i] - target[i]) > MOST_LAG) {
                    throw failed("The Spinner is drawn at %s, far from its newest transform %s".formatted(Arrays.toString(drawn),
                            Arrays.toString(target)));
                }
            }
            if (frames == 0) {
                System.arraycopy(drawn, 0, firstDrawn, 0, 12);
            } else {
                framesDiffer |= !Arrays.equals(drawn, firstDrawn);
            }
            frames++;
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
