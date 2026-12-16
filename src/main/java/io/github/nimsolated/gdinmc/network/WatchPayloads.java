package io.github.nimsolated.gdinmc.network;

import io.github.nimsolated.gdinmc.ModIdentity;
import io.github.nimsolated.gdinmc.client.WatchedMonitors;
import io.github.nimsolated.gdinmc.client.Watching;
import io.github.nimsolated.gdinmc.server.WatchRelay;
import io.github.nimsolated.gdinmc.watch.MonitorState;
import io.github.nimsolated.gdinmc.watch.PictureSize;
import io.github.nimsolated.gdinmc.watch.PictureTiles;
import io.github.nimsolated.gdinmc.watch.PictureTiles.Tile;
import io.github.nimsolated.gdinmc.watch.WatchLimits;
import io.github.nimsolated.gdinmc.watch.WatchRules;
import io.netty.buffer.ByteBuf;
import java.util.List;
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
    /**
     * A longer tile or more tiles fail to decode, which ends the sender's connection: GDinMC never sends them, as no server's limit is
     * higher.
     */
    private static final StreamCodec<ByteBuf, List<Tile>> TILES = StreamCodec.composite(ByteBufCodecs.VAR_INT, Tile::index,
            ByteBufCodecs.byteArray(WatchLimits.CEILING.maxBytes() / PictureTiles.COUNT), Tile::jpeg, Tile::new)
            .apply(ByteBufCodecs.list(PictureTiles.COUNT));
    /** A longer name or list fails to decode, which drops the client that sent it. */
    private static final StreamCodec<ByteBuf, List<String>> NAMES = ByteBufCodecs.stringUtf8(16)
            .apply(ByteBufCodecs.list(WatchRules.MAX_ALLOWED_VIEWERS));

    private WatchPayloads() {
    }

    /**
     * From an Owner: where their monitor floats and whether it is in Focus, or {@code visible} false when Viewers must not see it. The
     * server knows the sender.
     */
    public record MonitorStatePayload(boolean visible, double anchorYaw, double width, double distance, boolean focused)
            implements CustomPacketPayload {
        public static final Type<MonitorStatePayload> TYPE = new Type<>(id("monitor_state_focus"));
        public static final StreamCodec<RegistryFriendlyByteBuf, MonitorStatePayload> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL,
                MonitorStatePayload::visible, ByteBufCodecs.DOUBLE, MonitorStatePayload::anchorYaw, ByteBufCodecs.DOUBLE,
                MonitorStatePayload::width, ByteBufCodecs.DOUBLE, MonitorStatePayload::distance, ByteBufCodecs.BOOL,
                MonitorStatePayload::focused, MonitorStatePayload::new);
        public static final MonitorStatePayload HIDDEN = new MonitorStatePayload(false, 0, 0, 0, false);

        public MonitorState state() {
            return new MonitorState(anchorYaw, width, distance, focused);
        }

        @Override
        public Type<MonitorStatePayload> type() {
            return TYPE;
        }
    }

    /** To a Viewer: show an Owner's monitor with this state, or hide it when {@code visible} is false. */
    public record WatchedMonitorPayload(UUID owner, boolean visible, double anchorYaw, double width, double distance, boolean focused)
            implements CustomPacketPayload {
        public static final Type<WatchedMonitorPayload> TYPE = new Type<>(id("watched_monitor_focus"));
        public static final StreamCodec<RegistryFriendlyByteBuf, WatchedMonitorPayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC,
                WatchedMonitorPayload::owner, ByteBufCodecs.BOOL, WatchedMonitorPayload::visible, ByteBufCodecs.DOUBLE,
                WatchedMonitorPayload::anchorYaw, ByteBufCodecs.DOUBLE, WatchedMonitorPayload::width, ByteBufCodecs.DOUBLE,
                WatchedMonitorPayload::distance, ByteBufCodecs.BOOL, WatchedMonitorPayload::focused, WatchedMonitorPayload::new);

        public static WatchedMonitorPayload shown(UUID owner, MonitorState state) {
            return new WatchedMonitorPayload(owner, true, state.anchorYaw(), state.width(), state.distance(), state.focused());
        }

        public static WatchedMonitorPayload hidden(UUID owner) {
            return new WatchedMonitorPayload(owner, false, 0, 0, 0, false);
        }

        public MonitorState state() {
            return new MonitorState(anchorYaw, width, distance, focused);
        }

        @Override
        public Type<WatchedMonitorPayload> type() {
            return TYPE;
        }
    }

    /** From a Viewer: whether they see other players' monitors. The server assumes they do until told otherwise. */
    public record ViewerPreferencePayload(boolean showOthers) implements CustomPacketPayload {
        public static final Type<ViewerPreferencePayload> TYPE = new Type<>(id("viewer_preference"));
        public static final StreamCodec<FriendlyByteBuf, ViewerPreferencePayload> CODEC = StreamCodec.composite(ByteBufCodecs.BOOL,
                ViewerPreferencePayload::showOthers, ViewerPreferencePayload::new);

        @Override
        public Type<ViewerPreferencePayload> type() {
            return TYPE;
        }
    }

    /**
     * From an Owner on an older GDinMC, which knows no team option: the players who may see their monitor. Empty lets everyone. The
     * server checks each name again.
     */
    public record WatchAllowListPayload(List<String> names) implements CustomPacketPayload {
        public static final Type<WatchAllowListPayload> TYPE = new Type<>(id("watch_allow_list"));
        public static final StreamCodec<FriendlyByteBuf, WatchAllowListPayload> CODEC = StreamCodec.composite(NAMES,
                WatchAllowListPayload::names, WatchAllowListPayload::new);

        @Override
        public Type<WatchAllowListPayload> type() {
            return TYPE;
        }
    }

    /**
     * From an Owner: the players who may see their monitor, and whether the players on the Owner's scoreboard team may too. No names
     * and no team lets everyone. The server checks each name again.
     */
    public record WatchAllowRulesPayload(List<String> names, boolean team) implements CustomPacketPayload {
        public static final Type<WatchAllowRulesPayload> TYPE = new Type<>(id("watch_allow_rules"));
        public static final StreamCodec<FriendlyByteBuf, WatchAllowRulesPayload> CODEC = StreamCodec.composite(NAMES,
                WatchAllowRulesPayload::names, ByteBufCodecs.BOOL, WatchAllowRulesPayload::team, WatchAllowRulesPayload::new);

        @Override
        public Type<WatchAllowRulesPayload> type() {
            return TYPE;
        }
    }

    /** From an Owner, for the credit the server gave: the tiles of their editor's picture that changed, each a JPEG. */
    public record MonitorTilesPayload(int width, int height, List<Tile> tiles) implements CustomPacketPayload {
        public static final Type<MonitorTilesPayload> TYPE = new Type<>(id("monitor_tiles"));
        public static final StreamCodec<FriendlyByteBuf, MonitorTilesPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,
                MonitorTilesPayload::width, ByteBufCodecs.VAR_INT, MonitorTilesPayload::height, TILES, MonitorTilesPayload::tiles,
                MonitorTilesPayload::new);

        public PictureSize size() {
            return new PictureSize(width, height);
        }

        @Override
        public Type<MonitorTilesPayload> type() {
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

    /** To a Viewer: the tiles of an Owner's editor that changed since the Viewer's last picture, or all of them. */
    public record WatchedTilesPayload(UUID owner, int width, int height, List<Tile> tiles) implements CustomPacketPayload {
        public static final Type<WatchedTilesPayload> TYPE = new Type<>(id("watched_tiles"));
        public static final StreamCodec<FriendlyByteBuf, WatchedTilesPayload> CODEC = StreamCodec.composite(UUIDUtil.STREAM_CODEC,
                WatchedTilesPayload::owner, ByteBufCodecs.VAR_INT, WatchedTilesPayload::width, ByteBufCodecs.VAR_INT,
                WatchedTilesPayload::height, TILES, WatchedTilesPayload::tiles, WatchedTilesPayload::new);

        public PictureSize size() {
            return new PictureSize(width, height);
        }

        @Override
        public Type<WatchedTilesPayload> type() {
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

    /** To an Owner: how many Viewers see their monitor, sent when it changes. */
    public record WatcherCountPayload(int count) implements CustomPacketPayload {
        public static final Type<WatcherCountPayload> TYPE = new Type<>(id("watcher_count"));
        public static final StreamCodec<FriendlyByteBuf, WatcherCountPayload> CODEC = StreamCodec.composite(ByteBufCodecs.VAR_INT,
                WatcherCountPayload::count, WatcherCountPayload::new);

        @Override
        public Type<WatcherCountPayload> type() {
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
        registrar.playToServer(ViewerPreferencePayload.TYPE, ViewerPreferencePayload.CODEC, WatchRelay::onViewerPreference);
        registrar.playToServer(WatchAllowListPayload.TYPE, WatchAllowListPayload.CODEC, WatchRelay::onAllowList);
        registrar.playToServer(WatchAllowRulesPayload.TYPE, WatchAllowRulesPayload.CODEC, WatchRelay::onAllowRules);
        registrar.playToServer(MonitorTilesPayload.TYPE, MonitorTilesPayload.CODEC, WatchRelay::onTiles);
        registrar.playToServer(PictureReceivedPayload.TYPE, PictureReceivedPayload.CODEC, WatchRelay::onReceived);
        registrar.playToClient(WatchedTilesPayload.TYPE, WatchedTilesPayload.CODEC,
                (payload, context) -> WatchedMonitors.tiles(payload.owner(), payload.size(), payload.tiles()));
        registrar.playToClient(PictureCreditPayload.TYPE, PictureCreditPayload.CODEC, (payload, context) -> Watching.credit(payload));
        registrar.playToClient(WatcherCountPayload.TYPE, WatcherCountPayload.CODEC,
                (payload, context) -> Watching.watchers(payload.count()));
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(ModIdentity.MOD_ID, path);
    }
}
