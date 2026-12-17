package io.github.nimsolated.gdinmc.client;

import static io.github.nimsolated.gdinmc.game.EntityStates.*;
import static io.github.nimsolated.gdinmc.game.GameMessages.*;

import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ItemValue;
import io.github.nimsolated.gdinmc.game.StringTable;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.Holder;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.Leashable;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.VehicleEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.GameType;
import org.jetbrains.annotations.Nullable;

/**
 * Reads the client level's entities, the Owner among them, for one game's {@link EntityStates}. A tick makes one iterator and reads each
 * entity with plain getters, so it builds nothing for an entity. What the server sent about an entity in {@link ServerValues} comes
 * first: effects, every attribute, a mob's target, and another player's stats and inventory. Main thread only.
 */
final class GameEntities implements EntityStates.Reader {

    /** EQUIPMENT's slots in their bit order, kept since {@code values()} copies its array on each call. */
    private static final EquipmentSlot[] EQUIPMENT_ORDER = {EquipmentSlot.MAINHAND, EquipmentSlot.OFFHAND, EquipmentSlot.HEAD,
            EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    /** The attributes the server sends a client, the only ones whose values a client knows. Built once. */
    private static final List<Holder.Reference<Attribute>> SYNCED_ATTRIBUTES = BuiltInRegistries.ATTRIBUTE.holders()
            .filter(attribute -> attribute.value().isClientSyncable()).toList();

    private final StringTable strings;
    private Iterator<Entity> entities = Collections.emptyIterator();
    private @Nullable Entity entity;
    /** What the server sent about {@link #entity}, or null. */
    private EntityValues.@Nullable Values server;
    private @Nullable Player owner;
    private @Nullable ClientPacketListener connection;

    GameEntities(StringTable strings) {
        this.strings = strings;
    }

    /** Starts a walk through {@code level}'s entities, for one scan. */
    GameEntities start(ClientLevel level) {
        Minecraft minecraft = Minecraft.getInstance();
        owner = minecraft.player;
        connection = minecraft.getConnection();
        entities = level.entitiesForRendering().iterator();
        return this;
    }

    @Override
    public boolean next() {
        if (entities.hasNext()) {
            entity = entities.next();
            server = ServerValues.of(entity.getId());
            return true;
        }
        // Holds no entity or level between ticks.
        entities = Collections.emptyIterator();
        entity = null;
        server = null;
        owner = null;
        connection = null;
        return false;
    }

    @Override
    public int id() {
        return entity.getId();
    }

    @Override
    public long uuidMost() {
        return entity.getUUID().getMostSignificantBits();
    }

    @Override
    public long uuidLeast() {
        return entity.getUUID().getLeastSignificantBits();
    }

    @Override
    public int kind() {
        return entity instanceof Player ? KIND_PLAYER
                : entity instanceof LivingEntity ? KIND_LIVING : entity instanceof ItemEntity ? KIND_ITEM : KIND_ENTITY;
    }

    @Override
    public int type() {
        return strings.index(entity.getType(), GameEntities::typeText);
    }

    /**
     * Living entities, boats and minecarts are solid, and every other entity is only detected. The Owner has its own body there, and a
     * spectator has none. shortcut: read once, so a player who turns spectator while tracked keeps a body; the server stops tracking
     * one for an Owner who is no spectator, so only a spectating Owner can see it.
     */
    @Override
    public int body() {
        if (entity == owner || entity.isSpectator()) {
            return BODY_NONE;
        }
        return entity instanceof LivingEntity || entity instanceof VehicleEntity ? BODY_SOLID : BODY_DETECTED;
    }

    @Override
    public int read(double[] move, int[] values, int[] passengers) {
        move[0] = entity.getX();
        move[1] = entity.getY();
        move[2] = entity.getZ();
        // A client keeps no velocity for other players and mobs, but the level sets the old position before each tick.
        move[3] = entity.getX() - entity.xo;
        move[4] = entity.getY() - entity.yo;
        move[5] = entity.getZ() - entity.zo;
        move[6] = entity.getYRot();
        move[7] = entity.getXRot();
        move[8] = entity.getYHeadRot();
        int flags = (entity.onGround() ? FLAG_ON_GROUND : 0) | (entity.isSprinting() ? FLAG_SPRINTING : 0)
                | (entity.isInvisible() ? FLAG_INVISIBLE : 0) | (entity.isCurrentlyGlowing() ? FLAG_GLOWING : 0)
                | (entity.isOnFire() ? FLAG_BURNING : 0) | (entity.getTicksFrozen() > 0 ? FLAG_FREEZING : 0)
                | (entity.isInWater() ? FLAG_IN_WATER : 0) | (entity.isInLava() ? FLAG_IN_LAVA : 0) | (entity == owner ? FLAG_OWNER : 0);
        values[POSE] = strings.index(entity.getPose(), GameEntities::poseText);
        values[WIDTH] = Float.floatToRawIntBits(entity.getBbWidth());
        values[HEIGHT] = Float.floatToRawIntBits(entity.getBbHeight());
        values[AIR] = entity.getAirSupply();
        values[VEHICLE] = idOf(entity.getVehicle());
        values[LEASH_HOLDER] = idOf(entity instanceof Leashable leashable ? leashable.getLeashHolder() : null);
        if (entity instanceof LivingEntity living) {
            flags |= (living.isBaby() ? FLAG_BABY : 0) | (living.isDeadOrDying() ? FLAG_DEAD : 0);
            values[HEALTH] = Float.floatToRawIntBits(living.getHealth());
            values[MAX_HEALTH] = Float.floatToRawIntBits(living.getMaxHealth());
            values[ABSORPTION] = Float.floatToRawIntBits(living.getAbsorptionAmount());
            values[ARMOR] = living.getArmorValue();
            values[ARROWS] = living.getArrowCount();
            values[TARGET_ID] = server == null ? -1 : server.target;
        }
        if (entity instanceof Player player) {
            readPlayer(player, values);
        }
        values[FLAGS] = flags;
        List<Entity> riders = entity.getPassengers();
        int count = Math.min(riders.size(), MAX_PASSENGERS);
        for (int i = 0; i < count; i++) {
            passengers[i] = riders.get(i).getId();
        }
        return count;
    }

    /**
     * The client knows hunger, saturation, XP and the selected slot for the Owner only. Another player's come from the server when it
     * lets players read each other, and else stay 0 and unknown.
     */
    private void readPlayer(Player player, int[] values) {
        PlayerInfo info = connection == null ? null : connection.getPlayerInfo(player.getUUID());
        values[GAME_MODE] = info == null ? 0 : strings.index(info.getGameMode(), GameType::getName);
        int[] stats = player == owner || server == null ? null : server.stats;
        if (player == owner) {
            values[HUNGER] = player.getFoodData().getFoodLevel();
            values[SATURATION] = Float.floatToRawIntBits(player.getFoodData().getSaturationLevel());
            values[XP_LEVEL] = player.experienceLevel;
            values[XP_PROGRESS] = Float.floatToRawIntBits(player.experienceProgress);
            values[SELECTED_SLOT] = player.getInventory().selected;
        } else if (stats != null) {
            values[HUNGER] = stats[EntityValues.HUNGER];
            values[SATURATION] = stats[EntityValues.SATURATION];
            values[XP_LEVEL] = stats[EntityValues.XP_LEVEL];
            values[XP_PROGRESS] = stats[EntityValues.XP_PROGRESS];
            values[SELECTED_SLOT] = stats[EntityValues.SELECTED_SLOT];
        } else {
            Arrays.fill(values, HUNGER, SELECTED_SLOT + 1, 0);
        }
        values[KNOWN] = player == owner || stats != null ? KNOWN_STATS | KNOWN_SLOT : 0;
    }

    /**
     * Entity.getName copies a custom name on each call and ItemEntity's builds one, so this gives what each is made from: a player's
     * profile name, the custom name, a dropped item's stack, or else the name itself, which for most entities is their type's.
     */
    @Override
    public Object name() {
        if (entity instanceof Player player) {
            return player.getGameProfile().getName();
        }
        Component custom = entity.getCustomName();
        if (custom != null) {
            return custom;
        }
        return entity instanceof ItemEntity item ? item.getItem() : entity.getName();
    }

    @Override
    public @Nullable Object customName() {
        return entity.getCustomName();
    }

    @Override
    public String text(Object name) {
        return switch (name) {
            case String text -> text;
            case ItemStack stack -> Component.translatable(stack.getDescriptionId()).getString();
            default -> ((Component) name).getString();
        };
    }

    @Override
    public String playerName() {
        return ((Player) entity).getGameProfile().getName();
    }

    @Override
    public int items(Object[] stacks, int[] counts, int[] damages) {
        if (entity instanceof ItemEntity item) {
            put(stacks, counts, damages, STACK_SLOT, item.getItem());
            return STACK;
        }
        LivingEntity living = (LivingEntity) entity;
        for (int slot = 0; slot < EQUIPMENT_SLOTS; slot++) {
            put(stacks, counts, damages, slot, living.getItemBySlot(EQUIPMENT_ORDER[slot]));
        }
        if (living == owner) {
            NonNullList<ItemStack> inventory = owner.getInventory().items;
            for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
                put(stacks, counts, damages, INVENTORY_SLOT + slot, inventory.get(slot));
            }
            return EQUIPMENT | INVENTORY;
        }
        // The client knows the Owner's inventory only, and another player's comes from the server when it lets players read each other.
        ItemValue[] inventory = living instanceof Player && server != null ? server.inventory : null;
        if (inventory == null) {
            return EQUIPMENT;
        }
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            ItemValue item = inventory[slot];
            if (item == null) {
                put(stacks, counts, damages, INVENTORY_SLOT + slot, ItemStack.EMPTY);
            } else {
                // A slot's value stays the same object until the server sends a new one.
                stacks[INVENTORY_SLOT + slot] = item;
                counts[INVENTORY_SLOT + slot] = item.count();
                damages[INVENTORY_SLOT + slot] = item.damage();
            }
        }
        return EQUIPMENT | INVENTORY;
    }

    private static void put(Object[] stacks, int[] counts, int[] damages, int slot, ItemStack stack) {
        stacks[slot] = stack;
        counts[slot] = stack.getCount();
        // Most of a mob's slots are empty, and an empty stack's damage would look up its components for nothing.
        damages[slot] = stack.isEmpty() ? 0 : stack.getDamageValue();
    }

    /** A new value from the server is a change, as the server sends a slot only when its items changed. */
    @Override
    public boolean sameItem(Object sent, Object now) {
        return sent instanceof ItemStack was && now instanceof ItemStack is && ItemStack.matches(was, is);
    }

    /** The stack's value, with its attribute modifiers as NeoForge works them out: the stack's own, else the item's defaults. */
    @Override
    public @Nullable ItemValue item(Object held) {
        if (held instanceof ItemValue value) {
            return fromServer(value);
        }
        ItemStack stack = (ItemStack) held;
        if (stack.isEmpty()) {
            return null;
        }
        List<ItemValue.Enchantment> enchantments = new ArrayList<>();
        for (Object2IntMap.Entry<Holder<Enchantment>> entry : stack.getTagEnchantments().entrySet()) {
            enchantments.add(new ItemValue.Enchantment(strings.index(entry.getKey(), Holder::getRegisteredName), entry.getIntValue()));
        }
        List<ItemValue.Modifier> modifiers = new ArrayList<>();
        for (ItemAttributeModifiers.Entry entry : stack.getAttributeModifiers().modifiers()) {
            AttributeModifier modifier = entry.modifier();
            modifiers.add(new ItemValue.Modifier(strings.index(entry.attribute(), Holder::getRegisteredName), modifier.amount(),
                    strings.index(modifier.operation(), AttributeModifier.Operation::getSerializedName),
                    strings.index(entry.slot(), EquipmentSlotGroup::getSerializedName)));
        }
        return new ItemValue(strings.index(stack.getItem(), GameEntities::itemText), stack.getCount(),
                GameMessages.nameBytes(stack.getHoverName().getString()), stack.getDamageValue(), stack.getMaxDamage(), enchantments,
                modifiers);
    }

    /**
     * An item the server sent, its registry ids and ordinals turned into string indices. An id this client's registries lack is left
     * out, and an unknown item reads as air.
     */
    private ItemValue fromServer(ItemValue value) {
        List<ItemValue.Enchantment> enchantments = new ArrayList<>();
        if (connection != null) {
            Registry<Enchantment> registry = connection.registryAccess().registryOrThrow(Registries.ENCHANTMENT);
            for (ItemValue.Enchantment sent : value.enchantments()) {
                Enchantment enchantment = registry.byId(sent.id());
                if (enchantment != null) {
                    enchantments.add(new ItemValue.Enchantment(strings.index(enchantment, key -> registry.getKey(key).toString()),
                            sent.level()));
                }
            }
        }
        List<ItemValue.Modifier> modifiers = new ArrayList<>();
        AttributeModifier.Operation[] operations = AttributeModifier.Operation.values();
        EquipmentSlotGroup[] groups = EquipmentSlotGroup.values();
        for (ItemValue.Modifier sent : value.modifiers()) {
            Attribute attribute = BuiltInRegistries.ATTRIBUTE.byId(sent.attribute());
            if (attribute != null && sent.operation() >= 0 && sent.operation() < operations.length && sent.slot() >= 0
                    && sent.slot() < groups.length) {
                modifiers.add(new ItemValue.Modifier(strings.index(attribute, GameEntities::attributeText), sent.amount(),
                        strings.index(operations[sent.operation()], AttributeModifier.Operation::getSerializedName),
                        strings.index(groups[sent.slot()], EquipmentSlotGroup::getSerializedName)));
            }
        }
        return new ItemValue(strings.index(BuiltInRegistries.ITEM.byId(value.id()), GameEntities::itemText), value.count(), value.name(),
                value.damage(), value.maxDamage(), enchantments, modifiers);
    }

    /** The server's attributes, every one the entity has, else the client's, which are only those the server sends every client. */
    @Override
    public int attributes(int[] ids, double[] values) {
        int[] serverIds = server == null ? null : server.attributeIds;
        if (serverIds != null) {
            int count = 0;
            for (int i = 0; i < serverIds.length && count < ids.length; i++) {
                Attribute attribute = BuiltInRegistries.ATTRIBUTE.byId(serverIds[i]);
                if (attribute != null) {
                    ids[count] = strings.index(attribute, GameEntities::attributeText);
                    values[count++] = server.attributeValues[i];
                }
            }
            return count;
        }
        AttributeMap attributes = ((LivingEntity) entity).getAttributes();
        int count = 0;
        for (int i = 0; i < SYNCED_ATTRIBUTES.size() && count < ids.length; i++) {
            Holder<Attribute> attribute = SYNCED_ATTRIBUTES.get(i);
            if (attributes.hasAttribute(attribute)) {
                ids[count] = strings.index(attribute, Holder::getRegisteredName);
                values[count++] = attributes.getValue(attribute);
            }
        }
        return count;
    }

    /** The effects the server sent, or -1 while it sent none. An effect this client's registry lacks is left out. */
    @Override
    public int effects(int[] effects) {
        int[] sent = server == null ? null : server.effects;
        if (sent == null) {
            return -1;
        }
        int count = 0;
        for (int i = 0; i < sent.length && 3 * count < effects.length; i += EntityValues.EFFECT_INTS) {
            MobEffect effect = BuiltInRegistries.MOB_EFFECT.byId(sent[i]);
            if (effect != null) {
                effects[3 * count] = strings.index(effect, GameEntities::effectText);
                effects[3 * count + 1] = sent[i + 1];
                effects[3 * count + 2] = sent[i + 2];
                count++;
            }
        }
        return count;
    }

    private static int idOf(@Nullable Entity other) {
        return other == null ? -1 : other.getId();
    }

    private static String typeText(EntityType<?> type) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
    }

    private static String itemText(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static String attributeText(Attribute attribute) {
        return BuiltInRegistries.ATTRIBUTE.getKey(attribute).toString();
    }

    private static String effectText(MobEffect effect) {
        return BuiltInRegistries.MOB_EFFECT.getKey(effect).toString();
    }

    private static String poseText(Pose pose) {
        return pose.name().toLowerCase(Locale.ROOT);
    }
}
