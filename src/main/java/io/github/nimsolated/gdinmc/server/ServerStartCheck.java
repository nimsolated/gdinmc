package io.github.nimsolated.gdinmc.server;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ValueTree;
import io.github.nimsolated.gdinmc.network.ReadPayloads.EntityValuesPayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.SavedDataPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionResultsPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionsPayload;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.writing.WriteRules;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.ServerLevelData;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

/**
 * Dev tool for {@code ./gradlew runServerCheck}: once a dedicated server with GDinMC has started, it sends a pig's server values
 * through the relay's own reader and the payload's codec, and the pig's saved data through the relay's own capped writer and its
 * payload's codec, and a game's time and weather through both write payloads' codecs and the relay's applier, which then must find
 * neither an unloaded chunk nor an entity the server does not pair the player with, then must run a command as a host's game. It logs a
 * line for each that worked, and stops the server. The task fails without all four lines, as when the mod loads a client-only class on the server: mod
 * loading then fails and the server still exits with code 0. Nothing happens unless the server is started with {@code -Dgdinmc.serverCheck=true}, which only that task sets.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class ServerStartCheck {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("gdinmc.serverCheck");
    private static final byte[] TRUE_TREE = {ValueTree.BOOL, 1};

    private ServerStartCheck() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        if (ENABLED) {
            MinecraftServer server = event.getServer();
            String failure = serverValuesRoundTrip(server);
            if (failure == null) {
                LOGGER.info("[server check] Server values round-trip");
            } else {
                LOGGER.error("Server values did not survive the round-trip: {}", failure);
            }
            failure = savedDataRoundTrip(server);
            if (failure == null) {
                LOGGER.info("[server check] Saved data round-trip");
            } else {
                LOGGER.error("Saved data did not survive the round-trip: {}", failure);
            }
            failure = writesRoundTrip(server);
            if (failure == null) {
                LOGGER.info("[server check] Writes round-trip");
            } else {
                LOGGER.error("Writes did not survive the round-trip: {}", failure);
            }
            LOGGER.info("[server check] The dedicated server started with GDinMC; stopping it");
            server.halt(false);
        }
    }

    /**
     * Gives a pig that no level holds slowness III for 600 ticks, makes its {@code entity_values} body as a subscriber's own entry, and
     * reads it back after the payload's codec wrote and read it with the server's registries. Gives what went wrong, or null.
     */
    private static String serverValuesRoundTrip(MinecraftServer server) {
        Pig pig = EntityType.PIG.create(server.overworld());
        if (pig == null) {
            return "no pig";
        }
        pig.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 600, 2));
        // The pig stands in for the subscriber, whose own entry needs no tracked set.
        ReadRelay.ServerReader reader = new ReadRelay.ServerReader() {
            @Override
            public int subscriber(UUID player) {
                return pig.getId();
            }

            @Override
            public int entity(int id) {
                return look(pig);
            }
        };
        List<byte[]> bodies = new ArrayList<>();
        ReadRules.Out out = new ReadRules.Out() {
            @Override
            public void state(UUID player, boolean serverValues) {
            }

            @Override
            public void values(UUID player, byte[] body) {
                bodies.add(body);
            }
        };
        ReadRules rules = new ReadRules();
        UUID nobody = new UUID(0, 0);
        rules.subscribe(nobody, true, true, out);
        rules.tick(0, true, false, reader, out);
        if (bodies.size() != 1) {
            return bodies.size() + " payloads";
        }
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
        EntityValuesPayload.CODEC.encode(buffer, new EntityValuesPayload(bodies.getFirst()));
        EntityValuesPayload decoded = EntityValuesPayload.CODEC.decode(buffer);
        Int2ObjectMap<EntityValues.Values> values = new Int2ObjectOpenHashMap<>();
        EntityValues.read(decoded.body(), values);
        EntityValues.Values read = values.get(pig.getId());
        int slowness = BuiltInRegistries.MOB_EFFECT.getId(MobEffects.MOVEMENT_SLOWDOWN.value());
        int ends = (int) (server.overworld().getGameTime() + 600);
        if (read == null || !Arrays.equals(read.effects, new int[] {slowness, 2, ends})) {
            return "effects " + (read == null ? null : Arrays.toString(read.effects));
        }
        int followRange = BuiltInRegistries.ATTRIBUTE.getId(Attributes.FOLLOW_RANGE.value());
        if (read.attributeIds == null || Arrays.stream(read.attributeIds).noneMatch(id -> id == followRange)) {
            return "no follow range among " + Arrays.toString(read.attributeIds);
        }
        return read.target == -1 ? null : "target " + read.target;
    }

    /**
     * Sends a body of two actions, day 1 at 18000 and thunder for 600 ticks, through {@code game_actions}' codec, applies each as the
     * relay would, sends the results through {@code game_action_results}' codec, and checks both results and the overworld. Gives what
     * went wrong, or null.
     */
    private static String writesRoundTrip(MinecraftServer server) {
        ByteBuffer body = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 2);
        body.putInt(7).put((byte) Actions.SET_TIME).putShort((short) 8).putLong(24000 + 18000);
        body.putInt(8).put((byte) Actions.SET_WEATHER).putShort((short) 5).put((byte) Actions.THUNDER).putInt(600);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        GameActionsPayload.CODEC.encode(buffer, new GameActionsPayload(Arrays.copyOf(body.array(), body.position())));
        ByteBuffer received = ByteBuffer.wrap(GameActionsPayload.CODEC.decode(buffer).body());
        ByteBuffer results = Actions.startResults(ByteBuffer.allocate(16));
        try {
            int count = Actions.check(received);
            for (int i = 0, at = received.position(); i < count; i++, at = Actions.next(received, at)) {
                int code = WriteRelay.apply(server, Actions.op(received, at),
                        received.slice(at + Actions.ACTION_HEADER_BYTES, Actions.payloadBytes(received, at)).order(ByteOrder.LITTLE_ENDIAN));
                results = Actions.appendResult(results, Actions.request(received, at), code, "", 0);
            }
        } catch (ProtocolException e) {
            return e.getMessage();
        }
        GameActionResultsPayload.CODEC.encode(buffer.clear(), new GameActionResultsPayload(Arrays.copyOf(results.array(), results.position())));
        ByteBuffer back = ByteBuffer.wrap(GameActionResultsPayload.CODEC.decode(buffer).body()).order(ByteOrder.LITTLE_ENDIAN);
        // Two results: request 7 ok with no detail, then request 8 ok with no detail.
        ByteBuffer expected = ByteBuffer.allocate(2 + 2 * Actions.RESULT_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).putShort((short) 2)
                .putInt(7).put((byte) Actions.OK).putInt(0).putInt(8).put((byte) Actions.OK).putInt(0).flip();
        if (!back.equals(expected)) {
            return "results of %d bytes, not the two ok results".formatted(back.remaining());
        }
        ServerLevelData weather = server.getWorldData().overworldData();
        if (server.overworld().getDayTime() != 42000 || !weather.isThundering() || weather.getThunderTime() != 600) {
            return "day time %d, thundering %b for %d".formatted(server.overworld().getDayTime(), weather.isThundering(),
                    weather.getThunderTime());
        }
        String failure = notFound(server.overworld());
        return failure != null ? failure : commands(server);
    }

    /**
     * Runs a command as the host's game does, at level 4, for a fake player: {@code time set 1000} must succeed with the result 1000 and
     * set the time, and a command Minecraft cannot parse must fail with text. Gives what went wrong, or null.
     */
    private static String commands(MinecraftServer server) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(server.overworld());
        WriteRelay.Ran time = WriteRelay.runCommand(player, WriteRules.HOST_COMMAND_LEVEL, "/time set 1000");
        if (!time.success() || time.result() != 1000 || server.overworld().getDayTime() != 1000) {
            return "time set 1000 gave %s with the day time at %d".formatted(time, server.overworld().getDayTime());
        }
        WriteRelay.Ran bad = WriteRelay.runCommand(player, WriteRules.HOST_COMMAND_LEVEL, "setblock nowhere");
        return bad.success() || bad.output().isEmpty() ? "a command Minecraft cannot parse gave " + bad : serverPaths(server);
    }

    /**
     * Runs the docs' server path for a fake player, who is not the host: with the config's empty list it is refused and keepInventory
     * stays off, and with its four members listed it turns keepInventory on and reads it back. Gives what went wrong, or null, and
     * leaves keepInventory off.
     */
    private static String serverPaths(MinecraftServer server) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(server.overworld());
        String rule = "level.getGameRules().getRule(static(\"net.minecraft.world.level.GameRules\").RULE_KEEPINVENTORY)";
        ServerPaths.Answer unlisted = ServerPaths.run(player, false, Actions.PATH_GET, rule + ".set(true, server)", List.of(),
                Actions.MAX_DETAIL_BYTES);
        if (unlisted.code() != Actions.PERMISSION || server.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY)) {
            return "an unlisted server path gave code %d".formatted(unlisted.code());
        }
        List<String> listed = List.of("net.minecraft.world.level.Level#getGameRules", "net.minecraft.world.level.GameRules#getRule",
                "net.minecraft.world.level.GameRules#RULE_KEEPINVENTORY", "net.minecraft.world.level.GameRules$BooleanValue#set",
                "net.minecraft.world.level.GameRules$BooleanValue#get");
        ServerPaths.Answer set = ServerPaths.run(player, false, Actions.PATH_GET, rule + ".set(true, server)", listed,
                Actions.MAX_DETAIL_BYTES);
        boolean on = server.getGameRules().getBoolean(GameRules.RULE_KEEPINVENTORY);
        ServerPaths.Answer read = ServerPaths.run(player, false, Actions.PATH_GET, rule + ".get()", listed, Actions.MAX_DETAIL_BYTES);
        byte[] value = new byte[read.detail().remaining()];
        read.detail().get(value);
        server.getGameRules().getRule(GameRules.RULE_KEEPINVENTORY).set(false, server);
        // A void method's value is null, and true reads back as its value tree: BOOL, then 1.
        return set.code() == Actions.OK && on && read.code() == Actions.OK && Arrays.equals(value, TRUE_TREE) ? null
                : "a listed server path gave codes %d and %d, keepInventory %b and %s".formatted(set.code(), read.code(), on,
                        Arrays.toString(value));
    }

    /**
     * Applies blocks and an entity change for a fake player, whom the chunk map pairs with no entity: the block at the spawn is set, one
     * far past the loaded chunks and every entity change are not found, and a block Minecraft does not know throws. Gives what went
     * wrong, or null, and leaves the spawn's block and no pig behind.
     */
    private static String notFound(ServerLevel level) {
        ServerPlayer player = FakePlayerFactory.getMinecraft(level);
        BlockPos spawn = level.getSharedSpawnPos();
        BlockState before = level.getBlockState(spawn);
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            return "no pig";
        }
        pig.moveTo(spawn.getX() + 0.5, spawn.getY(), spawn.getZ() + 0.5);
        level.addFreshEntity(pig);
        try {
            List<Integer> codes = List.of(WriteRelay.apply(player, false, Actions.SET_BLOCK, block(spawn, "minecraft:gold_block")),
                    WriteRelay.apply(player, false, Actions.SET_BLOCK, block(spawn.offset(1 << 20, 0, 0), "minecraft:gold_block")),
                    WriteRelay.apply(player, false, Actions.FLAG, action(pig.getId(), (byte) Actions.GLOWING, (byte) 1)),
                    WriteRelay.apply(player, false, Actions.FLAG, action(-5, (byte) Actions.GLOWING, (byte) 1)));
            boolean gold = level.getBlockState(spawn).is(Blocks.GOLD_BLOCK);
            if (!codes.equals(List.of(Actions.OK, Actions.NOT_FOUND, Actions.NOT_FOUND, Actions.NOT_FOUND)) || !gold || pig.hasGlowingTag()) {
                return "codes %s, gold at the spawn %b, the pig glowing %b".formatted(codes, gold, pig.hasGlowingTag());
            }
            try {
                WriteRelay.apply(player, false, Actions.SET_BLOCK, block(spawn, "minecraft:no_such_block"));
                return "an unknown block parsed";
            } catch (IllegalArgumentException expected) {
                return livingAndPlayers(level, player);
            }
        } finally {
            pig.discard();
            level.setBlock(spawn, before, Block.UPDATE_CLIENTS);
        }
    }

    private static ByteBuffer block(BlockPos pos, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(12 + bytes.length).order(ByteOrder.LITTLE_ENDIAN).putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ())
                .put(bytes).flip();
    }

    /**
     * Applies living and player changes straight to a pig and to {@code player}, past the pairing, and checks what they changed. The
     * player's own merge must be refused. Gives what went wrong, or null.
     */
    private static String livingAndPlayers(ServerLevel level, ServerPlayer player) {
        Pig pig = EntityType.PIG.create(level);
        if (pig == null) {
            return "no pig";
        }
        int id = pig.getId();
        int self = player.getId();
        List<Integer> codes = List.of(
                WriteRelay.applyTo(player, pig, false, Actions.ATTRIBUTE_BASE, action(id, 30.0, "minecraft:generic.max_health")),
                WriteRelay.applyTo(player, pig, false, Actions.HEALTH, action(id, 25f)),
                WriteRelay.applyTo(player, pig, false, Actions.DAMAGE, action(id, 5f)),
                WriteRelay.applyTo(player, pig, false, Actions.ATTRIBUTE_BASE, action(id, 4.0, "minecraft:generic.max_absorption")),
                WriteRelay.applyTo(player, pig, false, Actions.ABSORPTION, action(id, 4f)),
                WriteRelay.applyTo(player, pig, false, Actions.ADD_EFFECT, action(id, 600, (byte) 2, "minecraft:slowness")),
                WriteRelay.applyTo(player, pig, false, Actions.EQUIPMENT, action(id, (byte) Actions.HEAD, 1, "minecraft:diamond_helmet")),
                WriteRelay.applyTo(player, pig, false, Actions.BABY, action(id, (byte) 1)),
                WriteRelay.applyTo(player, pig, false, Actions.ARROWS, action(id, 2)),
                WriteRelay.applyTo(player, pig, false, Actions.MERGE_DATA, action(id, "{NoAI:1b}")),
                WriteRelay.applyTo(player, player, false, Actions.MERGE_DATA, action(self, "{NoAI:1b}")),
                WriteRelay.applyTo(player, player, false, Actions.GAME_MODE, action(self, (byte) 1)),
                WriteRelay.applyTo(player, player, false, Actions.FOOD, action(self, (byte) Actions.HUNGER, 7f)),
                WriteRelay.applyTo(player, player, false, Actions.XP, action(self, (byte) Actions.XP_LEVEL, 5f)),
                WriteRelay.applyTo(player, player, false, Actions.SELECTED_SLOT, action(self, (byte) 3)),
                WriteRelay.applyTo(player, player, false, Actions.INVENTORY_SLOT, action(self, (byte) 8, 5, "minecraft:golden_apple")));
        try {
            WriteRelay.applyTo(player, player, false, Actions.INVENTORY_SLOT, action(self, (byte) 7, 65, "minecraft:golden_apple"));
            return "65 golden apples made one stack";
        } catch (IllegalArgumentException expected) {
            // Refused, as /give refuses a stack past the item's own.
        }
        List<Integer> expected = new ArrayList<>(Collections.nCopies(codes.size(), Actions.OK));
        expected.set(10, Actions.INVALID);
        MobEffectInstance slowness = pig.getEffect(MobEffects.MOVEMENT_SLOWDOWN);
        ItemStack apples = player.getInventory().getItem(8);
        List<Object> state = List.of(pig.getAttributeBaseValue(Attributes.MAX_HEALTH), pig.getHealth(), pig.getAbsorptionAmount(),
                slowness == null ? "none" : slowness.getAmplifier() + "/" + slowness.getDuration(),
                pig.getItemBySlot(EquipmentSlot.HEAD).is(Items.DIAMOND_HELMET), pig.isBaby(), pig.getArrowCount(), pig.isNoAi(),
                player.gameMode.getGameModeForPlayer(), player.getFoodData().getFoodLevel(), player.experienceLevel,
                player.getInventory().selected, apples.is(Items.GOLDEN_APPLE) ? apples.getCount() : 0);
        List<Object> wanted = List.of(30.0, 20f, 4f, "2/600", true, true, 2, true, GameType.CREATIVE, 7, 5, 3, 5);
        if (!codes.equals(expected) || !state.equals(wanted)) {
            return "codes %s, state %s".formatted(codes, state);
        }
        return null;
    }

    /** An entity action's payload: {@code id}, then each field little-endian, a String as UTF-8. */
    private static ByteBuffer action(int id, Object... fields) {
        ByteBuffer payload = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN).putInt(id);
        for (Object field : fields) {
            switch (field) {
                case Byte value -> payload.put(value);
                case Integer value -> payload.putInt(value);
                case Float value -> payload.putFloat(value);
                case Double value -> payload.putDouble(value);
                case String value -> payload.put(value.getBytes(StandardCharsets.UTF_8));
                default -> throw new IllegalArgumentException(field.getClass().getName());
            }
        }
        return payload.flip();
    }

    /**
     * Writes the saved data of a pig with 5 health that no level holds as the relay would answer it, sends it through the payload's
     * codec, and checks that the bytes came back whole, that they read back with the pig's health and uuid, and that the game gets a
     * value tree of them. Then the pig carries 512 KiB more, and the relay must write nothing. Gives what went wrong, or null.
     */
    private static String savedDataRoundTrip(MinecraftServer server) {
        Pig pig = EntityType.PIG.create(server.overworld());
        if (pig == null) {
            return "no pig";
        }
        pig.setHealth(5);
        byte[] sent = ReadRelay.savedData(pig);
        FriendlyByteBuf buffer = new FriendlyByteBuf(Unpooled.buffer());
        SavedDataPayload.CODEC.encode(buffer, new SavedDataPayload(7, sent));
        SavedDataPayload decoded = SavedDataPayload.CODEC.decode(buffer);
        if (decoded.request() != 7 || sent.length == 0 || !Arrays.equals(sent, decoded.data())) {
            return "%d bytes for request %d".formatted(decoded.data().length, decoded.request());
        }
        CompoundTag read;
        try {
            read = CompoundTag.TYPE.load(new DataInputStream(new ByteArrayInputStream(decoded.data())), NbtAccounter.unlimitedHeap());
        } catch (IOException e) {
            return e.toString();
        }
        if (read.getFloat("Health") != 5 || !read.hasUUID("UUID") || !pig.getUUID().equals(read.getUUID("UUID"))) {
            return "read back " + read;
        }
        ByteBuffer answer = GameMessages.appendSavedData(ByteBuffer.allocate(0), 7, decoded.data());
        // The found byte, after the length, the type, the request and the kind.
        if (answer.get(10) != 1) {
            return "no value tree";
        }
        // NeoForge saves an entity's persistent data with it, so now the pig's tag writes more than the cap.
        pig.getPersistentData().putByteArray("filler", new byte[ReadRules.MAX_SAVED_DATA_BYTES]);
        return ReadRelay.savedData(pig).length == 0 ? null : "saved data past the cap";
    }
}
