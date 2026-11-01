package dev.joost.autowalk.core;

import java.util.ArrayList;
import java.util.Random;

/**
 * Moves a view angle the way a person aims it, instead of like a machine:
 * <ul>
 *   <li><b>Reaction delay</b>: a beat passes between "the target moved" and the first movement.</li>
 *   <li><b>Minimum-jerk submovements</b>: each movement has a bell-shaped speed (slow start, fast middle, soft landing) rather than a
 *       spring's instant push. Longer turns take longer. New movements may start while the last is finishing and simply add up, which is
 *       how people track something that keeps moving.</li>
 *   <li><b>Imperfect landing + micro-adjustments</b>: big moves end a few percent off, and small corrective moves tidy it up; even when
 *       settled the view makes the odd tiny correction, so it never looks frozen or robotic.</li>
 *   <li><b>Fights the mouse</b>: it always starts from where the view really is right now. If the user nudges the mouse, the model sees a
 *       new error and corrects it, with the same human timing.</li>
 * </ul>
 * Angles are degrees; time is seconds. Deterministic for a given seed.
 */
public final class HumanAim {
    private record Sub(double t0, double dur, double amp) {}

    private final Random rng;
    private final double deadband;   // errors smaller than this are left alone (except for micro-adjustments)
    private final double microAmp;   // typical size of a settled micro-adjustment

    private double base = Double.NaN;       // where the finished movements left the view
    private final ArrayList<Sub> subs = new ArrayList<>();
    private double lastOut = Double.NaN;
    private double reactAt = Double.NaN;    // when the pending reaction delay ends
    private double nextMicro = Double.NaN;
    private boolean quick;

    /**
     * Quick: a flick at something that matters (a skeleton drawing, a zombie in reach), the way a player snaps the mouse onto a target:
     * 90 degrees in ~0.4 s instead of the ~1.3 s of a calm look along the way. Same reaction delay, bell-shaped speed and imperfect landing.
     */
    public void setQuick(boolean quick) {
        this.quick = quick;
    }

    public HumanAim(long seed, double deadbandDeg, double microAmpDeg) {
        this.rng = new Random(seed);
        this.deadband = deadbandDeg;
        this.microAmp = microAmpDeg;
    }

    /** Smooth 0..1 profile with zero speed and zero acceleration at both ends: slow, fast, slow. */
    static double minJerk(double tau) {
        double t = Math.max(0, Math.min(1, tau));
        return t * t * t * (10 + t * (-15 + 6 * t));
    }

    private double gauss() {
        return rng.nextGaussian();
    }

    /**
     * @param now    seconds (monotonic)
     * @param actual where the view points right now (includes anything the mouse just did)
     * @param target where it should point
     * @return the angle to set this frame
     */
    public double update(double now, double actual, double target) {
        if (Double.isNaN(base)) {
            base = actual;
            lastOut = actual;
            nextMicro = now + 0.8;
        }
        base += TurnSmoother.wrap((float) (actual - lastOut)); // something else (the mouse) moved the view: adopt it, then correct it

        double planned = base;
        for (Sub s : subs) planned += s.amp;
        double err = TurnSmoother.wrap((float) (target - planned));
        boolean moving = !subs.isEmpty();

        // Only a clearly new error starts a movement while another is under way; otherwise anything past the deadband does.
        double threshold = moving ? Math.max(6.0, deadband * 3) : deadband;
        if (Math.abs(err) > threshold) {
            if (Double.isNaN(reactAt)) reactAt = now + 0.12 + rng.nextDouble() * 0.10; // reaction delay
            if (now >= reactAt) {
                start(now, err);
                reactAt = Double.NaN;
            }
        } else {
            reactAt = Double.NaN;
        }

        // Settled: every so often a tiny correction, like a hand that is never perfectly still (none with microAmp 0: a rigid view).
        if (microAmp > 0 && !moving && Math.abs(err) <= deadband && now >= nextMicro) {
            double amp = err + gauss() * microAmp;
            subs.add(new Sub(now, 0.22, amp));
            nextMicro = now + 0.8 + rng.nextDouble() * 1.4;
        }

        double pos = base;
        for (java.util.Iterator<Sub> it = subs.iterator(); it.hasNext(); ) {
            Sub s = it.next();
            double tau = (now - s.t0) / s.dur;
            if (tau >= 1.0) {
                base += s.amp; // finished: fold into where the view now rests
                it.remove();
            } else {
                pos += s.amp * minJerk(tau);
            }
        }
        // `pos` was computed with the pre-fold base; recompute cleanly so folding cannot double count.
        pos = base;
        for (Sub s : subs) pos += s.amp * minJerk((now - s.t0) / s.dur);
        lastOut = pos;
        return pos;
    }

    private void start(double now, double err) {
        double amp = err;
        if (Math.abs(err) > 12) amp *= 1.0 + gauss() * 0.06; // big moves land a few percent off; corrections follow
        amp = Math.max(-120, Math.min(120, amp));
        double dur = quick ? Math.max(0.12, 0.15 + 0.0025 * Math.abs(amp)) // a flick: 90 degrees ~ 0.4 s
                : Math.max(0.35, 0.40 + 0.010 * Math.abs(amp)); // longer turns take longer: 90 degrees ~ 1.3 s
        subs.add(new Sub(now, dur, amp));
    }

    public void reset() {
        base = Double.NaN;
        subs.clear();
        reactAt = Double.NaN;
    }
}
