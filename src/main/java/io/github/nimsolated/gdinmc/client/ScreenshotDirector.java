package io.github.nimsolated.gdinmc.client;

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
import java.util.UUID;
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
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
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
 * <p>Both games then change Minecraft through the server. Each sets midnight and reads it back, and each sets a gold block at the same
 * point of its own space, which lands 16 blocks apart in the world and must show in the client's world. Both move the run's pig beside
 * the Owner, make it glow, name it and set its health to 3, and put 5 golden apples in the Owner's hotbar slot 8 and night vision on
 * them. At noon again the run takes {@code write_block.png}.
 *
 * <p>Then G brings Focus back, F8 in it stops both games and leaves no body or picture behind, and the game's autoload is gone from
 * the project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The resting
 * check stays until #164's drop check takes it over. The checks of milestones 1 to 6 and of the work merged between them, and the questions to the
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
            "gamerule doMobSpawning false", "time set noon", "weather clear",
            // The two layers over the floor around the spawn clear of earlier runs' gold and emerald, and the one pig the games
            // change, which stays put.
            "kill @e[type=minecraft:pig]", "kill @e[type=minecraft:item]", "fill ~-24 ~ ~-12 ~24 ~1 ~4 minecraft:air",
            "effect clear @a", "item replace entity @a hotbar.8 with minecraft:air", "gamerule keepInventory false",
            "summon minecraft:pig ~3 ~ ~-8 {UUID:[I;1,2,3,4],NoAI:1b,NoGravity:1b,Invulnerable:1b,Silent:1b}");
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
    /** The scale of the sample's WroteTime marker, which rises by 1 once its game set midnight and read it back. */
    private static final float WROTE_TIME_SCALE = 0.55f;
    /** The height of the sample's MinecraftProbe, where its markers stand before they rise. */
    private static final double PROBE_Y = 2;
    private static final long MIDNIGHT = 18000;
    private static final long NOON = 6000;
    /** The scale of the sample's WroteBlock marker, which rises by 1 once its game set its gold block and read it back. */
    private static final float WROTE_BLOCK_SCALE = 0.56f;
    /** The scale of the sample's Commanded marker, which rises by 1 once its game's commands ran as they should. */
    private static final float COMMANDED_SCALE = 0.57f;
    /**
     * The scale of the sample's Valued marker, which rises by 1 once its game read the Owner's health, set the field of view and
     * turned advanced tooltips on, all through object paths.
     */
    private static final float VALUED_SCALE = 0.58f;
    /** The scale of the sample's ServerValue marker, which rises by 1 once its game turned keepInventory on through a server path. */
    private static final float SERVER_VALUE_SCALE = 0.59f;
    /** The sample's VALUES_FOV, the field of view both games set. */
    private static final int VALUES_FOV = 42;
    /** The field of view the run puts back once the check saw the games' VALUES_FOV: Minecraft's default. */
    private static final int RUN_FOV = 70;
    /** Where the sample's EMERALD_COMMAND sets its block from the Owner's feet. */
    private static final BlockPos EMERALD_FROM_OWNER = new BlockPos(-3, 1, -4);
    /** The sample's GOLD_SPOT: x and z in the game's space of the gold block each game sets, level with the Owner's feet. */
    private static final double[] GOLD_SPOT = {-3.5, -2.5};
    /** The pig the setup summons, as the sample's PIG_UUID, and where the sample moves it from the Owner's feet, and its name. */
    private static final UUID PIG_UUID = new UUID(0x0000000100000002L, 0x0000000300000004L);
    private static final Vec3 PIG_FROM_OWNER = new Vec3(3, 0, -4);
    private static final String PIG_NAME = "Named by the game";
    private static final double PIG_TOLERANCE = 0.05;
    /** The sample's PIG_HEALTH and APPLES. */
    private static final float PIG_HEALTH = 3;
    private static final int APPLES = 5;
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
        STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_BODIES_REST,
        CHECKING_THE_WRITE, SHOOTING_THE_WRITE, FOCUS_TO_STOP,
        STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    /** The F5 presses that started the games, and whether project.godot held the game autoload when the run last looked. */
    private static int presses;
    private static boolean autoloadSeen;
    private static String pendingShot;
    private static boolean writeShot;
    /** Why the run fails, kept while it takes the picture of the failure. */
    private static String failure;
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    /** The centre of the Editor Monitor's panel where it floated at rest at Play. */
    private static double[] panelCentre;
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
            // A run that failed before it put them back left the games' values in its options file.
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
                    GameBlocks.firstBlocksHeldTicks = FIRST_BLOCKS_HELD_TICKS;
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
                    enter(Phase.CHECKING_THE_WRITE);
                }
            }
            case CHECKING_THE_WRITE -> {
                long time = minecraft.level.getDayTime() % 24000;
                boolean wrote = time == MIDNIGHT && rose(0, WROTE_TIME_SCALE) && rose(1, WROTE_TIME_SCALE) && rose(0, WROTE_BLOCK_SCALE)
                        && rose(1, WROTE_BLOCK_SCALE) && goldAt(minecraft, 0) && goldAt(minecraft, 1) && pigWritten(minecraft)
                        && ownerWritten(minecraft) && rose(0, COMMANDED_SCALE) && rose(1, COMMANDED_SCALE) && emeraldSet(minecraft)
                        && rose(0, VALUED_SCALE) && rose(1, VALUED_SCALE) && valuesSet(minecraft) && rose(0, SERVER_VALUE_SCALE)
                        && rose(1, SERVER_VALUE_SCALE) && keepsInventory(minecraft);
                if (waitUntil(wrote, ("both games to set midnight, their gold blocks and the pig through the server, with the client's time"
                        + " at %d, WroteTime at %s and %s, WroteBlock at %s and %s, gold at %b and %b, the pig %s, the Owner %s, Commanded at"
                        + " %s and %s, the emerald block at %b, Valued at %s and %s, the field of view at %d, advanced tooltips at %b,"
                        + " ServerValue at %s and %s, and keepInventory at %b")
                        .formatted(time, height(0, WROTE_TIME_SCALE), height(1, WROTE_TIME_SCALE), height(0, WROTE_BLOCK_SCALE),
                        height(1, WROTE_BLOCK_SCALE), goldAt(minecraft, 0), goldAt(minecraft, 1), pigState(minecraft), ownerState(minecraft),
                        height(0, COMMANDED_SCALE), height(1, COMMANDED_SCALE), emeraldSet(minecraft), height(0, VALUED_SCALE),
                        height(1, VALUED_SCALE), minecraft.options.fov().get(), minecraft.options.advancedItemTooltips,
                        height(0, SERVER_VALUE_SCALE), height(1, SERVER_VALUE_SCALE), keepsInventory(minecraft)))) {
                    LOGGER.info("[screenshots] Both games set midnight and a gold block each through the server and read them back,"
                            + " moved, lit, named and hurt the pig, gave the Owner apples and night vision, ran commands: the time came"
                            + " back as a result, the emerald block was set, and a bad command failed with text, and through object paths"
                            + " read the Owner's health, set the field of view and turned advanced tooltips on, and through the"
                            + " server turned keepInventory on");
                    runCommands(minecraft, List.of("time set noon", "gamerule keepInventory false"));
                    minecraft.options.fov().set(RUN_FOV);
                    minecraft.options.advancedItemTooltips = false;
                    enter(Phase.SHOOTING_THE_WRITE);
                }
            }
            case SHOOTING_THE_WRITE -> {
                long time = minecraft.level.getDayTime() % 24000;
                if (writeShot && pendingShot == null) {
                    // Play ended Focus, so G brings it back for F8.
                    KeyMapping.click(KeyMappings.OPEN_EDITOR.getKey());
                    enter(Phase.FOCUS_TO_STOP);
                } else if (!writeShot && waitUntil(time == NOON, "noon for the picture of the writes, with the client's time at %d"
                        .formatted(time))) {
                    pendingShot = "write_block.png";
                    writeShot = true;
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
        if (!ENABLED || pendingShot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                message -> LOGGER.info("[screenshots] {}", message.getString()));
        pendingShot = null;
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

    /** Whether the sample's marker with {@code scale} rose in the game in {@code slot}. */
    private static boolean rose(int slot, float scale) {
        double[] place = markerPlace(slot, scale);
        return place != null && place[1] - PROBE_Y > 0.5;
    }

    /** How high the sample's marker with {@code scale} stands over the probe in the game in {@code slot}, or "none" without it. */
    private static String height(int slot, float scale) {
        double[] place = markerPlace(slot, scale);
        return place == null ? "none" : "%.2f".formatted(place[1] - PROBE_Y);
    }

    /** Whether the client's world has gold where the game in {@code slot} set it: GOLD_SPOT through its placement, at the Owner's feet. */
    private static boolean goldAt(Minecraft minecraft, int slot) {
        double[] spot = {GOLD_SPOT[0], 0, GOLD_SPOT[1]};
        GamePlay.placement(slot).toWorld(spot);
        return minecraft.level.getBlockState(BlockPos.containing(spot[0], minecraft.player.getY() + 0.5, spot[2])).is(Blocks.GOLD_BLOCK);
    }

    /** Whether the integrated server keeps inventories, as the sample's games set through a server path. */
    private static boolean keepsInventory(Minecraft minecraft) {
        IntegratedServer server = minecraft.getSingleplayerServer();
        return server != null && server.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
    }

    /** Whether the client's options hold what the sample's games set through object paths. */
    private static boolean valuesSet(Minecraft minecraft) {
        return minecraft.options.fov().get() == VALUES_FOV && minecraft.options.advancedItemTooltips;
    }

    /** Whether the client's world has the emerald block the sample's command set from the Owner's feet. */
    private static boolean emeraldSet(Minecraft minecraft) {
        return minecraft.level.getBlockState(minecraft.player.blockPosition().offset(EMERALD_FROM_OWNER)).is(Blocks.EMERALD_BLOCK);
    }

    /** The run's pig in the client's world, or null. */
    private static Entity runPig(Minecraft minecraft) {
        for (Entity entity : minecraft.level.entitiesForRendering()) {
            if (entity.getUUID().equals(PIG_UUID)) {
                return entity;
            }
        }
        return null;
    }

    /** Whether the run's pig glows, has the sample's name and stands PIG_FROM_OWNER from the Owner's feet, as the games set it. */
    private static boolean pigWritten(Minecraft minecraft) {
        Entity pig = runPig(minecraft);
        return pig instanceof LivingEntity living && living.isCurrentlyGlowing() && pig.getCustomName() != null
                && PIG_NAME.equals(pig.getCustomName().getString()) && living.getHealth() == PIG_HEALTH
                && pig.position().distanceTo(minecraft.player.position().add(PIG_FROM_OWNER)) < PIG_TOLERANCE;
    }

    /** Whether the Owner holds APPLES golden apples in hotbar slot 8 and has night vision, as the games set them. */
    private static boolean ownerWritten(Minecraft minecraft) {
        ItemStack apples = minecraft.player.getInventory().getItem(8);
        return apples.is(Items.GOLDEN_APPLE) && apples.getCount() == APPLES && minecraft.player.hasEffect(MobEffects.NIGHT_VISION);
    }

    private static String ownerState(Minecraft minecraft) {
        return "with %s in slot 8 and night vision %b".formatted(minecraft.player.getInventory().getItem(8),
                minecraft.player.hasEffect(MobEffects.NIGHT_VISION));
    }

    private static String pigState(Minecraft minecraft) {
        Entity pig = runPig(minecraft);
        return pig == null ? "missing" : "glowing %b, named %s, with %s health, %s from the Owner".formatted(pig.isCurrentlyGlowing(),
                pig.getCustomName() == null ? "nothing" : "\"" + pig.getCustomName().getString() + "\"",
                pig instanceof LivingEntity living ? living.getHealth() : "no", pig.position().subtract(minecraft.player.position()));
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
        // The world keeps the last run's pig, and kill would leave it dying for 20 ticks with the UUID the summon needs.
        IntegratedServer host = minecraft.getSingleplayerServer();
        if (host != null) {
            host.execute(() -> {
                Entity lastPig = host.overworld().getEntity(PIG_UUID);
                if (lastPig != null) {
                    lastPig.discard();
                }
            });
        }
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
