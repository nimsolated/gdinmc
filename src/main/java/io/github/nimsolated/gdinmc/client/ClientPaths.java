package io.github.nimsolated.gdinmc.client;

import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ValueTree;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.writing.ObjectPaths;
import io.github.nimsolated.gdinmc.writing.PathRules;
import io.github.nimsolated.gdinmc.writing.WriteRules;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;
import org.jetbrains.annotations.Nullable;

/**
 * Runs the Owner's games' object paths on their own client (ADR 0010), on the client tick, under {@link PathRules}. Roots:
 * {@code minecraft}, {@code level}, {@code player}, and {@code entity("<uuid>")} for an entity the client tracks. WORLD's flags say
 * whether a game may read and whether it may change values. The integrated server's objects belong to its own thread, so a step
 * that reaches one ends the path. Main thread only.
 */
final class ClientPaths {

    private static final PathRules RULES = new PathRules(ClientPaths::isModClass, List.of(MinecraftServer.class));
    private static final ObjectPaths PATHS = new ObjectPaths(RULES);
    private static final ReadRules.Bucket PATH_LIMIT = new ReadRules.Bucket(WriteRules.TICKS_PER_PATH, WriteRules.PATH_BURST);
    private static final ObjectPaths.Roots ROOTS = new ObjectPaths.Roots() {
        @Override
        public @Nullable Object named(String name) {
            Minecraft minecraft = Minecraft.getInstance();
            return switch (name) {
                case "minecraft" -> minecraft;
                case "level" -> minecraft.level;
                case "player" -> minecraft.player;
                default -> null;
            };
        }

        @Override
        public @Nullable Object entity(UUID id) {
            if (Minecraft.getInstance().level == null) {
                return null;
            }
            for (Entity entity : Minecraft.getInstance().level.entitiesForRendering()) {
                if (entity.getUUID().equals(id)) {
                    return entity;
                }
            }
            return null;
        }
    };
    /** The value trees' buffer, which grows to the largest and stays. */
    private static ByteBuffer values = ByteBuffer.allocate(256);
    /** The module names of every mod but GDinMC, once the first path asked. */
    private static @Nullable Set<String> modModules;

    private ClientPaths() {
    }

    /**
     * Runs the path op {@code op} with {@code path}, its text's UTF-8, at client tick {@code tick} with WORLD's {@code flags}, and
     * appends its ACTION_RESULTS to {@code answers}, which it returns, or a bigger copy.
     */
    static ByteBuffer run(ByteBuffer answers, int request, int op, ByteBuffer path, int flags, int tick) {
        int code;
        byte[] why = {};
        ByteBuffer tree = null;
        if (!PATH_LIMIT.take(tick)) {
            code = Actions.RATE;
        } else if ((flags & GameMessages.WORLD_CLIENT_PATHS) == 0) {
            code = Actions.PERMISSION;
        } else {
            try {
                String text = StandardCharsets.UTF_8.decode(path).toString();
                boolean writes = (flags & GameMessages.WORLD_CLIENT_PATH_WRITES) != 0;
                if (op == Actions.PATH_SET) {
                    PATHS.set(text, ROOTS, writes);
                    code = Actions.OK;
                } else {
                    tree = ValueTree.appendObject(values.clear(), PATHS.get(text, ROOTS, writes), RULES::reaches, ValueTree.MAX_BYTES);
                    code = tree != null ? Actions.OK : Actions.INVALID;
                    why = tree != null ? why : "The value is too big or too deep".getBytes(StandardCharsets.UTF_8);
                }
            } catch (ObjectPaths.Refused e) {
                code = e.code();
                why = GameMessages.cut(String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8), Actions.MAX_DETAIL_BYTES);
            }
        }
        if (tree == null) {
            return GameMessages.appendActionResult(answers, request, code, ByteBuffer.wrap(why), why.length);
        }
        values = tree;
        return GameMessages.appendActionResult(answers, request, code, tree.flip(), tree.remaining());
    }

    /** At the end of a Play. */
    static void clear() {
        PATHS.clear();
    }

    /** Whether {@code type} is another mod's own, by its module. */
    private static boolean isModClass(Class<?> type) {
        if (modModules == null) {
            Set<String> names = new HashSet<>();
            for (IModFileInfo file : ModList.get().getModFiles()) {
                names.add(file.moduleName());
            }
            names.remove(ClientPaths.class.getModule().getName());
            modModules = names;
        }
        String module = type.getModule().getName();
        return module != null && modModules.contains(module);
    }
}
