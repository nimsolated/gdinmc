package io.github.nimsolated.gdinmc.writing;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Who may change Minecraft through their game, on the server (ADR 0010). The server config's {@code gameWrites} turns it all off.
 * Past that, the singleplayer world's or the LAN world's host may do everything, with cheats on or off, since the integrated server
 * runs in the host's own process. Everyone else needs the config's permission level, and the config's {@code writeOtherPlayers} to
 * change another player. Commands need the config's command level instead, and the host runs them at level 4. Server paths need the
 * config's server path level, and each step on the config's list, which the host needs no more than a level. Each player has a limit
 * of {@link #TYPED_OPS_PER_TICK} typed writes a tick, {@link #COMMAND_BURST} commands at once, one more every
 * {@link #TICKS_PER_COMMAND} ticks, and {@link #PATH_BURST} server paths at once, one more every {@link #TICKS_PER_PATH} ticks, also
 * counting the refused ones. Server thread only. Plain Java, so the unit tests run it without
 * the game.
 */
public final class WriteRules {

    /** [P] A player's game may make this many typed writes in one server tick. */
    public static final int TYPED_OPS_PER_TICK = 256;
    /** [P] A player's games may run one command every this many ticks, 10 a second, past a burst. */
    public static final int TICKS_PER_COMMAND = 2;
    /** [P] A player's games may run this many commands at once. */
    public static final int COMMAND_BURST = 20;
    /** [P] A player's games may run one object path a tick, 20 a second, past a burst. */
    public static final int TICKS_PER_PATH = 1;
    /** [P] A player's games may run this many object paths at once. */
    public static final int PATH_BURST = 40;
    /** The permission level of the host's commands, an owner's: their game writes everything in their own world. */
    public static final int HOST_COMMAND_LEVEL = 4;

    private final Map<UUID, Writer> writers = new HashMap<>();

    /** What the server knows of one subscriber, and what it last told them. */
    private static final class Writer {
        boolean subscribed;
        /** The WORLD flags last sent, or -1 before the first. */
        int flagsSent = -1;
        long tick = Long.MIN_VALUE;
        int typedOps;
        final ReadRules.Bucket commands = new ReadRules.Bucket(TICKS_PER_COMMAND, COMMAND_BURST);
        final ReadRules.Bucket paths = new ReadRules.Bucket(TICKS_PER_PATH, PATH_BURST);
    }

    /** Where the relay sends a subscriber's write flags. */
    public interface Out {
        void state(UUID player, int flags);
    }

    /** The server's write settings, read once per payload or tick. */
    public record Settings(boolean gameWrites, int writePermissionLevel, boolean writeOtherPlayers, int commandPermissionLevel,
            PathRules.Mode clientPaths, int serverPathLevel) {
    }

    /** WORLD's write flags for a player of permission level {@code level}, the host when {@code host}. */
    public static int flags(Settings settings, int level, boolean host) {
        return (mayWrite(settings, level, host) ? GameMessages.WORLD_WRITES : 0)
                | (mayRunCommands(settings, level, host) ? GameMessages.WORLD_COMMANDS : 0)
                | (mayUseServerPaths(settings, level, host) ? GameMessages.WORLD_SERVER_PATHS : 0)
                | clientPathFlags(settings.clientPaths(), host);
    }

    /**
     * WORLD's flags for paths on the player's own client: what the settings say, and everything for the host, whose client is the
     * server's own process. Not under {@code gameWrites}, which is about the server's world.
     */
    private static int clientPathFlags(PathRules.Mode mode, boolean host) {
        if (host || mode == PathRules.Mode.READ_WRITE) {
            return GameMessages.WORLD_CLIENT_PATHS | GameMessages.WORLD_CLIENT_PATH_WRITES;
        }
        return mode == PathRules.Mode.READ ? GameMessages.WORLD_CLIENT_PATHS : 0;
    }

    /** The permission level a command of {@code player}'s game runs at: their own, or the host's {@link #HOST_COMMAND_LEVEL}. */
    public static int commandLevel(int level, boolean host) {
        return host ? Math.max(level, HOST_COMMAND_LEVEL) : level;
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

    /** Whether a player who may write may also change another player: the host may, others as the settings say. */
    public static boolean mayChangeOtherPlayers(Settings settings, boolean host) {
        return host || settings.writeOtherPlayers();
    }

    /**
     * The result of {@code player}'s typed write at server tick {@code tick}: {@link Actions#OK} when the server goes on to apply it,
     * else why not. Every write counts against the limit, also one that is refused. Whom an entity write may target is
     * {@link #mayChangeOtherPlayers}'s to say.
     */
    public int typedWrite(UUID player, int level, boolean host, long tick, Settings settings) {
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

    /**
     * The result of {@code player}'s command at server tick {@code tick}: {@link Actions#OK} when the server goes on to run it, at
     * {@link #commandLevel}, else why not. Every command counts against the limit, also one that is refused.
     */
    public int command(UUID player, int level, boolean host, long tick, Settings settings) {
        Writer writer = writers.computeIfAbsent(player, ignored -> new Writer());
        if (!writer.commands.take(tick)) {
            return Actions.RATE;
        }
        if (!settings.gameWrites()) {
            return Actions.OFF;
        }
        return mayRunCommands(settings, level, host) ? Actions.OK : Actions.PERMISSION;
    }

    /**
     * The result of {@code player}'s server path at server tick {@code tick}: {@link Actions#OK} when the server goes on to run it, each
     * step on the config's list unless {@code player} is the host, else why not. Every path counts against the limit, also one that is
     * refused.
     */
    public int serverPath(UUID player, int level, boolean host, long tick, Settings settings) {
        Writer writer = writers.computeIfAbsent(player, ignored -> new Writer());
        if (!writer.paths.take(tick)) {
            return Actions.RATE;
        }
        if (!settings.gameWrites()) {
            return Actions.OFF;
        }
        return mayUseServerPaths(settings, level, host) ? Actions.OK : Actions.PERMISSION;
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

    private static boolean mayRunCommands(Settings settings, int level, boolean host) {
        return settings.gameWrites() && (host || level >= settings.commandPermissionLevel());
    }

    private static boolean mayUseServerPaths(Settings settings, int level, boolean host) {
        return settings.gameWrites() && (host || level >= settings.serverPathLevel());
    }
}
