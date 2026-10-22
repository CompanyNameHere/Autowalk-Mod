package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class MouseCancelTest {
    @Test
    void smallBumpsAndARestingHandNeverCancel() {
        MouseCancel m = new MouseCancel(20);
        for (int i = 0; i < 400; i++) m.push(i % 7 == 0 ? 6 : 0.5); // jitter and the odd nudge
        assertFalse(m.exceeds(450));
    }

    @Test
    void aDeliberateLookAroundCancels() {
        MouseCancel m = new MouseCancel(20);
        boolean cancelled = false;
        for (int i = 0; i < 20; i++) { // ~40 px per tick for a second: clearly looking around
            m.push(40);
            cancelled |= m.exceeds(450);
        }
        assertTrue(cancelled);
    }

    @Test
    void oldMovementAgesOutOfTheWindow() {
        MouseCancel m = new MouseCancel(20);
        for (int i = 0; i < 20; i++) m.push(40);
        for (int i = 0; i < 20; i++) m.push(0);
        assertFalse(m.exceeds(450), "a second of stillness forgets the earlier movement");
    }

    @Test
    void aSingleHugeJumpIsIgnoredAsASpike() {
        MouseCancel m = new MouseCancel(20);
        m.push(5000); // window regained focus: the cursor teleported
        assertFalse(m.exceeds(450));
    }

    @Test
    void zeroThresholdDisablesIt() {
        MouseCancel m = new MouseCancel(20);
        for (int i = 0; i < 20; i++) m.push(300);
        assertFalse(m.exceeds(0));
    }
}
