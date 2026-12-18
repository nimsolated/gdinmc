package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GodotProjects;
import io.github.nimsolated.gdinmc.editor.ProjectGodotFile;
import io.github.nimsolated.gdinmc.game.GameObjects;
import io.github.nimsolated.gdinmc.monitor.MonitorPanel;
import io.github.nimsolated.gdinmc.protocol.Messages.FrameSize;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.function.IntPredicate;
import java.util.function.Supplier;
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
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.ChunkPos;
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
 * <p>A check that waits in vain takes a picture named after its phase, such as {@code failed_summoning_the_item.png}, before it fails
 * the run, and the entity bodies and stairs checks also say what each game shows instead.
 *
 * <p>It holds only the checks of the work in progress, so a run stays short. The run gives the test Godot ({@code gdinmc.testGodot}) a
 * project list with the sample project ({@code gdinmc.testProject}), presses the open key, adds the Bridge when asked and waits until the
 * editor's picture arrives in Focus at the window's size. Then F5 in the editor starts the game (ADR 0006) in two instances,
 * as the test project's Run Instances asks. An F5 during the editor's first scan of the fresh project starts nothing, so the run
 * presses F5 again every 5 seconds until a game starts. It waits for the sample's 75 Game Objects in each game. In each game the sample's
 * Origin marker, at the game's (0, 0, 0), must stand within a thousandth of a block of the centre of the Editor Monitor's panel where
 * it floated at rest at Play, game 1's 16 blocks east of it. In each game the sample's InMinecraft marker must rise by 1, which it
 * does once {@code Minecraft.is_in_minecraft()} is true, so the Minecraft classes (ADR 0007) resolve in the fresh project the run
 * just put the Bridge into. The run takes a picture of both games.
 *
 * <p>Then the world's values, read by the sample's MinecraftProbe in both games. Its ReadyDimension marker must show that the probe's
 * {@code _ready} already read the overworld, so the game waited for Minecraft's first values. Its Time marker follows
 * {@code time set 13000} and {@code time set noon}, and its Rain marker {@code weather rain} and {@code weather clear}. Its Biome and
 * Light markers must show plains and sky light 15. Its Block marker reads oak stairs in the block that one point of the game's space
 * falls in: the run sets them facing west, then east, in that block in game 0's placement, where game 1's marker must not see them,
 * then in the block of that point in game 1's placement, where game 1's must. That block is 16 blocks east, or 17 when the point lies
 * on a block's face and rounding takes it across. The run takes four pictures and removes the stairs.
 *
 * <p>Then the entities' handles, in both games. The run starts by killing every entity but players, should a failed run have left one.
 * The game's y = 0 is at the Owner's eyes, so the run summons each entity on the Owner's floor, at the centre of the block under its
 * spot in game 0's space. The probe's Owner marker must float 3 blocks above the Owner, through each game's placement. The run summons
 * a pig with no AI and a fixed uuid: the Pig marker must float 3 above it and the Entered marker rise by 1. The run teleports the pig 2
 * blocks east, the Pig marker follows, and the log tells in how many frames game 0's marker stood in between. Killing the pig raises
 * the Died and Exited markers by 1, and summoning one with the same uuid again raises SameHandle by 1, as the game gets the pig's old
 * handle back. The run takes four pictures.
 *
 * <p>Then the entities' bodies. The run summons a dropped item that never despawns and cannot be picked up. In each game the probe
 * holds one ball over the pig and one over the item, and drops each once its entity has a body: the pig's is solid, so its ball
 * comes to rest on the pig's box, and the item's is detected only, so its ball falls through to the floor. A ray that meets areas
 * leads through {@code Minecraft.get_entity_from} to the item's handle and raises RayItem by 1, and a ray onto the Owner leads to
 * the Owner's handle and raises RayOwner by 1. Each game still holds the sample's Game Objects and no more, as the bodies are the
 * Bridge's own nodes. The run takes four pictures, kills every entity but players again and waits for SameHandle and RayItem to
 * fall.
 *
 * <p>Then the items, in both games. The run starts by emptying the Owner's main hand and hotbar slot 4, should a failed run have
 * filled them. It puts a diamond sword with sharpness 3 in the Owner's main hand: the Held marker must rise by 1 only when the game
 * reads the sword's id, the enchantment's level and the sword's attack damage modifier, and the Mode marker must read creative. It
 * puts 7 stone in hotbar slot 4, and the Slot marker must read 7. It drops 3 apples and summons a pig with 5 health, and the Dropped
 * and Health markers must read 3 on a dropped item's stack and 5. The run takes a picture.
 *
 * <p>Then the server's values, which the integrated server sends as a dedicated one would. In each game the ServerValues marker
 * must rise by 1 for {@code Minecraft.has_server_values()}, and the Attribute marker by 1 for the hurt pig's follow range, which
 * Minecraft sends no client. The run gives the hurt pig slowness III for 30 seconds, and the Effect marker must rise by 1 for level 3
 * with 500 to 600 ticks left. The run takes a picture.
 *
 * <p>Then the server's saved data. When the hurt pig came, the probe in each game asked for its saved data, and then 50 times in
 * one frame, past the Owner's limit of 8 at once that both games share, until a burst got both data and nulls. The Saved marker
 * must rise by 1 in each game for a Dictionary whose {@code Health} is a float and whose {@code UUID} is 4 ints, and the SavedBurst
 * marker by 1 once all 50 awaits of a burst ended, at least one with data and at least one with null. The run takes a picture,
 * then kills every entity but players, empties both slots again and waits for the markers to fall.
 *
 * <p>Then the render distance. The run sets it to 12, takes the Owner 128 blocks south, 8 chunks from the games, and waits until
 * the client holds every chunk the server sends there, the games' included, so no chunk loads later. It kills the Owner, because
 * the server sends a dead player no packets that unload chunks, and sets the render distance to 2. The client then keeps only the 5
 * chunks round the Owner and drops the games' chunks with no unload event. Blocks in unloaded chunks are air, so in each game an
 * object that rested on the floor must fall more than 3 blocks below the lowest object at the shrink. The run respawns the Owner,
 * sets the render distance back, brings the Owner home and takes a picture.
 *
 * <p>Then F8 in Focus stops both games and leaves no object, buffer or texture behind, and the game's autoload is gone from the
 * project afterwards. Last, the run asks the editor to quit and checks that the connection ends with a normal close. The checks of
 * milestones 1 to 4 and of the work merged between them, and the questions to the Bridge's test probe, the input calls and the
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
            "gamerule doMobSpawning false", "gamerule doMobLoot false", "time set noon", "weather clear", "kill @e[type=!player]",
            "item replace entity @p weapon.mainhand with minecraft:air", "item replace entity @p hotbar.4 with minecraft:air");
    private static final int TICKS_TO_WAIT_FOR_GODOT = 400;
    /** What a failed check that names nothing more says about what it found. */
    private static final Supplier<String> NOTHING_MORE = () -> "";
    private static final int TICKS_BEFORE_THE_SHOT = 20;
    private static final int TICKS_FOR_THE_FIRST_SCAN = 60;
    /** How long the run waits for a game after F5 before it presses F5 again. A game connects about 1.5 seconds after F5 on CI. */
    private static final int TICKS_BEFORE_PLAYING_AGAIN = 100;
    /** Facing north, the Placement turns the game by none of its quarter turns, so the game's axes are the world's. */
    private static final float START_YAW = 180f;
    /** Every object main.tscn sends, bodies too: the CSG root and the GridMap send a body each beside what they draw. */
    private static final int SAMPLE_OBJECTS = 75;
    /** The test project's Run Instances, which {@code prepareTestProject} in build.gradle writes. */
    private static final int GAMES = 2;
    /** The scale of the Origin marker at the game's (0, 0, 0) in {@code bridge/sample/main.tscn}, which tells it from the others. */
    private static final float ORIGIN_SCALE = 0.28f;
    /** How near the panel's centre the game's origin must be. */
    private static final double ORIGIN_TOLERANCE = 1e-3;
    /** The MinecraftProbe's markers' scales in {@code bridge/sample/main.tscn}, which tell each from every other object. */
    private static final float IN_MINECRAFT_SCALE = 0.3f;
    private static final float READY_DIMENSION_SCALE = 0.31f;
    private static final float TIME_SCALE = 0.32f;
    private static final float RAIN_SCALE = 0.33f;
    private static final float BLOCK_SCALE = 0.34f;
    private static final float BIOME_SCALE = 0.35f;
    private static final float LIGHT_SCALE = 0.36f;
    private static final float OWNER_SCALE = 0.37f;
    private static final float PIG_SCALE = 0.38f;
    private static final float ENTERED_SCALE = 0.39f;
    private static final float DIED_SCALE = 0.4f;
    private static final float EXITED_SCALE = 0.41f;
    private static final float SAME_HANDLE_SCALE = 0.42f;
    private static final float HELD_SCALE = 0.43f;
    private static final float SLOT_SCALE = 0.44f;
    private static final float DROPPED_SCALE = 0.45f;
    private static final float HEALTH_SCALE = 0.46f;
    private static final float MODE_SCALE = 0.47f;
    private static final float RAY_ITEM_SCALE = 0.48f;
    private static final float RAY_OWNER_SCALE = 0.49f;
    private static final float SERVER_VALUES_SCALE = 0.5f;
    private static final float EFFECT_SCALE = 0.51f;
    private static final float ATTRIBUTE_SCALE = 0.52f;
    private static final float SAVED_SCALE = 0.53f;
    private static final float SAVED_BURST_SCALE = 0.54f;
    /** The probe's ABOVE: how high the Owner and Pig markers float over their entity. */
    private static final double ABOVE = 3;
    /** The probe's PIG_UUID, which the summon command gives as {@code [I;1,2,3,4]}. */
    private static final String PIG = "00000001-0000-0002-0000-000300000004";
    /**
     * Where the run summons the pig in game 0's space, {@link #onTheFloor}: ahead on the left, in the first-person picture. The sample
     * floats over the floor, and no body of it hangs here in the way of the ball the probe drops on the pig.
     */
    private static final double[] PIG_SPOT = {-3, 0, -6};
    private static final int PIG_TELEPORT_EAST = 2;
    /** Where the run summons the dropped item in game 0's space, {@link #onTheFloor}: left of the pig, clear of the sample. */
    private static final double[] ITEM_SPOT = {-7, 0, -5};
    /** The radius of the probe's balls, and a pig's height, which the pig's ball rests on. */
    private static final double BALL_RADIUS = 0.4;
    private static final double PIG_HEIGHT = 0.9;
    /** How near its resting place a ball must stand, and for how many ticks: Jolt and GodotPhysics3D rest it a hundredth apart. */
    private static final double AT_REST = 0.05;
    private static final int TICKS_TO_HOLD_STILL = 20;
    /** Where main.tscn holds the probe's PigBall and ItemBall in the game's space until the item comes. */
    private static final double[] PIG_BALL_HELD = {-1, 32, -6};
    private static final double[] ITEM_BALL_HELD = {1, 32, -6};
    /** A diamond sword with sharpness 3, as a command gives it. */
    private static final String SHARP_SWORD = "minecraft:diamond_sword[minecraft:enchantments={levels:{\"minecraft:sharpness\":3}}]";
    /** The probe's HURT_PIG_UUID and APPLES_UUID, as the summon commands give them. */
    private static final String HURT_PIG_UUID = "[I;1,2,3,5]";
    private static final String APPLES_UUID = "[I;1,2,3,6]";
    /** The hurt pig's uuid as the effect command takes it. */
    private static final String HURT_PIG_UUID_TEXT = "00000001-0000-0002-0000-000300000005";
    /** Where the run drops the apples in game 0's space, {@link #onTheFloor}: ahead on the right, in the first-person picture. */
    private static final double[] APPLES_SPOT = {2.5, 0, -3.5};
    /** The markers' height in the game where main.tscn puts them, before they rise. */
    private static final double MARKER_Y = 2;
    /** The probe's BLOCK_SPOT, the point of the game's space whose block its Block marker reads. */
    private static final double[] BLOCK_SPOT = {-0.5, 0.5, -5.5};
    /** Facing north, the Owner's right is east, where game 1 sits this many blocks from game 0. */
    private static final int GAME_1_EAST = 16;
    /** How far south of the games the Owner goes: 8 chunks, past the 5 the client keeps at the short render distance. */
    private static final int FAR_SOUTH = 128;
    private static final int LONG_RENDER_DISTANCE = 12;
    private static final int SHORT_RENDER_DISTANCE = 2;
    /** How far below the lowest object at the shrink an object must fall once its floor is air. */
    private static final double FALL = 3;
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

    private static final View CLASSES_VIEW = views("minecraft_classes").get(0);
    private static final List<View> WORLD_VIEWS = views("world_values");
    private static final List<View> ENTITY_VIEWS = views("entities");
    private static final List<View> BODY_VIEWS = views("entity_bodies");
    private static final View ITEMS_VIEW = views("items").get(0);
    private static final View SERVER_VALUES_VIEW = views("server_values").get(0);
    private static final View SAVED_DATA_VIEW = views("saved_data").get(0);
    private static final View RENDER_DISTANCE_VIEW = views("render_distance").get(0);

    private enum Phase {
        WAITING_FOR_THE_GAME, OPENING_THE_WORLD, SETTLING_IN_THE_WORLD, PICKING_THE_PROJECT, ADDING_THE_BRIDGE, WAITING_FOR_THE_PICTURE,
        WAITING_FOR_THE_FIRST_SCAN, STARTING_THE_GAMES, WAITING_FOR_THE_OBJECTS, CHECKING_THE_ORIGIN, CHECKING_THE_CLASSES,
        TAKING_THE_CLASSES_PICTURE, CHECKING_THE_FIRST_VALUES, SETTING_THE_EVENING, SETTING_NOON_AGAIN, MAKING_IT_RAIN, CLEARING_THE_WEATHER,
        READING_THE_BIOME_AND_LIGHT, PLACING_WEST_STAIRS, TURNING_THE_STAIRS_EAST, PLACING_GAME_1_S_STAIRS, TAKING_THE_WORLD_PICTURES,
        REMOVING_THE_STAIRS, CHECKING_THE_OWNER, SUMMONING_THE_PIG, TELEPORTING_THE_PIG, KILLING_THE_PIG, SUMMONING_THE_PIG_AGAIN,
        TAKING_THE_ENTITY_PICTURES, SUMMONING_THE_ITEM, TAKING_THE_BODY_PICTURES, KILLING_THE_ENTITIES, HOLDING_THE_SWORD,
        FILLING_HOTBAR_SLOT_4, DROPPING_THE_APPLES, SUMMONING_THE_HURT_PIG, TAKING_THE_ITEMS_PICTURE, READING_THE_SERVER_VALUES,
        TAKING_THE_SERVER_VALUES_PICTURE, READING_THE_SAVED_DATA, TAKING_THE_SAVED_DATA_PICTURE, CLEARING_THE_ITEMS,
        GOING_FAR_FROM_THE_GAMES, DYING_FAR_FROM_THE_GAMES, SHRINKING_THE_RENDER_DISTANCE, RESPAWNING, COMING_HOME,
        TAKING_THE_RENDER_DISTANCE_PICTURE, FOCUS_TO_STOP, STOPPING, REMOVING_THE_AUTOLOAD, QUITTING, FAILING, DONE
    }

    private static Phase phase = Phase.WAITING_FOR_THE_GAME;
    private static long startedAt;
    private static int ticksInPhase;
    private static String pendingShot;
    /** Why the run fails, kept while it takes the picture of the failure. */
    private static String failure;
    /** {@link GamePlay#starts()} before a Play, so a restart is told from the game that already ran. */
    private static int startsBefore;
    private static CameraType camera = CameraType.FIRST_PERSON;
    private static float yaw = START_YAW;
    private static float pitch;
    private static int view;
    /** The centre of the Editor Monitor's panel where it floated at rest at Play. */
    private static double[] panelCentre;
    /** The world's blocks that hold the probe's BLOCK_SPOT in game 0 and in game 1. */
    private static BlockPos stairs;
    private static BlockPos game1Stairs;
    /** PIG_SPOT and ITEM_SPOT in the world. */
    private static double[] pigSpot;
    private static double[] itemSpot;
    /** pigSpot in game 0's space. */
    private static double[] pigInGame0;
    /** The ticks in a row both games' balls stood at rest. */
    private static int ticksAtRest;
    /** Per game, the ids of the PigBall's and the ItemBall's objects, or -1. */
    private static final int[][] BALLS = new int[GAMES][2];
    /** The frames in which game 0's Pig marker stood between the pig's two places while it was teleported. */
    private static int framesInBetween;
    /** Where the Owner stood before going far from the games, and the render distance then. */
    private static Vec3 home;
    private static int renderDistanceBefore;
    /** Per game, the height of its lowest object when the render distance shrank. */
    private static final double[] LOWEST_AT_SHRINK = new double[GAMES];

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
                    play(minecraft, GLFW.GLFW_KEY_F5);
                    enter(Phase.STARTING_THE_GAMES);
                }
            }
            case STARTING_THE_GAMES -> {
                // On CI the first scan can outlast TICKS_FOR_THE_FIRST_SCAN, and an F5 inside it starts no game and is not kept.
                if (!GamePlay.playing() && ticksInPhase % TICKS_BEFORE_PLAYING_AGAIN == 0 && minecraft.screen instanceof MonitorFocusScreen) {
                    LOGGER.info("[screenshots] No game started {} ticks after F5, so the run presses it again", TICKS_BEFORE_PLAYING_AGAIN);
                    play(minecraft, GLFW.GLFW_KEY_F5);
                }
                if (waitUntil(GamePlay.playing(), "the games to start")) {
                    panelCentre = restingPanelCentre(minecraft);
                    enter(Phase.WAITING_FOR_THE_OBJECTS);
                }
            }
            case WAITING_FOR_THE_OBJECTS -> {
                if (waitUntil(gamesWithTheSample() == GAMES && GameObjectRenderer.objects(GAMES) == null,
                        "the sample's objects in exactly %d games".formatted(GAMES))) {
                    LOGGER.info("[screenshots] Both games sent the sample's {} objects", SAMPLE_OBJECTS);
                    enter(Phase.CHECKING_THE_ORIGIN);
                }
            }
            case CHECKING_THE_ORIGIN -> {
                if (waitUntil(originsAtThePanel(), "the Origin marker at the panel's centre in game 0 and %d blocks east of it in game 1"
                        .formatted(GAME_1_EAST))) {
                    LOGGER.info("[screenshots] Both games' origins sit at the panel's centre at Play, {}, game 1's {} blocks east of it",
                            at(panelCentre[0], panelCentre[1], panelCentre[2]), GAME_1_EAST);
                    enter(Phase.CHECKING_THE_CLASSES);
                }
            }
            case CHECKING_THE_CLASSES -> {
                if (waitUntil(bothShow(IN_MINECRAFT_SCALE, 1), "the InMinecraft marker to rise by 1 in both games")) {
                    LOGGER.info("[screenshots] Minecraft.is_in_minecraft() is true in both games: their InMinecraft markers rose by 1");
                    enter(Phase.TAKING_THE_CLASSES_PICTURE);
                }
            }
            case TAKING_THE_CLASSES_PICTURE -> {
                camera = CLASSES_VIEW.camera();
                pitch = CLASSES_VIEW.pitch();
                if (shotSaved(CLASSES_VIEW.shot())) {
                    enter(Phase.CHECKING_THE_FIRST_VALUES);
                }
            }
            case CHECKING_THE_FIRST_VALUES -> {
                if (waitUntil(bothShow(READY_DIMENSION_SCALE, 1) && bothShow(TIME_SCALE, 1),
                        "the probe's _ready to have read the overworld, and the time to be noon, in both games")) {
                    LOGGER.info("[screenshots] Both games' _ready read Minecraft's values, and both read noon");
                    enter(Phase.SETTING_THE_EVENING);
                }
            }
            case SETTING_THE_EVENING -> {
                if (afterCommands(minecraft, bothShow(TIME_SCALE, 13000 / 6000.0), "both games to read the time 13000", "time set 13000")) {
                    LOGGER.info("[screenshots] Both games read the time 13000");
                    enter(Phase.SETTING_NOON_AGAIN);
                }
            }
            case SETTING_NOON_AGAIN -> {
                if (afterCommands(minecraft, bothShow(TIME_SCALE, 1), "both games to read noon again", "time set noon")) {
                    LOGGER.info("[screenshots] Both games read noon again");
                    enter(Phase.MAKING_IT_RAIN);
                }
            }
            case MAKING_IT_RAIN -> {
                if (afterCommands(minecraft, markerHeight(0, RAIN_SCALE) > 1e-4 && markerHeight(1, RAIN_SCALE) > 1e-4,
                        "both games to read rain", "weather rain")) {
                    LOGGER.info("[screenshots] Both games read rain: {} and {}", markerHeight(0, RAIN_SCALE), markerHeight(1, RAIN_SCALE));
                    enter(Phase.CLEARING_THE_WEATHER);
                }
            }
            case CLEARING_THE_WEATHER -> {
                if (afterCommands(minecraft, bothShow(RAIN_SCALE, 0), "both games to read no rain again", "weather clear")) {
                    LOGGER.info("[screenshots] Both games read no rain again");
                    enter(Phase.READING_THE_BIOME_AND_LIGHT);
                }
            }
            case READING_THE_BIOME_AND_LIGHT -> {
                if (waitUntil(bothShow(BIOME_SCALE, 1) && bothShow(LIGHT_SCALE, 1), "both games to read plains and sky light 15")) {
                    LOGGER.info("[screenshots] Both games read plains and sky light 15");
                    stairs = blockOfTheSpot(0);
                    game1Stairs = blockOfTheSpot(1);
                    enter(Phase.PLACING_WEST_STAIRS);
                }
            }
            case PLACING_WEST_STAIRS -> {
                // Game 1's block first, should a failed run have left stairs there.
                if (afterCommands(minecraft, shows(0, BLOCK_SCALE, 1) && shows(1, BLOCK_SCALE, 0),
                        "game 0 alone to read oak stairs facing west at " + stairs, ScreenshotDirector::blockReads,
                        setBlock(game1Stairs, "air"), setBlock(stairs, "oak_stairs[facing=west]"))) {
                    LOGGER.info("[screenshots] Game 0 reads oak stairs not facing east at {}, and game 1 reads no stairs", stairs);
                    enter(Phase.TURNING_THE_STAIRS_EAST);
                }
            }
            case TURNING_THE_STAIRS_EAST -> {
                if (afterCommands(minecraft, shows(0, BLOCK_SCALE, 2) && shows(1, BLOCK_SCALE, 0),
                        "game 0 alone to read oak stairs facing east", ScreenshotDirector::blockReads,
                        setBlock(stairs, "oak_stairs[facing=east]"))) {
                    LOGGER.info("[screenshots] Game 0 reads oak stairs facing east, and game 1 reads no stairs");
                    enter(Phase.PLACING_GAME_1_S_STAIRS);
                }
            }
            case PLACING_GAME_1_S_STAIRS -> {
                if (afterCommands(minecraft, shows(1, BLOCK_SCALE, 2), "game 1 to read oak stairs facing east at " + game1Stairs,
                        ScreenshotDirector::blockReads, setBlock(game1Stairs, "oak_stairs[facing=east]"))) {
                    LOGGER.info("[screenshots] Game 1 reads oak stairs facing east at {}, {} blocks east of game 0's", game1Stairs,
                            game1Stairs.getX() - stairs.getX());
                    view = 0;
                    enter(Phase.TAKING_THE_WORLD_PICTURES);
                }
            }
            case TAKING_THE_WORLD_PICTURES -> {
                camera = WORLD_VIEWS.get(view).camera();
                pitch = WORLD_VIEWS.get(view).pitch();
                if (!shotSaved(WORLD_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < WORLD_VIEWS.size()) {
                    enter(Phase.TAKING_THE_WORLD_PICTURES);
                    return;
                }
                camera = CameraType.FIRST_PERSON;
                pitch = 0;
                enter(Phase.REMOVING_THE_STAIRS);
            }
            case REMOVING_THE_STAIRS -> {
                // The shots world is kept, so the run leaves it as it found it.
                if (afterCommands(minecraft, bothShow(BLOCK_SCALE, 0), "both games to read the stairs gone", ScreenshotDirector::blockReads,
                        setBlock(stairs, "air"), setBlock(game1Stairs, "air"))) {
                    LOGGER.info("[screenshots] Both games read the stairs gone");
                    enter(Phase.CHECKING_THE_OWNER);
                }
            }
            case CHECKING_THE_OWNER -> {
                var player = minecraft.player;
                if (waitUntil(bothFloatAbove(OWNER_SCALE, player.getX(), player.getY(), player.getZ()),
                        "the Owner marker to float above the Owner in both games")) {
                    LOGGER.info("[screenshots] Both games' Owner markers float {} blocks above the Owner", ABOVE);
                    pigSpot = onTheFloor(PIG_SPOT);
                    itemSpot = onTheFloor(ITEM_SPOT);
                    pigInGame0 = pigSpot.clone();
                    GamePlay.placement(0).toGame(pigInGame0);
                    enter(Phase.SUMMONING_THE_PIG);
                }
            }
            case SUMMONING_THE_PIG -> {
                if (afterCommands(minecraft, bothFloatAbove(PIG_SCALE, pigSpot[0], pigSpot[1], pigSpot[2]) && bothShow(ENTERED_SCALE, 1),
                        "the Pig marker to float above the pig, and the Entered marker to rise by 1, in both games",
                        summonPig())) {
                    LOGGER.info("[screenshots] Both games saw the pig enter, and their Pig markers float above it at {}",
                            BlockPos.containing(pigSpot[0], pigSpot[1], pigSpot[2]));
                    framesInBetween = 0;
                    enter(Phase.TELEPORTING_THE_PIG);
                }
            }
            case TELEPORTING_THE_PIG -> {
                if (afterCommands(minecraft, bothFloatAbove(PIG_SCALE, pigSpot[0] + PIG_TELEPORT_EAST, pigSpot[1], pigSpot[2]),
                        "the Pig marker to follow the pig in both games", "tp %s %s".formatted(PIG, at(pigSpot[0] + PIG_TELEPORT_EAST,
                                pigSpot[1], pigSpot[2])))) {
                    LOGGER.info("[screenshots] Both games' Pig markers followed the pig {} blocks east, and game 0's stood in between "
                            + "in {} frames", PIG_TELEPORT_EAST, framesInBetween);
                    enter(Phase.KILLING_THE_PIG);
                }
            }
            case KILLING_THE_PIG -> {
                if (afterCommands(minecraft, bothShow(DIED_SCALE, 1) && bothShow(EXITED_SCALE, 1),
                        "the Died and Exited markers to rise by 1 in both games", "kill " + PIG)) {
                    LOGGER.info("[screenshots] Both games saw the pig die once and exit once");
                    enter(Phase.SUMMONING_THE_PIG_AGAIN);
                }
            }
            case SUMMONING_THE_PIG_AGAIN -> {
                if (afterCommands(minecraft, bothShow(SAME_HANDLE_SCALE, 1) && bothShow(ENTERED_SCALE, 2),
                        "the SameHandle marker to rise by 1 in both games", summonPig())) {
                    LOGGER.info("[screenshots] Both games gave the pig summoned again with the same uuid its old handle");
                    view = 0;
                    enter(Phase.TAKING_THE_ENTITY_PICTURES);
                }
            }
            case TAKING_THE_ENTITY_PICTURES -> {
                camera = ENTITY_VIEWS.get(view).camera();
                pitch = ENTITY_VIEWS.get(view).pitch();
                if (!shotSaved(ENTITY_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < ENTITY_VIEWS.size()) {
                    enter(Phase.TAKING_THE_ENTITY_PICTURES);
                    return;
                }
                camera = CameraType.FIRST_PERSON;
                pitch = 0;
                ticksAtRest = 0;
                enter(Phase.SUMMONING_THE_ITEM);
            }
            case SUMMONING_THE_ITEM -> {
                if (ticksInPhase == 1) {
                    findTheBalls();
                }
                // ballsRest first, since it counts the ticks and must run on every one.
                if (afterCommands(minecraft, ballsRest() && bothShow(RAY_ITEM_SCALE, 1) && bothShow(RAY_OWNER_SCALE, 1)
                        && gamesWithTheSample() == GAMES, "a ball to rest on the pig and one to fall through the item, the RayItem and "
                        + "RayOwner markers to rise by 1, and no more Game Objects than the sample's, in both games",
                        ScreenshotDirector::bodyChecks,
                        "summon minecraft:item %s {UUID:[I;5,6,7,8],Item:{id:\"minecraft:stone\",count:1},PickupDelay:32767,Age:-32768}"
                                .formatted(at(itemSpot[0], itemSpot[1], itemSpot[2])))) {
                    LOGGER.info("[screenshots] Both games' balls rest on the pig's solid body and through the item's detected one, and "
                            + "their rays lead to the item's and the Owner's handles");
                    view = 0;
                    enter(Phase.TAKING_THE_BODY_PICTURES);
                }
            }
            case TAKING_THE_BODY_PICTURES -> {
                camera = BODY_VIEWS.get(view).camera();
                pitch = BODY_VIEWS.get(view).pitch();
                if (!shotSaved(BODY_VIEWS.get(view).shot())) {
                    return;
                }
                if (++view < BODY_VIEWS.size()) {
                    enter(Phase.TAKING_THE_BODY_PICTURES);
                    return;
                }
                camera = CameraType.FIRST_PERSON;
                pitch = 0;
                enter(Phase.KILLING_THE_ENTITIES);
            }
            case KILLING_THE_ENTITIES -> {
                // The shots world is kept, so the run leaves no pig or item in it.
                if (afterCommands(minecraft, bothShow(SAME_HANDLE_SCALE, 0) && bothShow(RAY_ITEM_SCALE, 0),
                        "both games to see the pig and the item gone", "kill @e[type=!player]")) {
                    LOGGER.info("[screenshots] Both games saw the pig and the item gone");
                    enter(Phase.HOLDING_THE_SWORD);
                }
            }
            case HOLDING_THE_SWORD -> {
                if (afterCommands(minecraft, bothShow(HELD_SCALE, 1) && bothShow(MODE_SCALE, 1),
                        "the Held marker to read the sword and the Mode marker creative, in both games",
                        "item replace entity @p weapon.mainhand with " + SHARP_SWORD)) {
                    LOGGER.info("[screenshots] Both games read the Owner's sword, its sharpness 3 and its attack damage, and creative mode");
                    enter(Phase.FILLING_HOTBAR_SLOT_4);
                }
            }
            case FILLING_HOTBAR_SLOT_4 -> {
                if (afterCommands(minecraft, bothShow(SLOT_SCALE, 1), "the Slot marker to read 7 in both games",
                        "item replace entity @p hotbar.4 with minecraft:stone 7")) {
                    LOGGER.info("[screenshots] Both games read 7 stone in the Owner's inventory slot 4");
                    enter(Phase.DROPPING_THE_APPLES);
                }
            }
            case DROPPING_THE_APPLES -> {
                if (afterCommands(minecraft, bothShow(DROPPED_SCALE, 1), "the Dropped marker to read 3 apples in both games",
                        "summon minecraft:item %s {Item:{id:\"minecraft:apple\",count:3},PickupDelay:32767s,UUID:%s}"
                                .formatted(inGame0(APPLES_SPOT), APPLES_UUID))) {
                    LOGGER.info("[screenshots] Both games read 3 apples on the dropped item");
                    enter(Phase.SUMMONING_THE_HURT_PIG);
                }
            }
            case SUMMONING_THE_HURT_PIG -> {
                if (afterCommands(minecraft, bothShow(HEALTH_SCALE, 1), "the Health marker to read 5 in both games",
                        "summon minecraft:pig %s {NoAI:1b,Health:5f,UUID:%s}".formatted(inGame0(PIG_SPOT), HURT_PIG_UUID))) {
                    LOGGER.info("[screenshots] Both games read the hurt pig's health 5");
                    enter(Phase.TAKING_THE_ITEMS_PICTURE);
                }
            }
            case TAKING_THE_ITEMS_PICTURE -> {
                // The stone unlocks recipes, and their toast would be in the picture.
                minecraft.getToasts().clear();
                camera = ITEMS_VIEW.camera();
                pitch = ITEMS_VIEW.pitch();
                if (shotSaved(ITEMS_VIEW.shot())) {
                    enter(Phase.READING_THE_SERVER_VALUES);
                }
            }
            case READING_THE_SERVER_VALUES -> {
                if (afterCommands(minecraft, bothShow(SERVER_VALUES_SCALE, 1) && bothShow(ATTRIBUTE_SCALE, 1) && bothShow(EFFECT_SCALE, 1),
                        "both games to read the server's values, the hurt pig's follow range and its slowness III",
                        "effect give %s minecraft:slowness 30 2".formatted(HURT_PIG_UUID_TEXT))) {
                    LOGGER.info("[screenshots] Both games read the server's values: the hurt pig's follow range and slowness III");
                    enter(Phase.TAKING_THE_SERVER_VALUES_PICTURE);
                }
            }
            case TAKING_THE_SERVER_VALUES_PICTURE -> {
                camera = SERVER_VALUES_VIEW.camera();
                pitch = SERVER_VALUES_VIEW.pitch();
                if (shotSaved(SERVER_VALUES_VIEW.shot())) {
                    enter(Phase.READING_THE_SAVED_DATA);
                }
            }
            case READING_THE_SAVED_DATA -> {
                if (waitUntil(bothShow(SAVED_SCALE, 1) && bothShow(SAVED_BURST_SCALE, 1),
                        "both games to read the hurt pig's saved data, and a burst of 50 requests to end with data and nulls")) {
                    LOGGER.info("[screenshots] Both games read the hurt pig's saved data, and every await of a burst of 50 ended, "
                            + "some with data and some with null");
                    enter(Phase.TAKING_THE_SAVED_DATA_PICTURE);
                }
            }
            case TAKING_THE_SAVED_DATA_PICTURE -> {
                camera = SAVED_DATA_VIEW.camera();
                pitch = SAVED_DATA_VIEW.pitch();
                if (shotSaved(SAVED_DATA_VIEW.shot())) {
                    enter(Phase.CLEARING_THE_ITEMS);
                }
            }
            case CLEARING_THE_ITEMS -> {
                // The shots world is kept, so the run leaves no item, pig or filled slot in it.
                if (afterCommands(minecraft, bothShow(HELD_SCALE, 0) && bothShow(SLOT_SCALE, 0) && bothShow(DROPPED_SCALE, 0)
                        && bothShow(HEALTH_SCALE, 0) && bothShow(EFFECT_SCALE, 0) && bothShow(ATTRIBUTE_SCALE, 0),
                        "both games to see the items and the pig gone", "kill @e[type=!player]",
                        "item replace entity @p weapon.mainhand with minecraft:air", "item replace entity @p hotbar.4 with minecraft:air")) {
                    LOGGER.info("[screenshots] Both games saw the items and the pig gone, and the Owner's slots empty");
                    enter(Phase.GOING_FAR_FROM_THE_GAMES);
                }
            }
            case GOING_FAR_FROM_THE_GAMES -> {
                if (ticksInPhase == 1) {
                    home = minecraft.player.position();
                    renderDistanceBefore = minecraft.options.renderDistance().get();
                    minecraft.options.renderDistance().set(LONG_RENDER_DISTANCE);
                    runCommands(minecraft, List.of("tp @p " + at(home.x, home.y, home.z + FAR_SOUTH)));
                }
                // Every chunk in, since a chunk that loads later has the games read all their blocks again and hides the drop.
                if (waitUntil(minecraft.player.getZ() > home.z + FAR_SOUTH - 1 && gamesChunksLoaded(minecraft)
                        && allChunksArrived(minecraft), "the Owner %d blocks south of the games, with every chunk loaded".formatted(FAR_SOUTH))) {
                    LOGGER.info("[screenshots] The Owner stands {} blocks south of the games, and the client holds their chunks", FAR_SOUTH);
                    enter(Phase.DYING_FAR_FROM_THE_GAMES);
                }
            }
            case DYING_FAR_FROM_THE_GAMES -> {
                // The server forgets a dead player's chunks without telling the client, so the shrink posts no unload event.
                if (afterCommands(minecraft, minecraft.player.isDeadOrDying(), "the Owner to die", "kill @p")) {
                    enter(Phase.SHRINKING_THE_RENDER_DISTANCE);
                }
            }
            case SHRINKING_THE_RENDER_DISTANCE -> {
                if (ticksInPhase == 1) {
                    for (int slot = 0; slot < GAMES; slot++) {
                        LOWEST_AT_SHRINK[slot] = lowestObject(slot);
                    }
                    minecraft.options.renderDistance().set(SHORT_RENDER_DISTANCE);
                }
                if (waitUntil(lowestObject(0) < LOWEST_AT_SHRINK[0] - FALL && lowestObject(1) < LOWEST_AT_SHRINK[1] - FALL,
                        "an object to fall where the dropped chunks were, in both games")) {
                    LOGGER.info("[screenshots] At render distance {} the client dropped the games' chunks, and an object fell more than {} "
                            + "blocks in both games: {} and {}", SHORT_RENDER_DISTANCE, FALL, lowestObject(0), lowestObject(1));
                    enter(Phase.RESPAWNING);
                }
            }
            case RESPAWNING -> {
                if (ticksInPhase == 1) {
                    minecraft.options.renderDistance().set(renderDistanceBefore);
                    minecraft.player.respawn();
                }
                if (waitUntil(!minecraft.player.isDeadOrDying(), "the Owner to respawn")) {
                    runCommands(minecraft, List.of("tp @p " + at(home.x, home.y, home.z)));
                    enter(Phase.COMING_HOME);
                }
            }
            case COMING_HOME -> {
                if (waitUntil(minecraft.player.position().distanceTo(home) < 0.1
                        && minecraft.levelRenderer.isSectionCompiled(BlockPos.containing(home).below()), "the Owner to come home")) {
                    // The Owner's death message would be in the picture.
                    minecraft.gui.getChat().clearMessages(false);
                    enter(Phase.TAKING_THE_RENDER_DISTANCE_PICTURE);
                }
            }
            case TAKING_THE_RENDER_DISTANCE_PICTURE -> {
                camera = RENDER_DISTANCE_VIEW.camera();
                pitch = RENDER_DISTANCE_VIEW.pitch();
                if (shotSaved(RENDER_DISTANCE_VIEW.shot())) {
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
                if (waitUntil(!GamePlay.playing() && GameObjectRenderer.objects(0) == null && GameObjectRenderer.objects(1) == null
                        && GameObjectRenderer.openBuffers() == 0 && GameObjectRenderer.openTextures() == 0,
                        "F8 to stop both games and clear their objects")) {
                    LOGGER.info("[screenshots] F8 stopped both games, and their objects, buffers and textures are gone");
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
        if (ENABLED && phase == Phase.TELEPORTING_THE_PIG) {
            double[] place = markerPlace(0, PIG_SCALE);
            double[] from = pigInGame0;
            if (place != null && place[0] > from[0] + 1e-3 && place[0] < from[0] + PIG_TELEPORT_EAST - 1e-3) {
                framesInBetween++;
            }
        }
        if (!ENABLED || pendingShot == null) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        Screenshot.grab(minecraft.gameDirectory, pendingShot, minecraft.getMainRenderTarget(),
                message -> LOGGER.info("[screenshots] {}", message.getString()));
        pendingShot = null;
    }

    /** Asks for a picture once the phase has settled, and tells when it is saved. */
    private static boolean shotSaved(String name) {
        if (ticksInPhase == TICKS_BEFORE_THE_SHOT) {
            pendingShot = name;
        }
        return ticksInPhase > TICKS_BEFORE_THE_SHOT && pendingShot == null;
    }

    /** The live marker of {@code bridge/sample/minecraft_probe.gd} with {@code scale} on all three axes, or -1. */
    private static int marker(GameObjects objects, float scale) {
        return firstObject(objects, id -> Math.abs(objects.transform(id, 0) - scale) < 1e-4
                && Math.abs(objects.transform(id, 4) - scale) < 1e-4 && Math.abs(objects.transform(id, 8) - scale) < 1e-4);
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

    /** How many games have drawn the sample's objects, each in its own slot. */
    private static int gamesWithTheSample() {
        int games = 0;
        for (int slot = 0; slot < GAMES; slot++) {
            GameObjects objects = GameObjectRenderer.objects(slot);
            games += objects != null && objects.count() == SAMPLE_OBJECTS ? 1 : 0;
        }
        return games;
    }

    /** The height of the lowest live object in the game in {@code slot}, in the game's space. */
    private static double lowestObject(int slot) {
        GameObjects objects = GameObjectRenderer.objects(slot);
        double lowest = Double.POSITIVE_INFINITY;
        for (int id = 0; objects != null && id < objects.capacity(); id++) {
            if (objects.live(id)) {
                lowest = Math.min(lowest, objects.transform(id, 10));
            }
        }
        return lowest;
    }

    /** Whether the client holds the chunk that each game's origin is in. */
    private static boolean gamesChunksLoaded(Minecraft minecraft) {
        for (int slot = 0; slot < GAMES; slot++) {
            double[] origin = {0, 0, 0};
            GamePlay.placement(slot).toWorld(origin);
            if (minecraft.level.getChunkSource().getChunk(SectionPos.blockToSectionCoord(origin[0]),
                    SectionPos.blockToSectionCoord(origin[2]), false) == null) {
                return false;
            }
        }
        return true;
    }

    /** Whether the client holds every chunk the server sends the Owner at the long render distance. */
    private static boolean allChunksArrived(Minecraft minecraft) {
        ChunkPos centre = minecraft.player.chunkPosition();
        ChunkTrackingView view = ChunkTrackingView.of(centre, LONG_RENDER_DISTANCE);
        for (int x = centre.x - LONG_RENDER_DISTANCE - 1; x <= centre.x + LONG_RENDER_DISTANCE + 1; x++) {
            for (int z = centre.z - LONG_RENDER_DISTANCE - 1; z <= centre.z + LONG_RENDER_DISTANCE + 1; z++) {
                if (view.contains(x, z) && minecraft.level.getChunkSource().getChunk(x, z, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    /** How far the marker with {@code scale} stands above where main.tscn puts it in the game in {@code slot}, or NaN without it. */
    private static double markerHeight(int slot, float scale) {
        GameObjects objects = GameObjectRenderer.objects(slot);
        int marker = objects == null ? -1 : marker(objects, scale);
        return marker < 0 ? Double.NaN : objects.transform(marker, 10) - MARKER_Y;
    }

    /** Where the marker with {@code scale} stands in the game in {@code slot}, or null without it. */
    private static double[] markerPlace(int slot, float scale) {
        GameObjects objects = GameObjectRenderer.objects(slot);
        int marker = objects == null ? -1 : marker(objects, scale);
        return marker < 0 ? null
                : new double[] {objects.transform(marker, 9), objects.transform(marker, 10), objects.transform(marker, 11)};
    }

    /** Whether the marker with {@code scale} floats ABOVE the world's x, y, z, through each game's placement, in both games. */
    private static boolean bothFloatAbove(float scale, double x, double y, double z) {
        for (int slot = 0; slot < GAMES; slot++) {
            double[] place = markerPlace(slot, scale);
            double[] wanted = {x, y, z};
            GamePlay.placement(slot).toGame(wanted);
            wanted[1] += ABOVE;
            for (int i = 0; place != null && i < 3; i++) {
                place = Math.abs(place[i] - wanted[i]) < 1e-3 ? place : null;
            }
            if (place == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether, in both games, one of the probe's balls has rested on the pig's box and one on the floor through the item for
     * TICKS_TO_HOLD_STILL ticks in a row, through each game's placement.
     */
    private static boolean ballsRest() {
        boolean rest = true;
        for (int slot = 0; slot < GAMES && rest; slot++) {
            rest = objectAt(slot, pigSpot, PIG_HEIGHT + BALL_RADIUS) && objectAt(slot, itemSpot, BALL_RADIUS);
        }
        ticksAtRest = rest ? ticksAtRest + 1 : 0;
        return ticksAtRest >= TICKS_TO_HOLD_STILL;
    }

    /** Whether a live object stands within AT_REST of {@code height} above the world's {@code spot} in the game in {@code slot}. */
    private static boolean objectAt(int slot, double[] spot, double height) {
        return objectNear(slot, inGame(slot, spot, height)) >= 0;
    }

    /** {@code height} above the world's {@code spot}, in the game in {@code slot}'s space. */
    private static double[] inGame(int slot, double[] spot, double height) {
        double[] point = spot.clone();
        GamePlay.placement(slot).toGame(point);
        point[1] += height;
        return point;
    }

    /** The first live object within AT_REST of the game's {@code point} in the game in {@code slot}, or -1. */
    private static int objectNear(int slot, double[] point) {
        GameObjects objects = GameObjectRenderer.objects(slot);
        return objects == null ? -1 : firstObject(objects, id -> Math.abs(objects.transform(id, 9) - point[0]) < AT_REST
                && Math.abs(objects.transform(id, 10) - point[1]) < AT_REST
                && Math.abs(objects.transform(id, 11) - point[2]) < AT_REST);
    }

    /** Finds each game's two balls where main.tscn holds them, before the item comes and the probe drops them. */
    private static void findTheBalls() {
        for (int slot = 0; slot < GAMES; slot++) {
            BALLS[slot][0] = objectNear(slot, PIG_BALL_HELD);
            BALLS[slot][1] = objectNear(slot, ITEM_BALL_HELD);
        }
    }

    /** For a failed entity bodies check: in each game, where its balls are against where they should rest, and what else fails. */
    private static String bodyChecks() {
        StringBuilder text = new StringBuilder();
        for (int slot = 0; slot < GAMES; slot++) {
            GameObjects objects = GameObjectRenderer.objects(slot);
            text.append(slot == 0 ? "; game " : " game ").append(slot).append(':');
            ballCheck(text, slot, objects, 0, "pig's", pigSpot, PIG_HEIGHT + BALL_RADIUS);
            ballCheck(text, slot, objects, 1, "item's", itemSpot, BALL_RADIUS);
            if (!shows(slot, RAY_ITEM_SCALE, 1)) {
                text.append(" RayItem stands ").append(markerHeight(slot, RAY_ITEM_SCALE)).append(" high, not 1;");
            }
            if (!shows(slot, RAY_OWNER_SCALE, 1)) {
                text.append(" RayOwner stands ").append(markerHeight(slot, RAY_OWNER_SCALE)).append(" high, not 1;");
            }
            int count = objects == null ? 0 : objects.count();
            if (count != SAMPLE_OBJECTS) {
                text.append(' ').append(count).append(" Game Objects, not ").append(SAMPLE_OBJECTS).append(';');
            }
        }
        return text.toString();
    }

    private static void ballCheck(StringBuilder text, int slot, GameObjects objects, int ball, String name, double[] spot,
            double height) {
        int id = BALLS[slot][ball];
        double[] rest = inGame(slot, spot, height);
        text.append(" the ").append(name).append(" ball ").append(objectAt(slot, spot, height) ? "rests at " : "is at ")
                .append(objects == null || id < 0 || !objects.live(id) ? "no place"
                        : at(objects.transform(id, 9), objects.transform(id, 10), objects.transform(id, 11)))
                .append(", its rest at ").append(at(rest[0], rest[1], rest[2])).append(';');
    }

    /** A command's coordinates of {@link #onTheFloor}. */
    private static String inGame0(double[] spot) {
        double[] world = onTheFloor(spot);
        return at(world[0], world[1], world[2]);
    }

    /**
     * The centre of the block under {@code spot} of game 0's space, on the Owner's floor. A ball dropped on an entity there lands
     * inside one floor cell. On the seam between two cells, their inner edges push it aside and it rolls off.
     */
    private static double[] onTheFloor(double[] spot) {
        double[] world = spot.clone();
        GamePlay.placement(0).toWorld(world);
        world[0] = Math.floor(world[0]) + 0.5;
        world[1] = Minecraft.getInstance().player.getY();
        world[2] = Math.floor(world[2]) + 0.5;
        return world;
    }

    /**
     * The world's block that holds the probe's BLOCK_SPOT in the game in {@code slot}, as the game's query finds it. The Owner stands
     * at a block's centre, so the spot falls on a block's face, and rounding can put game 1's block 17 blocks east of game 0's.
     */
    private static BlockPos blockOfTheSpot(int slot) {
        double[] spot = BLOCK_SPOT.clone();
        GamePlay.placement(slot).toWorld(spot);
        return BlockPos.containing(spot[0], spot[1], spot[2]);
    }

    /** For a failed stairs check: what each game's Block marker reads, and what the world holds in its block. */
    private static String blockReads() {
        StringBuilder text = new StringBuilder();
        BlockPos[] blocks = {stairs, game1Stairs};
        for (int slot = 0; slot < GAMES; slot++) {
            double height = markerHeight(slot, BLOCK_SCALE);
            String read = Double.isNaN(height) ? "no Block marker" : shows(slot, BLOCK_SCALE, 0) ? "no stairs"
                    : shows(slot, BLOCK_SCALE, 1) ? "stairs not facing east" : shows(slot, BLOCK_SCALE, 2) ? "stairs facing east"
                    : "a Block marker " + height + " high";
            text.append("; game ").append(slot).append(" reads ").append(read).append(" at ").append(blocks[slot])
                    .append(", where the world holds ").append(Minecraft.getInstance().level.getBlockState(blocks[slot]));
        }
        return text.toString();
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

    private static String summonPig() {
        return "summon minecraft:pig %s {NoAI:1b,UUID:[I;1,2,3,4]}".formatted(at(pigSpot[0], pigSpot[1], pigSpot[2]));
    }

    /** A command's coordinates, with a dot whatever the language. */
    private static String at(double x, double y, double z) {
        return String.format(Locale.ROOT, "%.3f %.3f %.3f", x, y, z);
    }

    /** Whether the marker with {@code scale} stands {@code height} above its place in the game in {@code slot}. */
    private static boolean shows(int slot, float scale, double height) {
        return Math.abs(markerHeight(slot, scale) - height) < 1e-4;
    }

    private static boolean bothShow(float scale, double height) {
        return shows(0, scale, height) && shows(1, scale, height);
    }

    /** Runs {@code commands} on the phase's first tick, then tells whether {@code shown} holds yet, failing the run once Godot has had its time. */
    private static boolean afterCommands(Minecraft minecraft, boolean shown, String what, String... commands) {
        return afterCommands(minecraft, shown, what, NOTHING_MORE, commands);
    }

    /** As above, and a failure also says what {@code found} finds. */
    private static boolean afterCommands(Minecraft minecraft, boolean shown, String what, Supplier<String> found, String... commands) {
        if (ticksInPhase == 1) {
            runCommands(minecraft, List.of(commands));
        }
        return waitUntil(shown, what, found);
    }

    private static String setBlock(BlockPos pos, String block) {
        return "setblock %d %d %d minecraft:%s".formatted(pos.getX(), pos.getY(), pos.getZ(), block);
    }

    /** Presses a key into Focus, which hands it to Godot. */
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
        return waitUntil(condition, what, NOTHING_MORE);
    }

    /**
     * Whether {@code condition} holds yet. Once Godot has had its time, the run takes a picture named after the phase and fails, saying
     * also what {@code found} finds.
     */
    private static boolean waitUntil(boolean condition, String what, Supplier<String> found) {
        if (!condition && ticksInPhase > TICKS_TO_WAIT_FOR_GODOT) {
            Screen screen = Minecraft.getInstance().screen;
            failure = "Waited in vain for " + what + ", the screen is " + (screen == null ? "none" : screen.getClass().getSimpleName())
                    + found.get();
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
