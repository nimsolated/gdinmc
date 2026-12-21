package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.EditorSession;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.GameBodies;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.Placement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.level.ChunkEvent;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The games the editor's Play runs in the world (ADR 0006), one per instance of Godot's Run Instances, each in its own slot: it clears
 * the view when the first game starts, pauses the games with the world, and stops them when the Owner leaves the world or its
 * dimension. The Play lasts until its last game ends. Main thread only.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class GamePlay {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** Game k sits this many blocks times k to the Owner's right of game 0: a chunk's width, room for a small scene each. */
    private static final int GAME_SPACING = 16;

    private static final GameLink.GameSink SINK = new GameLink.GameSink() {
        @Override
        public void gameStarted(GameLink.Game game) {
            started(Minecraft.getInstance(), game);
        }

        @Override
        public void gameEnded(GameLink.Game game, String reason) {
            ended(game);
        }
    };

    /** Per slot, the live game there, or null. */
    private static final GameBlocks[] GAMES = new GameBlocks[GameLink.MAX_GAMES];
    /** Per slot, what the live game there reads of the world, or null. */
    private static final GameWorld[] WORLDS = new GameWorld[GameLink.MAX_GAMES];
    /** Per slot, the cubes that cast the live game's shadows there, or null. */
    private static final GameCasters[] CASTERS = new GameCasters[GameLink.MAX_GAMES];
    /** The session whose editor runs the live games, or null while no game runs. */
    private static @Nullable EditorSession playingOn;
    /** The Owner's dimension at Play. */
    private static @Nullable ResourceKey<Level> dimension;
    /** Whether the games were last told to pause. A Play starts running. */
    private static boolean paused;
    private static boolean hidesMonitor;
    /** Where game 0's space sits in the world, fixed at Play, or null while no game runs. */
    private static @Nullable Placement placement;
    /** The client's chunk view centre as last set, to tell a step from a jump. */
    private static int viewCenterX;
    private static int viewCenterZ;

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

    /** The bodies of the game in {@code slot}, or null while no game is in it. */
    static @Nullable GameBodies bodies(int slot) {
        return GAMES[slot] == null ? null : GAMES[slot].bodies();
    }

    /** The view link of the game in {@code slot}, or null while no game is in it or before its view link joined. */
    static @Nullable GameLink.View view(int slot) {
        return GAMES[slot] == null ? null : GAMES[slot].game().view();
    }

    /** Where the game in {@code slot} sits in the world, or null while no game is in it. */
    static @Nullable Placement placement(int slot) {
        return GAMES[slot] == null ? null : GAMES[slot].placement();
    }

    /**
     * The movement {@code entity} makes this tick, changed by the games' bodies when it is the Owner and a game plays. Called for
     * every entity that moves, on the server's thread too, so it returns at once for any other.
     */
    public static Vec3 ownerMovement(Entity entity, Vec3 movement) {
        if (playingOn == null || entity != Minecraft.getInstance().player) {
            return movement;
        }
        // Each game changes what the one before left. They sit 16 blocks apart, so the Owner seldom meets two games' bodies at once.
        for (GameBlocks game : GAMES) {
            if (game != null) {
                movement = game.collide((LocalPlayer) entity, movement);
            }
        }
        return movement;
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
        for (GameBlocks game : GAMES) {
            if (game != null && game.standsOn((LocalPlayer) player, dx, dz, height)) {
                return true;
            }
        }
        return false;
    }

    /** Notes a block that changed in the client's world, for the games' blocks. Called for every one, so it returns at once if no game. */
    public static void blockChanged(BlockPos pos) {
        if (playingOn == null) {
            return;
        }
        for (GameBlocks game : GAMES) {
            if (game != null) {
                game.blockChanged(pos);
            }
        }
        for (GameCasters casters : CASTERS) {
            if (casters != null) {
                casters.blockChanged(pos);
            }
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
        if (!event.getLevel().isClientSide() || playingOn == null) {
            return;
        }
        ChunkPos pos = event.getChunk().getPos();
        for (GameBlocks game : GAMES) {
            if (game != null) {
                game.chunkChanged(pos.x, pos.z);
            }
        }
        for (GameCasters casters : CASTERS) {
            if (casters != null) {
                casters.chunkChanged(pos.x, pos.z);
            }
        }
    }

    /**
     * Has the games read all their blocks again when the client's view centre jumps by more than a chunk, as at a teleport. The client
     * then stops reading the chunks past its new range at once, with no unload event, and the server's forgets for them do nothing.
     * A step of one chunk keeps them in range until their forgets come.
     */
    public static void viewCenterMoved(int x, int z) {
        boolean jumped = Math.abs(x - viewCenterX) > 1 || Math.abs(z - viewCenterZ) > 1;
        viewCenterX = x;
        viewCenterZ = z;
        if (jumped) {
            chunksChanged();
        }
    }

    /** Has the games read all their blocks again, after the client's view radius changed and dropped the chunks outside it with no unload. */
    public static void chunksChanged() {
        if (playingOn == null) {
            return;
        }
        for (GameBlocks game : GAMES) {
            if (game != null) {
                game.chunksChanged();
            }
        }
        for (GameCasters casters : CASTERS) {
            if (casters != null) {
                casters.chunksChanged();
            }
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (playingOn != null) {
            follow(Minecraft.getInstance(), playingOn);
        }
        EditorSession session = EditorSessions.current();
        if (session != null && session.state() != EditorSession.State.ENDED) {
            // After follow, so a Play that starts now is followed from the next tick, once Minecraft has seen its screen close.
            session.drainGame(SINK);
        }
    }

    private static void follow(Minecraft minecraft, EditorSession session) {
        LocalPlayer player = minecraft.player;
        if (session.state() == EditorSession.State.ENDED) {
            // The editor quit or crashed, and its games went with it.
            clear();
        } else if (player == null || player.level().dimension() != dimension) {
            // The Owner left the world or the dimension at Play, also by respawning in another.
            end();
        } else {
            // This event fires while the world is paused too.
            if (minecraft.isPaused() != paused) {
                paused = !paused;
                LOGGER.debug("{} the games, as Minecraft's pause changed with the screen {}", paused ? "Suspending" : "Resuming", minecraft.screen);
                session.gameSuspend(paused);
            }
            if (!paused) {
                ServerValues.tick();
                ServerWrites.tick();
            }
            Vec3 camera = minecraft.gameRenderer.getMainCamera().getPosition();
            for (int slot = 0; slot < GAMES.length; slot++) {
                if (GAMES[slot] != null) {
                    GAMES[slot].tick(minecraft.level, player);
                    WORLDS[slot].tick(minecraft.level);
                    CASTERS[slot].tick(minecraft.level, camera);
                }
            }
            // One body for every game's actions of this tick.
            ServerWrites.send();
        }
    }

    /** Stops the games in the editor, as its Stop button would. They count as ended at once, not when the editor's stop lands. */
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
        // The game link lets no more games live than there are slots, and frees a game's slot only after its end is queued.
        int slot = 0;
        while (slot < GAMES.length && GAMES[slot] != null) {
            slot++;
        }
        if (slot == GAMES.length) {
            return;
        }
        if (playingOn == null) {
            playingOn = session;
            LocalPlayer player = minecraft.player;
            dimension = player.level().dimension();
            // Fixed at Play, so the game's objects stay put while the Owner walks among them. At the centre of the monitor's panel at
            // rest, or where it would float if it were out, so the scene starts where its editor was.
            double yaw = EditorMonitor.isOut() ? EditorMonitor.anchorYaw() : player.getYRot();
            Vec3 eyes = player.getEyePosition();
            placement = Placement.ahead(eyes.x, eyes.y, eyes.z, yaw, ClientConfig.MONITOR_DISTANCE.get());
            paused = false;
            hidesMonitor = EditorMonitor.isOut();
            if (minecraft.screen instanceof MonitorFocusScreen) {
                minecraft.setScreen(null);
            }
            ServerValues.subscribe();
        } else if (paused) {
            // A later instance joins a paused Play running; the editor pauses every game it runs.
            LOGGER.debug("Suspending the games again, as game {} joined a paused Play", slot);
            session.gameSuspend(true);
        }
        Placement at = placement.movedRight(GAME_SPACING * slot);
        // First of all, so the game knows where its cells sit before any block comes.
        game.send(GameMessages.encodePlacement(at.corner(), at.cellOrigin(), at.turns()));
        GameViewRenderer.start(slot, game, at);
        GameScreen.start(slot, game);
        GAMES[slot] = new GameBlocks(game, at);
        WORLDS[slot] = new GameWorld(game, at, GAMES[slot].cells());
        CASTERS[slot] = new GameCasters(game, at);
    }

    /** Frees what {@code game} left, if the Play still holds it, and ends the Play with its last game. */
    private static void ended(GameLink.Game game) {
        for (int slot = 0; slot < GAMES.length; slot++) {
            if (GAMES[slot] != null && GAMES[slot].game() == game) {
                free(slot);
            }
        }
        for (GameBlocks other : GAMES) {
            if (other != null) {
                return;
            }
        }
        clear();
    }

    private static void free(int slot) {
        GAMES[slot] = null;
        WORLDS[slot] = null;
        CASTERS[slot] = null;
        GameViewRenderer.end(slot);
        GameScreen.end(slot);
    }

    private static void clear() {
        if (playingOn != null) {
            ServerValues.unsubscribe();
        }
        ServerWrites.clear();
        playingOn = null;
        dimension = null;
        hidesMonitor = false;
        placement = null;
        for (int slot = 0; slot < GAMES.length; slot++) {
            free(slot);
        }
    }
}
