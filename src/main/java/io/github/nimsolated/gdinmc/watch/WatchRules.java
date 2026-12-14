package io.github.nimsolated.gdinmc.watch;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jetbrains.annotations.Nullable;

/**
 * Who sees whose Editor Monitor. An Owner who turned Watching on sends where their monitor floats, and every other player within
 * {@link #RANGE} blocks in the same level is told to show it. The server's relay feeds the rules every tick and sends what
 * {@link Out} asks for. Plain Java, so the unit tests run it without the game.
 */
public final class WatchRules {

    public static final double RANGE = 16.0;

    /** A player as the rules see them. Levels are only compared; {@code watchable} is false for spectators and invisible players. */
    public record Spot(Object level, double x, double y, double z, boolean watchable) {
    }

    /** What the relay sends. {@code show} carries the state, so a changed state goes out through it too. */
    public interface Out {
        void show(UUID viewer, UUID owner, MonitorState state);

        void hide(UUID viewer, UUID owner);
    }

    private final Map<UUID, MonitorState> watched = new HashMap<>();
    private final Set<UUID> changed = new HashSet<>();
    /** Per Owner, the Viewers who were told to show the panel and not yet told to hide it. */
    private final Map<UUID, Set<UUID>> shownTo = new HashMap<>();

    /** An Owner's monitor state, or null when it is not watched: Watching is off, or the monitor is hidden. */
    public void state(UUID owner, @Nullable MonitorState state) {
        if (state == null) {
            watched.remove(owner);
        } else if (state.valid()) {
            watched.put(owner, state.clamped());
            changed.add(owner);
        }
    }

    public @Nullable MonitorState watched(UUID owner) {
        return watched.get(owner);
    }

    /** Tells the Viewers what changed since the last tick. {@code players} holds every player whose client has GDinMC. */
    public void tick(Map<UUID, Spot> players, Out out) {
        for (Iterator<Map.Entry<UUID, Set<UUID>>> owners = shownTo.entrySet().iterator(); owners.hasNext(); ) {
            Map.Entry<UUID, Set<UUID>> entry = owners.next();
            UUID owner = entry.getKey();
            for (Iterator<UUID> viewers = entry.getValue().iterator(); viewers.hasNext(); ) {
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
        for (Map.Entry<UUID, MonitorState> entry : watched.entrySet()) {
            UUID owner = entry.getKey();
            for (UUID viewer : players.keySet()) {
                if (sees(players, owner, viewer)) {
                    boolean added = shownTo.computeIfAbsent(owner, key -> new HashSet<>()).add(viewer);
                    if (added || changed.contains(owner)) {
                        out.show(viewer, owner, entry.getValue());
                    }
                }
            }
        }
        changed.clear();
    }

    /** Forgets a player who left, as an Owner and as a Viewer. Their Viewers are told at the next tick. */
    public void logout(UUID player) {
        watched.remove(player);
        changed.remove(player);
        for (Set<UUID> viewers : shownTo.values()) {
            viewers.remove(player);
        }
    }

    public void clear() {
        watched.clear();
        changed.clear();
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
        return dx * dx + dy * dy + dz * dz <= RANGE * RANGE;
    }
}
