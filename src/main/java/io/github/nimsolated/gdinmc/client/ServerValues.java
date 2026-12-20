package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.network.ReadPayloads.ReadSubscribePayload;
import io.github.nimsolated.gdinmc.network.ReadPayloads.SavedDataRequestPayload;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.util.Iterator;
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
 * sends anew what is still there. It also asks the server for saved data on behalf of the games, keeps each request until its
 * answer comes, and answers null in its place after {@link #SAVED_DATA_TICKS} ticks. Main thread only, where NeoForge runs the payload
 * handlers.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class ServerValues {

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Int2ObjectOpenHashMap<EntityValues.Values> VALUES = new Int2ObjectOpenHashMap<>();
    private static boolean subscribed;
    /** Whether the server said it sends its values. */
    private static boolean on;
    private static boolean warned;
    /** [P] A saved-data request the server has not answered in this many ticks gets null. */
    static final int SAVED_DATA_TICKS = 100;
    /** The saved-data requests sent and not answered yet, by the request id sent, which is the client's own. */
    private static final Int2ObjectOpenHashMap<Asked> ASKED = new Int2ObjectOpenHashMap<>();
    /** The server's limit, kept here too, so a game that asks too often hears null at once and nothing is sent for it. */
    private static final ReadRules.Bucket BUCKET = new ReadRules.Bucket(ReadRules.TICKS_PER_SAVED_DATA, ReadRules.SAVED_DATA_BURST);
    private static int nextRequest;
    /** The client ticks of Plays in a world not paused, the clock of the limit and of the wait. */
    private static int ticks;
    /** Reused by every answer, so it grows to the largest and stays. */
    private static ByteBuffer answer = ByteBuffer.allocate(256);

    /** A game's saved-data request: the game, its own request id, and the tick it was sent at. */
    private record Asked(GameLink.Game game, int request, int at) {
    }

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
        // The Play's games end with it, and their waits with them.
        ASKED.clear();
    }

    /**
     * Asks the server for the saved data of the entity with network id {@code entity}, for request {@code request} of {@code game}.
     * False when it cannot: the server sends no values, or the game asked past the limit.
     */
    static boolean askSavedData(GameLink.Game game, int request, int entity) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (!on || connection == null || !connection.hasChannel(SavedDataRequestPayload.TYPE) || !BUCKET.take(ticks)) {
            return false;
        }
        int sent = nextRequest++;
        ASKED.put(sent, new Asked(game, request, ticks));
        PacketDistributor.sendToServer(new SavedDataRequestPayload(sent, entity));
        return true;
    }

    /**
     * The server's answer to request {@code request}: the saved data as {@code CompoundTag.write} writes it, or nothing when the server
     * refused. An answer to no request that waits, as one past its time, is dropped: the id is only looked up.
     */
    public static void savedData(int request, byte[] nbt) {
        Asked asked = ASKED.remove(request);
        if (asked != null) {
            answer(asked, nbt.length == 0 ? null : nbt);
        }
    }

    /** Each client tick of a Play in a world not paused, where the integrated server answers nothing either. */
    static void tick() {
        ticks++;
        if (ASKED.isEmpty()) {
            return;
        }
        for (Iterator<Asked> waiting = ASKED.values().iterator(); waiting.hasNext();) {
            Asked asked = waiting.next();
            if (ticks - asked.at() >= SAVED_DATA_TICKS) {
                waiting.remove();
                answer(asked, null);
            }
        }
    }

    /** Sends the game its ANSWER, which a game that has ended drops. */
    private static void answer(Asked asked, byte @Nullable [] nbt) {
        answer = GameMessages.appendSavedData(answer.clear(), asked.request(), nbt);
        asked.game().send(answer.flip());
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
        ASKED.clear();
    }
}
