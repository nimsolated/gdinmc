package io.github.nimsolated.gdinmc.server;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ServerConfig;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ItemValue;
import io.github.nimsolated.gdinmc.network.ReadPayloads.EntityValuesPayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.ReadStatePayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.ReadSubscribePayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.SavedDataPayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.SavedDataRequestPayload;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.server.ServerLifecycleHooks;
import org.jetbrains.annotations.Nullable;

/**
 * A game reading Minecraft, on the server, dedicated or integrated (ADR 0007): it keeps each player's tracked entities as the server
 * pairs them, and each tick {@link ReadRules} sends subscribers what changed of the values only the server knows. The server
 * config's {@code serverValues} and {@code readOtherPlayers} decide what goes. It answers a subscriber's saved-data requests as
 * {@link ReadRules#savedData} decides. Everything here runs on the server thread, where NeoForge runs the payload handlers too.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class ReadRelay {

    private static final ReadRules RULES = new ReadRules();
    private static final byte[] NO_DATA = {};
    /** Made at the first saved data, and reused. */
    private static @Nullable CappedBytes savedData;
    private static final ServerReader READER = new ServerReader();
    private static final ReadRules.Out OUT = new ReadRules.Out() {
        @Override
        public void state(UUID player, boolean serverValues) {
            send(player, new ReadStatePayload(serverValues));
        }

        @Override
        public void values(UUID player, byte[] body) {
            send(player, new EntityValuesPayload(body));
        }
    };

    private ReadRelay() {
    }

    /** The sender is the connection's player: the payload names nobody. */
    public static void onSubscribe(ReadSubscribePayload payload, IPayloadContext context) {
        RULES.subscribe(context.player().getUUID(), payload.on(), ServerConfig.SERVER_VALUES.get(), OUT);
        WriteRelay.onSubscribe((ServerPlayer) context.player(), payload.on());
    }

    /**
     * The sender asks for an entity's saved data. Its id is only looked up, in the sender's own level, and the server's own pairing
     * of the two is checked again before anything is read.
     */
    public static void onSavedDataRequest(SavedDataRequestPayload payload, IPayloadContext context) {
        ServerPlayer player = (ServerPlayer) context.player();
        Entity entity = player.serverLevel().getEntity(payload.entity());
        int verdict = RULES.savedData(player.getUUID(), player.getId(), payload.entity(), entity instanceof Player,
                player.server.getTickCount(), ServerConfig.SERVER_VALUES.get(), ServerConfig.READ_OTHER_PLAYERS.get());
        if (verdict == ReadRules.IGNORE) {
            return;
        }
        byte[] data = NO_DATA;
        if (verdict == ReadRules.ANSWER && entity != null && (entity == player
                || player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(entity).contains(player))) {
            data = savedData(entity);
        }
        context.reply(new SavedDataPayload(payload.request(), data));
    }

    /**
     * {@code entity}'s saved data as its tag writes it, or nothing past {@link ReadRules#MAX_SAVED_DATA_BYTES}: the bytes written
     * decide, not NbtAccounter's estimate. Open to {@link ServerStartCheck}.
     */
    static byte[] savedData(Entity entity) {
        if (savedData == null) {
            savedData = new CappedBytes();
        }
        savedData.count = 0;
        try {
            entity.saveWithoutId(new CompoundTag()).write(new DataOutputStream(savedData));
        } catch (IOException e) {
            return NO_DATA;
        }
        return Arrays.copyOf(savedData.bytes, savedData.count);
    }

    /** The pairing itself, so the tracked set is exact. Kept for every player with the channel, so a later subscribe has it. */
    @SubscribeEvent
    public static void onStartTracking(PlayerEvent.StartTracking event) {
        if (event.getEntity() instanceof ServerPlayer player && player.connection.hasChannel(EntityValuesPayload.TYPE)) {
            RULES.track(player.getUUID(), event.getTarget().getId(), true);
        }
    }

    @SubscribeEvent
    public static void onStopTracking(PlayerEvent.StopTracking event) {
        RULES.track(event.getEntity().getUUID(), event.getTarget().getId(), false);
    }

    /** The client made a new player, which forgot what the old one had: the player's own values go again. */
    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        RULES.respawned(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        RULES.respawned(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        READER.server = event.getServer();
        RULES.tick(event.getServer().getTickCount(), ServerConfig.SERVER_VALUES.get(), ServerConfig.READ_OTHER_PLAYERS.get(), READER,
                OUT);
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        RULES.logout(event.getEntity().getUUID());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        RULES.clear();
        READER.server = null;
    }

    private static void send(UUID to, CustomPacketPayload payload) {
        MinecraftServer server = ServerLifecycleHooks.getCurrentServer();
        ServerPlayer player = server == null ? null : server.getPlayerList().getPlayer(to);
        if (player != null && player.connection.hasChannel(payload.type())) {
            PacketDistributor.sendToPlayer(player, payload);
        }
    }

    /** Keeps what a tag writes, and fails past the cap rather than grow, so a huge tag costs no more than the cap. */
    private static final class CappedBytes extends OutputStream {
        final byte[] bytes = new byte[ReadRules.MAX_SAVED_DATA_BYTES];
        int count;

        @Override
        public void write(int b) throws IOException {
            room(1);
            bytes[count++] = (byte) b;
        }

        @Override
        public void write(byte[] from, int offset, int length) throws IOException {
            room(length);
            System.arraycopy(from, offset, bytes, count, length);
            count += length;
        }

        private void room(int length) throws IOException {
            if (length > bytes.length - count) {
                throw new IOException("Saved data past " + bytes.length + " bytes");
            }
        }
    }

    /**
     * Reads the server's entities with plain getters, ids as registry ids, so a tick builds nothing but an iterator for an entity with
     * effects and the items of a slot that changed. Open to {@link ServerStartCheck}, which reads an entity no level holds.
     */
    static class ServerReader implements ReadRules.Reader {

        /** Every attribute, built at the first read, once the registry is whole. */
        private static @Nullable List<Holder.Reference<Attribute>> allAttributes;

        @Nullable MinecraftServer server;
        private @Nullable Level level;
        private @Nullable Entity entity;

        @Override
        public int subscriber(UUID player) {
            ServerPlayer found = server == null ? null : server.getPlayerList().getPlayer(player);
            level = found == null ? null : found.level();
            return found == null ? -1 : found.getId();
        }

        @Override
        public int entity(int id) {
            return look(level == null ? null : level.getEntity(id));
        }

        /** Steps to {@code found}, and gives its kind. */
        final int look(@Nullable Entity found) {
            entity = found;
            return found instanceof Player ? ReadRules.PLAYER : found instanceof Mob ? ReadRules.MOB
                    : found instanceof LivingEntity ? ReadRules.LIVING : ReadRules.NONE;
        }

        @Override
        public int effects(int[] effects) {
            Map<Holder<MobEffect>, MobEffectInstance> active = ((LivingEntity) entity).getActiveEffectsMap();
            if (active.isEmpty()) {
                return 0;
            }
            long now = entity.level().getGameTime();
            int count = 0;
            for (MobEffectInstance effect : active.values()) {
                if (EntityValues.EFFECT_INTS * count == effects.length) {
                    break;
                }
                int at = EntityValues.EFFECT_INTS * count++;
                effects[at] = BuiltInRegistries.MOB_EFFECT.getId(effect.getEffect().value());
                effects[at + 1] = effect.getAmplifier();
                // The tick it ends at stays the same while it counts down, so a running effect is sent once.
                effects[at + 2] = effect.isInfiniteDuration() ? -1 : (int) (now + effect.getDuration());
            }
            return count;
        }

        @Override
        public int attributes(int[] ids, double[] values) {
            if (allAttributes == null) {
                allAttributes = BuiltInRegistries.ATTRIBUTE.holders().toList();
            }
            AttributeMap attributes = ((LivingEntity) entity).getAttributes();
            int count = 0;
            for (int i = 0; i < allAttributes.size() && count < ids.length; i++) {
                Holder.Reference<Attribute> attribute = allAttributes.get(i);
                if (attributes.hasAttribute(attribute)) {
                    ids[count] = BuiltInRegistries.ATTRIBUTE.getId(attribute.value());
                    values[count++] = attributes.getValue(attribute);
                }
            }
            return count;
        }

        @Override
        public int target() {
            LivingEntity target = ((Mob) entity).getTarget();
            return target == null ? -1 : target.getId();
        }

        @Override
        public void stats(int[] stats) {
            Player player = (Player) entity;
            stats[EntityValues.HUNGER] = player.getFoodData().getFoodLevel();
            stats[EntityValues.SATURATION] = Float.floatToRawIntBits(player.getFoodData().getSaturationLevel());
            stats[EntityValues.XP_LEVEL] = player.experienceLevel;
            stats[EntityValues.XP_PROGRESS] = Float.floatToRawIntBits(player.experienceProgress);
            stats[EntityValues.SELECTED_SLOT] = player.getInventory().selected;
        }

        @Override
        public void inventory(Object[] stacks, int[] counts, int[] damages) {
            NonNullList<ItemStack> items = ((Player) entity).getInventory().items;
            for (int slot = 0; slot < GameMessages.INVENTORY_SLOTS; slot++) {
                ItemStack stack = items.get(slot);
                stacks[slot] = stack;
                counts[slot] = stack.getCount();
                damages[slot] = stack.isEmpty() ? 0 : stack.getDamageValue();
            }
        }

        @Override
        public boolean sameItem(Object sent, Object now) {
            return ItemStack.matches((ItemStack) sent, (ItemStack) now);
        }

        /**
         * The stack's compact value, never the stack: its ids are registry ids, the modifiers' operation and slot group their ordinals,
         * and its name is in the server's language, cut to {@link GameMessages#MAX_NAME_BYTES}.
         */
        @Override
        public @Nullable ItemValue item(Object held) {
            ItemStack stack = (ItemStack) held;
            if (stack.isEmpty()) {
                return null;
            }
            Registry<Enchantment> registry = entity.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            List<ItemValue.Enchantment> enchantments = new ArrayList<>();
            for (Object2IntMap.Entry<Holder<Enchantment>> entry : stack.getTagEnchantments().entrySet()) {
                enchantments.add(new ItemValue.Enchantment(registry.getId(entry.getKey().value()), entry.getIntValue()));
            }
            List<ItemValue.Modifier> modifiers = new ArrayList<>();
            for (ItemAttributeModifiers.Entry entry : stack.getAttributeModifiers().modifiers()) {
                AttributeModifier modifier = entry.modifier();
                modifiers.add(new ItemValue.Modifier(BuiltInRegistries.ATTRIBUTE.getId(entry.attribute().value()), modifier.amount(),
                        modifier.operation().ordinal(), entry.slot().ordinal()));
            }
            return new ItemValue(BuiltInRegistries.ITEM.getId(stack.getItem()), stack.getCount(),
                    GameMessages.nameBytes(stack.getHoverName().getString()), stack.getDamageValue(), stack.getMaxDamage(), enchantments,
                    modifiers);
        }
    }
}
