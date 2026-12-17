package io.github.nimsolated.gdinmc.network;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.client.ServerValues;
import io.github.nimsolated.gdinmc.reading.EntityValues;
import io.github.nimsolated.gdinmc.reading.ReadRules;
import io.github.nimsolated.gdinmc.server.ReadRelay;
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
 * The payloads of a game reading Minecraft from the server (ADR 0007). Optional, as Watching's are, so a side without GDinMC never
 * sees them, and each side asks {@code hasChannel} before it sends. The version stays "1" and a changed format gets a new id.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class ReadPayloads {

    private static final String VERSION = "1";

    private ReadPayloads() {
    }

    /** From a player: their game starts or stops reading Minecraft. The server knows the sender. */
    public record ReadSubscribePayload(boolean on) implements CustomPacketPayload {
        public static final Type<ReadSubscribePayload> TYPE = new Type<>(id("read_subscribe"));
        public static final StreamCodec<FriendlyByteBuf, ReadSubscribePayload> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL,
                ReadSubscribePayload::on, ReadSubscribePayload::new);

        @Override
        public Type<ReadSubscribePayload> type() {
            return TYPE;
        }
    }

    /** To a subscriber: whether the server sends its values, on subscribing and when the server's config changes. */
    public record ReadStatePayload(boolean serverValues) implements CustomPacketPayload {
        public static final Type<ReadStatePayload> TYPE = new Type<>(id("read_state"));
        public static final StreamCodec<FriendlyByteBuf, ReadStatePayload> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL,
                ReadStatePayload::serverValues, ReadStatePayload::new);

        @Override
        public Type<ReadStatePayload> type() {
            return TYPE;
        }
    }

    /**
     * To a subscriber: the values that changed of entities it tracks, as {@link EntityValues} lays them out. A longer body fails to
     * decode, which ends the connection: the server never sends one, as {@link EntityValues#MAX_PAYLOAD_BYTES} is its largest. With the
     * length's VarInt that is under the 1,048,576 bytes a clientbound payload may have.
     */
    public record EntityValuesPayload(byte[] body) implements CustomPacketPayload {
        public static final Type<EntityValuesPayload> TYPE = new Type<>(id("entity_values"));
        public static final StreamCodec<FriendlyByteBuf, EntityValuesPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.byteArray(EntityValues.MAX_PAYLOAD_BYTES), EntityValuesPayload::body, EntityValuesPayload::new);

        @Override
        public Type<EntityValuesPayload> type() {
            return TYPE;
        }
    }

    /** From a player: the saved data of the entity with network id {@code entity}, for the client's {@code request}. */
    public record SavedDataRequestPayload(int request, int entity) implements CustomPacketPayload {
        public static final Type<SavedDataRequestPayload> TYPE = new Type<>(id("saved_data_request"));
        public static final StreamCodec<FriendlyByteBuf, SavedDataRequestPayload> CODEC = StreamCodec.composite(ByteBufCodecs.INT,
                SavedDataRequestPayload::request, ByteBufCodecs.INT, SavedDataRequestPayload::entity, SavedDataRequestPayload::new);

        @Override
        public Type<SavedDataRequestPayload> type() {
            return TYPE;
        }
    }

    /**
     * To a subscriber: the saved data asked for in {@code request}, as {@code CompoundTag.write} writes it, or nothing when the server
     * refused. A fresh array, so nothing mutable crosses from the integrated server's thread. At most
     * {@link ReadRules#MAX_SAVED_DATA_BYTES}, and the codec refuses more: with the request and the length's VarInt that is under the
     * 1,048,576 bytes a clientbound payload may have.
     */
    public record SavedDataPayload(int request, byte[] data) implements CustomPacketPayload {
        public static final Type<SavedDataPayload> TYPE = new Type<>(id("saved_data"));
        public static final StreamCodec<FriendlyByteBuf, SavedDataPayload> CODEC = StreamCodec.composite(ByteBufCodecs.INT,
                SavedDataPayload::request, ByteBufCodecs.byteArray(ReadRules.MAX_SAVED_DATA_BYTES), SavedDataPayload::data,
                SavedDataPayload::new);

        @Override
        public Type<SavedDataPayload> type() {
            return TYPE;
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION).optional();
        registrar.playToServer(ReadSubscribePayload.TYPE, ReadSubscribePayload.CODEC, ReadRelay::onSubscribe);
        // Lambdas, not method references: a dedicated server must never load the client class they call.
        registrar.playToClient(ReadStatePayload.TYPE, ReadStatePayload.CODEC, (payload, context) -> ServerValues.state(payload.serverValues()));
        registrar.playToClient(EntityValuesPayload.TYPE, EntityValuesPayload.CODEC, (payload, context) -> ServerValues.received(payload.body()));
        registrar.playToServer(SavedDataRequestPayload.TYPE, SavedDataRequestPayload.CODEC, ReadRelay::onSavedDataRequest);
        registrar.playToClient(SavedDataPayload.TYPE, SavedDataPayload.CODEC,
                (payload, context) -> ServerValues.savedData(payload.request(), payload.data()));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, path);
    }
}
