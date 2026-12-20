package io.github.nimsolated.gdinmc.server;

import io.github.nimsolated.gdinmc.OtherMods;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ValueTree;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.writing.ObjectPaths;
import io.github.nimsolated.gdinmc.writing.PathRules;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

/**
 * Runs games' object paths on the server (ADR 0010), on the server thread, under {@link PathRules} and the config's
 * {@code serverPaths} list. Roots: {@code server}, the sender's {@code level} and {@code player}, {@code entity("<uuid>")} for an
 * entity the server pairs the sender with, and {@code static("<class name>")}. A method runs with the server's rights, so every step
 * of a player's path must be on the list. The host's needs none, since the integrated server is the host's own process.
 */
final class ServerPaths {

    private static final PathRules RULES = new PathRules(OtherMods::owns, List.of());
    private static final ObjectPaths PATHS = new ObjectPaths(RULES);
    /** The value trees' buffer, which grows to the largest and stays. */
    private static ByteBuffer values = ByteBuffer.allocate(256);
    /** The config's list as the last path saw it, and its entries as a set. A changed config gives a new list. */
    private static @Nullable List<? extends String> listedFrom;
    private static Set<String> listed = Set.of();

    private ServerPaths() {
    }

    /** What a path gave: its result code, and its detail from position to limit, a value's tree or why it was refused. */
    record Answer(int code, ByteBuffer detail) {
    }

    /**
     * Runs path op {@code op} on {@code text} for {@code player}, whom the rules let use server paths, with each step on
     * {@code list} unless {@code host}. Its detail takes at most {@code maxBytes}, and is valid until the next run.
     */
    static Answer run(ServerPlayer player, boolean host, int op, String text, List<? extends String> list, int maxBytes) {
        Roots roots = new Roots(player);
        Set<String> members = host ? null : listed(list);
        try {
            if (op == Actions.PATH_SET) {
                PATHS.set(text, roots, true, members);
                return new Answer(Actions.OK, ByteBuffer.allocate(0));
            }
            ByteBuffer tree = ValueTree.appendObject(values.clear(), PATHS.get(text, roots, true, members), RULES::reaches,
                    Math.min(maxBytes, ValueTree.MAX_BYTES));
            if (tree == null) {
                return refused(Actions.INVALID, "The value is too big or too deep", maxBytes);
            }
            values = tree;
            return new Answer(Actions.OK, tree.flip());
        } catch (ObjectPaths.Refused e) {
            return refused(e.code(), String.valueOf(e.getMessage()), maxBytes);
        }
    }

    /** At the server's stop. */
    static void clear() {
        PATHS.clear();
        listedFrom = null;
        listed = Set.of();
    }

    private static Answer refused(int code, String why, int maxBytes) {
        byte[] text = GameMessages.cut(why.getBytes(StandardCharsets.UTF_8), Math.min(maxBytes, Actions.MAX_DETAIL_BYTES));
        return new Answer(code, ByteBuffer.wrap(text));
    }

    private static Set<String> listed(List<? extends String> list) {
        if (list != listedFrom) {
            listed = Set.copyOf(list);
            listedFrom = list;
        }
        return listed;
    }

    /** The roots of one player's path. */
    private record Roots(ServerPlayer player) implements ObjectPaths.Roots {
        @Override
        public @Nullable Object named(String name) {
            return switch (name) {
                case "server" -> player.server;
                case "level" -> player.serverLevel();
                case "player" -> player;
                default -> null;
            };
        }

        @Override
        public @Nullable Object entity(UUID id) {
            Entity entity = player.serverLevel().getEntity(id);
            return entity != null && WriteRelay.pairs(player, entity) ? entity : null;
        }
    }
}
