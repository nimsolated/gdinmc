package io.github.nimsolated.gdinmc.client;

import com.mojang.logging.LogUtils;
import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.config.ClientConfig;
import io.github.nimsolated.gdinmc.editor.GameLink;
import io.github.nimsolated.gdinmc.game.GameMessages;
import io.github.nimsolated.gdinmc.network.WritePayloads.GameActionsPayload;
import io.github.nimsolated.gdinmc.writing.Actions;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.Iterator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

/**
 * Passes the games' changes to Minecraft on to the server (ADR 0010), and their results back. Each client tick it takes every game's
 * waiting actions, answers at once those the client config or a server without GDinMC refuse, and sends the rest in one body with
 * requests of its own. The server alone decides the rest, so a write that comes before the server's first flags is not refused. It keeps each request until its result comes, and answers
 * {@link Actions#TIMEOUT} in its place after {@link #TIMEOUT_TICKS} ticks. Main thread only, where NeoForge runs the payload handlers.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID, value = Dist.CLIENT)
public final class ServerWrites {

    private static final Logger LOGGER = LogUtils.getLogger();
    /** [P] An action the server has not answered in this many ticks gets {@link Actions#TIMEOUT}. */
    static final int TIMEOUT_TICKS = 100;
    private static final ByteBuffer NO_DETAIL = ByteBuffer.allocate(0);
    /** The actions sent and not answered yet, by the request id sent, which is the client's own. */
    private static final Int2ObjectOpenHashMap<Asked> ASKED = new Int2ObjectOpenHashMap<>();
    /** The body for the server, its count first. A send copies it. */
    private static final ByteBuffer OUTGOING = ByteBuffer.allocate(Actions.MAX_BODY_BYTES).order(ByteOrder.LITTLE_ENDIAN);
    /** The WORLD flags the server last sent: what the Owner's games may change. */
    private static int serverFlags;
    private static int nextRequest;
    /** The client ticks of Plays in a world not paused, the clock of the wait. */
    private static int ticks;
    /** Reused by every ACTION_RESULTS to a game, so it grows to the largest and stays. */
    private static ByteBuffer answers = ByteBuffer.allocate(256);
    private static boolean warned;

    /** A game's action: the game, its own request id, and the tick it was sent at. */
    private record Asked(GameLink.Game game, int request, int at) {
    }

    static {
        OUTGOING.putShort((short) 0);
    }

    private ServerWrites() {
    }

    /**
     * WORLD's write flags for the Owner's games now: none while the client config says no, and the server's, or only client path
     * reads on a server without GDinMC.
     */
    static int flags() {
        if (!ClientConfig.GAME_WRITES.get()) {
            return 0;
        }
        return serverHasGDinMC() ? serverFlags : GameMessages.WORLD_CLIENT_PATHS;
    }

    /**
     * Each client tick, for each running game: takes its actions, runs its paths on the client, answers the refused ones and adds the
     * rest to the body.
     */
    static void collect(GameLink.Game game) {
        ByteBuffer actions = game.actions().take();
        if (!actions.hasRemaining()) {
            return;
        }
        int refusal = !ClientConfig.GAME_WRITES.get() ? Actions.OFF : !serverHasGDinMC() ? Actions.NO_SERVER : Actions.OK;
        answers.clear();
        for (int at = actions.position(); at < actions.limit(); at = Actions.next(actions, at)) {
            int request = Actions.request(actions, at);
            int op = Actions.op(actions, at);
            int payload = Actions.payloadBytes(actions, at);
            if (refusal != Actions.OFF && (op == Actions.PATH_GET || op == Actions.PATH_SET) && Actions.fits(op, payload)
                    && actions.get(at + Actions.ACTION_HEADER_BYTES) == Actions.CLIENT_SIDE) {
                ByteBuffer path = actions.slice(at + Actions.ACTION_HEADER_BYTES + 1, payload - 1);
                answers = ClientPaths.run(answers, request, op, path, flags(), ticks);
                continue;
            }
            if (refusal != Actions.OK) {
                answers = GameMessages.appendActionResult(answers, request, refusal, NO_DETAIL, 0);
                continue;
            }
            int bytes = Actions.next(actions, at) - at;
            if (bytes > Actions.MAX_BODY_BYTES - 2) {
                answers = GameMessages.appendActionResult(answers, request, Actions.INVALID, NO_DETAIL, 0);
                continue;
            }
            if (OUTGOING.remaining() < bytes) {
                send();
            }
            int sent = nextRequest++;
            ASKED.put(sent, new Asked(game, request, ticks));
            // The action as the game wrote it, with the client's request in place of the game's.
            OUTGOING.putInt(sent).put(OUTGOING.position(), actions, at + 4, bytes - 4);
            OUTGOING.position(OUTGOING.position() + bytes - 4).putShort(0, (short) (OUTGOING.getShort(0) + 1));
        }
        if (answers.position() > 0) {
            game.send(answers.flip());
        }
    }

    /** After every game's {@link #collect}: the body goes to the server. */
    static void send() {
        if (OUTGOING.getShort(0) == 0) {
            return;
        }
        PacketDistributor.sendToServer(new GameActionsPayload(Arrays.copyOf(OUTGOING.array(), OUTGOING.position())));
        OUTGOING.clear().putShort((short) 0);
    }

    /** Each client tick of a Play in a world not paused, where the integrated server answers nothing either. */
    static void tick() {
        ticks++;
        if (ASKED.isEmpty()) {
            return;
        }
        for (Iterator<Asked> waiting = ASKED.values().iterator(); waiting.hasNext();) {
            Asked asked = waiting.next();
            if (ticks - asked.at() >= TIMEOUT_TICKS) {
                waiting.remove();
                answer(asked, Actions.TIMEOUT, NO_DETAIL, 0);
            }
        }
    }

    /**
     * The server's results. One to no request that waits, as one past its time, is dropped: the id is only looked up. A body that
     * breaks the format is dropped from the result it breaks at, and logged once.
     */
    public static void results(byte[] body) {
        ByteBuffer results = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
        int count = results.remaining() < 2 ? 0 : Short.toUnsignedInt(results.getShort());
        for (int i = 0; i < count; i++) {
            if (results.remaining() < Actions.RESULT_HEADER_BYTES || results.getInt(results.position() + 5) < 0
                    || results.getInt(results.position() + 5) > results.remaining() - Actions.RESULT_HEADER_BYTES) {
                if (!warned) {
                    warned = true;
                    LOGGER.warn("Dropped game action results that break their format");
                }
                return;
            }
            Asked asked = ASKED.remove(results.getInt());
            int code = Byte.toUnsignedInt(results.get());
            int detailBytes = results.getInt();
            if (asked != null) {
                answer(asked, code, results, detailBytes);
            }
            results.position(results.position() + detailBytes);
        }
    }

    /** What the Owner's games may change, from the server at the subscribe and on every change. */
    public static void state(int flags) {
        serverFlags = flags;
    }

    /** At the end of a Play: its games end with it, and their waits with them. The next Play's subscribe brings the flags anew. */
    static void clear() {
        ASKED.clear();
        ClientPaths.clear();
        serverFlags = 0;
        OUTGOING.clear().putShort((short) 0);
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }

    /** Sends the game its ACTION_RESULTS, which a game that has ended drops. */
    private static void answer(Asked asked, int code, ByteBuffer detail, int detailBytes) {
        answers = GameMessages.appendActionResult(answers.clear(), asked.request(), code, detail, detailBytes);
        asked.game().send(answers.flip());
    }

    private static boolean serverHasGDinMC() {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(GameActionsPayload.TYPE);
    }
}
