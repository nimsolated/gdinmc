package io.github.nimsolated.gdinmc.watch;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Who sees whose Editor Monitor, and which pictures go where. An Owner who turned Watching on sends where their monitor floats, and
 * every other player within the server's {@link WatchLimits#range()} in the same level is told to show it. The server's relay feeds the
 * rules every tick and sends what {@link Out} asks for. Plain Java, so the unit tests run it without the game.
 *
 * <p>Every hop holds one picture in flight. An Owner with a Viewer in range gets one credit, and the next one no sooner than
 * {@link WatchLimits#ticksBetweenPictures()} after the last, once a picture used the one before. A picture without a credit is dropped.
 * The rules keep only the newest picture of each Owner, and send it to a Viewer once that Viewer confirmed the one before, so a slow
 * Viewer skips pictures instead of filling the server's send queue.
 */
public final class WatchRules {

    /** A player as the rules see them. Levels are only compared; {@code watchable} is false for spectators and invisible players. */
    public record Spot(Object level, double x, double y, double z, boolean watchable) {
    }

    /** What the relay sends. {@code show} carries the state, so a changed state goes out through it too. */
    public interface Out {
        void show(UUID viewer, UUID owner, MonitorState state);

        void hide(UUID viewer, UUID owner);

        /** The limits go with each credit, so the Owner's client makes the picture the server takes. */
        void credit(UUID owner, WatchLimits limits);

        void picture(UUID viewer, UUID owner, byte[] jpeg);
    }

    /** A watched Owner. */
    private static final class Watched {
        MonitorState state;
        boolean changed = true;
        boolean creditOut;
        long lastCreditTick = Long.MIN_VALUE / 2;
        byte @Nullable [] picture;
        /** Counts the Owner's pictures, so a Viewer's entry knows which it had. */
        long pictureNumber;

        Watched(MonitorState state) {
            this.state = state;
        }
    }

    /** A Viewer who was told to show an Owner's panel. */
    private static final class Shown {
        long pictureNumber;
        boolean inFlight;
    }

    private final Map<UUID, Watched> watched = new HashMap<>();
    /** Per Owner, the Viewers who were told to show the panel and not yet told to hide it. */
    private final Map<UUID, Map<UUID, Shown>> shownTo = new HashMap<>();
    private long tick;
    private WatchLimits limits = WatchLimits.DEFAULT;

    /** The server's limits, which may change between ticks when the server's config is reloaded. */
    public void limits(WatchLimits limits) {
        this.limits = limits.clamped();
    }

    /** An Owner's monitor state, or null when it is not watched: Watching is off, or the monitor is hidden. */
    public void state(UUID owner, @Nullable MonitorState state) {
        if (state == null) {
            watched.remove(owner);
        } else if (state.valid()) {
            Watched entry = watched.get(owner);
            if (entry == null) {
                watched.put(owner, new Watched(state.clamped()));
            } else {
                entry.state = state.clamped();
                entry.changed = true;
            }
        }
    }

    public @Nullable MonitorState watched(UUID owner) {
        Watched entry = watched.get(owner);
        return entry == null ? null : entry.state;
    }

    /** Keeps an Owner's picture as the newest. False, and the picture dropped, without a credit, when too large or not watched. */
    public boolean picture(UUID owner, byte[] jpeg) {
        Watched entry = watched.get(owner);
        if (entry == null || !entry.creditOut) {
            return false;
        }
        // Used either way: a picture made for limits that were lowered since must not stop the Owner's next credit.
        entry.creditOut = false;
        if (jpeg.length > limits.maxBytes()) {
            return false;
        }
        entry.picture = jpeg;
        entry.pictureNumber++;
        return true;
    }

    /** A Viewer confirmed the last picture of an Owner, so the next may go. Anything else is ignored. */
    public void received(UUID viewer, UUID owner) {
        Map<UUID, Shown> viewers = shownTo.get(owner);
        Shown shown = viewers == null ? null : viewers.get(viewer);
        if (shown != null) {
            shown.inFlight = false;
        }
    }

    /** Tells the Viewers what changed since the last tick. {@code players} holds every player whose client has GDinMC. */
    public void tick(Map<UUID, Spot> players, Out out) {
        tick++;
        for (Iterator<Map.Entry<UUID, Map<UUID, Shown>>> owners = shownTo.entrySet().iterator(); owners.hasNext(); ) {
            Map.Entry<UUID, Map<UUID, Shown>> entry = owners.next();
            UUID owner = entry.getKey();
            for (Iterator<UUID> viewers = entry.getValue().keySet().iterator(); viewers.hasNext(); ) {
                UUID viewer = viewers.next();
                if (!sees(players, owner, viewer)) {
                    viewers.remove();
                    if (players.containsKey(viewer)) {
                        out.hide(viewer, owner);
                    }
                }
            }
            if (entry.getValue().isEmpty()) {
                owners.remove();
            }
        }
        for (Map.Entry<UUID, Watched> entry : watched.entrySet()) {
            UUID owner = entry.getKey();
            Watched watchedOwner = entry.getValue();
            for (UUID viewer : players.keySet()) {
                if (sees(players, owner, viewer)) {
                    Map<UUID, Shown> viewers = shownTo.computeIfAbsent(owner, key -> new HashMap<>());
                    Shown shown = viewers.get(viewer);
                    if (shown == null || watchedOwner.changed) {
                        out.show(viewer, owner, watchedOwner.state);
                    }
                    if (shown == null) {
                        shown = new Shown();
                        viewers.put(viewer, shown);
                    }
                    if (watchedOwner.picture != null && shown.pictureNumber < watchedOwner.pictureNumber && !shown.inFlight) {
                        shown.pictureNumber = watchedOwner.pictureNumber;
                        shown.inFlight = true;
                        out.picture(viewer, owner, watchedOwner.picture);
                    }
                }
            }
            watchedOwner.changed = false;
            boolean anyViewer = shownTo.containsKey(owner);
            if (anyViewer && !watchedOwner.creditOut && tick - watchedOwner.lastCreditTick >= limits.ticksBetweenPictures()) {
                watchedOwner.creditOut = true;
                watchedOwner.lastCreditTick = tick;
                out.credit(owner, limits);
            }
        }
    }

    /** Forgets a player who left, as an Owner and as a Viewer. Their Viewers are told at the next tick. */
    public void logout(UUID player) {
        watched.remove(player);
        for (Map<UUID, Shown> viewers : shownTo.values()) {
            viewers.remove(player);
        }
    }

    public void clear() {
        watched.clear();
        shownTo.clear();
    }

    /** True when nobody is watched and no Viewer still has a panel to hide, so the relay's tick has nothing to do. */
    public boolean isEmpty() {
        return watched.isEmpty() && shownTo.isEmpty();
    }

    private boolean sees(Map<UUID, Spot> players, UUID owner, UUID viewer) {
        Spot from = players.get(owner);
        Spot at = players.get(viewer);
        if (owner.equals(viewer) || !watched.containsKey(owner) || from == null || at == null || !from.watchable()
                || !Objects.equals(from.level(), at.level())) {
            return false;
        }
        double dx = from.x() - at.x();
        double dy = from.y() - at.y();
        double dz = from.z() - at.z();
        return dx * dx + dy * dy + dz * dz <= limits.range() * limits.range();
    }
}
