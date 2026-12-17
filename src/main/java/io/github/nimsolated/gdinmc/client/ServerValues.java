package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.network.ReadPayloads.ReadSubscribePayload;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * The last values the server sent about each entity (ADR 0007), for every game's {@link GameEntities} to read, so a game that starts
 * later has them without asking again. The client subscribes while a Play runs, on a server that has GDinMC. Values are dropped on
 * unsubscribe, logout, respawn, a change of dimension, a changed server state and when their entity leaves the level, and the server
 * sends anew what is still there. Main thread only, where NeoForge runs the payload handlers.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class ServerValues {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Int2ObjectOpenHashMap<EntityValues.Values> VALUES = new Int2ObjectOpenHashMap<>();
    private static boolean subscribed;
    /** Whether the server said it sends its values. */
    private static boolean on;
    private static boolean warned;

    private ServerValues() {
    }

    /** Whether the server sends its values to this client now: WORLD's server flag. */
    static boolean on() {
        return on;
    }

    /** What the server sent about entity {@code id}, or null when nothing yet or the server sends nothing. */
    static EntityValues.@Nullable Values of(int id) {
        return on ? VALUES.get(id) : null;
    }

    /** At a Play's first game. A server without GDinMC has no channel, and its games read only what the client knows. */
    static void subscribe() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (!subscribed && connection != null && connection.hasChannel(ReadSubscribePayload.TYPE)) {
            subscribed = true;
            PacketDistributor.sendToServer(new ReadSubscribePayload(true));
        }
    }

    /** At the end of a Play, also when the world was left first. */
    static void unsubscribe() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (subscribed && connection != null && connection.hasChannel(ReadSubscribePayload.TYPE)) {
            PacketDistributor.sendToServer(new ReadSubscribePayload(false));
        }
        subscribed = false;
        on = false;
        VALUES.clear();
    }

    public static void state(boolean serverValues) {
        // The server sends everything again after it tells a state.
        VALUES.clear();
        on = subscribed && serverValues;
    }

    /** A body the server sent. One that breaks the format is dropped from the entry it breaks at, and logged once. */
    public static void received(byte[] body) {
        if (!subscribed) {
            return;
        }
        try {
            EntityValues.read(body, VALUES);
        } catch (IllegalArgumentException e) {
            if (!warned) {
                warned = true;
                LOGGER.warn("Dropped server values that break their format", e);
            }
        }
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        // The integrated server's levels post this too, on its own thread.
        if (event.getLevel().isClientSide()) {
            VALUES.remove(event.getEntity().getId());
        }
    }

    /** A respawn or a change of dimension: the server tracks everything anew, and sends the player's own values again. */
    @SubscribeEvent
    public static void onClone(ClientPlayerNetworkEvent.Clone event) {
        VALUES.clear();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        subscribed = false;
        on = false;
        VALUES.clear();
    }
}
