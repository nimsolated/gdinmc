package io.github.nimsolated.gdinmc.server;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ServerConfig;
import io.github.nimsolated.gdinmc.network.WritePayloads;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionResultsPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionsPayload;
import io.github.nimsolated.gdinmc.network.WritePayloads.WriteStatePayload;
import io.github.nimsolated.gdinmc.protocol.Messages.ProtocolException;
import io.github.nimsolated.gdinmc.writing.Actions;
import io.github.nimsolated.gdinmc.writing.WriteRules;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.advancements.critereon.NbtPredicate;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.Clearable;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * A game changing Minecraft, on the server, dedicated or integrated (ADR 0010). It applies each action a player's client sends as
 * {@link WriteRules} decides, through the setter Minecraft's own command uses, and answers every action with its result. It tells each
 * subscriber what their games may change, at the subscribe and whenever that changes. Everything here runs on the server thread,
 * where NeoForge runs the payload handlers too.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class WriteRelay {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final WriteRules RULES = new WriteRules();
    /** Reused by every body of results, so it grows to the largest and stays. A reply copies it. */
    private static ByteBuffer results = ByteBuffer.allocate(256);
    private static boolean warned;
    private static final WriteRules.Out OUT = (player, flags) -> {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer to = server == null ? null : server.getPlayerList().getPlayer(player);
        if (to != null && to.connection.hasChannel(WriteStatePayload.TYPE)) {
            PacketDistributor.sendToPlayer(to, new WriteStatePayload(flags));
        }
    };

    private WriteRelay() {
    }

    /** From {@link ReadRelay#onSubscribe}: one subscription covers reading and writing. */
    static void onSubscribe(ServerPlayer player, boolean on) {
        RULES.subscribe(player.getUUID(), on, flags(player, settings()), OUT);
    }

    /**
     * The sender's actions. Each is answered: applied, refused, or {@link Actions#INVALID} for an op or payload this server does not
     * know. A body that breaks the format is dropped, and logged once.
     */
    public static void onActions(GameActionsPayload payload, IPayloadContext context) {
        ServerPlayer player = (ServerPlayer) context.player();
        ByteBuffer body = ByteBuffer.wrap(payload.body());
        int count;
        try {
            count = Actions.check(body);
        } catch (ProtocolException e) {
            if (!warned) {
                warned = true;
                LOGGER.warn("Dropped game actions from {} that break their format", player.getGameProfile().getName(), e);
            }
            return;
        }
        MinecraftServer server = player.server;
        WriteRules.Settings settings = settings();
        UUID uuid = player.getUUID();
        int level = server.getProfilePermissions(player.getGameProfile());
        boolean host = server.isSingleplayerOwner(player.getGameProfile());
        results = Actions.startResults(results);
        int at = body.position();
        for (int i = 0; i < count; i++) {
            int op = Actions.op(body, at);
            int bytes = Actions.payloadBytes(body, at);
            ByteBuffer slice = body.slice(at + Actions.ACTION_HEADER_BYTES, bytes).order(ByteOrder.LITTLE_ENDIAN);
            // Room for every result still to come, so the body stays under the payload's cap whatever the details are.
            int budget = WritePayloads.MAX_RESULTS_BYTES - results.position() - (count - i) * Actions.RESULT_HEADER_BYTES;
            int code;
            String detail = "";
            if (op == Actions.PATH_GET || op == Actions.PATH_SET) {
                // A client path never reaches the server: the client runs it, or refuses it before it is sent.
                code = Actions.fits(op, bytes) && slice.get(0) == Actions.SERVER_SIDE
                        ? RULES.serverPath(uuid, level, host, server.getTickCount(), settings) : Actions.INVALID;
                if (code == Actions.OK && budget <= 0) {
                    // Earlier details filled the body, so nothing could bring the value back: it does not run.
                    code = Actions.RATE;
                } else if (code == Actions.OK) {
                    ServerPaths.Answer answer = ServerPaths.run(player, host, op, text(slice, 1), ServerConfig.SERVER_PATHS.get(), budget);
                    results = Actions.appendResult(results, Actions.request(body, at), answer.code(), answer.detail());
                    at = Actions.next(body, at);
                    continue;
                }
            } else if (op == Actions.COMMAND) {
                code = Actions.fits(op, bytes) ? RULES.command(uuid, level, host, server.getTickCount(), settings) : Actions.INVALID;
                if (code == Actions.OK && budget < Actions.COMMAND_RESULT_BYTES) {
                    // Earlier details filled the body, so nothing could say what the command did: it does not run.
                    code = Actions.RATE;
                } else if (code == Actions.OK) {
                    try {
                        Ran ran = runCommand(player, WriteRules.commandLevel(level, host), text(slice, 0));
                        results = Actions.appendCommandResult(results, Actions.request(body, at), ran.success(), ran.result(), ran.output(),
                                budget);
                        at = Actions.next(body, at);
                        continue;
                    } catch (IllegalArgumentException e) {
                        code = Actions.INVALID;
                        detail = e.getMessage();
                    }
                }
            } else {
                code = Actions.fits(op, bytes) ? RULES.typedWrite(uuid, level, host, server.getTickCount(), settings) : Actions.INVALID;
                if (code == Actions.OK) {
                    try {
                        code = apply(player, WriteRules.mayChangeOtherPlayers(settings, host), op, slice);
                    } catch (RuntimeException e) {
                        code = Actions.INVALID;
                        detail = String.valueOf(e.getMessage());
                    }
                }
            }
            results = Actions.appendResult(results, Actions.request(body, at), code, detail, budget);
            at = Actions.next(body, at);
        }
        context.reply(new GameActionResultsPayload(Arrays.copyOf(results.array(), results.position())));
    }

    /**
     * Applies one of {@code player}'s actions, which the rules let through and whose payload fits its op, and gives its result. A
     * block goes into the player's level, and an entity must be one the server pairs the player with, or the player itself. Open to
     * {@link ServerStartCheck}.
     */
    static int apply(ServerPlayer player, boolean mayChangeOtherPlayers, int op, ByteBuffer payload) {
        if (op == Actions.SET_BLOCK) {
            return setBlock(player.serverLevel(), payload);
        }
        if (!Actions.targetsEntity(op)) {
            return apply(player.server, op, payload);
        }
        Entity entity = paired(player, payload.getInt(0));
        if (entity == null) {
            return Actions.NOT_FOUND;
        }
        if (!mayInvolve(player, entity, mayChangeOtherPlayers)) {
            return Actions.OTHER_PLAYER;
        }
        return applyTo(player, entity, mayChangeOtherPlayers, op, payload);
    }

    /**
     * Applies entity op {@code op} to {@code entity}, which the rules let {@code player} change. Open to {@link ServerStartCheck},
     * whose fake player the server pairs with no entity.
     */
    static int applyTo(ServerPlayer player, Entity entity, boolean mayChangeOtherPlayers, int op, ByteBuffer payload) {
        if (op >= Actions.HEALTH && op <= Actions.ARROWS) {
            return entity instanceof LivingEntity living ? applyToLiving(player, living, mayChangeOtherPlayers, op, payload)
                    : Actions.INVALID;
        }
        if (op >= Actions.GAME_MODE && op <= Actions.INVENTORY_SLOT) {
            return entity instanceof ServerPlayer target ? applyToPlayer(target, op, payload) : Actions.INVALID;
        }
        return switch (op) {
            case Actions.TELEPORT -> teleport(entity, payload.getDouble(4), payload.getDouble(12), payload.getDouble(20), entity.getYRot(),
                    entity.getXRot());
            case Actions.LOOK -> teleport(entity, entity.getX(), entity.getY(), entity.getZ(), payload.getFloat(4), payload.getFloat(8));
            case Actions.VELOCITY -> {
                Vec3 velocity = new Vec3(payload.getDouble(4), payload.getDouble(12), payload.getDouble(20));
                // Past 10 blocks a tick, as Minecraft drops a saved entity's motion, since a move gathers every block along its path.
                if (!(Math.abs(velocity.x) <= MAX_VELOCITY && Math.abs(velocity.y) <= MAX_VELOCITY && Math.abs(velocity.z) <= MAX_VELOCITY)) {
                    yield Actions.INVALID;
                }
                entity.setDeltaMovement(velocity);
                // So the server sends the new motion to the clients, the entity's own included, as a knockback does.
                entity.hurtMarked = true;
                yield Actions.OK;
            }
            case Actions.CUSTOM_NAME -> {
                if (entity instanceof Player) {
                    yield Actions.INVALID;
                }
                entity.setCustomName(payload.get(4) == 0 ? null
                        : Component.literal(StandardCharsets.UTF_8.decode(payload.slice(5, payload.limit() - 5)).toString()));
                yield Actions.OK;
            }
            case Actions.FLAG -> {
                boolean on = payload.get(5) != 0;
                switch (payload.get(4)) {
                    case Actions.GLOWING -> entity.setGlowingTag(on);
                    case Actions.INVISIBLE -> entity.setInvisible(on);
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.TICKS -> {
                int ticks = payload.getInt(5);
                if (ticks < 0) {
                    yield Actions.INVALID;
                }
                switch (payload.get(4)) {
                    case Actions.FIRE -> entity.setRemainingFireTicks(ticks);
                    case Actions.FROZEN -> entity.setTicksFrozen(ticks);
                    case Actions.AIR -> entity.setAirSupply(Math.min(ticks, entity.getMaxAirSupply()));
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.VEHICLE -> {
                if (payload.getInt(4) == -1) {
                    entity.stopRiding();
                    yield Actions.OK;
                }
                Entity vehicle = paired(player, payload.getInt(4));
                if (vehicle == null) {
                    yield Actions.NOT_FOUND;
                }
                // A forced ride checks for loops only above the vehicle, so an entity would ride itself.
                if (vehicle == entity) {
                    yield Actions.INVALID;
                }
                if (!mayInvolve(player, vehicle, mayChangeOtherPlayers)) {
                    yield Actions.OTHER_PLAYER;
                }
                // Forced, as /ride does, so a pig needs no saddle. It still refuses itself, its own passengers and a vehicle in another level.
                yield entity.startRiding(vehicle, true) ? Actions.OK : Actions.INVALID;
            }
            case Actions.LEASH -> {
                if (!(entity instanceof Leashable leashable)) {
                    yield Actions.INVALID;
                }
                if (payload.getInt(4) == -1) {
                    leashable.dropLeash(true, false);
                    yield Actions.OK;
                }
                Entity holder = paired(player, payload.getInt(4));
                if (holder == null) {
                    yield Actions.NOT_FOUND;
                }
                if (holder == entity) {
                    yield Actions.INVALID;
                }
                if (!mayInvolve(player, holder, mayChangeOtherPlayers)) {
                    yield Actions.OTHER_PLAYER;
                }
                leashable.setLeashedTo(holder, true);
                yield Actions.OK;
            }
            case Actions.MERGE_DATA -> {
                if (entity instanceof Player) {
                    yield Actions.INVALID;
                }
                CompoundTag tag;
                try {
                    tag = TagParser.parseTag(nested(text(payload, 4)));
                } catch (CommandSyntaxException e) {
                    throw new IllegalArgumentException(e.getMessage());
                }
                // As /data merge entity: into the tag the entity saves, then loaded back, keeping its UUID.
                CompoundTag merged = NbtPredicate.getEntityTagToCompare(entity).merge(tag);
                UUID uuid = entity.getUUID();
                entity.load(merged);
                entity.setUUID(uuid);
                yield Actions.OK;
            }
            case Actions.ITEM -> {
                if (!(entity instanceof ItemEntity item)) {
                    yield Actions.INVALID;
                }
                ItemStack stack = stack(player, text(payload, 8), payload.getInt(4));
                if (stack.isEmpty()) {
                    yield Actions.INVALID;
                }
                item.setItem(stack);
                yield Actions.OK;
            }
            default -> Actions.INVALID;
        };
    }

    private static int applyToLiving(ServerPlayer player, LivingEntity living, boolean mayChangeOtherPlayers, int op, ByteBuffer payload) {
        return switch (op) {
            case Actions.HEALTH -> {
                float health = payload.getFloat(4);
                if (!(health >= 0 && health < Float.POSITIVE_INFINITY)) {
                    yield Actions.INVALID;
                }
                // Health would bring back an entity that died and dropped its loot, still in the level for its death animation.
                if (living.isDeadOrDying()) {
                    throw new IllegalArgumentException("the entity is dying");
                }
                // 0 kills, so the entity dies and drops as when it is killed, rather than lying at 0 health.
                if (health == 0) {
                    living.kill();
                } else {
                    living.setHealth(health);
                }
                yield Actions.OK;
            }
            case Actions.ABSORPTION -> {
                float absorption = payload.getFloat(4);
                if (!(absorption >= 0 && absorption < Float.POSITIVE_INFINITY)) {
                    yield Actions.INVALID;
                }
                // Minecraft caps it at an attribute that is 0 without an effect, so a quiet cap would leave a game wondering.
                if (absorption > living.getMaxAbsorption()) {
                    throw new IllegalArgumentException("over the entity's minecraft:generic.max_absorption of " + living.getMaxAbsorption());
                }
                living.setAbsorptionAmount(absorption);
                yield Actions.OK;
            }
            case Actions.DAMAGE -> {
                float amount = payload.getFloat(4);
                if (!(amount > 0 && amount < Float.POSITIVE_INFINITY)) {
                    yield Actions.INVALID;
                }
                // False where Minecraft ignores the damage, such as on a creative player or an invulnerable mob.
                yield living.hurt(living.damageSources().generic(), amount) ? Actions.OK : Actions.INVALID;
            }
            case Actions.ATTRIBUTE_BASE -> {
                double value = payload.getDouble(4);
                AttributeInstance attribute = living.getAttribute(registered(BuiltInRegistries.ATTRIBUTE, text(payload, 12), "attribute"));
                if (attribute == null || !Double.isFinite(value)) {
                    yield Actions.INVALID;
                }
                attribute.setBaseValue(value);
                yield Actions.OK;
            }
            case Actions.ADD_EFFECT -> {
                int ticks = payload.getInt(4);
                Holder<MobEffect> effect = registered(BuiltInRegistries.MOB_EFFECT, text(payload, 9), "effect");
                if (ticks < MobEffectInstance.INFINITE_DURATION || ticks == 0) {
                    yield Actions.INVALID;
                }
                // False, as /effect fails, where the entity cannot take it or already has it stronger.
                yield living.addEffect(new MobEffectInstance(effect, ticks, Byte.toUnsignedInt(payload.get(8)))) ? Actions.OK
                        : Actions.INVALID;
            }
            case Actions.REMOVE_EFFECT -> {
                living.removeEffect(registered(BuiltInRegistries.MOB_EFFECT, text(payload, 4), "effect"));
                yield Actions.OK;
            }
            case Actions.TARGET -> {
                if (!(living instanceof Mob mob)) {
                    yield Actions.INVALID;
                }
                if (payload.getInt(4) == -1) {
                    mob.setTarget(null);
                    yield Actions.OK;
                }
                Entity target = paired(player, payload.getInt(4));
                if (target == null) {
                    yield Actions.NOT_FOUND;
                }
                if (!mayInvolve(player, target, mayChangeOtherPlayers)) {
                    yield Actions.OTHER_PLAYER;
                }
                if (target == mob || !(target instanceof LivingEntity livingTarget)) {
                    yield Actions.INVALID;
                }
                mob.setTarget(livingTarget);
                yield Actions.OK;
            }
            case Actions.EQUIPMENT -> {
                int slot = Byte.toUnsignedInt(payload.get(4));
                if (slot >= SLOTS.length) {
                    yield Actions.INVALID;
                }
                living.setItemSlot(SLOTS[slot], stack(player, text(payload, 9), payload.getInt(5)));
                yield Actions.OK;
            }
            case Actions.BABY -> {
                boolean baby = payload.get(4) != 0;
                if (!(living instanceof Mob mob)) {
                    yield Actions.INVALID;
                }
                // Most mobs have no baby, and Mob.setBaby then does nothing.
                mob.setBaby(baby);
                yield mob.isBaby() == baby ? Actions.OK : Actions.INVALID;
            }
            case Actions.ARROWS -> {
                int arrows = payload.getInt(4);
                if (arrows < 0) {
                    yield Actions.INVALID;
                }
                living.setArrowCount(arrows);
                yield Actions.OK;
            }
            default -> Actions.INVALID;
        };
    }

    private static int applyToPlayer(ServerPlayer target, int op, ByteBuffer payload) {
        return switch (op) {
            case Actions.GAME_MODE -> {
                int id = Byte.toUnsignedInt(payload.get(4));
                if (id > GameType.SPECTATOR.getId()) {
                    yield Actions.INVALID;
                }
                target.setGameMode(GameType.byId(id));
                yield Actions.OK;
            }
            case Actions.FOOD -> {
                float value = payload.getFloat(5);
                if (!(value >= 0 && value <= MAX_FOOD)) {
                    yield Actions.INVALID;
                }
                switch (payload.get(4)) {
                    case Actions.HUNGER -> {
                        if (value != Math.floor(value)) {
                            yield Actions.INVALID;
                        }
                        target.getFoodData().setFoodLevel((int) value);
                    }
                    case Actions.SATURATION -> target.getFoodData().setSaturation(value);
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.XP -> {
                float value = payload.getFloat(5);
                switch (payload.get(4)) {
                    case Actions.XP_LEVEL -> {
                        if (!(value >= 0 && value <= MAX_XP_LEVEL && value == Math.floor(value))) {
                            yield Actions.INVALID;
                        }
                        target.setExperienceLevels((int) value);
                    }
                    case Actions.XP_PROGRESS -> {
                        if (!(value >= 0 && value < 1)) {
                            yield Actions.INVALID;
                        }
                        // As /xp set points, which keeps the level and sends the bar.
                        target.setExperiencePoints(Math.round(value * target.getXpNeededForNextLevel()));
                    }
                    default -> {
                        yield Actions.INVALID;
                    }
                }
                yield Actions.OK;
            }
            case Actions.SELECTED_SLOT -> {
                int slot = Byte.toUnsignedInt(payload.get(4));
                if (!Inventory.isHotbarSlot(slot)) {
                    yield Actions.INVALID;
                }
                target.getInventory().selected = slot;
                target.connection.send(new ClientboundSetCarriedItemPacket(slot));
                yield Actions.OK;
            }
            case Actions.INVENTORY_SLOT -> {
                int slot = Byte.toUnsignedInt(payload.get(4));
                if (slot >= target.getInventory().getContainerSize()) {
                    yield Actions.INVALID;
                }
                target.getInventory().setItem(slot, stack(target, text(payload, 9), payload.getInt(5)));
                yield Actions.OK;
            }
            default -> Actions.INVALID;
        };
    }

    /** Whether a write of {@code player}'s may involve {@code other}: another player only where the rules let it change other players. */
    private static boolean mayInvolve(ServerPlayer player, Entity other, boolean mayChangeOtherPlayers) {
        return !(other instanceof ServerPlayer) || other == player || mayChangeOtherPlayers;
    }

    /** What a command gave: whether it succeeded, its result, and the text it sent its source, a line for each message. */
    record Ran(boolean success, int result, String output) {
    }

    /**
     * Runs {@code command} as {@code player} at permission level {@code level}, as the player typing it would, and keeps its text for
     * the game instead of the player's chat. On a dedicated server the log names the player, and operators see it as they see any
     * operator's command. Text nested too deep throws, as a text that does not parse does. Open to {@link ServerStartCheck}.
     */
    static Ran runCommand(ServerPlayer player, int level, String command) {
        String text = nested(command);
        boolean dedicated = player.server.isDedicatedServer();
        Capture capture = new Capture(dedicated);
        boolean[] success = {false};
        int[] result = {0};
        CommandSourceStack source = player.createCommandSourceStack().withSource(capture).withPermission(level)
                .withCallback((ok, value) -> {
                    success[0] = ok;
                    result[0] = value;
                });
        if (dedicated) {
            LOGGER.info("{}'s game runs a command: {}", player.getGameProfile().getName(), text);
        }
        // The command has run, its callback and its text with it, when this returns.
        player.server.getCommands().performPrefixedCommand(source, text);
        return new Ran(success[0], result[0], capture.output.toString());
    }

    /** A command's source that keeps what the command says, up to what a result's detail holds. */
    private static final class Capture implements CommandSource {
        private final boolean informAdmins;
        final StringBuilder output = new StringBuilder();

        Capture(boolean informAdmins) {
            this.informAdmins = informAdmins;
        }

        @Override
        public void sendSystemMessage(Component message) {
            // A UTF-8 byte per char at the least, so past the detail's bytes nothing more would be sent.
            if (output.length() < Actions.MAX_DETAIL_BYTES) {
                if (!output.isEmpty()) {
                    output.append('\n');
                }
                output.append(message.getString());
            }
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        /** Only on a dedicated server: in singleplayer the host's chat would echo each of their game's commands. */
        @Override
        public boolean shouldInformAdmins() {
            return informAdmins;
        }
    }

    /** The UTF-8 text from {@code from} to the payload's end. */
    private static String text(ByteBuffer payload, int from) {
        return StandardCharsets.UTF_8.decode(payload.slice(from, payload.limit() - from)).toString();
    }

    /** {@code text}, which a parser that recurses on brackets may take. A deeper one throws, as a text that does not parse does. */
    private static String nested(String text) {
        if (!Actions.nestingWithin(text, Actions.MAX_NESTING)) {
            throw new IllegalArgumentException("nested more than " + Actions.MAX_NESTING + " levels deep");
        }
        return text;
    }

    /** The registry entry with id {@code id}. An unknown one throws, naming the {@code kind}. */
    private static <T> Holder<T> registered(Registry<T> registry, String id, String kind) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return (location == null ? Optional.<Holder.Reference<T>>empty() : registry.getHolder(location))
                .orElseThrow(() -> new IllegalArgumentException("no " + kind + " " + id));
    }

    /** {@code count} of the item in {@code text}, as {@code /give} takes it. A count of 0 gives the empty stack, and a count past the item's stack throws. */
    private static ItemStack stack(ServerPlayer player, String text, int count) {
        if (count < 0) {
            throw new IllegalArgumentException("count " + count);
        }
        try {
            StringReader reader = new StringReader(nested(text));
            ItemParser.ItemResult item = new ItemParser(player.server.registryAccess()).parse(reader);
            if (reader.canRead()) {
                throw new IllegalArgumentException("text after the item: " + reader.getRemaining());
            }
            // The flag checks the count: an oversized stack would fail Minecraft's codec, 1 to 99, when the world saves.
            return new ItemInput(item.item(), item.components()).createItemStack(count, true);
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    /** EQUIPMENT's slots by their number in {@link Actions}. */
    private static final EquipmentSlot[] SLOTS = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.FEET, EquipmentSlot.LEGS,
            EquipmentSlot.CHEST, EquipmentSlot.HEAD, EquipmentSlot.BODY};
    private static final float MAX_FOOD = 20;
    /** The highest level whose total XP points, as Minecraft adds them up for the player, still fit in an int. */
    private static final float MAX_XP_LEVEL = 21_863;

    /** The most a write may set an entity's velocity to along each axis, in blocks a tick. */
    private static final double MAX_VELOCITY = 10;

    /** The entity with network id {@code id} in {@code player}'s level, if it is the player or the server pairs the player with it. */
    private static @Nullable Entity paired(ServerPlayer player, int id) {
        Entity entity = player.serverLevel().getEntity(id);
        return entity != null && pairs(player, entity) ? entity : null;
    }

    /** Whether {@code entity}, in {@code player}'s level, is the player or one the server pairs the player with. */
    static boolean pairs(ServerPlayer player, Entity entity) {
        return entity == player || player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(entity).contains(player);
    }

    /** Moves and turns {@code entity} in its level as {@code /tp} does. */
    private static int teleport(Entity entity, double x, double y, double z, float yaw, float pitch) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                || !Level.isInSpawnableBounds(BlockPos.containing(x, y, z))) {
            return Actions.INVALID;
        }
        if (!entity.teleportTo((ServerLevel) entity.level(), x, y, z, Set.of(), Mth.wrapDegrees(yaw), Mth.wrapDegrees(pitch))) {
            return Actions.INVALID;
        }
        if (entity instanceof LivingEntity living) {
            living.setYBodyRot(Mth.wrapDegrees(yaw));
        }
        // As /tp: a teleport ends a fall and a mob's path.
        if (!(entity instanceof LivingEntity living) || !living.isFallFlying()) {
            entity.setDeltaMovement(entity.getDeltaMovement().multiply(1, 0, 1));
            entity.setOnGround(true);
        }
        if (entity instanceof PathfinderMob mob) {
            mob.getNavigation().stop();
        }
        return Actions.OK;
    }

    /** Sets a block as {@code /setblock} does, where the level has the chunk loaded. A text that does not parse throws its reason. */
    private static int setBlock(ServerLevel level, ByteBuffer payload) {
        BlockPos pos = new BlockPos(payload.getInt(0), payload.getInt(4), payload.getInt(8));
        BlockState state;
        try {
            state = BlockStateParser.parseForBlock(level.holderLookup(Registries.BLOCK),
                    StandardCharsets.UTF_8.decode(payload.slice(12, payload.limit() - 12)).toString(), false).blockState();
        } catch (CommandSyntaxException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
        if (level.isOutsideBuildHeight(pos) || !level.isLoaded(pos)) {
            return Actions.NOT_FOUND;
        }
        // As /setblock: a container's items go with it rather than drop.
        Clearable.tryClear(level.getBlockEntity(pos));
        level.setBlock(pos, state, Block.UPDATE_CLIENTS);
        level.blockUpdated(pos, state.getBlock());
        return Actions.OK;
    }

    /** Applies one action to the world as a whole, whose payload fits its op, and gives its result. Open to {@link ServerStartCheck}. */
    static int apply(MinecraftServer server, int op, ByteBuffer payload) {
        switch (op) {
            case Actions.SET_TIME -> {
                long dayTime = payload.getLong(0);
                if (dayTime < 0) {
                    return Actions.INVALID;
                }
                // As the time command sets it, on every level, then at once to every client rather than at the next second.
                for (ServerLevel level : server.getAllLevels()) {
                    level.setDayTime(dayTime);
                }
                server.forceTimeSynchronization();
            }
            case Actions.SET_WEATHER -> {
                int kind = Byte.toUnsignedInt(payload.get(0));
                int ticks = payload.getInt(1);
                if (kind > Actions.THUNDER || ticks < -1) {
                    return Actions.INVALID;
                }
                // As the weather command sets it, with its default durations.
                ServerLevel overworld = server.overworld();
                if (kind == Actions.CLEAR) {
                    overworld.setWeatherParameters(ticks == -1 ? ServerLevel.RAIN_DELAY.sample(overworld.getRandom()) : ticks, 0, false, false);
                } else {
                    int duration = ticks != -1 ? ticks
                            : (kind == Actions.RAIN ? ServerLevel.RAIN_DURATION : ServerLevel.THUNDER_DURATION).sample(overworld.getRandom());
                    overworld.setWeatherParameters(0, duration, true, kind == Actions.THUNDER);
                }
            }
            default -> {
                return Actions.INVALID;
            }
        }
        return Actions.OK;
    }

    /** A changed permission level or config reaches each subscriber within a tick. */
    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        WriteRules.Settings settings = settings();
        for (ServerPlayer player : event.getServer().getPlayerList().getPlayers()) {
            RULES.update(player.getUUID(), flags(player, settings), OUT);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        RULES.logout(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RULES.clear();
        ServerPaths.clear();
    }

    private static int flags(ServerPlayer player, WriteRules.Settings settings) {
        MinecraftServer server = player.server;
        return WriteRules.flags(settings, server.getProfilePermissions(player.getGameProfile()),
                server.isSingleplayerOwner(player.getGameProfile()));
    }

    private static WriteRules.Settings settings() {
        return new WriteRules.Settings(ServerConfig.GAME_WRITES.get(), ServerConfig.WRITE_PERMISSION_LEVEL.get(),
                ServerConfig.WRITE_OTHER_PLAYERS.get(), ServerConfig.COMMAND_PERMISSION_LEVEL.get(), ServerConfig.CLIENT_PATHS.get(),
                ServerConfig.SERVER_PATH_LEVEL.get());
    }
}
