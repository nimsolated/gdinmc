package io.github.nimsolated.gdinmc.watch;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jetbrains.annotations.Nullable;

/**
 * Who sees whose Editor Monitor, and which pictures go where. An Owner who turned Watching on sends where their monitor floats, and
 * every other player within the server's {@link WatchLimits#range()} in the same level is told to show it. The server's relay feeds the
 * rules every tick and sends what {@link Out} asks for. Plain Java, so the unit tests run it without the game.
 *
 * <p>Every hop holds one update in flight. An Owner with a Viewer in range gets one credit, and the next one no sooner than
 * {@link WatchLimits#ticksBetweenPictures()} after the last, once an update used the one before. An update without a credit is dropped.
 * When the limits change while a credit is out, the Owner gets another with the new limits, and an update for the one before is
 * still taken: it may be on its way already. An update carries only the {@link PictureTiles} that changed, each within its share of
 * the byte limit. The rules keep the newest of each tile and send a Viewer, once it confirmed the last, every tile that changed since:
 * a slow Viewer skips pictures instead of filling the server's send queue, and a Viewer that just came into range gets them all.
 */
public final class WatchRules {

    public static final int MAX_ALLOWED_VIEWERS = 64;
    private static final Pattern PLAYER_NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /**
     * A player as the rules see them. Levels and teams are only compared; {@code watchable} is false for spectators and invisible
     * players. The name is the one an Owner's allow list holds, and the team is the player's scoreboard team, null without one.
     */
    public record Spot(Object level, double x, double y, double z, boolean watchable, String name, @Nullable Object team) {
    }

    /** What the relay sends. {@code show} carries the state, so a changed state goes out through it too. */
    public interface Out {
        void show(UUID viewer, UUID owner, MonitorState state);

        void hide(UUID viewer, UUID owner);

        /** The limits go with each credit, so the Owner's client makes the picture the server takes. */
        void credit(UUID owner, WatchLimits limits);

        void tiles(UUID viewer, UUID owner, PictureSize size, List<PictureTiles.Tile> tiles);

        /** How many Viewers see an Owner's panel, sent only when it changed, and 0 once the last one went. */
        void viewers(UUID owner, int count);
    }

    /** A watched Owner. */
    private static final class Watched {
        MonitorState state;
        boolean changed = true;
        boolean creditOut;
        /** The limits the newest credit carried. */
        @Nullable WatchLimits creditLimits;
        /**
         * Credits a newer one with other limits replaced, whose updates are still taken. The next credit never waits for them: an
         * Owner's client that held one keeps only the newest and answers once, and the unused one stays until the entry goes.
         */
        int replacedCredits;
        long lastCreditTick = Long.MIN_VALUE / 2;
        /** Null until an update with every tile came. */
        @Nullable PictureSize size;
        final PictureTiles.Tile[] tiles = new PictureTiles.Tile[PictureTiles.COUNT];
        /** Counts the Owner's updates, so a Viewer's entry knows which it had. */
        long pictureNumber;
        /** The update that last changed each tile. */
        final long[] tileNumbers = new long[PictureTiles.COUNT];

        Watched(MonitorState state) {
            this.state = state;
        }

        /** The tiles a Viewer that had update {@code number} lacks, or null while together they are over {@code maxBytes}. */
        @Nullable List<PictureTiles.Tile> since(long number, int maxBytes) {
            List<PictureTiles.Tile> union = new ArrayList<>(PictureTiles.COUNT);
            int bytes = 0;
            for (int index = 0; index < PictureTiles.COUNT; index++) {
                if (tileNumbers[index] > number) {
                    union.add(tiles[index]);
                    bytes += tiles[index].jpeg().length;
                }
            }
            // Only tiles kept from before the limits were lowered can be over; the Owner's next update then has them all.
            return bytes <= maxBytes ? union : null;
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
    /** Viewers who turned other players' monitors off. Everyone else sees them, as after each join. */
    private final Set<UUID> optedOut = new HashSet<>();
    /** Per Owner who chose them, the Viewers who may see the panel. Names compare without case, as Minecraft's do. */
    private final Map<UUID, Set<String>> allowed = new HashMap<>();
    /** Owners who let the players on their scoreboard team see the panel too. */
    private final Set<UUID> teamAllowed = new HashSet<>();
    /**
     * The Viewer count each Owner was last sent, kept apart from {@link #watched} because the 0 must still go out after the Owner's
     * entry went. Only Owners with Viewers are in it.
     */
    private final Map<UUID, Integer> viewersSent = new HashMap<>();
    private long tick;
    private WatchLimits limits = WatchLimits.DEFAULT;
    /** The numbers the last limits were built from, NaN when they came whole. */
    private double limitsRange = Double.NaN;
    private int limitsWidth;
    private int limitsHeight;
    private int limitsMaxBytes;
    private int limitsTicks;

    /** The server's limits, which may change between ticks when the server's config is reloaded. */
    public void limits(WatchLimits limits) {
        this.limits = limits.clamped();
        limitsRange = Double.NaN;
    }

    /**
     * {@link #limits(WatchLimits)} from the config's numbers, which the relay reads every tick: the limits are built again only when one
     * of them changed, so a tick with the same numbers allocates nothing.
     */
    public void limits(double range, int width, int height, int maxBytes, int ticksBetweenPictures) {
        if (range == limitsRange && width == limitsWidth && height == limitsHeight && maxBytes == limitsMaxBytes
                && ticksBetweenPictures == limitsTicks) {
            return;
        }
        limits(new WatchLimits(range, new PictureSize(width, height), maxBytes, ticksBetweenPictures));
        limitsRange = range;
        limitsWidth = width;
        limitsHeight = height;
        limitsMaxBytes = maxBytes;
        limitsTicks = ticksBetweenPictures;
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

    /** A Viewer's choice. Off, the next tick hides every panel they were shown, and nothing more goes to them. */
    public void showOthers(UUID viewer, boolean show) {
        if (show) {
            optedOut.remove(viewer);
        } else {
            optedOut.add(viewer);
        }
    }

    /** Whether a name could be a Minecraft player's. A name that could not is never allowed, so it matches nobody. */
    public static boolean isPlayerName(Object name) {
        return name instanceof String text && PLAYER_NAME.matcher(text).matches();
    }

    /**
     * The players an Owner lets see their panel, and with {@code team} also the players on the Owner's scoreboard team. No names and no
     * team lets everyone. A list whose names are all invalid lets nobody, since the Owner meant to limit who sees it, and so does the
     * team alone while the Owner is on none. The next tick hides the panel from a Viewer no longer let in, or no longer on the team.
     */
    public void allowedViewers(UUID owner, List<String> names, boolean team) {
        if (team) {
            teamAllowed.add(owner);
        } else {
            teamAllowed.remove(owner);
        }
        if (names.isEmpty() && !team) {
            allowed.remove(owner);
            return;
        }
        Set<String> viewers = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String name : names) {
            if (viewers.size() < MAX_ALLOWED_VIEWERS && isPlayerName(name)) {
                viewers.add(name);
            }
        }
        allowed.put(owner, viewers);
    }

    public @Nullable MonitorState watched(UUID owner) {
        Watched entry = watched.get(owner);
        return entry == null ? null : entry.state;
    }

    /**
     * Keeps the tiles of an Owner's update as the newest. An empty update only returns the credit. False, and the update dropped, without a
     * credit or when not watched, when a tile is over its share of the byte limit, out of the grid or twice in it, or when the update
     * leaves tiles out and the last one was not the same size.
     */
    public boolean tiles(UUID owner, PictureSize size, List<PictureTiles.Tile> update) {
        Watched entry = watched.get(owner);
        if (entry == null || !entry.creditOut && entry.replacedCredits == 0) {
            return false;
        }
        // Used either way: an update made for limits that were lowered since must not stop the Owner's next credit.
        if (entry.creditOut) {
            entry.creditOut = false;
        } else {
            entry.replacedCredits--;
        }
        if (update.isEmpty()) {
            return true;
        }
        if (!PictureTiles.allowed(size, limits.maxSize()) || update.size() < PictureTiles.COUNT && !size.equals(entry.size)) {
            return false;
        }
        int tileBytes = limits.maxBytes() / PictureTiles.COUNT;
        int seen = 0;
        for (PictureTiles.Tile tile : update) {
            int index = tile.index();
            if (index < 0 || index >= PictureTiles.COUNT || (seen & 1 << index) != 0 || tile.jpeg().length > tileBytes) {
                return false;
            }
            seen |= 1 << index;
        }
        entry.size = size;
        entry.pictureNumber++;
        for (PictureTiles.Tile tile : update) {
            entry.tiles[tile.index()] = tile;
            entry.tileNumbers[tile.index()] = entry.pictureNumber;
        }
        return true;
    }

    /** A Viewer confirmed the last update of an Owner, so the next may go. Anything else is ignored. */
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
                    if (watchedOwner.size != null && shown.pictureNumber < watchedOwner.pictureNumber && !shown.inFlight) {
                        List<PictureTiles.Tile> tiles = watchedOwner.since(shown.pictureNumber, limits.maxBytes());
                        if (tiles != null) {
                            shown.pictureNumber = watchedOwner.pictureNumber;
                            shown.inFlight = true;
                            out.tiles(viewer, owner, watchedOwner.size, tiles);
                        }
                    }
                }
            }
            watchedOwner.changed = false;
            boolean anyViewer = shownTo.containsKey(owner);
            if (watchedOwner.creditOut && !limits.equals(watchedOwner.creditLimits)) {
                // The Owner's client makes its picture for the credit it holds, which an idle editor may leave unanswered for long.
                watchedOwner.replacedCredits++;
                watchedOwner.creditLimits = limits;
                out.credit(owner, limits);
            } else if (anyViewer && !watchedOwner.creditOut && tick - watchedOwner.lastCreditTick >= limits.ticksBetweenPictures()) {
                watchedOwner.creditOut = true;
                watchedOwner.creditLimits = limits;
                watchedOwner.lastCreditTick = tick;
                out.credit(owner, limits);
            }
        }
        for (Iterator<UUID> owners = viewersSent.keySet().iterator(); owners.hasNext(); ) {
            UUID owner = owners.next();
            if (!shownTo.containsKey(owner)) {
                owners.remove();
                if (players.containsKey(owner)) {
                    out.viewers(owner, 0);
                }
            }
        }
        for (Map.Entry<UUID, Map<UUID, Shown>> entry : shownTo.entrySet()) {
            Integer count = entry.getValue().size();
            if (!count.equals(viewersSent.put(entry.getKey(), count))) {
                out.viewers(entry.getKey(), count);
            }
        }
    }

    /** Forgets a player who left, as an Owner and as a Viewer. Their Viewers are told at the next tick. */
    public void logout(UUID player) {
        watched.remove(player);
        optedOut.remove(player);
        allowed.remove(player);
        teamAllowed.remove(player);
        viewersSent.remove(player);
        for (Map<UUID, Shown> viewers : shownTo.values()) {
            viewers.remove(player);
        }
    }

    public void clear() {
        watched.clear();
        shownTo.clear();
        optedOut.clear();
        allowed.clear();
        teamAllowed.clear();
        viewersSent.clear();
    }

    /** True when nobody is watched and no Viewer still has a panel to hide, so the relay's tick has nothing to do. */
    public boolean isEmpty() {
        return watched.isEmpty() && shownTo.isEmpty();
    }

    private boolean sees(Map<UUID, Spot> players, UUID owner, UUID viewer) {
        Spot from = players.get(owner);
        Spot at = players.get(viewer);
        if (owner.equals(viewer) || !watched.containsKey(owner) || optedOut.contains(viewer) || from == null || at == null
                || !from.watchable() || !Objects.equals(from.level(), at.level())) {
            return false;
        }
        Set<String> names = allowed.get(owner);
        // A teammate as Minecraft's Team.isAlliedTo has it: the same team, and never no team.
        if (names != null && !names.contains(at.name())
                && !(from.team() != null && from.team() == at.team() && teamAllowed.contains(owner))) {
            return false;
        }
        double dx = from.x() - at.x();
        double dy = from.y() - at.y();
        double dz = from.z() - at.z();
        return dx * dx + dy * dy + dz * dz <= limits.range() * limits.range();
    }
}
