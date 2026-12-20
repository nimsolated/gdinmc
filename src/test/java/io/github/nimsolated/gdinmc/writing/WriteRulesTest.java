package io.github.nimsolated.gdinmc.writing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.nimsolated.gdinmc.game.GameMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Who may write and run commands by setting, level and host, the limits, and when a subscriber hears their flags. */
class WriteRulesTest {

    private static final WriteRules.Settings ON = new WriteRules.Settings(true, 2, false, 2, PathRules.Mode.NONE, 4);
    private static final WriteRules.Settings OFF = new WriteRules.Settings(false, 2, false, 2, PathRules.Mode.NONE, 4);
    private static final int BOTH = GameMessages.WORLD_WRITES | GameMessages.WORLD_COMMANDS;
    private static final int CLIENT_PATHS = GameMessages.WORLD_CLIENT_PATHS | GameMessages.WORLD_CLIENT_PATH_WRITES;
    private static final UUID PLAYER = new UUID(0, 1);

    @Test
    void theHostMayWriteAtAnyLevelAndOthersFromTheSettingsLevelUnlessWritesAreOff() {
        WriteRules rules = new WriteRules();
        assertEquals(BOTH | GameMessages.WORLD_SERVER_PATHS | CLIENT_PATHS, WriteRules.flags(ON, 0, true));
        assertEquals(0, WriteRules.flags(ON, 1, false));
        assertEquals(BOTH, WriteRules.flags(ON, 2, false));
        assertEquals(CLIENT_PATHS, WriteRules.flags(OFF, 4, true));
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 0, true, 0, ON));
        assertEquals(Actions.PERMISSION, rules.typedWrite(PLAYER, 1, false, 0, ON));
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 2, false, 0, ON));
        assertEquals(Actions.OFF, rules.typedWrite(PLAYER, 4, true, 0, OFF));
    }

    @Test
    void onlyTheHostOrASettingLetsAWriteChangeAnotherPlayer() {
        assertEquals(true, WriteRules.mayChangeOtherPlayers(ON, true));
        assertEquals(false, WriteRules.mayChangeOtherPlayers(ON, false));
        assertEquals(true, WriteRules.mayChangeOtherPlayers(new WriteRules.Settings(true, 2, true, 2, PathRules.Mode.NONE, 4), false));
    }

    @Test
    void serverPathsNeedTheirLevelOrTheHostAndGameWritesAndHaveTheirOwnLimit() {
        WriteRules rules = new WriteRules();
        assertEquals(GameMessages.WORLD_SERVER_PATHS, WriteRules.flags(ON, 4, false) & GameMessages.WORLD_SERVER_PATHS);
        assertEquals(0, WriteRules.flags(ON, 3, false) & GameMessages.WORLD_SERVER_PATHS);
        assertEquals(0, WriteRules.flags(OFF, 4, true) & GameMessages.WORLD_SERVER_PATHS);
        assertEquals(Actions.OK, rules.serverPath(PLAYER, 0, true, 0, ON));
        assertEquals(Actions.PERMISSION, rules.serverPath(PLAYER, 3, false, 0, ON));
        assertEquals(Actions.OFF, rules.serverPath(PLAYER, 4, true, 0, OFF));
        for (int i = 3; i < WriteRules.PATH_BURST; i++) {
            assertEquals(Actions.OK, rules.serverPath(PLAYER, 4, false, 0, ON));
        }
        assertEquals(Actions.RATE, rules.serverPath(PLAYER, 4, false, 0, ON));
        // Commands keep their own limit, and a tick later one more path may run.
        assertEquals(Actions.OK, rules.command(PLAYER, 4, false, 0, ON));
        assertEquals(Actions.OK, rules.serverPath(PLAYER, 4, false, WriteRules.TICKS_PER_PATH, ON));
    }

    @Test
    void clientPathsFollowTheSettingWhateverGameWritesSaysAndTheHostMayAlwaysChangeValues() {
        for (WriteRules.Settings writes : List.of(ON, OFF)) {
            assertEquals(0, WriteRules.flags(withClientPaths(writes, PathRules.Mode.NONE), 0, false));
            assertEquals(GameMessages.WORLD_CLIENT_PATHS, WriteRules.flags(withClientPaths(writes, PathRules.Mode.READ), 0, false));
            assertEquals(CLIENT_PATHS, WriteRules.flags(withClientPaths(writes, PathRules.Mode.READ_WRITE), 0, false));
            assertEquals(CLIENT_PATHS, WriteRules.flags(withClientPaths(writes, PathRules.Mode.NONE), 0, true) & CLIENT_PATHS);
        }
    }

    private static WriteRules.Settings withClientPaths(WriteRules.Settings settings, PathRules.Mode mode) {
        return new WriteRules.Settings(settings.gameWrites(), settings.writePermissionLevel(), settings.writeOtherPlayers(),
                settings.commandPermissionLevel(), mode, settings.serverPathLevel());
    }

    @Test
    void commandsTakeTheirOwnLevelAndRunAtThePlayersOwnOrTheHostsFour() {
        WriteRules.Settings commandsAtThree = new WriteRules.Settings(true, 2, false, 3, PathRules.Mode.NONE, 4);
        assertEquals(GameMessages.WORLD_WRITES, WriteRules.flags(commandsAtThree, 2, false));
        assertEquals(BOTH, WriteRules.flags(commandsAtThree, 3, false));
        assertEquals(BOTH | GameMessages.WORLD_SERVER_PATHS | CLIENT_PATHS, WriteRules.flags(commandsAtThree, 0, true));
        WriteRules rules = new WriteRules();
        assertEquals(Actions.PERMISSION, rules.command(PLAYER, 2, false, 0, commandsAtThree));
        assertEquals(Actions.OK, rules.command(PLAYER, 3, false, 0, commandsAtThree));
        assertEquals(Actions.OK, rules.command(PLAYER, 0, true, 0, commandsAtThree));
        assertEquals(Actions.OFF, rules.command(PLAYER, 4, true, 0, OFF));
        assertEquals(3, WriteRules.commandLevel(3, false));
        // The host with cheats off is level 0, and their game writes everything in their own world.
        assertEquals(WriteRules.HOST_COMMAND_LEVEL, WriteRules.commandLevel(0, true));
    }

    @Test
    void aBurstOfCommandsPassesThenOneEveryTwoTicksAlsoCountingRefusedOnes() {
        WriteRules rules = new WriteRules();
        for (int i = 0; i < WriteRules.COMMAND_BURST; i++) {
            assertEquals(Actions.PERMISSION, rules.command(PLAYER, 0, false, 100, ON));
        }
        assertEquals(Actions.RATE, rules.command(PLAYER, 4, true, 100, ON));
        assertEquals(Actions.RATE, rules.command(PLAYER, 4, true, 100 + WriteRules.TICKS_PER_COMMAND - 1, ON));
        assertEquals(Actions.OK, rules.command(PLAYER, 4, true, 100 + WriteRules.TICKS_PER_COMMAND, ON));
        assertEquals(Actions.OK, rules.command(new UUID(0, 2), 4, true, 100, ON), "each player has their own limit");
        // Typed writes keep their own limit.
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 4, true, 100, ON));
    }

    @Test
    void pastTheLimitInOneTickEveryWriteIsRefusedUntilTheNextTick() {
        WriteRules rules = new WriteRules();
        for (int i = 0; i < WriteRules.TYPED_OPS_PER_TICK; i++) {
            // Refused writes count too, so a player without the level cannot flood the server either.
            assertEquals(Actions.PERMISSION, rules.typedWrite(PLAYER, 0, false, 7, ON));
        }
        assertEquals(Actions.RATE, rules.typedWrite(PLAYER, 4, true, 7, ON));
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 4, true, 8, ON));
        assertEquals(Actions.OK, rules.typedWrite(new UUID(0, 2), 4, true, 7, ON), "each player has their own limit");
    }

    @Test
    void aSubscriberHearsTheirFlagsAtTheSubscribeAndThenOnlyWhenTheyChange() {
        WriteRules rules = new WriteRules();
        List<Integer> heard = new ArrayList<>();
        WriteRules.Out out = (player, flags) -> heard.add(flags);
        rules.update(PLAYER, GameMessages.WORLD_WRITES, out);
        assertEquals(List.of(), heard, "nobody hears before they subscribe");
        rules.subscribe(PLAYER, true, 0, out);
        rules.update(PLAYER, 0, out);
        rules.update(PLAYER, GameMessages.WORLD_WRITES, out);
        rules.update(PLAYER, GameMessages.WORLD_WRITES, out);
        assertEquals(List.of(0, GameMessages.WORLD_WRITES), heard);
        rules.subscribe(PLAYER, false, 0, out);
        rules.update(PLAYER, 0, out);
        rules.logout(PLAYER);
        rules.update(PLAYER, GameMessages.WORLD_WRITES, out);
        assertEquals(List.of(0, GameMessages.WORLD_WRITES), heard);
    }
}
