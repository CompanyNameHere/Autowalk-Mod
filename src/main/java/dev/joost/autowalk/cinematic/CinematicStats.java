package dev.joost.autowalk.cinematic;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Objective camera-quality numbers, so shots can be tuned without a human watching every frame:
 * how often the walker is hidden behind terrain or out of frame, and how near/far the camera sits.
 */
public final class CinematicStats {
    private final Occlusion occ;
    private final double aspect;
    private double seconds, occluded, offscreen, tooClose, partly;
    private double minDist = Double.MAX_VALUE, maxDist;
    private int frames;
    private final Map<ShotType, Double> secondsPerShot = new EnumMap<>(ShotType.class);
    private final Map<ShotType, Double> occludedPerShot = new EnumMap<>(ShotType.class);
    private final Map<ShotType, Double> offscreenPerShot = new EnumMap<>(ShotType.class);

    public CinematicStats(Occlusion occ, double aspect) {
        this.occ = occ;
        this.aspect = aspect;
    }

    public void record(Pose pose, Subject s, double dt) {
        V3 chest = s.chest();
        V3 to = chest.sub(pose.pos());
        double dist = to.len();
        boolean hidden = occ.blockedSolid(pose.pos(), chest); // (leaves do not hide the walker: the same rule as the shot choice)
        if (pose.shot() != ShotType.HEAD_CAM) { // head, feet or a shoulder behind something (the chest may still be in sight)
            V3 los = chest.sub(pose.pos());
            double h = Math.max(1e-6, los.horizontal());
            V3 side = new V3(-los.z() / h * 0.32, 0, los.x() / h * 0.32);
            V3[] pts = {s.pos().up(0.25), chest, s.pos().up(1.65), chest.add(side), chest.sub(side)};
            int clear = 0;
            for (V3 q : pts) if (!occ.blockedSolid(pose.pos(), q)) clear++;
            if (clear < 4) partly += dt;
        }
        double wantYaw = Math.toDegrees(Math.atan2(-to.x(), to.z()));
        double wantPitch = -Math.toDegrees(Math.atan2(to.y(), Math.max(1e-6, to.horizontal())));
        double dyaw = Math.abs(ShotDirector.angleDiff(wantYaw, pose.yaw()));
        double dpitch = Math.abs(wantPitch - pose.pitch());
        double vHalf = pose.fov() / 2.0;
        double hHalf = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(vHalf)) * aspect));
        boolean out = !pose.shot().close() && pose.shot() != ShotType.FIXED_TATAMI && pose.shot() != ShotType.FIXED_SUN // (the tatami frame is locked: the walker crosses it)
                // head-cam / over-shoulder / leg shots deliberately don't centre the chest
                && (dyaw > hHalf * 0.85 || dpitch > vHalf * 0.85);
        seconds += dt;
        frames++;
        secondsPerShot.merge(pose.shot(), dt, Double::sum);
        if (hidden) {
            occluded += dt;
            occludedPerShot.merge(pose.shot(), dt, Double::sum);
        }
        if (out) {
            offscreen += dt;
            offscreenPerShot.merge(pose.shot(), dt, Double::sum);
        }
        if (dist < 0.8 && !pose.shot().close()) tooClose += dt;
        minDist = Math.min(minDist, dist);
        maxDist = Math.max(maxDist, dist);
    }

    public double occludedFraction() { return seconds == 0 ? 0 : occluded / seconds; }
    public double offscreenFraction() { return seconds == 0 ? 0 : offscreen / seconds; }
    public double seconds() { return seconds; }

    public String summary(int cuts) {
        StringBuilder sb = new StringBuilder(String.format(Locale.ROOT,
                "%.0fs filmed, %d cuts, walker hidden %.1f%%, partly hidden %.1f%%, out of frame %.1f%%, too close %.1f%%, camera distance %.1f..%.1f%n",
                seconds, cuts, 100 * occludedFraction(), seconds == 0 ? 0 : 100 * partly / seconds, 100 * offscreenFraction(), seconds == 0 ? 0 : 100 * tooClose / seconds,
                minDist == Double.MAX_VALUE ? 0 : minDist, maxDist));
        for (ShotType t : ShotType.values()) {
            double sec = secondsPerShot.getOrDefault(t, 0.0);
            if (sec == 0) continue;
            sb.append(String.format(Locale.ROOT, "  %-12s %5.1fs  hidden %4.1f%%  out of frame %4.1f%%%n", t, sec,
                    100 * occludedPerShot.getOrDefault(t, 0.0) / sec, 100 * offscreenPerShot.getOrDefault(t, 0.0) / sec));
        }
        return sb.toString();
    }
}
