package io.github.nimsolated.gdinmc.server;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.network.ReadPayloads.EntityValuesPayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.SavedDataPayload;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import io.netty.buffer.Unpooled;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.Pig;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import org.slf4j.Logger;

/**
 * Dev tool for {@code ./gradlew runServerCheck}: once a dedicated server with GDinMC has started, it sends a pig's server values
 * through the relay's own reader and the payload's codec, and the pig's saved data through the relay's own capped writer and its
 * payload's codec, logs a line for each that worked, and stops the server. The task fails without all three lines, as when the mod loads a client-only class on the server: mod loading then fails and the server still exits
 * with code 0. Nothing happens unless the server is started with {@code -Dgdinmc.serverCheck=true}, which only that task sets.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.DEDICATED_SERVER)
public final class ServerStartCheck {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final boolean ENABLED = Boolean.getBoolean("gdinmc.serverCheck");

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
