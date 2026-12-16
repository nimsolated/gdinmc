package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.Placement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.jetbrains.annotations.Nullable;

/**
 * The game the editor's Play runs in the world (ADR 0006): it clears the view when the game starts, pauses the game with the world,
 * and stops it when the Owner leaves the world or its dimension. Main thread only.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GamePlay {

    private static final GameLink.GameSink SINK = new GameLink.GameSink() {
        @Override
        public void gameStarted(GameLink.Game game) {
            started(Minecraft.getInstance(), game);
        }

        @Override
        public void gameEnded(String reason) {
            clear();
        }
    };

    /** The session whose editor runs the live game, or null while no game runs. */
    private static @Nullable EditorSession playingOn;
    /** The Owner's dimension at Play. */
    private static @Nullable ResourceKey<Level> dimension;
    /** Whether the game was last told to pause. A game starts running. */
    private static boolean paused;
    private static boolean hidesMonitor;
    /** Where the game's space sits in the world, fixed at Play, or null while no game runs. */
    private static @Nullable Placement placement;
    /** Games started since Minecraft started, so the test run can tell a restart from the game before. */
    private static int starts;

    private GamePlay() {
    }

    static boolean playing() {
        return playingOn != null;
    }

    /** Whether a game hides the Editor Monitor: the game started with it out, and H has not shown it since. */
    static boolean hidesMonitor() {
        return hidesMonitor;
    }

    static void showMonitor() {
        hidesMonitor = false;
    }

    static int starts() {
        return starts;
    }

    static @Nullable Placement placement() {
        return placement;
    }

    /**
     * The movement {@code entity} makes this tick, changed by the game's bodies when it is the Owner and a game plays. Called for
     * every entity that moves, on the server's thread too, so it returns at once for any other.
     */
    public static Vec3 ownerMovement(Entity entity, Vec3 movement) {
        if (playingOn == null || entity != Minecraft.getInstance().player) {
            return movement;
        }
        return GameBlocks.collide((LocalPlayer) entity, movement);
    }

    /**
     * Whether a game body holds {@code player} up where Minecraft's edge check found no block: under its box moved by dx, dz, within
     * {@code height} below its feet. Asked for every player that sneaks, on the server's thread too, so it answers false at once for
     * any but the Owner while a game plays.
     */
    public static boolean ownerStandsOn(Player player, double dx, double dz, float height) {
        if (playingOn == null || player != Minecraft.getInstance().player) {
            return false;
        }
        return GameBlocks.standsOn((LocalPlayer) player, dx, dz, height);
    }

    /** Notes a block that changed in the client's world, for the game's blocks. Called for every one, so it returns at once if no game. */
    public static void blockChanged(BlockPos pos) {
        if (playingOn != null) {
            GameBlocks.blockChanged(pos);
        }
    }

    @SubscribeEvent
    public static void onChunkLoad(ChunkEvent.Load event) {
        chunkChanged(event);
    }

    @SubscribeEvent
    public static void onChunkUnload(ChunkEvent.Unload event) {
        chunkChanged(event);
    }

    private static void chunkChanged(ChunkEvent event) {
        // The integrated server's levels post these too, on its own thread.
        if (event.getLevel().isClientSide() && playingOn != null) {
            GameBlocks.chunkChanged();
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (playingOn != null) {
            follow(Minecraft.getInstance(), playingOn);
        }
        EditorSession session = EditorSessions.current();
        if (session != null && session.state() != EditorSession.State.ENDED) {
            // After follow, so a game that starts now is followed from the next tick, once Minecraft has seen its screen close.
            session.drainGame(SINK);
        }
    }

    private static void follow(Minecraft minecraft, EditorSession session) {
        LocalPlayer player = minecraft.player;
        if (session.state() == EditorSession.State.ENDED) {
            // The editor quit or crashed, and its game went with it.
            clear();
        } else if (player == null || player.level().dimension() != dimension) {
            // The Owner left the world or the dimension at Play, also by respawning in another.
            end();
        } else {
            // This event fires while the world is paused too.
            if (minecraft.isPaused() != paused) {
                paused = !paused;
                session.gameSuspend(paused);
            }
            GameBlocks.tick(minecraft.level, player);
        }
    }

    /** Stops the game in the editor, as its Stop button would. The game counts as ended at once, not when the editor's stop lands. */
    static void end() {
        if (playingOn != null) {
            playingOn.stopGame();
            clear();
        }
    }

    private static void started(Minecraft minecraft, GameLink.Game game) {
        EditorSession session = EditorSessions.current();
        if (minecraft.player == null) {
            // Play pressed in the editor's own window while Minecraft shows its menus: no world to play in.
            session.stopGame();
            return;
        }
        playingOn = session;
        LocalPlayer player = minecraft.player;
        dimension = player.level().dimension();
        // Fixed at Play, so the game's objects stay put while the Owner walks among them. Under where the monitor floats, or would
        // float if it were out, so the scene starts where its editor was.
        double yaw = EditorMonitor.isOut() ? EditorMonitor.anchorYaw() : player.getYRot();
        placement = Placement.ahead(player.getX(), player.getY(), player.getZ(), yaw, ClientConfig.MONITOR_DISTANCE.get());
        GameObjectRenderer.start(game.inbox(), placement);
        GameBlocks.start(game, placement);
        paused = false;
        hidesMonitor = EditorMonitor.isOut();
        starts++;
        // Also Focus, whose screen is an EditorScreen.
        if (minecraft.screen instanceof EditorScreen) {
            minecraft.setScreen(null);
        }
    }

    private static void clear() {
        playingOn = null;
        dimension = null;
        hidesMonitor = false;
        placement = null;
        GameObjectRenderer.clear();
        GameBlocks.clear();
    }
}
