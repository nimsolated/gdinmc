package io.github.nimsolated.gdinmc.writing;

import io.github.nimsolated.gdinmc.game.GameMessages;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Who may change Minecraft through their game, on the server (ADR 0010). The server config's {@code gameWrites} turns it all off.
 * Past that, the singleplayer world's or the LAN world's host may do everything, with cheats on or off, since the integrated server
 * runs in the host's own process. Everyone else needs the config's permission level. Each player has a limit of
 * {@link #TYPED_OPS_PER_TICK} typed writes a tick, also counting the refused ones. Server thread only. Plain Java, so the unit tests
 * run it without the game.
 */
public final class WriteRules {

    /** [P] A player's game may make this many typed writes in one server tick. */
    public static final int TYPED_OPS_PER_TICK = 256;

    private final Map<UUID, Writer> writers = new HashMap<>();

    /** What the server knows of one subscriber, and what it last told them. */
    private static final class Writer {
        boolean subscribed;
        /** The WORLD flags last sent, or -1 before the first. */
        int flagsSent = -1;
        long tick = Long.MIN_VALUE;
        int typedOps;
    }

    /** Where the relay sends a subscriber's write flags. */
    public interface Out {
        void state(UUID player, int flags);
    }

    /** The server's write settings, read once per payload or tick. */
    public record Settings(boolean gameWrites, int writePermissionLevel) {
    }

    /** WORLD's write flags for a player of permission level {@code level}, the host when {@code host}. */
    public static int flags(Settings settings, int level, boolean host) {
        return mayWrite(settings, level, host) ? GameMessages.WORLD_WRITES : 0;
    }

    /** {@code player}'s game starts or stops reading and writing Minecraft. A start tells them the flags they have now. */
    public void subscribe(UUID player, boolean on, int flags, Out out) {
        Writer writer = writers.computeIfAbsent(player, ignored -> new Writer());
        writer.subscribed = on;
        if (on) {
            writer.flagsSent = flags;
            out.state(player, flags);
        }
    }

    /** Tells {@code player} their flags when they changed since the last time, as when an operator changed their level. */
    public void update(UUID player, int flags, Out out) {
        Writer writer = writers.get(player);
        if (writer != null && writer.subscribed && writer.flagsSent != flags) {
            writer.flagsSent = flags;
            out.state(player, flags);
        }
    }

    /**
     * The result of {@code player}'s typed write to the world as a whole, such as the time or the weather, at server tick {@code tick}:
     * {@link Actions#OK} when the server applies it, else why not. Every write counts against the limit, also one that is refused.
     */
    public int worldWrite(UUID player, int level, boolean host, long tick, Settings settings) {
        Writer writer = writers.computeIfAbsent(player, ignored -> new Writer());
        if (writer.tick != tick) {
            writer.tick = tick;
            writer.typedOps = 0;
        }
        if (++writer.typedOps > TYPED_OPS_PER_TICK) {
            return Actions.RATE;
        }
        if (!settings.gameWrites()) {
            return Actions.OFF;
        }
        return mayWrite(settings, level, host) ? Actions.OK : Actions.PERMISSION;
    }

    public void logout(UUID player) {
        writers.remove(player);
    }

    public void clear() {
        writers.clear();
    }

    private static boolean mayWrite(Settings settings, int level, boolean host) {
        return settings.gameWrites() && (host || level >= settings.writePermissionLevel());
    }
}
