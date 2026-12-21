package io.github.nimsolated.gdinmc.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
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
 * editor's picture arrives in Focus at the window's size, read back from the Editor Monitor's texture. Then F5 in the editor starts the
 * game (ADR 0006) in two instances, as the test project's Run Instances asks. An F5 during the editor's first scan of the fresh project
 * starts nothing, so the run presses F5 again every 5 seconds until a game starts. It waits for the sample's Origin marker among the
 * bodies of each game. The marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the Editor
 * Monitor's panel where it floated at rest at Play, game 1's 16 blocks east of it.
 *
 * <p>G brings Focus back, which does not pause the games. F8 in Focus stops both games and leaves no body or picture behind, and the
 * game's autoload is gone from the project afterwards. Last, the run asks the editor to quit and checks that the connection ends
 * with a normal close. The checks of milestones 1 to 8, of milestone 9's merged work and of the work merged between them, and the
 * questions to the Bridge's test probe, the pixel reads, the input calls and the picture taking they use, are in the git history of
 * this file and come back when that work changes.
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
            // in the two layers over the floor around the spawn, a stone wall that a failed run left above them, apples, effects
            // and keepInventory.
            "kill @e[type=minecraft:pig]", "kill @e[type=minecraft:item]", "fill ~-24 ~ ~-12 ~24 ~3 ~4 minecraft:air",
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
    /**
     * How long the run waits for game 0's first picture. With CI's software rendering a game's first picture, which compiles its
     * shaders, came 18 seconds after its bodies once and took longer than 20 the next time.
     */
    private static final int TICKS_FOR_THE_FIRST_PICTURE = 1800;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /** The test project's Run Instances, which {@code prepareTestProject} in build.gradle writes. */
    private static final int GAMES = 2;
    /**
     * The scale of the Origin marker at the game's (0, 0, 0) in {@code bridge/sample/main.tscn}, which tells it from the other bodies.
     * The marker is a body with no shape, so the game sends its transform.
     */
    private static final float ORIGIN_SCALE = 0.28f;
    /** {@code -Pgdinmc.occlusion=on} turns Godot's occlusion culling on in the test project, and the run checks it with the wall. */
    private static final boolean OCCLUSION = "on".equals(System.getProperty("gdinmc.testOcclusion"));
    /** The scale of the sample's Culled marker, which rises by 1 while Godot's occlusion culling hides objects behind Minecraft's blocks. */
    private static final float CULLED_SCALE = 0.65f;
    /** The Culled marker stands 2 blocks over the game's origin, and 3 once it has risen. */
    private static final double CULLED_RISEN = 2.5;
    /**
     * How long the run waits for the wall's change to reach Godot's occlusion culling. Godot builds its occluders on a thread, and
     * under CI's software rendering the culling view drew the change 16.6 seconds after the game built the occluder.
     */
    private static final int TICKS_FOR_THE_OCCLUDER = 1800;
    /** The field of view the run starts at: Minecraft's default. */
    private static final int RUN_FOV = 70;
    /** How near the panel's centre the game's origin must be. */
    private static final double ORIGIN_TOLERANCE = 1e-3;
    /** Facing north, the Owner's right is east, where game 1 sits this many blocks from game 0. */
    private static final int GAME_1_EAST = 16;
    /** The middle of the face of the sample's ShadowTarget that its ShadowLamp lights, in game 0's space. */
    private static final double[] SHADOW_TARGET = {4, -0.96, -5.46};
    /** The middle block of a stone wall, 3 by 3 and one block thick, between the ShadowLamp and the ShadowTarget, in game 0's space. */
    private static final double[] SHADOW_WALL = {4, 1.88, -4};
    /** The least red, green and blue added up that counts as the ShadowTarget lit. */
    private static final int LIT = 300;
    /**
     * The most red, green and blue may differ in the white ShadowTarget's pixel, so that something else passing in front of it, such as
     * a dropped item, does not count as the target lit.
     */
    private static final int GREY = 40;
    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_LIT_TARGET, CHECKING_THE_SHADOW,
        CHECKING_THE_LIGHT_AGAIN, FOCUS_TO_STOP, STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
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
    /** A world point whose pixel the next frame reads into {@link #pixel}, or null. */
    private static double[] pixelAt;
    /** The last pixel read, red in the low byte as NativeImage gives it. Black before the first, which counts as unlit. */
    private static int pixel;
    private static int litPixel;
    private static int shadowPixel;
    private static boolean wallGone;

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
            // Every source at 0 keeps the run silent.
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
                    minecraft.options.hideGui = true;
                    enter(Phase.CHECKING_THE_LIT_TARGET);
                }
            }
            case CHECKING_THE_LIT_TARGET -> {
                pixelAt = inGame(SHADOW_TARGET);
                // Game 0's first picture comes in this phase.
                if (waitUntil(grey(pixel) && brightness(pixel) >= LIT && !culledWhereChecked(),
                        "the ShadowLamp to light the ShadowTarget, whose pixel is %s%s".formatted(colour(pixel), culledText()),
                        TICKS_FOR_THE_FIRST_PICTURE)) {
                    litPixel = pixel;
                    runCommands(minecraft, List.of(wall("minecraft:stone")));
                    enter(Phase.CHECKING_THE_SHADOW);
                }
            }
            case CHECKING_THE_SHADOW -> {
                pixelAt = inGame(SHADOW_TARGET);
                if (waitUntil(2 * brightness(pixel) <= brightness(litPixel) && (!OCCLUSION || culled()),
                        "a stone wall's shadow on the ShadowTarget, lit %s, now %s%s".formatted(colour(litPixel), colour(pixel), culledText()),
                        OCCLUSION ? TICKS_FOR_THE_OCCLUDER : TICKS_TO_WAIT_FOR_GODOT)) {
                    shadowPixel = pixel;
                    pendingShot = "casters_wall.png";
                    wallGone = false;
                    enter(Phase.CHECKING_THE_LIGHT_AGAIN);
                }
            }
            case CHECKING_THE_LIGHT_AGAIN -> {
                pixelAt = inGame(SHADOW_TARGET);
                // Once the shadow's picture is taken.
                if (!wallGone && pendingShot == null) {
                    runCommands(minecraft, List.of(wall("minecraft:air")));
                    wallGone = true;
                }
                if (waitUntil(wallGone && grey(pixel) && 4 * brightness(pixel) >= 3 * brightness(litPixel) && !culledWhereChecked(),
                        "the ShadowTarget lit again without the wall, lit %s, now %s%s".formatted(colour(litPixel), colour(pixel),
                                culledText()), OCCLUSION ? TICKS_FOR_THE_OCCLUDER : TICKS_TO_WAIT_FOR_GODOT)) {
                    LOGGER.info("[screenshots] Minecraft's stone wall darkened the game's ShadowTarget from {} to {}, and without it the"
                            + " target is lit again at {}", colour(litPixel), colour(shadowPixel), colour(pixel));
                    if (OCCLUSION) {
                        LOGGER.info("[screenshots] Godot's occlusion culling hid the ShadowTarget behind the wall and drew it again without");
                    }
                    pixelAt = null;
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
                        && !GameViewRenderer.showing(0) && !GameViewRenderer.showing(1), "F8 to stop both games and clear their bodies and pictures")) {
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

    /** The world point at {@code point} in game 0's space, which faces north and so has the world's axes. */
    private static double[] inGame(double[] point) {
        return new double[] {panelCentre[0] + point[0], panelCentre[1] + point[1], panelCentre[2] + point[2]};
    }

    /** A command that fills the stone wall's blocks with {@code block}. */
    private static String wall(String block) {
        double[] middle = inGame(SHADOW_WALL);
        int x = (int) Math.floor(middle[0]);
        int y = (int) Math.floor(middle[1]);
        int z = (int) Math.floor(middle[2]);
        return "fill %d %d %d %d %d %d %s".formatted(x - 1, y, z - 1, x + 1, y, z + 1, block);
    }

    private static int brightness(int abgr) {
        return red(abgr) + green(abgr) + blue(abgr);
    }

    private static boolean grey(int abgr) {
        int most = Math.max(red(abgr), Math.max(green(abgr), blue(abgr)));
        int least = Math.min(red(abgr), Math.min(green(abgr), blue(abgr)));
        return most - least <= GREY;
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

    /** Whether game 0's Culled marker has risen. */
    private static boolean culled() {
        double[] marker = markerPlace(0, CULLED_SCALE);
        double[] origin = markerPlace(0, ORIGIN_SCALE);
        return marker != null && origin != null && marker[1] - origin[1] > CULLED_RISEN;
    }

    /** Whether the run checks occlusion culling and game 0's Culled marker has risen. */
    private static boolean culledWhereChecked() {
        return OCCLUSION && culled();
    }

    /** What a failed wait says of the Culled marker, on a run that checks it. */
    private static String culledText() {
        return OCCLUSION ? ", and the Culled marker is " + (culled() ? "up" : "down") : "";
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
