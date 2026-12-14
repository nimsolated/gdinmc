package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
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
    private WatchLimits creditLimits;
    /** Viewer counts, kept apart from {@link #sent} so the tests of panels and pictures need not list them. */
    private final List<String> counts = new ArrayList<>();
    private final WatchRules.Out out = new WatchRules.Out() {
        @Override
        public void show(UUID viewer, UUID owner, MonitorState state) {
            sent.add("show %s %s %s%s".formatted(name(viewer), name(owner), state.anchorYaw(), state.focused() ? " focused" : ""));
        }

        @Override
        public void hide(UUID viewer, UUID owner) {
            sent.add("hide %s %s".formatted(name(viewer), name(owner)));
        }

        @Override
        public void credit(UUID owner, WatchLimits limits) {
            sent.add("credit " + name(owner));
            creditLimits = limits;
        }

        @Override
        public void picture(UUID viewer, UUID owner, byte[] jpeg) {
            sent.add("picture %s %s %d".formatted(name(viewer), name(owner), jpeg[0]));
        }

        @Override
        public void viewers(UUID owner, int count) {
            counts.add("%s %d".formatted(name(owner), count));
        }
    };

    @BeforeEach
    void ownerAndViewerStandSixteenBlocksApart() {
        players.put(OWNER, new Spot("overworld", 0, 64, 0, true, "Owner"));
        players.put(VIEWER, new Spot("overworld", 16, 64, 0, true, "Viewer"));
    }

    @Test
    void aViewerSixteenBlocksAwaySeesThePanelOnce() {
        rules.state(OWNER, STATE);
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void aViewerJustPastSixteenBlocksSeesNothing() {
        players.put(VIEWER, new Spot("overworld", 16.01, 64, 0, true, "Viewer"));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
    }

    @Test
    void aViewerInAnotherLevelSeesNothing() {
        players.put(VIEWER, new Spot("nether", 1, 64, 0, true, "Viewer"));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
    }

    @Test
    void leavingRangeHidesThePanelOnce() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true, "Viewer"));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
    }

    @Test
    void changingLevelHidesThePanel() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("nether", 0, 64, 0, true, "Viewer"));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
    }

    @Test
    void twoChangesInOneTickGoOutOnceWithTheLastValue() {
        rules.state(OWNER, STATE);
        tick();
        rules.state(OWNER, new MonitorState(40, 2.5, 2));
        rules.state(OWNER, new MonitorState(50, 2.5, 2));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "show viewer owner 50.0"), panels());
    }

    @Test
    void goingIntoFocusAndOutAgainGoesOutEachTime() {
        rules.state(OWNER, STATE);
        tick();
        rules.state(OWNER, new MonitorState(30, 2.5, 2, true));
        tick();
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "show viewer owner 30.0 focused", "show viewer owner 30.0"), panels());
    }

    @Test
    void aViewerWhoOptsOutIsHiddenOnceAndSeesThePanelAgainAfterOptingIn() {
        rules.state(OWNER, STATE);
        tick();
        rules.showOthers(VIEWER, false);
        tick();
        rules.state(OWNER, new MonitorState(40, 2.5, 2));
        tick();
        rules.showOthers(VIEWER, true);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner", "show viewer owner 40.0"), panels());
    }

    @Test
    void anOwnerWhoseOnlyViewerOptedOutGetsNoCredit() {
        rules.showOthers(VIEWER, false);
        rules.state(OWNER, STATE);
        for (int tick = 0; tick < 10; tick++) {
            tick();
        }
        assertEquals(List.of(), sent);
    }

    @Test
    void anOptOutEndsAtLogout() {
        rules.showOthers(VIEWER, false);
        rules.logout(VIEWER);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void anEmptyAllowListLetsEveryoneSee() {
        rules.allowedViewers(OWNER, List.of());
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void onlyAViewerOnTheAllowListSeesWhateverTheCaseOfTheName() {
        players.put(new UUID(0, 3), new Spot("overworld", 1, 64, 0, true, "Other"));
        rules.allowedViewers(OWNER, List.of("vIEWER"));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void changingTheAllowListHidesAViewerAlreadyShown() {
        rules.state(OWNER, STATE);
        tick();
        rules.allowedViewers(OWNER, List.of("Someone"));
        tick();
        rules.allowedViewers(OWNER, List.of());
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner", "show viewer owner 30.0"), panels());
    }

    @Test
    void anAllowListOfOnlyInvalidNamesLetsNobodySee() {
        rules.allowedViewers(OWNER, List.of("Viewer!", "", "AVeryLongNameIndeed"));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
        assertTrue(WatchRules.isPlayerName("Viewer_2"));
        assertFalse(WatchRules.isPlayerName("Viewer!"));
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
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
        assertNull(rules.watched(OWNER));
        assertTrue(rules.isEmpty());
    }

    @Test
    void aSpectatorOwnerIsHidden() {
        rules.state(OWNER, STATE);
        tick();
        players.put(OWNER, new Spot("overworld", 0, 64, 0, false, "Owner"));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
    }

    @Test
    void nobodyWatchesThemselves() {
        players.remove(VIEWER);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
    }

    @Test
    void anOwnersLogoutHidesThePanelFromTheirViewers() {
        rules.state(OWNER, STATE);
        tick();
        rules.logout(OWNER);
        players.remove(OWNER);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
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
        assertEquals(List.of("show viewer owner 30.0"), panels());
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

    @Test
    void noCreditWithoutAViewer() {
        players.remove(VIEWER);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
    }

    @Test
    void oneCreditUntilAPictureArrives() {
        rules.state(OWNER, STATE);
        for (int tick = 0; tick < 20; tick++) {
            tick();
        }
        assertEquals(List.of("show viewer owner 30.0", "credit owner"), sent);
    }

    @Test
    void fourTicksPassBetweenCredits() {
        rules.state(OWNER, STATE);
        tick();
        sent.clear();
        assertTrue(rules.picture(OWNER, jpeg(1)));
        List<Integer> creditTicks = new ArrayList<>();
        for (int tick = 1; tick <= 4; tick++) {
            tick();
            if (sent.contains("credit owner")) {
                creditTicks.add(tick);
                sent.clear();
            }
        }
        assertEquals(List.of(4), creditTicks);
    }

    @Test
    void aPictureWithoutACreditIsDropped() {
        rules.state(OWNER, STATE);
        assertFalse(rules.picture(OWNER, jpeg(1)), "no credit was given yet");
        tick();
        assertTrue(rules.picture(OWNER, jpeg(1)));
        assertFalse(rules.picture(OWNER, jpeg(2)), "the credit was used");
    }

    @Test
    void aPictureOverTheLimitIsDroppedAndTheNextCreditStillComes() {
        rules.state(OWNER, STATE);
        tick();
        assertFalse(rules.picture(OWNER, new byte[WatchLimits.DEFAULT.maxBytes() + 1]));
        sent.clear();
        for (int tick = 0; tick < WatchLimits.DEFAULT.ticksBetweenPictures(); tick++) {
            tick();
        }
        assertEquals(List.of("credit owner"), sent);
        assertTrue(rules.picture(OWNER, new byte[WatchLimits.DEFAULT.maxBytes()]));
    }

    @Test
    void theRangeFollowsTheLimits() {
        rules.limits(new WatchLimits(8.0, WatchLimits.DEFAULT.maxSize(), WatchLimits.DEFAULT.maxBytes(), 4));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
        players.put(VIEWER, new Spot("overworld", 8, 64, 0, true, "Viewer"));
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void theCreditCarriesTheLimitsAndTheRateFollowsThem() {
        WatchLimits limits = new WatchLimits(16.0, new PictureSize(320, 180), 8 * 1024, 10);
        rules.limits(limits);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(limits, creditLimits);
        assertTrue(rules.picture(OWNER, jpeg(1)));
        sent.clear();
        List<Integer> creditTicks = new ArrayList<>();
        for (int tick = 1; tick <= 10; tick++) {
            tick();
            if (sent.contains("credit owner")) {
                creditTicks.add(tick);
                sent.clear();
            }
        }
        assertEquals(List.of(10), creditTicks);
    }

    @Test
    void theByteLimitFollowsTheLimits() {
        rules.limits(new WatchLimits(16.0, WatchLimits.DEFAULT.maxSize(), 8 * 1024, 1));
        rules.state(OWNER, STATE);
        tick();
        assertFalse(rules.picture(OWNER, new byte[8 * 1024 + 1]));
        tick();
        assertTrue(rules.picture(OWNER, new byte[8 * 1024]));
    }

    @Test
    void limitsOutsideTheBoundsAreClampedBeforeTheyApply() {
        rules.limits(new WatchLimits(1000.0, new PictureSize(10_000, 10_000), Integer.MAX_VALUE, 0));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(WatchLimits.CEILING.maxSize(), creditLimits.maxSize());
        assertEquals(WatchLimits.CEILING.maxBytes(), creditLimits.maxBytes());
        assertEquals(WatchLimits.FLOOR.ticksBetweenPictures(), creditLimits.ticksBetweenPictures());
    }

    @Test
    void aPictureFromAPlayerWhoIsNotWatchedIsDropped() {
        assertFalse(rules.picture(OWNER, jpeg(1)));
        assertTrue(rules.isEmpty());
    }

    @Test
    void theViewerGetsThePictureOnceAndTheNewestReplacesTheOlder() {
        rules.state(OWNER, STATE);
        tick();
        rules.picture(OWNER, jpeg(1));
        tick();
        rules.received(VIEWER, OWNER);
        for (int tick = 0; tick < 4; tick++) {
            tick();
        }
        rules.picture(OWNER, jpeg(2));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "credit owner", "picture viewer owner 1", "credit owner",
                "picture viewer owner 2"), sent);
    }

    @Test
    void aSecondPictureWaitsUntilTheFirstIsReceivedAndThenOnlyTheNewestGoes() {
        rules.state(OWNER, STATE);
        tick();
        rules.picture(OWNER, jpeg(1));
        tick();
        for (int picture = 2; picture <= 3; picture++) {
            for (int tick = 0; tick < 4; tick++) {
                tick();
            }
            assertTrue(rules.picture(OWNER, jpeg(picture)));
        }
        tick();
        assertEquals(List.of("picture viewer owner 1"), sent.stream().filter(line -> line.startsWith("picture")).toList());
        rules.received(VIEWER, OWNER);
        tick();
        tick();
        assertEquals(List.of("picture viewer owner 1", "picture viewer owner 3"),
                sent.stream().filter(line -> line.startsWith("picture")).toList());
    }

    @Test
    void aViewerWhoComesIntoRangeGetsTheNewestPictureAtOnce() {
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true, "Viewer"));
        UUID other = new UUID(0, 3);
        players.put(other, new Spot("overworld", 1, 64, 0, true, "Other"));
        rules.state(OWNER, STATE);
        tick();
        rules.picture(OWNER, jpeg(1));
        tick();
        sent.clear();
        players.put(VIEWER, new Spot("overworld", 10, 64, 0, true, "Viewer"));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "picture viewer owner 1"), sent);
    }

    @Test
    void receivedForAPairThatHasNothingInFlightIsIgnored() {
        rules.received(VIEWER, OWNER);
        rules.state(OWNER, STATE);
        tick();
        rules.received(VIEWER, OWNER);
        rules.received(OWNER, VIEWER);
        assertEquals(List.of("show viewer owner 30.0", "credit owner"), sent);
    }

    @Test
    void hidingTheMonitorDropsTheStoredPicture() {
        rules.state(OWNER, STATE);
        tick();
        rules.picture(OWNER, jpeg(1));
        rules.state(OWNER, null);
        tick();
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "credit owner", "hide viewer owner", "show viewer owner 30.0", "credit owner"),
                sent);
    }

    @Test
    void anOwnerWithAPictureLeavesNothingBehindAtLogout() {
        rules.state(OWNER, STATE);
        tick();
        rules.picture(OWNER, jpeg(1));
        tick();
        assertNotNull(rules.watched(OWNER));
        rules.logout(OWNER);
        players.remove(OWNER);
        tick();
        assertTrue(rules.isEmpty());
    }

    @Test
    void theOwnerHearsTheViewerCountOnlyWhenItChanges() {
        UUID other = new UUID(0, 3);
        rules.state(OWNER, STATE);
        tick();
        tick();
        players.put(other, new Spot("overworld", 0, 64, 8, true, "Other"));
        tick();
        tick();
        players.put(VIEWER, new Spot("overworld", 40, 64, 0, true, "Viewer"));
        players.put(other, new Spot("overworld", 0, 64, 40, true, "Other"));
        tick();
        tick();
        assertEquals(List.of("owner 1", "owner 2", "owner 0"), counts);
    }

    @Test
    void hidingTheMonitorTellsTheOwnerNobodyWatches() {
        rules.state(OWNER, STATE);
        tick();
        rules.state(OWNER, null);
        tick();
        tick();
        assertEquals(List.of("owner 1", "owner 0"), counts);
        assertTrue(rules.isEmpty());
    }

    @Test
    void anOwnerWhoLeftIsSentNoCount() {
        rules.state(OWNER, STATE);
        tick();
        rules.logout(OWNER);
        players.remove(OWNER);
        tick();
        assertEquals(List.of("owner 1"), counts);
        assertTrue(rules.isEmpty());
    }

    private static byte[] jpeg(int marker) {
        return new byte[] {(byte) marker, 1, 2, 3};
    }

    /** What was sent about the panels themselves, without credits and pictures. */
    private List<String> panels() {
        return sent.stream().filter(line -> line.startsWith("show") || line.startsWith("hide")).toList();
    }

    private void tick() {
        rules.tick(players, out);
    }

    private static String name(UUID player) {
        return player.equals(OWNER) ? "owner" : player.equals(VIEWER) ? "viewer" : "other";
    }
}
