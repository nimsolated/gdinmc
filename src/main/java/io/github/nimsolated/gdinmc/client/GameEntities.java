package io.github.nimsolated.gdinmc.client;

import static io.github.nimsolated.gdinmc.game.EntityStates.*;
import static io.github.nimsolated.gdinmc.game.GameMessages.*;

import io.github.nimsolated.gdinmc.game.EntityStates;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.game.ItemValue;
import io.github.nimsolated.gdinmc.game.StringTable;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import java.util.ArrayList;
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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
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
 * entity with plain getters, so it builds nothing for an entity. Main thread only.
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
            return true;
        }
        // Holds no entity or level between ticks.
        entities = Collections.emptyIterator();
        entity = null;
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

    /** The client knows hunger, saturation, XP and the selected slot for the Owner only; another player's stay 0 and unknown. */
    private void readPlayer(Player player, int[] values) {
        PlayerInfo info = connection == null ? null : connection.getPlayerInfo(player.getUUID());
        values[GAME_MODE] = info == null ? 0 : strings.index(info.getGameMode(), GameType::getName);
        boolean known = player == owner;
        values[KNOWN] = known ? KNOWN_STATS | KNOWN_SLOT : 0;
        values[HUNGER] = known ? player.getFoodData().getFoodLevel() : 0;
        values[SATURATION] = known ? Float.floatToRawIntBits(player.getFoodData().getSaturationLevel()) : 0;
        values[XP_LEVEL] = known ? player.experienceLevel : 0;
        values[XP_PROGRESS] = known ? Float.floatToRawIntBits(player.experienceProgress) : 0;
        values[SELECTED_SLOT] = known ? player.getInventory().selected : 0;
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
        // The client knows the Owner's inventory only.
        if (living != owner) {
            return EQUIPMENT;
        }
        NonNullList<ItemStack> inventory = owner.getInventory().items;
        for (int slot = 0; slot < INVENTORY_SLOTS; slot++) {
            put(stacks, counts, damages, INVENTORY_SLOT + slot, inventory.get(slot));
        }
        return EQUIPMENT | INVENTORY;
    }

    private static void put(Object[] stacks, int[] counts, int[] damages, int slot, ItemStack stack) {
        stacks[slot] = stack;
        counts[slot] = stack.getCount();
        // Most of a mob's slots are empty, and an empty stack's damage would look up its components for nothing.
        damages[slot] = stack.isEmpty() ? 0 : stack.getDamageValue();
    }

    @Override
    public boolean sameItem(Object sent, Object now) {
        return ItemStack.matches((ItemStack) sent, (ItemStack) now);
    }

    /** The stack's value, with its attribute modifiers as NeoForge works them out: the stack's own, else the item's defaults. */
    @Override
    public @Nullable ItemValue item(Object held) {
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

    @Override
    public int attributes(int[] ids, double[] values) {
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

    private static int idOf(@Nullable Entity other) {
        return other == null ? -1 : other.getId();
    }

    private static String typeText(EntityType<?> type) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
    }

    private static String itemText(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
    }

    private static String poseText(Pose pose) {
        return pose.name().toLowerCase(Locale.ROOT);
    }
}
