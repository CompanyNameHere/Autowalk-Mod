package dev.joost.autowalk.cinematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** The camera director against an invented world: open ground, and a world with a big wall in it. */
class CinematicDirectorTest {
    /** A wall across x in [wallX, wallX+2], any z, y in [0, 30]; ground at y<0 is solid. */
    static final class WallWorld implements Occlusion {
        final double wallX;
        WallWorld(double wallX) { this.wallX = wallX; }

        private boolean inside(V3 p) {
            return p.y() < 0 || (p.x() >= wallX && p.x() <= wallX + 2 && p.y() <= 30);
        }

        @Override public boolean solidAt(V3 p) { return inside(p); }

        @Override public V3 surfaceBelow(V3 from, double depth) { return from.y() >= 0 && from.y() - depth <= 0 ? new V3(from.x(), 0, from.z()) : null; }

        @Override
        public boolean blocked(V3 a, V3 b) {
            int n = (int) Math.ceil(a.dist(b) / 0.25);
            for (int i = 0; i <= n; i++) if (inside(a.add(b.sub(a).scale(n == 0 ? 0 : (double) i / n)))) return true;
            return false;
        }

        @Override
        public V3 clearAlong(V3 from, V3 to, double margin) {
            double len = from.dist(to);
            int n = (int) Math.ceil(len / 0.25);
            for (int i = 1; i <= n; i++) {
                V3 p = from.add(to.sub(from).scale((double) i / n));
                if (inside(p)) {
                    double d = Math.max(0, len * (double) (i - 1) / n - margin);
                    return from.add(to.sub(from).scale(len == 0 ? 0 : d / len));
                }
            }
            return to;
        }
    }

    /** Flat ground and nothing else (a wall so far away it never matters). */
    static Occlusion ground() {
        return new WallWorld(1e9);
    }

    /** Films a walker striding along +z... heading 0 is +Z, so travel is (0,0,+z). */
    private record Run(ShotDirector dir, CinematicStats stats, Set<ShotType> seen, int[] consecutiveRepeats) {}

    private Run film(Occlusion world, double seconds, long seed, double startX) {
        ShotDirector dir = new ShotDirector(seed, world);
        CinematicStats stats = new CinematicStats(world, 16.0 / 9.0);
        Set<ShotType> seen = new HashSet<>();
        int[] repeats = {0};
        ShotType last = null;
        double dt = 1.0 / 60;
        for (int i = 0; i < seconds / dt; i++) {
            double t = i * dt;
            V3 pos = new V3(startX, 0, 5.0 * t); // 5 blocks/s
            Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 20)));
            Pose p = dir.update(t, dt, s);
            assertTrue(p.pos().finite(), "camera position must be finite at t=" + t);
            assertTrue(Double.isFinite(p.yaw()) && Double.isFinite(p.pitch()), "angles finite");
            assertFalse(world.solidAt(p.pos()), "camera inside terrain at t=" + t + " shot " + p.shot() + " pos " + p.pos());
            stats.record(p, s, dt);
            if (p.cut()) {
                if (p.shot() == last) repeats[0]++;
                last = p.shot();
            }
            seen.add(p.shot());
        }
        return new Run(dir, stats, seen, repeats);
    }

    @Test
    void variedShotsOnOpenGround() {
        Run r = film(ground(), 180, 7, 0);
        System.out.println(r.stats.summary(r.dir.cuts()));
        assertTrue(r.dir.cuts() >= 6 && r.dir.cuts() <= 22, "patient cutting: a cut every ~8-30s, got " + r.dir.cuts());
        assertTrue(r.seen.size() >= 4, "should still use a good range of shots, used " + r.seen);
        double planted = r.dir.shotCounts().entrySet().stream().filter(e -> e.getKey().fixed).mapToInt(java.util.Map.Entry::getValue).sum();
        double share = planted / r.dir.cuts();
        assertTrue(share > 0.5 && share < 0.95, "planted lock-on shots should be the main look: " + share);
        double chase = r.dir.shotCounts().entrySet().stream().filter(e -> e.getKey().name().startsWith("CHASE")).mapToInt(java.util.Map.Entry::getValue).sum();
        assertTrue(chase / r.dir.cuts() < 0.2, "chase shots are rare: " + chase / r.dir.cuts());
        
        assertTrue(r.stats.offscreenFraction() < 0.06, "walker out of frame " + r.stats.offscreenFraction());
    }

    @Test
    void lockOnSwaysLikeAHumanOperator() {
        ShotDirector dir = new ShotDirector(5, ground());
        double maxRoll = 0, minYaw = 1e9, maxYaw = -1e9;
        double dt = 1.0 / 60;
        // A standing subject filmed by a planted camera: any motion in yaw/roll is the sway.
        dir.requestCut(ShotType.FIXED_SIDE);
        for (int i = 0; i < 60 * 3; i++) {
            Pose p = dir.update(i * dt, dt, new Subject(new V3(0, 0, 0), 0, null));
            if (p.shot() != ShotType.FIXED_SIDE) continue;
            maxRoll = Math.max(maxRoll, Math.abs(p.roll()));
            minYaw = Math.min(minYaw, p.yaw());
            maxYaw = Math.max(maxYaw, p.yaw());
            assertTrue(Double.isFinite(p.roll()));
        }
        assertTrue(maxRoll > 0.05 && maxRoll < 1.0, "visible but gentle roll, got " + maxRoll);
        assertTrue(maxYaw - minYaw > 0.3 && maxYaw - minYaw < 4.0, "gentle yaw wander on a standing subject, got " + (maxYaw - minYaw));
    }

    @Test
    void legShotIsBoltedToTheWalkerWithLegsInAnOuterThird() {
        ShotDirector dir = new ShotDirector(9, ground());
        double dt = 1.0 / 60;
        dir.requestCut(ShotType.LEG_TRACK);
        double maxOffsetDrift = 0, maxYawRel = -1e9, minYawRel = 1e9, maxRoll = 0, minX = 9, maxX = -9;
        V3 firstOffset = null;
        for (int i = 0; i < 60 * 8; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.0 * t); // heading 0 = +Z
            Pose p = dir.update(t, dt, new Subject(pos, 0, null));
            if (p.shot() != ShotType.LEG_TRACK || t < 2.0) continue;
            V3 off = p.pos().sub(pos);
            if (firstOffset == null) firstOffset = off;
            maxOffsetDrift = Math.max(maxOffsetDrift, off.dist(firstOffset));
            minYawRel = Math.min(minYawRel, p.yaw());
            maxYawRel = Math.max(maxYawRel, p.yaw());
            maxRoll = Math.max(maxRoll, Math.abs(p.roll()));
            // Where do the legs land on screen? x in [-1,1], measured against the horizontal field of view.
            V3 toLegs = pos.up(0.5).sub(p.pos());
            double ang = ShotDirector.angleDiff(Math.toDegrees(Math.atan2(-toLegs.x(), toLegs.z())), p.yaw());
            double x = Math.tan(Math.toRadians(-ang)) / (Math.tan(Math.toRadians(p.fov() / 2)) * 16.0 / 9.0);
            minX = Math.min(minX, Math.abs(x));
            maxX = Math.max(maxX, Math.abs(x));
        }
        assertTrue(firstOffset != null, "leg shot should have been used");
        assertTrue(maxOffsetDrift < 0.05, "camera must stay bolted to the walker, drifted " + maxOffsetDrift);
        assertTrue(maxYawRel - minYawRel < 0.2, "no sway: yaw wandered " + (maxYawRel - minYawRel));
        assertEquals(0.0, maxRoll, 1e-9);
        assertTrue(minX > 0.25 && maxX < 0.6, "legs should sit in an outer third of the frame, |x| was " + minX + ".." + maxX);
    }

    @Test
    void plantsCamerasNearFriendlyCreaturesWithThemInTheForeground() {
        ShotDirector dir = new ShotDirector(21, ground());
        V3 walker = new V3(0, 0, 0);
        V3 sheep = new V3(14, 0, 20);
        Subject s = new Subject(walker, 0, null, java.util.List.of(sheep));
        dir.requestCut(ShotType.FIXED_NEAR_MOB);
        Pose p = dir.update(0, 0.016, s);
        assertEquals(ShotType.FIXED_NEAR_MOB, p.shot());
        assertTrue(p.pos().dist(sheep) < 8, "camera sits near the creature: " + p.pos().dist(sheep));
        assertTrue(p.pos().dist(walker) > p.pos().dist(sheep) + 5, "the creature is between the camera and the walker, in the foreground");
    }

    /** Screen position (x, y) of the walker's chest as the pose frames it. */
    private static double[] screen(Pose p, Subject s) {
        return Composition.project(p.pos(), p.yaw(), p.pitch(), p.fov(), 16.0 / 9.0, s.chest());
    }

    @Test
    void ozuTatamiShotIsLowLevelAndLockedOff() {
        ShotDirector dir = new ShotDirector(31, ground());
        double dt = 1.0 / 60;
        dir.requestCut(ShotType.FIXED_TATAMI);
        double minPitch = 1e9, maxPitch = -1e9, minYaw = 1e9, maxYaw = -1e9, maxRoll = 0, camY = Double.NaN;
        boolean crossed = false;
        for (int i = 0; i < 60 * 14; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.3 * t);
            Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 22)));
            Pose p = dir.update(t, dt, s);
            if (p.shot() != ShotType.FIXED_TATAMI) break;
            camY = p.pos().y();
            minPitch = Math.min(minPitch, p.pitch()); maxPitch = Math.max(maxPitch, p.pitch());
            minYaw = Math.min(minYaw, p.yaw()); maxYaw = Math.max(maxYaw, p.yaw());
            maxRoll = Math.max(maxRoll, Math.abs(p.roll()));
            double[] sc = screen(p, s);
            if (sc[2] > 0 && Math.abs(sc[0]) < 0.3) crossed = true;
        }
        assertEquals(0.9, camY, 0.01, "about 90 cm off the ground (Ozu)");
        assertEquals(0.0, maxPitch, 1e-9, "level");
        assertEquals(0.0, minPitch, 1e-9);
        assertTrue(maxYaw - minYaw < 1e-9, "locked off: the camera never pans");
        assertEquals(0.0, maxRoll, 1e-9, "no sway at all");
        assertTrue(crossed, "the walker should cross the middle of the still frame");
    }

    @Test
    void onePointPerspectiveCentresTheWalker() {
        ShotDirector dir = new ShotDirector(32, ground());
        double dt = 1.0 / 60;
        dir.requestCut(ShotType.FIXED_AXIS);
        double maxX = 0;
        int frames = 0;
        for (int i = 0; i < 60 * 8; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.3 * t);
            Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)));
            Pose p = dir.update(t, dt, s);
            if (p.shot() != ShotType.FIXED_AXIS || t < 2) continue;
            double[] sc = screen(p, s);
            if (sc[2] <= 0) continue;
            maxX = Math.max(maxX, Math.abs(sc[0]));
            frames++;
        }
        assertTrue(frames > 60, "axis shot should have run");
        assertTrue(maxX < 0.25, "symmetrical, walker stays near the centre line, |x| max " + maxX);
    }

    @Test
    void walkerSitsOnAThirdWithRoomToWalkInto() {
        // Across a long edit, in the planted tracking shots, a walker crossing the frame should be on the side they are leaving,
        // so most of the frame lies ahead of them (lead room), on or near a third line.
        ShotDirector dir = new ShotDirector(33, ground());
        double dt = 1.0 / 60;
        int good = 0, considered = 0;
        double sumErr = 0;
        for (int i = 0; i < 60 * 400; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.3 * t);
            Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)));
            Pose p = dir.update(t, dt, s);
            if (!p.shot().fixed || p.shot() == ShotType.FIXED_TATAMI || p.shot() == ShotType.FIXED_AXIS || p.cut()) continue;
            double[] sc = screen(p, s);
            double lateral = V3.forward(0).dot(Composition.right(p.yaw()));
            if (sc[2] <= 0 || Math.abs(lateral) < 0.6 || Math.abs(sc[0]) > 0.9) continue; // clearly crossing the frame
            considered++;
            if (Math.signum(sc[0]) == -Math.signum(lateral)) good++;
            sumErr += Composition.thirdsError(sc[0]);
        }
        assertTrue(considered > 500, "enough crossing frames to judge: " + considered);
        assertTrue(good / (double) considered > 0.8, "lead room: walker on the trailing side " + good + "/" + considered);
        assertTrue(sumErr / considered < 0.3, "usually near a thirds line, mean error " + sumErr / considered);
    }

    @Test
    void screenDirectionStaysConsistentAcrossCuts() {
        // 180-degree rule: when the walker crosses the frame in consecutive planted shots, keep the same screen direction.
        ShotDirector dir = new ShotDirector(34, ground());
        double dt = 1.0 / 60;
        int flips = 0, comparisons = 0, last = 0;
        for (int i = 0; i < 60 * 2400; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.3 * t);
            Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)));
            Pose p = dir.update(t, dt, s);
            if (!p.cut() || !p.shot().fixed) continue;
            double lateral = V3.forward(0).dot(Composition.right(p.yaw()));
            int m = Math.abs(lateral) < 0.3 ? 0 : lateral > 0 ? 1 : -1;
            if (m == 0) continue;
            if (last != 0) {
                comparisons++;
                if (m != last) flips++;
            }
            last = m;
        }
        assertTrue(comparisons > 20, "enough planted cuts: " + comparisons);
        assertTrue(flips / (double) comparisons < 0.15, "few screen-direction flips: " + flips + "/" + comparisons);
    }

    /** Sea floor at y=-4, water surface at y=0, nothing else: cameras may be in the air above or in the water below. */
    static final class SeaWorld implements Occlusion {
        @Override public boolean blocked(V3 a, V3 b) { return a.y() < -4 || b.y() < -4; }
        @Override public boolean solidAt(V3 p) { return p.y() < -4; }
        @Override public V3 clearAlong(V3 f, V3 t, double m) { return t.y() < -4 ? new V3(t.x(), -4, t.z()) : t; }
        @Override public V3 surfaceBelow(V3 f, double d) { return f.y() >= 0 && f.y() - d <= 0 ? new V3(f.x(), 0, f.z()) : null; }
        @Override public V3 floorBelow(V3 f, double d) { return f.y() >= -4 && f.y() - d <= -4 ? new V3(f.x(), -4, f.z()) : null; }
        @Override public boolean inFluid(V3 p) { return p.y() < 0 && p.y() >= -4; }
    }

    private int framesInWrongMedium(boolean swimming, long seed) {
        ShotDirector dir = new ShotDirector(seed, new SeaWorld());
        double dt = 1.0 / 60, wrongFor = 0;
        int wrongLong = 0;
        for (int i = 0; i < 60 * 300; i++) {
            double t = i * dt;
            V3 pos = new V3(0, swimming ? -1.5 : 0.0, 3.0 * t);
            Pose p = dir.update(t, dt, new Subject(pos, 0, pos.add(new V3(0, 0, 24)), java.util.List.of(), swimming));
            boolean under = p.pos().y() < 0;
            boolean wrong = p.shot() != ShotType.HEAD_CAM && under != swimming;
            wrongFor = wrong ? wrongFor + dt : 0;
            if (wrongFor > 1.0) wrongLong++; // a one-frame blip while cutting away is fine; lingering is not
        }
        return wrongLong;
    }

    @Test
    void noUnderwaterShotsWhileTheWalkerIsOnLand() {
        assertEquals(0, framesInWrongMedium(false, 41), "camera lingered underwater while the walker was dry");
    }

    @Test
    void underwaterShotsAreRareEvenWhileTheWalkerIsSubmerged() {
        ShotDirector dir = new ShotDirector(42, new SeaWorld());
        double dt = 1.0 / 60;
        int frames = 60 * 1800, under = 0;
        for (int i = 0; i < frames; i++) {
            double t = i * dt;
            V3 pos = new V3(0, -1.5, 3.0 * t);
            Pose p = dir.update(t, dt, new Subject(pos, 0, pos.add(new V3(0, 0, 24)), java.util.List.of(), true));
            if (p.shot() != ShotType.HEAD_CAM && p.pos().y() < 0) under++;
        }
        assertTrue(under < frames * 0.03, "camera under water for " + 100.0 * under / frames + "% of the time");
    }

    @Test
    void neverLooksSteeplyDownAtTheWalker() {
        double dt = 1.0 / 60, worstDown = 0;
        for (long seed = 51; seed < 54; seed++) {
            ShotDirector dir = new ShotDirector(seed, ground());
            for (int i = 0; i < 60 * 600; i++) {
                double t = i * dt;
                V3 pos = new V3(0, 0, 4.3 * t);
                Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)));
                Pose p = dir.update(t, dt, s);
                if (p.shot() == ShotType.HEAD_CAM || p.shot().close()) continue;
                V3 to = s.chest().sub(p.pos());
                worstDown = Math.max(worstDown, Math.toDegrees(Math.atan2(-to.y(), to.horizontal()))); // degrees looking down
            }
        }
        assertTrue(worstDown < 50, "no top-down views; steepest downward angle was " + worstDown);
    }

    @Test
    void theRareFarShotIsVeryFarButTheWalkerStaysInSight() {
        double dt = 1.0 / 60;
        int framesChecked = 0;
        for (long seed = 61; seed < 66; seed++) {
            ShotDirector dir = new ShotDirector(seed, ground());
            dir.requestCut(ShotType.FIXED_FAR);
            for (int i = 0; i < 60 * 25; i++) {
                double t = i * dt;
                V3 pos = new V3(0, 0, 4.0 * t);
                Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)));
                Pose p = dir.update(t, dt, s);
                if (p.shot() != ShotType.FIXED_FAR) break;
                assertTrue(p.pos().dist(pos) > 60, "very far away: " + p.pos().dist(pos));
                assertTrue(p.fov() < 16, "an extreme lens: " + p.fov());
                double[] sc = screen(p, s);
                assertTrue(sc[2] > 0 && Math.abs(sc[0]) < 0.95 && Math.abs(sc[1]) < 0.95, "walker in frame: " + sc[0] + "," + sc[1]);
                framesChecked++;
            }
        }
        assertTrue(framesChecked > 300, "the far shot should actually have run: " + framesChecked);
    }

    @Test
    void theFarShotIsRare() {
        ShotDirector dir = new ShotDirector(71, ground());
        double dt = 1.0 / 60;
        for (int i = 0; i < 60 * 3000; i++) {
            double t = i * dt;
            V3 pos = new V3(0, 0, 4.3 * t);
            dir.update(t, dt, new Subject(pos, 0, pos.add(new V3(0, 0, 24))));
        }
        int far = dir.shotCounts().getOrDefault(ShotType.FIXED_FAR, 0);
        assertTrue(far >= 1 && far / (double) dir.cuts() < 0.10, "rare but present: " + far + "/" + dir.cuts());
    }

    @Test
    void neverInsideOrBehindTerrain() {
        // The walker crosses a wall: cameras ahead/behind get blocked and must cut or pull in.
        Run r = film(new WallWorld(-3), 120, 11, 0); // wall at x in [-3,-1]; walker at x=0 walks alongside it
        System.out.println(r.stats.summary(r.dir.cuts()));
        assertTrue(r.stats.occludedFraction() < 0.10, "walker hidden " + r.stats.occludedFraction());
    }

    @Test
    void differentSeedsDifferentEdit() {
        Run a = film(ground(), 60, 1, 0), b = film(ground(), 60, 2, 0);
        assertNotEquals(a.dir.shotCounts().toString(), b.dir.shotCounts().toString());
    }

    @Test
    void forcedCutUsesRequestedShot() {
        ShotDirector dir = new ShotDirector(3, Occlusion.OPEN);
        Subject s = new Subject(new V3(0, 0, 0), 0, null);
        dir.update(0, 0.016, s);
        dir.requestCut(ShotType.CHASE_HIGH);
        Pose p = dir.update(0.5, 0.016, s);
        assertEquals(ShotType.CHASE_HIGH, p.shot());
        assertTrue(p.cut());
        assertTrue(p.pos().y() > 4, "a high chase is above the walker: " + p.pos());
    }

    @Test
    void atMostOneSunShotPerSunsetAndNoneOtherwise() {
        double dt = 1.0 / 60;
        int total = 0;
        for (long seed = 70; seed < 76; seed++) {
            ShotDirector dir = new ShotDirector(seed, ground());
            int sunCuts = 0;
            for (int i = 0; i < 60 * 400; i++) {
                double t = i * dt;
                V3 pos = new V3(0, 0, 4.3 * t);
                boolean dusk = t < 300; // the first 300 s are one sunset, then plain daylight
                Subject s = new Subject(pos, 0, pos.add(new V3(0, 0, 24)), java.util.List.of(), false, BiomeKind.PLAINS,
                        dusk ? new V3(-1, 0, 0) : null, dusk ? 7 : -1);
                Pose p = dir.update(t, dt, s);
                if (p.cut() && p.shot() == ShotType.FIXED_SUN) {
                    sunCuts++;
                    if (!dusk) org.junit.jupiter.api.Assertions.fail("sun shot outside the sunset window");
                }
            }
            assertTrue(sunCuts <= 1, "seed " + seed + ": " + sunCuts + " sun shots in one sunset");
            total += sunCuts;
        }
        assertTrue(total >= 1, "the sun shot never happens");
    }
}
