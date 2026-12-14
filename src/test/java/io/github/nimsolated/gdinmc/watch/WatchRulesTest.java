package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.watch.WatchRules.Spot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WatchRulesTest {

    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID VIEWER = new UUID(0, 2);
    private static final MonitorState STATE = new MonitorState(30, 2.5, 2);

    private final WatchRules rules = new WatchRules();
    private final Map<UUID, Spot> players = new HashMap<>();
    private final List<String> sent = new ArrayList<>();
    private final WatchRules.Out out = new WatchRules.Out() {
        @Override
        public void show(UUID viewer, UUID owner, MonitorState state) {
            sent.add("show %s %s %s".formatted(name(viewer), name(owner), state.anchorYaw()));
        }

        @Override
        public void hide(UUID viewer, UUID owner) {
            sent.add("hide %s %s".formatted(name(viewer), name(owner)));
        }
    };

    @BeforeEach
    void ownerAndViewerStandSixteenBlocksApart() {
        players.put(OWNER, new Spot("overworld", 0, 64, 0, true));
        players.put(VIEWER, new Spot("overworld", 16, 64, 0, true));
    }

    @Test
    void aViewerSixteenBlocksAwaySeesThePanelOnce() {
        rules.state(OWNER, STATE);
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0"), sent);
    }

    @Test
    void aViewerJustPastSixteenBlocksSeesNothing() {
        players.put(VIEWER, new Spot("overworld", 16.01, 64, 0, true));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
    }

    @Test
    void aViewerInAnotherLevelSeesNothing() {
        players.put(VIEWER, new Spot("nether", 1, 64, 0, true));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
    }

    @Test
    void leavingRangeHidesThePanelOnce() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), sent);
    }

    @Test
    void changingLevelHidesThePanel() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("nether", 0, 64, 0, true));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), sent);
    }

    @Test
    void twoChangesInOneTickGoOutOnceWithTheLastValue() {
        rules.state(OWNER, STATE);
        tick();
        rules.state(OWNER, new MonitorState(40, 2.5, 2));
        rules.state(OWNER, new MonitorState(50, 2.5, 2));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "show viewer owner 50.0"), sent);
    }

    @Test
    void theStateIsClampedAndOneThatIsNotANumberIsDropped() {
        rules.state(OWNER, new MonitorState(30, 100, 0));
        assertEquals(new MonitorState(30, 8, 1), rules.watched(OWNER));
        rules.state(OWNER, new MonitorState(Double.NaN, 2.5, 2));
        assertEquals(new MonitorState(30, 8, 1), rules.watched(OWNER));
    }

    @Test
    void anOwnerWhoStopsWatchingIsHidden() {
        rules.state(OWNER, STATE);
        tick();
        rules.state(OWNER, null);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), sent);
        assertNull(rules.watched(OWNER));
        assertTrue(rules.isEmpty());
    }

    @Test
    void aSpectatorOwnerIsHidden() {
        rules.state(OWNER, STATE);
        tick();
        players.put(OWNER, new Spot("overworld", 0, 64, 0, false));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), sent);
    }

    @Test
    void nobodyWatchesThemselves() {
        players.remove(VIEWER);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
    }

    @Test
    void anOwnersLogoutHidesThePanelFromTheirViewers() {
        rules.state(OWNER, STATE);
        tick();
        rules.logout(OWNER);
        players.remove(OWNER);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), sent);
        assertTrue(rules.isEmpty());
    }

    @Test
    void aViewersLogoutLeavesNothingBehind() {
        rules.state(OWNER, STATE);
        tick();
        rules.logout(VIEWER);
        players.remove(VIEWER);
        tick();
        rules.state(OWNER, null);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), sent);
        assertTrue(rules.isEmpty());
    }

    @Test
    void clearForgetsEverything() {
        rules.state(OWNER, STATE);
        tick();
        rules.clear();
        assertTrue(rules.isEmpty());
        assertNull(rules.watched(OWNER));
    }

    @Test
    void theRulesAreEmptyUntilSomeoneWatches() {
        assertTrue(rules.isEmpty());
        rules.state(OWNER, null);
        assertTrue(rules.isEmpty());
        rules.state(OWNER, STATE);
        assertFalse(rules.isEmpty());
    }

    private void tick() {
        rules.tick(players, out);
    }

    private static String name(UUID player) {
        return player.equals(OWNER) ? "owner" : "viewer";
    }
}
