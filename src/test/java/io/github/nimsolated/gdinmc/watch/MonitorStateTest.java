package io.github.nimsolated.gdinmc.watch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MonitorStateTest {

    @Test
    void widthAndDistanceAreHeldToTheConfigsRange() {
        assertEquals(new MonitorState(30, 8, 1), new MonitorState(30, 100, 0).clamped());
        assertEquals(new MonitorState(30, 0.5, 8), new MonitorState(30, -1, 50).clamped());
        assertEquals(new MonitorState(30, 2.5, 2), new MonitorState(30, 2.5, 2).clamped());
        assertEquals(new MonitorState(30, 8, 1, true), new MonitorState(30, 100, 0, true).clamped());
    }

    @Test
    void aStateThatIsNotANumberIsNotValid() {
        assertTrue(new MonitorState(30, 2.5, 2).valid());
        assertFalse(new MonitorState(Double.NaN, 2.5, 2).valid());
        assertFalse(new MonitorState(30, Double.POSITIVE_INFINITY, 2).valid());
        assertFalse(new MonitorState(30, 2.5, Double.NaN).valid());
    }
}
