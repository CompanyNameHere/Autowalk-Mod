package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** One correction is lag; three within ten seconds mean the server rejects how we move. */
class SetbackMeterTest {
    @Test
    void threeCloseTogetherCount() {
        var m = new SetbackMeter();
        assertFalse(m.record(100));
        assertFalse(m.record(150));
        assertTrue(m.record(250));
    }

    @Test
    void spreadOutDoNot() {
        var m = new SetbackMeter();
        assertFalse(m.record(0));
        assertFalse(m.record(400));
        assertFalse(m.record(800));
    }
}
