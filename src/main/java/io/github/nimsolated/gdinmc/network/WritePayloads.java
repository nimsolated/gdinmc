package io.github.nimsolated.gdinmc.network;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.client.ServerWrites;
import io.github.nimsolated.gdinmc.server.WriteRelay;
import io.github.nimsolated.gdinmc.writing.Actions;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * The payloads of a game changing Minecraft through the server (ADR 0010). Optional, as the reading ones are, so a side without
 * GDinMC never sees them, and each side asks {@code hasChannel} before it sends. The version stays "1" and a changed format gets a new
 * id. Every body is a fresh array, so nothing mutable crosses between the client's and the integrated server's threads.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class WritePayloads {

    private static final String VERSION = "1";
    /** [P] The most bytes of a body of results the server sends: at most 65,535 results of a capped detail would be more, so it cuts. */
    public static final int MAX_RESULTS_BYTES = 600 << 10;

    private WritePayloads() {
    }

    /** From a player: their games' actions, as {@link Actions} lays out a body, with the client's own requests. */
    public record GameActionsPayload(byte[] body) implements CustomPacketPayload {
        public static final Type<GameActionsPayload> TYPE = new Type<>(id("game_actions"));
        public static final StreamCodec<FriendlyByteBuf, GameActionsPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.byteArray(Actions.MAX_BODY_BYTES), GameActionsPayload::body, GameActionsPayload::new);

        @Override
        public Type<GameActionsPayload> type() {
            return TYPE;
        }
    }

    /** To the player who sent a body of actions: their results, as {@link Actions} lays out a body of results. */
    public record GameActionResultsPayload(byte[] body) implements CustomPacketPayload {
        public static final Type<GameActionResultsPayload> TYPE = new Type<>(id("game_action_results"));
        public static final StreamCodec<FriendlyByteBuf, GameActionResultsPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.byteArray(MAX_RESULTS_BYTES), GameActionResultsPayload::body, GameActionResultsPayload::new);

        @Override
        public Type<GameActionResultsPayload> type() {
            return TYPE;
        }
    }

    /** To a subscriber: the WORLD flags of what their games may change, on subscribing and whenever they change. */
    public record WriteStatePayload(int flags) implements CustomPacketPayload {
        public static final Type<WriteStatePayload> TYPE = new Type<>(id("write_state"));
        public static final StreamCodec<FriendlyByteBuf, WriteStatePayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,
                WriteStatePayload::flags, WriteStatePayload::new);

        @Override
        public Type<WriteStatePayload> type() {
            return TYPE;
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION).optional();
        registrar.playToServer(GameActionsPayload.TYPE, GameActionsPayload.CODEC, WriteRelay::onActions);
        // Lambdas, not method references: a dedicated server must never load the client class they call.
        registrar.playToClient(GameActionResultsPayload.TYPE, GameActionResultsPayload.CODEC,
                (payload, context) -> ServerWrites.results(payload.body()));
        registrar.playToClient(WriteStatePayload.TYPE, WriteStatePayload.CODEC, (payload, context) -> ServerWrites.state(payload.flags()));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, path);
    }
}
