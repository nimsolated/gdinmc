package io.github.nimsolated.gdinmc.network;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.client.WatchedMonitors;
import io.github.nimsolated.gdinmc.client.Watching;
import io.github.nimsolated.gdinmc.server.WatchRelay;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import io.netty.buffer.ByteBuf;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/**
 * Watching's payloads. All are optional, so a side without GDinMC never sees them, and each side asks {@code hasChannel} before it
 * sends. A different version on the other side fails the join even for optional payloads, so the version stays "1" and a changed
 * format gets a new payload id.
 */
@EventBusSubscriber(modid = ModIdentity.MOD_ID)
public final class WatchPayloads {

    private static final String VERSION = "1";
    /** A longer JPEG fails to decode, which ends the sender's connection: GDinMC never sends one, as no server's limit is higher. */
    private static final StreamCodec<ByteBuf, byte[]> JPEG = ByteBufCodecs.byteArray(WatchLimits.CEILING.maxBytes());

    private WatchPayloads() {
    }

    /** From an Owner: where their monitor floats, or {@code visible} false when Viewers must not see it. The server knows the sender. */
    public record MonitorStatePayload(boolean visible, double anchorYaw, double width, double distance) implements CustomPacketPayload {
        public static final Type<MonitorStatePayload> TYPE = new Type<>(id("monitor_state"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MonitorStatePayload> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL,
                MonitorStatePayload::visible, ByteBufCodecs.DOUBLE, MonitorStatePayload::anchorYaw, ByteBufCodecs.DOUBLE,
                MonitorStatePayload::width, ByteBufCodecs.DOUBLE, MonitorStatePayload::distance, MonitorStatePayload::new);
        public static final MonitorStatePayload HIDDEN = new MonitorStatePayload(false, 0, 0, 0);

        public MonitorState state() {
            return new MonitorState(anchorYaw, width, distance);
        }

        @Override
        public Type<MonitorStatePayload> type() {
            return TYPE;
        }
    }

    /** To a Viewer: show an Owner's monitor with this state, or hide it when {@code visible} is false. */
    public record WatchedMonitorPayload(UUID owner, boolean visible, double anchorYaw, double width, double distance)
            implements CustomPacketPayload {
        public static final Type<WatchedMonitorPayload> TYPE = new Type<>(id("watched_monitor"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WatchedMonitorPayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC,
                WatchedMonitorPayload::owner, ByteBufCodecs.BOOL, WatchedMonitorPayload::visible, ByteBufCodecs.DOUBLE,
                WatchedMonitorPayload::anchorYaw, ByteBufCodecs.DOUBLE, WatchedMonitorPayload::width, ByteBufCodecs.DOUBLE,
                WatchedMonitorPayload::distance, WatchedMonitorPayload::new);

        public static WatchedMonitorPayload shown(UUID owner, MonitorState state) {
            return new WatchedMonitorPayload(owner, true, state.anchorYaw(), state.width(), state.distance());
        }

        public static WatchedMonitorPayload hidden(UUID owner) {
            return new WatchedMonitorPayload(owner, false, 0, 0, 0);
        }

        public MonitorState state() {
            return new MonitorState(anchorYaw, width, distance);
        }

        @Override
        public Type<WatchedMonitorPayload> type() {
            return TYPE;
        }
    }

    /** From an Owner, for the credit the server gave: their editor's picture as a JPEG. */
    public record MonitorPicturePayload(byte[] jpeg) implements CustomPacketPayload {
        public static final Type<MonitorPicturePayload> TYPE = new Type<>(id("monitor_picture"));
        public static final StreamCodec<FriendlyByteBuf, MonitorPicturePayload> CODEC = StreamCodec.composite(JPEG, MonitorPicturePayload::jpeg,
                MonitorPicturePayload::new);

        @Override
        public Type<MonitorPicturePayload> type() {
            return TYPE;
        }
    }

    /** From a Viewer: the last picture of this Owner is shown, so the next may come. */
    public record PictureReceivedPayload(UUID owner) implements CustomPacketPayload {
        public static final Type<PictureReceivedPayload> TYPE = new Type<>(id("picture_received"));
        public static final StreamCodec<FriendlyByteBuf, PictureReceivedPayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC,
                PictureReceivedPayload::owner, PictureReceivedPayload::new);

        @Override
        public Type<PictureReceivedPayload> type() {
            return TYPE;
        }
    }

    /** To a Viewer: the newest picture of an Owner's editor. */
    public record WatchedPicturePayload(UUID owner, byte[] jpeg) implements CustomPacketPayload {
        public static final Type<WatchedPicturePayload> TYPE = new Type<>(id("watched_picture"));
        public static final StreamCodec<FriendlyByteBuf, WatchedPicturePayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC,
                WatchedPicturePayload::owner, JPEG, WatchedPicturePayload::jpeg, WatchedPicturePayload::new);

        @Override
        public Type<WatchedPicturePayload> type() {
            return TYPE;
        }
    }

    /** To an Owner: a Viewer is near, so send one picture, at most this large. */
    public record PictureCreditPayload(int maxWidth, int maxHeight, int maxBytes) implements CustomPacketPayload {
        public static final Type<PictureCreditPayload> TYPE = new Type<>(id("picture_credit_limits"));
        public static final StreamCodec<FriendlyByteBuf, PictureCreditPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,
                PictureCreditPayload::maxWidth, ByteBufCodecs.VAR_INT, PictureCreditPayload::maxHeight, ByteBufCodecs.VAR_INT,
                PictureCreditPayload::maxBytes, PictureCreditPayload::new);

        /** Clamped, because the server's numbers size the Owner's buffers. */
        public PictureCreditPayload {
            maxWidth = Math.clamp(maxWidth, WatchLimits.FLOOR.maxSize().width(), WatchLimits.CEILING.maxSize().width());
            maxHeight = Math.clamp(maxHeight, WatchLimits.FLOOR.maxSize().height(), WatchLimits.CEILING.maxSize().height());
            maxBytes = Math.clamp(maxBytes, WatchLimits.FLOOR.maxBytes(), WatchLimits.CEILING.maxBytes());
        }

        public static PictureCreditPayload of(WatchLimits limits) {
            return new PictureCreditPayload(limits.maxSize().width(), limits.maxSize().height(), limits.maxBytes());
        }

        public PictureSize maxSize() {
            return new PictureSize(maxWidth, maxHeight);
        }

        @Override
        public Type<PictureCreditPayload> type() {
            return TYPE;
        }
    }

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        // optional() returns a copy, so the returned registrar is the one to use.
        PayloadRegistrar registrar = event.registrar(VERSION).optional();
        registrar.playToServer(MonitorStatePayload.TYPE, MonitorStatePayload.CODEC, WatchRelay::onState);
        // A lambda, not a method reference: a dedicated server must never load the client class it calls.
        registrar.playToClient(WatchedMonitorPayload.TYPE, WatchedMonitorPayload.CODEC, (payload, context) -> WatchedMonitors.received(payload));
        registrar.playToServer(MonitorPicturePayload.TYPE, MonitorPicturePayload.CODEC, WatchRelay::onPicture);
        registrar.playToServer(PictureReceivedPayload.TYPE, PictureReceivedPayload.CODEC, WatchRelay::onReceived);
        registrar.playToClient(WatchedPicturePayload.TYPE, WatchedPicturePayload.CODEC,
                (payload, context) -> WatchedMonitors.picture(payload.owner(), payload.jpeg()));
        registrar.playToClient(PictureCreditPayload.TYPE, PictureCreditPayload.CODEC, (payload, context) -> Watching.credit(payload));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, path);
    }
}
