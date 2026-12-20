package io.github.nimsolated.gdinmc.writing;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.github.nimsolated.gdinmc.game.GameMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Who may write by setting, level and host, the limit of typed writes a tick, and when a subscriber hears their flags. */
class WriteRulesTest {

    private static final WriteRules.Settings ON = new WriteRules.Settings(true, 2, false);
    private static final WriteRules.Settings OFF = new WriteRules.Settings(false, 2, false);
    private static final UUID PLAYER = new UUID(0, 1);

    @Test
    void theHostMayWriteAtAnyLevelAndOthersFromTheSettingsLevelUnlessWritesAreOff() {
        WriteRules rules = new WriteRules();
        assertEquals(GameMessages.WORLD_WRITES, WriteRules.flags(ON, 0, true));
        assertEquals(0, WriteRules.flags(ON, 1, false));
        assertEquals(GameMessages.WORLD_WRITES, WriteRules.flags(ON, 2, false));
        assertEquals(0, WriteRules.flags(OFF, 4, true));
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 0, true, 0, ON));
        assertEquals(Actions.PERMISSION, rules.typedWrite(PLAYER, 1, false, 0, ON));
        assertEquals(Actions.OK, rules.typedWrite(PLAYER, 2, false, 0, ON));
        assertEquals(Actions.OFF, rules.typedWrite(PLAYER, 4, true, 0, OFF));
    }

    @Test
    void onlyTheHostOrASettingLetsAWriteChangeAnotherPlayer() {
        assertEquals(true, WriteRules.mayChangeOtherPlayers(ON, true));
        assertEquals(false, WriteRules.mayChangeOtherPlayers(ON, false));
        assertEquals(true, WriteRules.mayChangeOtherPlayers(new WriteRules.Settings(true, 2, true), false));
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
