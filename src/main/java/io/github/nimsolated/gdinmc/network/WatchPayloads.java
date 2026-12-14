package io.github.nimsolated.gdinmc.network;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.client.WatchedMonitors;
import io.github.nimsolated.gdinmc.server.WatchRelay;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import java.util.UUID;
import net.minecraft.core.UUIDUtil;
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

    @SubscribeEvent
    public static void register(RegisterPayloadHandlersEvent event) {
        // optional() returns a copy, so the returned registrar is the one to use.
        PayloadRegistrar registrar = event.registrar(VERSION).optional();
        registrar.playToServer(MonitorStatePayload.TYPE, MonitorStatePayload.CODEC, WatchRelay::onState);
        // A lambda, not a method reference: a dedicated server must never load the client class it calls.
        registrar.playToClient(WatchedMonitorPayload.TYPE, WatchedMonitorPayload.CODEC, (payload, context) -> WatchedMonitors.received(payload));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, path);
    }
}
