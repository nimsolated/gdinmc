package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.nimsolated.gdinmc.watch.PictureTiles.Tile;
import io.github.nimsolated.gdinmc.watch.WatchRules.Spot;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class WatchRulesTest {

    private static final UUID OWNER = new UUID(0, 1);
    private static final UUID VIEWER = new UUID(0, 2);
    /** Scoreboard teams, which the rules compare by identity as Minecraft's {@code Team.isAlliedTo} does. */
    private static final Object RED_TEAM = new Object();
    private static final Object BLUE_TEAM = new Object();
    private static final MonitorState STATE = new MonitorState(30, 2.5, 2);
    private static final PictureSize SIZE = new PictureSize(640, 360);
    private static final int TILE_BYTES = WatchLimits.DEFAULT.maxBytes() / PictureTiles.COUNT;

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
        public void tiles(UUID viewer, UUID owner, PictureSize size, List<Tile> tiles) {
            sent.add("tiles %s %s %dx%d %s".formatted(name(viewer), name(owner), size.width(), size.height(), describe(tiles)));
        }

        @Override
        public void viewers(UUID owner, int count) {
            counts.add("%s %d".formatted(name(owner), count));
        }
    };

    @BeforeEach
    void ownerAndViewerStandSixteenBlocksApart() {
        players.put(OWNER, new Spot("overworld", 0, 64, 0, true, "Owner", null));
        players.put(VIEWER, new Spot("overworld", 16, 64, 0, true, "Viewer", null));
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
        players.put(VIEWER, new Spot("overworld", 16.01, 64, 0, true, "Viewer", null));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
    }

    @Test
    void aViewerInAnotherLevelSeesNothing() {
        players.put(VIEWER, new Spot("nether", 1, 64, 0, true, "Viewer", null));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
    }

    @Test
    void leavingRangeHidesThePanelOnce() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true, "Viewer", null));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
    }

    @Test
    void changingLevelHidesThePanel() {
        rules.state(OWNER, STATE);
        tick();
        players.put(VIEWER, new Spot("nether", 0, 64, 0, true, "Viewer", null));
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
        rules.allowedViewers(OWNER, List.of(), false);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void onlyAViewerOnTheAllowListSeesWhateverTheCaseOfTheName() {
        players.put(new UUID(0, 3), new Spot("overworld", 1, 64, 0, true, "Other", null));
        rules.allowedViewers(OWNER, List.of("vIEWER"), false);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void changingTheAllowListHidesAViewerAlreadyShown() {
        rules.state(OWNER, STATE);
        tick();
        rules.allowedViewers(OWNER, List.of("Someone"), false);
        tick();
        rules.allowedViewers(OWNER, List.of(), false);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner", "show viewer owner 30.0"), panels());
    }

    @Test
    void anAllowListOfOnlyInvalidNamesLetsNobodySee() {
        rules.allowedViewers(OWNER, List.of("Viewer!", "", "AVeryLongNameIndeed"), false);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
        assertTrue(WatchRules.isPlayerName("Viewer_2"));
        assertFalse(WatchRules.isPlayerName("Viewer!"));
    }

    @Test
    void withTheTeamOffAndNoNamesEveryoneNearSees() {
        ownerAndViewerOnOneTeamAndOtherOnAnother();
        rules.allowedViewers(OWNER, List.of(), false);
        tick();
        assertEquals(List.of("show other owner 30.0", "show viewer owner 30.0"), sortedPanels());
    }

    @Test
    void withTheTeamOffOnlyTheNamesSeeAndNotTheTeam() {
        ownerAndViewerOnOneTeamAndOtherOnAnother();
        // As an older client's list, which the relay passes with the team off.
        rules.allowedViewers(OWNER, List.of("Other"), false);
        tick();
        assertEquals(List.of("show other owner 30.0"), sortedPanels());
    }

    @Test
    void withTheTeamOnAndNoNamesOnlyTheTeamSees() {
        ownerAndViewerOnOneTeamAndOtherOnAnother();
        rules.allowedViewers(OWNER, List.of(), true);
        tick();
        assertEquals(List.of("show viewer owner 30.0"), sortedPanels());
    }

    @Test
    void withTheTeamOnTheTeamAndTheNamesSee() {
        ownerAndViewerOnOneTeamAndOtherOnAnother();
        rules.allowedViewers(OWNER, List.of("Other"), true);
        tick();
        assertEquals(List.of("show other owner 30.0", "show viewer owner 30.0"), sortedPanels());
    }

    @Test
    void aViewerWhoLeavesTheTeamLosesThePanelOnTheNextTick() {
        ownerAndViewerOnOneTeamAndOtherOnAnother();
        rules.allowedViewers(OWNER, List.of(), true);
        tick();
        players.put(VIEWER, new Spot("overworld", 16, 64, 0, true, "Viewer", null));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "hide viewer owner"), panels());
    }

    @Test
    void theTeamAloneLetsNobodySeeWhileTheOwnerIsOnNone() {
        rules.allowedViewers(OWNER, List.of(), true);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), sent);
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
        players.put(OWNER, new Spot("overworld", 0, 64, 0, false, "Owner", null));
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
        assertTrue(rules.tiles(OWNER, SIZE, all(1)));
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
    void anUpdateWithoutACreditIsDropped() {
        rules.state(OWNER, STATE);
        assertFalse(rules.tiles(OWNER, SIZE, all(1)), "no credit was given yet");
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, all(1)));
        assertFalse(rules.tiles(OWNER, SIZE, all(2)), "the credit was used");
    }

    @Test
    void aTileOverItsShareOfTheLimitIsDroppedAndTheNextCreditStillComes() {
        rules.state(OWNER, STATE);
        tick();
        List<Tile> tooLarge = new ArrayList<>(all(1));
        tooLarge.set(5, new Tile(5, new byte[TILE_BYTES + 1]));
        assertFalse(rules.tiles(OWNER, SIZE, tooLarge));
        sent.clear();
        for (int tick = 0; tick < WatchLimits.DEFAULT.ticksBetweenPictures(); tick++) {
            tick();
        }
        assertEquals(List.of("credit owner"), sent);
        assertTrue(rules.tiles(OWNER, SIZE, IntStream.range(0, PictureTiles.COUNT).mapToObj(index -> new Tile(index, new byte[TILE_BYTES]))
                .toList()));
    }

    @Test
    void anUpdateThatLeavesTilesOutNeedsAWholePictureOfTheSameSizeBefore() {
        rules.state(OWNER, STATE);
        tick();
        assertFalse(rules.tiles(OWNER, SIZE, List.of(tile(0, 1))), "there is no picture to change yet");
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, all(1)));
        freshCredit();
        assertFalse(rules.tiles(OWNER, new PictureSize(320, 180), List.of(tile(0, 2))), "the size changed");
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, List.of(tile(0, 2))));
    }

    @Test
    void tilesOutOfTheGridOrTwiceInItOrAPictureTooSmallForItAreDropped() {
        rules.state(OWNER, STATE);
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, all(1)));
        for (List<Tile> bad : List.of(List.of(tile(PictureTiles.COUNT, 2)), List.of(tile(-1, 2)), List.of(tile(3, 2), tile(3, 2)))) {
            freshCredit();
            assertFalse(rules.tiles(OWNER, SIZE, bad), describe(bad));
        }
        freshCredit();
        assertFalse(rules.tiles(OWNER, new PictureSize(3, 360), all(2)));
    }

    @Test
    void theRangeFollowsTheLimits() {
        rules.limits(new WatchLimits(8.0, WatchLimits.DEFAULT.maxSize(), WatchLimits.DEFAULT.maxBytes(), 4));
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of(), panels());
        players.put(VIEWER, new Spot("overworld", 8, 64, 0, true, "Viewer", null));
        tick();
        assertEquals(List.of("show viewer owner 30.0"), panels());
    }

    @Test
    void theSameLimitsStayWhileTheConfigsNumbersRepeat() {
        rules.limits(16.0, 320, 180, 16 * 1024, 1);
        rules.state(OWNER, STATE);
        tick();
        WatchLimits first = creditLimits;
        assertEquals(new WatchLimits(16.0, new PictureSize(320, 180), 16 * 1024, 1), first);
        assertTrue(rules.tiles(OWNER, new PictureSize(320, 180), all(1)));
        creditLimits = null;
        rules.limits(16.0, 320, 180, 16 * 1024, 1);
        tick();
        assertSame(first, creditLimits);
        assertTrue(rules.tiles(OWNER, new PictureSize(320, 180), all(1)));
        rules.limits(16.0, 160, 90, 16 * 1024, 1);
        tick();
        assertEquals(new PictureSize(160, 90), creditLimits.maxSize());
    }

    @Test
    void theCreditCarriesTheLimitsAndTheRateFollowsThem() {
        WatchLimits limits = new WatchLimits(16.0, new PictureSize(320, 180), 16 * 1024, 10);
        rules.limits(limits);
        rules.state(OWNER, STATE);
        tick();
        assertEquals(limits, creditLimits);
        assertTrue(rules.tiles(OWNER, new PictureSize(320, 180), all(1)));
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
    void theTilesShareFollowsTheLimitsAndTheirSize() {
        rules.limits(new WatchLimits(16.0, new PictureSize(320, 180), 16 * 1024, 1));
        rules.state(OWNER, STATE);
        tick();
        assertFalse(rules.tiles(OWNER, new PictureSize(320, 180), sized(16 * 1024 / PictureTiles.COUNT + 1)));
        tick();
        assertFalse(rules.tiles(OWNER, SIZE, all(1)), "larger than the limits");
        tick();
        assertTrue(rules.tiles(OWNER, new PictureSize(320, 180), sized(16 * 1024 / PictureTiles.COUNT)));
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
    void anUpdateFromAPlayerWhoIsNotWatchedIsDropped() {
        assertFalse(rules.tiles(OWNER, SIZE, all(1)));
        assertTrue(rules.isEmpty());
    }

    @Test
    void theViewerGetsTheWholePictureOnceAndThenOnlyTheChangedTiles() {
        rules.state(OWNER, STATE);
        tick();
        rules.tiles(OWNER, SIZE, all(1));
        tick();
        rules.received(VIEWER, OWNER);
        for (int tick = 0; tick < 4; tick++) {
            tick();
        }
        rules.tiles(OWNER, SIZE, List.of(tile(5, 2)));
        tick();
        tick();
        assertEquals(List.of("show viewer owner 30.0", "credit owner", "tiles viewer owner 640x360 " + describe(all(1)), "credit owner",
                "tiles viewer owner 640x360 5:2"), sent);
    }

    @Test
    void aViewerWhoWasBehindGetsEveryTileThatChangedSinceInOneUpdate() {
        rules.state(OWNER, STATE);
        tick();
        rules.tiles(OWNER, SIZE, all(1));
        tick();
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, List.of(tile(2, 2), tile(9, 2))));
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, List.of(tile(2, 3), tile(7, 3))));
        tick();
        assertEquals(List.of("tiles viewer owner 640x360 " + describe(all(1))), tileUpdates());
        rules.received(VIEWER, OWNER);
        tick();
        tick();
        assertEquals(List.of("tiles viewer owner 640x360 " + describe(all(1)), "tiles viewer owner 640x360 2:3 7:3 9:2"), tileUpdates());
    }

    @Test
    void aViewerWhoComesIntoRangeGetsEveryTileAtOnce() {
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true, "Viewer", null));
        UUID other = new UUID(0, 3);
        players.put(other, new Spot("overworld", 1, 64, 0, true, "Other", null));
        rules.state(OWNER, STATE);
        tick();
        rules.tiles(OWNER, SIZE, all(1));
        freshCredit();
        rules.tiles(OWNER, SIZE, List.of(tile(4, 2)));
        sent.clear();
        players.put(VIEWER, new Spot("overworld", 10, 64, 0, true, "Viewer", null));
        tick();
        List<Tile> newest = new ArrayList<>(all(1));
        newest.set(4, tile(4, 2));
        assertEquals(List.of("show viewer owner 30.0", "tiles viewer owner 640x360 " + describe(newest)), sent);
    }

    @Test
    void aViewerWhoseTilesAreOverLoweredLimitsWaitsForTheOwnersNextWholePicture() {
        players.put(VIEWER, new Spot("overworld", 20, 64, 0, true, "Viewer", null));
        UUID other = new UUID(0, 3);
        players.put(other, new Spot("overworld", 1, 64, 0, true, "Other", null));
        rules.state(OWNER, STATE);
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, sized(TILE_BYTES)));
        WatchLimits lowered = new WatchLimits(16.0, SIZE, 16 * 1024, 4);
        rules.limits(lowered);
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, List.of(tile(4, 2))));
        sent.clear();
        players.put(VIEWER, new Spot("overworld", 10, 64, 0, true, "Viewer", null));
        tick();
        assertEquals(List.of("show viewer owner 30.0"), sent.stream().filter(line -> line.contains(" viewer ")).toList());
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, sized(lowered.maxBytes() / PictureTiles.COUNT)));
        tick();
        assertEquals(1, sent.stream().filter(line -> line.startsWith("tiles viewer owner 640x360 0:0 1:0")).count());
    }

    @Test
    void limitsLoweredWhileACreditIsOutSendAnotherCreditWithTheNewLimitsOnce() {
        rules.state(OWNER, STATE);
        tick();
        WatchLimits lowered = new WatchLimits(16.0, SIZE, 16 * 1024, 4);
        rules.limits(lowered);
        sent.clear();
        tick();
        tick();
        assertEquals(List.of("credit owner"), sent);
        assertEquals(lowered, creditLimits);
    }

    @Test
    void anIdleOwnersPictureForTheNewLimitsReachesAViewerWhoComesBackAtOnce() {
        rules.state(OWNER, STATE);
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, sized(TILE_BYTES)));
        tick();
        rules.received(VIEWER, OWNER);
        // The Owner holds this credit: an idle editor draws no new frame to answer it with.
        freshCredit();
        players.put(VIEWER, new Spot("overworld", 40, 64, 0, true, "Viewer", null));
        tick();
        rules.limits(new WatchLimits(16.0, SIZE, 16 * 1024, 4));
        tick();
        // The Owner's client makes its picture for the limits of the newest credit it holds.
        List<Tile> picture = sized(creditLimits.maxBytes() / PictureTiles.COUNT);
        assertTrue(rules.tiles(OWNER, SIZE, picture));
        sent.clear();
        players.put(VIEWER, new Spot("overworld", 10, 64, 0, true, "Viewer", null));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "tiles viewer owner 640x360 " + describe(picture)),
                sent.stream().filter(line -> line.contains(" viewer ")).toList());
    }

    @Test
    void anUpdateForTheOldLimitsThenOneForTheNewAreBothTakenAndTheNewTilesKept() {
        rules.state(OWNER, STATE);
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, sized(TILE_BYTES)));
        tick();
        rules.received(VIEWER, OWNER);
        freshCredit();
        WatchLimits lowered = new WatchLimits(16.0, SIZE, 16 * 1024, 4);
        rules.limits(lowered);
        tick();
        // Within the new share alone, but together with the kept tiles still over the new limit.
        assertTrue(rules.tiles(OWNER, SIZE, List.of(tile(4, 2))), "made for the credit before the change");
        List<Tile> picture = sized(lowered.maxBytes() / PictureTiles.COUNT);
        assertTrue(rules.tiles(OWNER, SIZE, picture), "made for the credit with the new limits");
        assertFalse(rules.tiles(OWNER, SIZE, List.of()), "no credit is left");
        sent.clear();
        tick();
        assertEquals(List.of("tiles viewer owner 640x360 " + describe(picture)), tileUpdates());
        freshCredit();
        assertTrue(sent.contains("credit owner"));
    }

    @Test
    void anOwnerWithoutACreditWhoseTilesAreOverLoweredLimitsGetsOneOnTheViewersFirstTick() {
        rules.state(OWNER, STATE);
        tick();
        assertTrue(rules.tiles(OWNER, SIZE, sized(TILE_BYTES)));
        players.put(VIEWER, new Spot("overworld", 40, 64, 0, true, "Viewer", null));
        WatchLimits lowered = new WatchLimits(16.0, SIZE, 16 * 1024, 4);
        rules.limits(lowered);
        freshCredit();
        sent.clear();
        players.put(VIEWER, new Spot("overworld", 10, 64, 0, true, "Viewer", null));
        tick();
        assertEquals(List.of("show viewer owner 30.0", "credit owner"), sent);
        assertEquals(lowered, creditLimits);
    }

    @Test
    void anEmptyUpdateOnlyReturnsTheCredit() {
        rules.state(OWNER, STATE);
        tick();
        rules.tiles(OWNER, SIZE, all(1));
        tick();
        rules.received(VIEWER, OWNER);
        freshCredit();
        assertTrue(rules.tiles(OWNER, SIZE, List.of()));
        freshCredit();
        assertEquals(List.of("tiles viewer owner 640x360 " + describe(all(1))), tileUpdates());
        assertEquals(3, sent.stream().filter("credit owner"::equals).count());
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
        rules.tiles(OWNER, SIZE, all(1));
        rules.state(OWNER, null);
        tick();
        rules.state(OWNER, STATE);
        tick();
        assertEquals(List.of("show viewer owner 30.0", "credit owner", "hide viewer owner", "show viewer owner 30.0", "credit owner"),
                sent);
        assertFalse(rules.tiles(OWNER, SIZE, List.of(tile(0, 2))), "the tiles to change are gone");
    }

    @Test
    void anOwnerWithAPictureLeavesNothingBehindAtLogout() {
        rules.state(OWNER, STATE);
        tick();
        rules.tiles(OWNER, SIZE, all(1));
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
        players.put(other, new Spot("overworld", 0, 64, 8, true, "Other", null));
        tick();
        tick();
        players.put(VIEWER, new Spot("overworld", 40, 64, 0, true, "Viewer", null));
        players.put(other, new Spot("overworld", 0, 64, 40, true, "Other", null));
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

    private static Tile tile(int index, int marker) {
        return new Tile(index, new byte[] {(byte) marker, 1, 2, 3});
    }

    private static List<Tile> all(int marker) {
        return IntStream.range(0, PictureTiles.COUNT).mapToObj(index -> tile(index, marker)).toList();
    }

    private static List<Tile> sized(int bytes) {
        return IntStream.range(0, PictureTiles.COUNT).mapToObj(index -> new Tile(index, new byte[bytes])).toList();
    }

    private static String describe(List<Tile> tiles) {
        return tiles.stream().map(tile -> tile.index() + ":" + tile.jpeg()[0]).collect(Collectors.joining(" "));
    }

    /** Ticks until the Owner holds a credit again, so the next update is taken. */
    private void freshCredit() {
        for (int tick = 0; tick < WatchLimits.DEFAULT.ticksBetweenPictures(); tick++) {
            tick();
        }
    }

    /** What was sent about the panels themselves, without credits and pictures. */
    private List<String> panels() {
        return sent.stream().filter(line -> line.startsWith("show") || line.startsWith("hide")).toList();
    }

    private List<String> sortedPanels() {
        return panels().stream().sorted().toList();
    }

    /** Other stands near both, so only the rules keep the panel from them. */
    private void ownerAndViewerOnOneTeamAndOtherOnAnother() {
        players.put(OWNER, new Spot("overworld", 0, 64, 0, true, "Owner", RED_TEAM));
        players.put(VIEWER, new Spot("overworld", 16, 64, 0, true, "Viewer", RED_TEAM));
        players.put(new UUID(0, 3), new Spot("overworld", 1, 64, 0, true, "Other", BLUE_TEAM));
        rules.state(OWNER, STATE);
    }

    private List<String> tileUpdates() {
        return sent.stream().filter(line -> line.startsWith("tiles")).toList();
    }

    private void tick() {
        rules.tick(players, out);
    }

    private static String name(UUID player) {
        return player.equals(OWNER) ? "owner" : player.equals(VIEWER) ? "viewer" : "other";
    }
}
