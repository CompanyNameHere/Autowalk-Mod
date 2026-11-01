package dev.joost.autowalk.cinematic;

import java.util.EnumMap;
import java.util.Map;
import java.util.Random;

/**
 * Decides which camera shot to use and where the camera is each frame. Pure maths: time in, subject in, pose out.
 *
 * <p>Shots are chosen at random (weighted, never the same twice in a row), validated against the terrain so the camera
 * is never inside a wall or staring at one, and cut with a hard cut after a few seconds, when the subject walks out of a
 * planted camera's range, or as soon as something gets in the way. Following shots glide on critically damped springs.
 */
public final class ShotDirector {
    private static final double MIN_SHOT_S = 5.0;
    /** Global pace: >1 = slower camera motion (springs take longer). */
    private static final double PACE = 2.0;
    /** Legs sit 40% of the way from centre to the frame edge: about the outer third (at fov 70, 16:9). */
    static final double LEG_THIRD_DEG = Math.toDegrees(Math.atan(0.4 * Math.tan(Math.toRadians(35)) * 16.0 / 9.0));
    private static final double MAX_FIXED_DIST = 64;
    private static final double ASPECT = 16.0 / 9.0;
    /** Steepest downward look at the walker (degrees): the user dislikes top-down views. */
    private static final double MAX_DOWN_PITCH = 38;

    private final Random rng;
    private final Occlusion occ;

    private ShotType type;
    private ShotType previous;
    private double shotStart;
    /** Scales how long shots are held (1 = the base 16-28 s planted, 10-18 s following); set from the menu. */
    public static volatile double lengthScale = 1.0;
    private double shotDuration;
    private V3 fixedPos = V3.ZERO;
    private double fixedFov = 40;
    private double orbitAngle;
    private double orbitSpeed;
    private int side = 1;
    private boolean first = true;
    private double blockedFor;
    private double crampedFor;
    private double steepFor;    // how long the shot has been looking steeply down at the walker
    private double mediumFor;   // how long the camera has been in the wrong medium (air vs water) for the walker
    private BiomeKind biome = BiomeKind.OTHER;
    private boolean wet;        // the walker is completely under water
    private boolean wetShot;    // this shot is the rare underwater one (see UNDERWATER_CHANCE); otherwise the camera stays out of the water
    private static final double UNDERWATER_CHANCE = 0.005;

    private V3 camPos = V3.ZERO;
    private V3 camVel = V3.ZERO;
    private V3 look = V3.ZERO;
    private V3 lookVel = V3.ZERO;
    private double headingS;
    private double headingVel;
    private double fov = 70;
    private double fovVel;
    private double rndA, rndB, rndC;
    private java.util.List<V3> pois = java.util.List.of();
    private V3 poi;
    private double[] swayPhase = new double[8];

    // --- composition state ---
    private double sx, sxVel;        // where the walker sits across the frame (smoothed), -1..1
    private double sxBias = Composition.THIRD;
    private double lockYaw, lockPitch; // tatami: the camera never pans
    private boolean tatamiSeen;
    private double outFor;
    private int lastScreenDir;       // 180-degree rule: which way the walker last crossed the screen (-1 left, +1 right)

    private final Map<ShotType, Integer> counts = new EnumMap<>(ShotType.class);
    private final Map<String, Integer> rejections = new java.util.TreeMap<>();

    /** Why candidate spots were turned down (diagnostics: tells you what a given terrain does to the planted shots). */
    public Map<String, Integer> rejections() { return rejections; }

    private boolean reject(ShotType t, String why) {
        rejections.merge(t + ": " + why, 1, Integer::sum);
        return false;
    }
    private int cuts;

    // --- for the developer readout (client/DevHud) ---
    private double lastT;
    private V3 lastSubject = V3.ZERO;
    private double lastVisibility = 1;
    private String lastCutWhy = "", pickNote = "";
    private int lastCandidates, lastAttempts;

    /** Seconds the current shot has been on screen. */
    public double shotElapsed() { return lastT - shotStart; }
    /** Seconds it is meant to last (it may end earlier: see {@link #lastCutWhy}). */
    public double shotDuration() { return shotDuration; }
    /** Why the previous shot ended. */
    public String lastCutWhy() { return lastCutWhy; }
    /** How the current shot was chosen: its composition score, forced, or a fallback. */
    public String pickNote() { return pickNote; }
    /** Valid planted spots found / spots tried for the current shot. */
    public int lastCandidates() { return lastCandidates; }
    public int lastAttempts() { return lastAttempts; }
    /** Share of the walker in sight from the camera (0..1, 5 points). */
    public double walkerVisibility() { return lastVisibility; }
    /** Camera to walker, blocks. */
    public double cameraDistance() { return camPos.dist(lastSubject); }
    public double fov() { return fov; }
    public BiomeKind biome() { return biome; }
    public boolean holding() { return holdShot; }

    /** Totals start afresh (developer readout). */
    public void resetCounts() {
        plantedTime = followTime = 0;
        counts.clear();
        rejections.clear();
        cuts = 0;
    }

    public ShotDirector(long seed, Occlusion occ) {
        this.rng = new Random(seed);
        this.occ = occ;
    }

    public Map<ShotType, Integer> shotCounts() { return counts; }
    public int cuts() { return cuts; }
    public ShotType currentShot() { return type; }

    /** Force an immediate cut, optionally to a specific shot (for the /autowalk cinematic commands). */
    private ShotType forced;
    private boolean forceCut;

    /** Keep the current shot for good (the closing orbit): it only changes on an explicit {@link #requestCut}. */
    public void hold() {
        holdShot = true;
    }

    private boolean holdShot;

    /** Undo {@link #hold}: shots change by themselves again. */
    public void unhold() {
        holdShot = false;
    }

    public void requestCut(ShotType specific) {
        forced = specific;
        forceCut = true;
    }

    /**
     * @param t  time in seconds (monotonic)
     * @param dt seconds since the last call
     */
    public Pose update(double t, double dt, Subject s) {
        dt = Math.max(1e-4, Math.min(dt, 0.25));
        if (!first && !holdShot) {
            if (type.fixed) plantedTime += dt;
            else followTime += dt;
        }
        lastT = t;
        lastSubject = s.pos();
        wet = s.inWater();
        biome = s.biome();
        if (first) headingS = s.headingDeg();
        double[] h = smoothDamp(headingS, headingS + angleDiff(s.headingDeg(), headingS), headingVel, 0.6, dt);
        headingS = h[0];
        headingVel = h[1];

        boolean cut = false;
        if (first || forceCut || shouldCut(t, dt, s)) {
            chooseShot(t, s);
            cut = true;
            cuts++;
            forceCut = false;
            forced = null;
        }
        first = false;

        Desired d = desired(t, s);
        V3 anchor = s.chest();
        V3 target = d.pos;
        if (!type.fixed) {
            V3 pulled = occ.clearAlong(anchor, d.pos, 0.4);
            double want = anchor.dist(d.pos);
            double got = anchor.dist(pulled);
            // Cramped = the terrain is shoving the camera in. Close shots (over-shoulder, legs) are meant to be near, so they are
            // judged against their own intended distance instead of an absolute one; the head-cam is inside the walker anyway.
            double limit = type.close() ? want * 0.85 : Math.min(2.4, want * 0.55);
            crampedFor = type != ShotType.HEAD_CAM && want > 1e-6 && got < limit ? crampedFor + dt : 0;
            if (type != ShotType.HEAD_CAM && occ.inFluid(pulled) != fluidWanted()) crampedFor = Math.max(crampedFor, 1.0); // wrong medium: cut away
            target = pulled;
        }

        if (cut) {
            camPos = target;
            camVel = V3.ZERO;
            look = d.look;
            lookVel = V3.ZERO;
            fov = d.fov;
            fovVel = 0;
        } else {
            if (type.fixed) {
                camPos = fixedPos;
            } else {
                V3[] p = smoothDamp(camPos, target, camVel, type == ShotType.LEG_TRACK ? 0.02 : d.smooth * PACE, dt);
                camPos = p[0];
                camVel = p[1];
            }
            V3[] l = smoothDamp(look, d.look, lookVel, type == ShotType.LEG_TRACK ? 0.03 : type.fixed ? 0.6 : 0.2, dt); // an operator reacts a beat late
            look = l[0];
            lookVel = l[1];
            double[] f = smoothDamp(fov, d.fov, fovVel, 0.9, dt);
            fov = f[0];
            fovVel = f[1];
        }

        V3 dir = look.sub(camPos);
        double yaw = Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
        double pitch = -Math.toDegrees(Math.atan2(dir.y(), Math.max(1e-6, dir.horizontal())));
        if (locked(type)) { // locked off: the frame never moves, the walker crosses it
            yaw = lockYaw;
            pitch = lockPitch;
        } else if (type.fixed) { // a planted operator frames the walker on a thirds line, with room to walk into
            double[] aim = composeAim(dt, cut);
            yaw = aim[0];
            pitch = aim[1];
        }
        // Handheld sway: slow, layered, never repeating exactly, strongest on planted cameras (a person behind a tripod).
        double sa = type.sway() * Math.max(0.35, Math.min(1.0, fov / 60.0)); // a long lens magnifies shake, so shake less
        double ts = t + swayPhase[7] * 100;
        yaw += sa * (0.75 * wave(ts, 0.23, swayPhase[0]) + 0.30 * wave(ts, 0.61, swayPhase[1]) + 0.10 * wave(ts, 1.30, swayPhase[2]));
        pitch += sa * (0.55 * wave(ts, 0.19, swayPhase[3]) + 0.25 * wave(ts, 0.53, swayPhase[4]) + 0.08 * wave(ts, 1.10, swayPhase[5]));
        double roll = sa * 0.45 * wave(ts, 0.17, swayPhase[6]);
        return new Pose(camPos, yaw, pitch, roll, fov, type, cut);
    }

    /**
     * Rule of thirds with lead room: put the walker on the third they are walking away from, so most of the frame lies ahead
     * of them. Walking straight toward or away from the lens, use a random third (or dead centre for one-point shots).
     */
    private double[] composeAim(double dt, boolean cut) {
        V3 toSubject = look.sub(camPos);
        double yaw0 = Math.toDegrees(Math.atan2(-toSubject.x(), toSubject.z()));
        double lateral = V3.forward(headingS).dot(Composition.right(yaw0)); // > 0: walking toward the right of the frame
        double target;
        if (type == ShotType.FIXED_AXIS) {
            target = 0;
        } else {
            double lead = Math.max(-1, Math.min(1, lateral * 1.8));
            target = -Composition.THIRD * lead + sxBias * (1 - Math.abs(lead));
        }
        if (cut) {
            sx = target;
            sxVel = 0;
        } else {
            double[] r = smoothDamp(sx, target, sxVel, 1.0, dt);
            sx = r[0];
            sxVel = r[1];
        }
        return Composition.aim(camPos, look, sx, screenY(type), fov, ASPECT);
    }

    /** Vertical placement: figures in big open spaces sit low, leaving sky ("ma", empty space); others near centre. */
    private static double screenY(ShotType t) {
        switch (t) {
            case FIXED_VISTA: return -0.24;
            case FIXED_FAR: return -0.20;
            case FIXED_TELE: return -0.18;
            case FIXED_HIGH: return -0.12;
            case FIXED_AXIS: return -0.08;
            case FIXED_AHEAD: case FIXED_SIDE: case FIXED_BEHIND: return -0.04;
            default: return 0.0;
        }
    }

    private static double wave(double t, double hz, double phase) {
        return Math.sin(2 * Math.PI * hz * t + phase);
    }

    // ---- shot selection -------------------------------------------------------------------------------------

    /**
     * How much of the walker this camera really sees: five points (feet, chest, head, and both shoulders seen from the camera), 0..1.
     * One ray to the chest let shots through where the head or legs were behind leaves, or the walker only showed through a gap.
     */
    double visibility(V3 cam, V3 feet) {
        V3 chest = feet.up(1.0), to = chest.sub(cam);
        double h = Math.max(1e-6, to.horizontal());
        V3 side = new V3(-to.z() / h * 0.32, 0, to.x() / h * 0.32); // shoulder width, across the line of sight
        V3[] pts = {feet.up(0.25), chest, feet.up(1.65), chest.add(side), chest.sub(side)};
        int clear = 0;
        boolean[] ok = new boolean[pts.length];
        for (int i = 0; i < pts.length; i++) if (ok[i] = sees(cam, pts[i])) clear++;
        // chest AND head must be in sight: feet and shoulders alone made a "visible" walker that was mostly behind a trunk
        if (!ok[1] || !ok[2]) return Math.min(clear, 1) / (double) pts.length;
        return clear / (double) pts.length;
    }

    /**
     * A sight line from the camera: a couple of leaves do not block it (the user's rule, 2026-11-01: foliage has gaps and does not spoil a shot;
     * in a forest "view blocked" turned down nearly every planted spot, 98 of 138 for the ahead shot on one 300-block walk, and shots were cut
     * after 1-2 s). A whole canopy does (with none counted, a far shot was framed through a tree crown).
     */
    private boolean sees(V3 cam, V3 p) {
        return !occ.blockedSolid(cam, p);
    }

    /**
     * Room around the lens: nothing solid within half a block in any direction, and the first 3 blocks toward what it films clear. A camera
     * pressed against leaves filled the whole picture with one leaf texture.
     */
    boolean lensClear(V3 cam, V3 toward) {
        for (V3 d : new V3[] {new V3(0.5, 0, 0), new V3(-0.5, 0, 0), new V3(0, 0, 0.5), new V3(0, 0, -0.5), new V3(0, 0.5, 0), new V3(0, -0.4, 0)}) {
            if (occ.solidAt(cam.add(d))) return false;
        }
        V3 dir = toward.sub(cam);
        double len = dir.len();
        if (len < 1e-6) return true;
        V3 end = cam.add(dir.scale(Math.min(3.0, len) / len));
        return cam.dist(occ.clearAlong(cam, end, 0)) >= Math.min(3.0, len) - 0.05;
    }

    /** Share of the walker's next positions on the route (chest and head) this camera can see, 0..1; 1 when the route is unknown. */
    double futureVisibility(V3 cam, Subject s) {
        java.util.List<V3> route = s.route();
        if (route == null || route.isEmpty()) { // no plan yet (the very first shot of a walk): straight on along the heading
            V3 f = V3.forward(s.headingDeg());
            route = java.util.List.of(s.pos().add(f.scale(5)), s.pos().add(f.scale(11)), s.pos().add(f.scale(18)), s.pos().add(f.scale(26)));
        }
        int seen = 0;
        for (V3 r : route) if (sees(cam, r.up(1.0)) && sees(cam, r.up(1.65))) seen++;
        return seen / (double) route.size();
    }

    /** Minimum share of the walker visible (now, and along the way ahead) for a shot to be picked; and below which a running one ends. */
    /** Planted shots: 4 of 5 points on the walker in sight, 80% of the way ahead; following shots (close, some leaves are natural) 3 of 5. */
    static final double SEE_NOW = 0.8, SEE_NOW_FOLLOWING = 0.6, SEE_AHEAD = 0.8, CUT_BELOW = 0.4;

    private boolean shouldCut(double t, double dt, Subject s) {
        double elapsed = t - shotStart;
        if (forceCut) return cut("forced");
        if (holdShot) return false;
        V3 chest = s.chest();
        // Mostly hidden (fewer than 2 of the 5 points on the walker in sight): end the shot after a moment. A trunk sliding past for half a
        // second is natural; staring at leaves is not.
        lastVisibility = type == ShotType.HEAD_CAM ? 1 : visibility(camPos, s.pos());
        boolean hidden = type != ShotType.HEAD_CAM && lastVisibility < CUT_BELOW;
        blockedFor = hidden ? blockedFor + dt : 0;
        // (no minimum shot length here: a shot that opens on a tree trunk is cut as soon as that is clear, not held for seconds)
        // (A 1.8 s "back in sight soon" tolerance raised hidden time in forest/cherry grove when measured; the user prefers shots that let the
        // walker pass behind a trunk: 1.5 s for every shot, 2026-11-01.)
        if (blockedFor > HIDDEN_OK_S) return cut("hidden");
        // Cut BEFORE the walker disappears for good, as an editor would: the route ~1.5 s AND ~3 s ahead both hidden from here (one hidden
        // point is a trunk to pass behind).
        if (type != ShotType.HEAD_CAM && !type.close() && elapsed > 4.0 && s.route() != null && s.route().size() > 2 && !hidden) {
            V3 next = s.route().get(0), after = s.route().get(1);
            if (!sees(camPos, next.up(1.0)) && !sees(camPos, next.up(1.65)) && !sees(camPos, after.up(1.0)) && !sees(camPos, after.up(1.65))) {
                return cut("about to be hidden");
            }
        }
        if (crampedFor > (type.close() ? 0.3 : 0.5) && elapsed > 0.8) return cut("cramped");
        if (locked(type)) { // over once the walker has crossed the still frame and left it
            double[] sp = Composition.project(camPos, lockYaw, lockPitch, fixedFov, ASPECT, s.chest());
            boolean inFrame = sp[2] > 0 && Math.abs(sp[0]) < 1.05;
            if (inFrame) tatamiSeen = true;
            outFor = tatamiSeen && !inFrame ? outFor + dt : 0;
            if (outFor > 4.5 && elapsed > 10.0) return cut("locked frame emptied"); // Ozu holds the empty frame after the character has gone
        }
        if (type != ShotType.HEAD_CAM && !type.close()) { // a walker passing beneath a high camera makes the shot top-down: cut away
            V3 dn = s.chest().sub(camPos);
            double down = Math.toDegrees(Math.atan2(-dn.y(), Math.max(1e-6, dn.horizontal())));
            steepFor = down > MAX_DOWN_PITCH + 6 ? steepFor + dt : 0;
            if (steepFor > 0.4 && elapsed > 1.0) return cut("too steep");
        }
        // The camera's medium must match the walker's: on land, no underwater shots; swimming, only underwater ones.
        mediumFor = type != ShotType.HEAD_CAM && occ.inFluid(camPos) != fluidWanted() ? mediumFor + dt : 0;
        if (mediumFor > 0.6) return cut("wrong medium");
        if (type.fixed) {
            if (occ.solidAt(camPos)) return cut("camera in terrain");
            if (camPos.dist(s.pos()) > (type == ShotType.FIXED_FAR ? occ.viewRange() * 0.97 : type == ShotType.FIXED_TELE ? 110 : MAX_FIXED_DIST)) return cut("out of range");
            V3 fwd = V3.forward(headingS);
            if (type == ShotType.FIXED_BEHIND) {
                if (camPos.dist(s.pos()) > 46) return cut("walked out of range"); // the walker has walked out of range
            } else if (type != ShotType.FIXED_FAR && s.pos().sub(camPos).dot(fwd) > 44) { // (watching the walker leave is part of the calm)
                return cut("walker went past"); // the walker has long since gone past the planted camera: the shot is over
            }
            // A long lens cannot hold a walker who wanders right up to it.
            if (type != ShotType.FIXED_BEHIND && camPos.dist(s.pos()) < 6.0 && elapsed > MIN_SHOT_S) return cut("walker too close to the lens");
        }
        return elapsed >= shotDuration && elapsed >= MIN_SHOT_S && cut("full length");
    }

    private boolean cut(String why) {
        lastCutWhy = why;
        rejections.merge("cut: " + why, 1, Integer::sum);
        rejections.merge("cutby " + type + ": " + why, 1, Integer::sum);
        return true;
    }

    /** The camera is under water only when the walker is completely submerged AND this is the rare underwater shot. */
    private boolean fluidWanted() {
        return wet && wetShot;
    }

    private void chooseShot(double t, Subject s) {
        t0 = t;
        pois = s.friendly();
        wetShot = s.inWater() && rng.nextDouble() < UNDERWATER_CHANCE;
        // The opening shot of a walk, before any route is known: a planted camera set up along the player's facing missed the walker as it
        // turned onto the route (2 of 2 filmed walks opened on an empty river bank). Open over the shoulder for a few seconds instead; by the
        // next cut the route is there to place cameras along.
        boolean opener = cuts == 0 && forced == null && (s.route() == null || s.route().isEmpty());
        if (opener) forced = ShotType.OVER_SHOULDER;
        // Sunrise / sunset: at most ONE sun shot per dawn and per dusk (tried at the early cuts of the window, until one is placed).
        if (forced == null && s.sun() != null && s.sunEvent() != sunDone && rng.nextDouble() < 0.6) forced = ShotType.FIXED_SUN;
        // Decide planted vs following FIRST, then search that family hard. (Drawing one shot at a time lets a hard-to-place
        // planted shot lose to whatever following shot happens to fit, which starves the signature look in awkward terrain.)
        double planted = 0, total = 0;
        for (ShotType st : ShotType.values()) {
            total += baseWeightOf(st);
            if (st.fixed) planted += baseWeightOf(st);
        }
        // Planted (and fixed-location pan) shots are the film; following shots are B-roll, at most FOLLOW_SHARE of the screen time (user's rule,
        // 2026-11-01). A following shot only while under budget, and then on a coin flip; the first shot of a walk is planted.
        double filmed = plantedTime + followTime;
        boolean firstFamilyPlanted = planted <= 0 || !(filmed > 20 && followTime / filmed < FOLLOW_SHARE && rng.nextDouble() < 0.5 && planted < total);
        ShotType pick = null;
        java.util.List<Cand> cands = new java.util.ArrayList<>();
        ShotType forcedType = forced;
        int attempt = 0;
        for (; attempt < 260 && pick == null; attempt++) { // planted cameras need a good spot: try many
            // strict first; in a dense forest with nothing strict found, a mostly clear planted shot beats falling back to first person
            relaxed = attempt >= 120 && cands.isEmpty();
            // nothing planted even relaxed (a dense forest): one more planted pass before any B-roll
            boolean extra = firstFamilyPlanted && attempt >= 160 && attempt < 230;
            boolean plantedNow = attempt < 160 ? firstFamilyPlanted : extra || !firstFamilyPlanted;
            ShotType cand = forced != null && attempt < 8 ? forced : weightedRandom(plantedNow);
            if (cand == previous && forced == null) continue;
            side = rng.nextBoolean() ? 1 : -1;
            rndA = rng.nextDouble();
            rndB = rng.nextDouble();
            rndC = rng.nextDouble();
            type = cand;
            poi = pois.isEmpty() ? null : pois.get((int) (rndA * pois.size()) % pois.size());
            rejections.merge(cand + ": drawn", 1, Integer::sum);
            Desired d = desired(t, s, true);
            if (acceptable(cand, d, s)) {
                if (cand.fixed && forced == null) { // a planted shot is a composition: gather a few valid spots and keep the best
                    cands.add(new Cand(cand, side, rndA, rndB, rndC, poi, d));
                } else {
                    pick = cand;
                }
            }
            if (pick == null && !cands.isEmpty() && (cands.size() >= 6 || attempt >= 159)) break;
        }
        if (pick == null && !cands.isEmpty()) {
            Cand best = null;
            double bestScore = -1e9;
            for (Cand c : cands) {
                double sc = score(c, s);
                if (sc > bestScore) {
                    bestScore = sc;
                    best = c;
                }
            }
            side = best.side;
            rndA = best.a;
            rndB = best.b;
            rndC = best.c;
            poi = best.poi;
            type = best.type;
            pick = best.type;
            int m = screenDirection(best.d, s);
            if (m != 0) lastScreenDir = m;
            rejections.merge("picked " + pick + " (score " + Math.round(bestScore) + ")", 1, Integer::sum);
            pickNote = "best of " + cands.size() + " spots, score " + Math.round(bestScore) + (relaxed ? " (relaxed)" : "");
        } else if (pick != null) {
            pickNote = (forcedType != null && pick == forcedType ? (forcedType == ShotType.FIXED_SUN ? "sun shot" : "forced")
                    : forcedType != null ? "first that fit (" + forcedType + " found no spot)" : "first that fit") + (relaxed ? " (relaxed)" : "");
        }
        lastCandidates = cands.size();
        lastAttempts = attempt;
        if (pick == null) { // no planted spot works here: use the nicest following shot that fits, else the head-cam
            for (ShotType fb : new ShotType[] {ShotType.OVER_SHOULDER, ShotType.SIDE, ShotType.CHASE_QUARTER, ShotType.LEG_TRACK}) {
                side = rng.nextBoolean() ? 1 : -1;
                type = fb;
                if (fb.factor(biome) > 0 && acceptable(fb, desired(t, s, true), s)) {
                    pick = fb;
                    break;
                }
            }
            pickNote = "fallback: no planted spot fits";
            if (pick == null) {
                pickNote = "fallback: nothing fits, first person";
                pick = ShotType.HEAD_CAM;
                fallbackHeadCam = true; // a bridge until something better fits (dense forest), not a long first-person stretch
            }
        }
        relaxed = false;
        type = pick;
        if (pick == ShotType.FIXED_SUN) sunDone = s.sunEvent(); // at most one sun shot per sunrise and per sunset
        previous = pick;
        shotStart = t;
        for (int i = 0; i < swayPhase.length; i++) swayPhase[i] = rng.nextDouble() * Math.PI * 2;
        shotDuration = ((pick.fixed ? 16.0 : 10.0) + rng.nextDouble() * (pick.fixed ? 12.0 : 8.0)) * lengthScale * pick.durationFactor(); // slow, patient cutting
        if (!pick.fixed && pick != ShotType.ORBIT) shotDuration = Math.min(shotDuration, FOLLOW_MAX_S); // B-roll is short
        if (fallbackHeadCam) shotDuration = Math.max(MIN_SHOT_S, 5.0 + rng.nextDouble() * 2.0);
        if (opener && pick == ShotType.OVER_SHOULDER) shotDuration = Math.max(MIN_SHOT_S, 4.0 + rng.nextDouble() * 2.0);
        fallbackHeadCam = false;
        orbitAngle = orbitAngleFor(headingS);
        orbitSpeed = (rng.nextBoolean() ? 1 : -1) * (0.07 + rng.nextDouble() * 0.05);
        blockedFor = 0;
        crampedFor = 0;
        mediumFor = 0;
        steepFor = 0;
        sxBias = (rng.nextBoolean() ? 1 : -1) * Composition.THIRD;
        tatamiSeen = false;
        outFor = 0;
        if (pick.fixed) {
            Desired placed = desired(t, s, true);
            fixedPos = placed.pos;
            fixedFov = placed.fov;
            if (locked(pick)) { // lock the frame: aim at the route; level for the tatami shot, up at the horizon glow for the sun shot
                V3 dv = placed.look.sub(placed.pos);
                lockYaw = Math.toDegrees(Math.atan2(-dv.x(), dv.z()));
                lockPitch = pick == ShotType.FIXED_SUN ? -Math.toDegrees(Math.atan2(dv.y(), Math.max(1e-6, dv.horizontal()))) : 0;
            }
        }
        counts.merge(pick, 1, Integer::sum);
    }

    /**
     * The still frame must be worth it: along the way ahead the walker has to enter from one side, pass through the middle of
     * the frame in front of the lens, and leave on the other side.
     */
    private boolean walkerCrossesFrame(Desired d, Subject s) {
        V3 dv = d.look.sub(d.pos);
        double yaw = Math.toDegrees(Math.atan2(-dv.x(), dv.z()));
        double rad = Math.toRadians(s.headingDeg());
        V3 end = s.ahead() != null ? s.ahead() : s.pos().add(new V3(-Math.sin(rad), 0, Math.cos(rad)).scale(24));
        double first = Double.NaN, last = Double.NaN, minAbs = 9;
        for (int i = 0; i <= 30; i++) {
            V3 p = s.pos().add(end.sub(s.pos()).scale(i / 30.0)).up(1.0);
            double[] sc = Composition.project(d.pos, yaw, 0, d.fov, ASPECT, p);
            if (sc[2] <= 2.0) continue;
            if (Double.isNaN(first)) first = sc[0];
            last = sc[0];
            minAbs = Math.min(minAbs, Math.abs(sc[0]));
        }
        return !Double.isNaN(first) && Math.abs(first) > 0.3 && minAbs < 0.18 && first * last < 0;
    }

    /**
     * A following camera goes where the walker goes: put it where it will be when the walker reaches the next route points, and see whether
     * it still has room and a clear view there (3 of 4). "Cramped" was a top reason for cuts in a dark forest.
     */
    private boolean followingStaysClear(double t, Subject s) {
        if (s.route() == null || s.route().size() < 2) return true;
        double saved = headingS;
        int ok = 0, n = Math.min(4, s.route().size());
        V3 prev = s.pos();
        try {
            for (int i = 0; i < n; i++) {
                V3 fp = s.route().get(i);
                V3 dir = fp.sub(prev);
                if (dir.horizontal() > 0.5) headingS = Math.toDegrees(Math.atan2(-dir.x(), dir.z()));
                prev = fp;
                Subject fs = new Subject(fp, headingS, null, java.util.List.of(), false, s.biome());
                Desired fd = desiredRaw(t, fs, true);
                V3 chest = fs.chest(), pulled = occ.clearAlong(chest, fd.pos, 0.4);
                if (chest.dist(pulled) >= chest.dist(fd.pos) * 0.7 && !occ.blocked(pulled, chest)) ok++;
            }
        } finally {
            headingS = saved;
        }
        return ok >= Math.max(1, n - 1);
    }

    private double t0;

    private boolean acceptable(ShotType cand, Desired d, Subject s) {
        if (!d.pos.finite()) return false;
        if (cand == ShotType.HEAD_CAM && s.inWater() && !wetShot) return reject(cand, "eye-level shot under water");
        if (cand != ShotType.HEAD_CAM && occ.inFluid(d.pos) != fluidWanted()) return reject(cand, fluidWanted() ? "camera not underwater" : "underwater");
        V3 chest = s.chest();
        if (cand != ShotType.HEAD_CAM && !cand.close()) { // nothing looks steeply down at the walker: no top-down shots
            V3 down = chest.sub(d.pos);
            if (Math.toDegrees(Math.atan2(-down.y(), Math.max(1e-6, down.horizontal()))) < -MAX_DOWN_PITCH) return reject(cand, "too steep");
        }
        if (cand.fixed) {
            double dist = d.pos.dist(s.pos());
            boolean airborne = cand == ShotType.FIXED_VISTA || cand == ShotType.FIXED_HIGH;
            double drop = cand == ShotType.FIXED_VISTA ? 18.0 : 14.0; // a crane shot still needs ground somewhere below
            double lo = cand == ShotType.FIXED_VISTA ? 26 : cand == ShotType.FIXED_NEAR_MOB ? 12 : cand == ShotType.FIXED_TATAMI ? 8 : cand == ShotType.FIXED_SUN ? 12
                    : cand == ShotType.FIXED_TELE ? 40 : cand == ShotType.FIXED_AXIS ? 24 : cand == ShotType.FIXED_FAR ? farBand()[0] : 14;
            double hi = cand == ShotType.FIXED_VISTA ? 54 : cand == ShotType.FIXED_TELE ? 80 : cand == ShotType.FIXED_TATAMI ? 30 : cand == ShotType.FIXED_SUN ? 42
                    : cand == ShotType.FIXED_AXIS ? 52 : cand == ShotType.FIXED_FAR ? farBand()[1] : 46;
            if (dist <= lo) return reject(cand, "too near");
            if (dist >= hi) return reject(cand, "too far");
            if (occ.solidAt(d.pos)) return reject(cand, "inside terrain");
            if (!lensClear(d.pos, locked(cand) ? d.look : chest)) return reject(cand, "lens against a block"); // leaves filling the picture
            // The walker must be clearly in sight, now and along the way ahead (else the shot ends with the walker behind a tree).
            if (visibility(d.pos, s.pos()) < (relaxed ? SEE_NOW_FOLLOWING : SEE_NOW)) return reject(cand, "view blocked");
            if (!locked(cand) && futureVisibility(d.pos, s) < (relaxed ? 0.6 : SEE_AHEAD)) return reject(cand, "view blocked ahead");
            if (airborne && !occ.blocked(d.pos, d.pos.up(-drop))) return reject(cand, "nothing below");
            if ((cand == ShotType.FIXED_TATAMI || cand == ShotType.FIXED_SUN) && !walkerCrossesFrame(d, s)) return reject(cand, "walker would not cross the frame");
            if (locked(cand) && (futureVisibility(d.pos, s) < SEE_AHEAD || occ.blocked(d.pos, d.look))) return reject(cand, "crossing hidden");
            if (cand != ShotType.FIXED_FAR && s.route() != null) for (V3 r : s.route()) { // the walker passing below the camera later: steep
                V3 dn = r.up(1.0).sub(d.pos);
                if (dn.len() < 34 && Math.toDegrees(Math.atan2(-dn.y(), Math.max(1e-6, dn.horizontal()))) > MAX_DOWN_PITCH + 4) return reject(cand, "steep ahead");
            }
            if (cand == ShotType.FIXED_SUN && s.sun() != null) { // the sun must really be in view, not behind a hill or trees
                V3 eye = d.pos.up(1.0);
                if (occ.blocked(eye, eye.add(s.sun().scale(90)).up(9))) return reject(cand, "sun hidden");
            }
            return true;
        }
        if (cand == ShotType.HEAD_CAM) return true;
        V3 pulled = occ.clearAlong(chest, d.pos, 0.4);
        double want = chest.dist(d.pos), got = chest.dist(pulled);
        if (cand.close()) return got >= want * 0.85 && !occ.solidAt(d.pos) && !occ.blocked(pulled, chest)
                && (followingStaysClear(t0, s) || reject(cand, "cramped ahead")); // (over-the-shoulder was the most "cramped" cut)
        // Not shoved into a tree or a wall: keep most of the intended distance, and the walker must really be visible.
        if (!(got >= Math.max(3.2, want * 0.7) && visibility(pulled, s.pos()) >= SEE_NOW_FOLLOWING)) return false;
        return followingStaysClear(t0, s) || reject(cand, "cramped ahead");
    }

    /** The far shot's distance from the walker, blocks: as far as the world is drawn allows (render distance 4 = ~56 blocks: 25-50). */
    private double[] farBand() {
        double vr = occ.viewRange();
        return new double[] {Math.min(60, vr * 0.45), Math.min(150, vr * 0.9)};
    }

    private record Cand(ShotType type, int side, double a, double b, double c, V3 poi, Desired d) {}

    /** Which way the walker would cross the screen from this spot: +1 to the right, -1 to the left, 0 head-on/away. */
    private int screenDirection(Desired d, Subject s) {
        V3 dv = s.chest().sub(d.pos);
        double yaw = Math.toDegrees(Math.atan2(-dv.x(), dv.z()));
        double lateral = V3.forward(headingS).dot(Composition.right(yaw));
        return Math.abs(lateral) < 0.3 ? 0 : lateral > 0 ? 1 : -1;
    }

    private boolean edgeHit(V3 cam, double yaw) {
        V3 end = cam.add(Composition.forward(yaw, 0).scale(10));
        double d = cam.dist(occ.clearAlong(cam, end, 0));
        return d < 9.5 && d > 1.2;
    }

    /**
     * How good a composition is this camera spot? Draws on classic film framing and on Japanese art:
     * a cropped foreground mass at one edge of frame (depth layering; Hiroshige's repoussoir), a diagonal line of travel
     * (Kurosawa, ukiyo-e), symmetry where it is the point (Ozu, one-point perspective), a clear view of the walker, and
     * continuity of screen direction across cuts (the 180-degree rule).
     */
    private double score(Cand c, Subject s) {
        V3 chest = s.chest(), cam = c.d.pos;
        V3 target = locked(c.type) ? c.d.look : chest;
        V3 dv = target.sub(cam);
        double yaw = Math.toDegrees(Math.atan2(-dv.x(), dv.z()));
        double pitch = -Math.toDegrees(Math.atan2(dv.y(), Math.max(1e-6, dv.horizontal())));
        double hHalf = Math.toDegrees(Math.atan(Math.tan(Math.toRadians(c.d.fov / 2)) * ASPECT));
        double sc = 0;

        boolean symmetric = c.type == ShotType.FIXED_TATAMI || c.type == ShotType.FIXED_SUN || c.type == ShotType.FIXED_AXIS;
        if (c.type == ShotType.FIXED_NEAR_MOB) {
            sc += 1.2; // the creature IS the foreground layer
        } else {
            boolean l = edgeHit(cam, yaw - 0.8 * hHalf), r = edgeHit(cam, yaw + 0.8 * hHalf);
            if (l && r) sc += symmetric ? 1.4 : 0.6;       // a frame within the frame
            else if (l || r) sc += symmetric ? 0.2 : 1.6;  // asymmetric foreground crop
        }

        // Line of travel on screen: diagonals are dynamic; head-on is the stage for one-point symmetry.
        double[] a = Composition.project(cam, yaw, pitch, c.d.fov, ASPECT, chest);
        double[] b = Composition.project(cam, yaw, pitch, c.d.fov, ASPECT, chest.add(V3.forward(headingS).scale(6)));
        if (a[2] > 0 && b[2] > 0) {
            double ang = Math.toDegrees(Math.atan2(Math.abs(b[1] - a[1]), Math.abs(b[0] - a[0]) * ASPECT));
            boolean diagonal = ang > 18 && ang < 70;
            boolean headOn = ang >= 70;
            if (c.type == ShotType.FIXED_AXIS) sc += headOn ? 1.2 : -0.5;
            else if (diagonal) sc += c.type == ShotType.FIXED_TELE ? 1.6 : 1.0;
            else if (headOn) sc += 0.3;
            else sc += 0.2;
        }

        sc += 1.4 * visibility(cam, s.pos()) + 1.2 * futureVisibility(cam, s); // a clear view, now and all the way through the shot
        // No big mass in the middle of the picture (a trunk filling the centre with the walker squeezed to the edge): look along three rays
        // near the centre; anything solid much closer than the walker there costs. (A mass at the EDGE is the welcome foreground crop above.)
        double toWalker = cam.dist(chest);
        // (a fan across the middle 60% of the frame: the walker is framed on a thirds line, so the real centre sits off to one side)
        for (double off : new double[] {-0.55, -0.3, 0, 0.3, 0.55}) {
            V3 end = cam.add(Composition.forward(yaw + off * hHalf, pitch).scale(toWalker));
            double hit = cam.dist(occ.clearAlong(cam, end, 0));
            if (hit > 1.0 && hit < toWalker * 0.55) sc -= 0.8;
        }
        if (c.type == ShotType.FIXED_VISTA || c.type == ShotType.FIXED_TELE || c.type == ShotType.FIXED_FAR) sc += 0.4; // a small figure in a large space

        int m = screenDirection(c.d, s);
        if (m != 0 && lastScreenDir != 0 && m != lastScreenDir) sc -= 2.5; // 180-degree rule: don't flip screen direction
        return sc + rng.nextDouble() * 0.4;
    }

    /** Camera is bolted down and never pans (tatami, and the sun shot). */
    private static boolean locked(ShotType t) {
        return t == ShotType.FIXED_TATAMI || t == ShotType.FIXED_SUN;
    }

    private int sunDone = -1;
    private boolean fallbackHeadCam, relaxed;

    /** Following shots' share of the screen time at most (the rest is planted / fixed-location pan shots). */
    static final double FOLLOW_SHARE = 0.25;
    /** A following shot lasts at most this long (seconds), whatever the shot length setting. */
    static final double FOLLOW_MAX_S = 12;
    /** The walker may be out of sight this long (seconds) before a shot is cut: running past a trunk is part of a shot (user's rule). */
    static final double HIDDEN_OK_S = 1.5;
    private double plantedTime, followTime;

    /** Screen time so far, seconds: planted shots, following shots (the closing orbit not counted). */
    public double plantedTime() { return plantedTime; }
    public double followTime() { return followTime; }

    private double weightOf(ShotType st) {
        return st == ShotType.FIXED_NEAR_MOB && pois.isEmpty() ? 0 : st.weight * st.factor(biome);
    }

    /** The weight before the biome has its say: the planted/following split must not shift with the terrain. */
    private double baseWeightOf(ShotType st) {
        return st == ShotType.FIXED_NEAR_MOB && pois.isEmpty() ? 0 : st.weight;
    }

    private ShotType weightedRandom(boolean plantedFamily) {
        double total = 0;
        for (ShotType st : ShotType.values()) if (st.fixed == plantedFamily) total += weightOf(st);
        double r = rng.nextDouble() * total;
        ShotType last = null;
        for (ShotType st : ShotType.values()) {
            if (st.fixed != plantedFamily) continue;
            last = st;
            r -= weightOf(st);
            if (r <= 0) return st;
        }
        return last != null ? last : ShotType.CHASE_LOW;
    }

    // ---- shot geometry --------------------------------------------------------------------------------------

    private record Desired(V3 pos, V3 look, double fov, double smooth) {}

    private Desired desired(double t, Subject s) {
        return desired(t, s, false);
    }

    /** Where the camera wants to be, then, if the walker is swimming, kept between the sea floor and the surface. */
    private Desired desired(double t, Subject s, boolean initial) {
        Desired d = desiredRaw(t, s, initial);
        if (!fluidWanted() || type == ShotType.HEAD_CAM || (type.fixed && !initial)) return d;
        return new Desired(clampWet(d.pos), d.look, d.fov, d.smooth);
    }

    /** Pull a camera position into the water column beneath it: above the floor, below the surface. */
    private V3 clampWet(V3 pos) {
        V3 from = new V3(pos.x(), pos.y() + 40, pos.z());
        V3 top = occ.surfaceBelow(from, 90), floor = occ.floorBelow(from, 90);
        if (top == null || floor == null || top.y() - floor.y() < 1.2) return pos;
        return new V3(pos.x(), Math.max(floor.y() + 0.3, Math.min(top.y() - 0.5, pos.y())), pos.z());
    }

    private Desired desiredRaw(double t, Subject s, boolean initial) {
        V3 f = V3.forward(headingS);
        V3 r = V3.right(headingS);
        V3 p = s.pos();
        V3 chest = s.chest();
        if (type.fixed && !initial) return new Desired(fixedPos, chest, fixedFov, 0.3); // already planted
        switch (type) {
            case CHASE_LOW:
                return new Desired(p.add(f.scale(-4.8)).up(1.9), chest.add(f.scale(1.2)), 70, 0.28);
            case CHASE_QUARTER:
                return new Desired(p.add(f.scale(-4.4)).add(r.scale(2.6 * side)).up(2.3), chest.add(f.scale(1.0)), 68, 0.32);
            case CHASE_HIGH:
                return new Desired(p.add(f.scale(-7.0)).up(5.2), chest.add(f.scale(2.5)), 65, 0.4);
            case SIDE:
                return new Desired(p.add(r.scale(6.5 * side)).add(f.scale(1.0)).up(1.7), chest, 60, 0.35);
            case FRONT_LOW:
                return new Desired(p.add(f.scale(6.5)).up(0.8), chest.up(0.3), 72, 0.45);
            case FRONT_HIGH:
                return new Desired(p.add(f.scale(8.0)).up(4.2), chest, 65, 0.45);
            case ORBIT: {
                double a = initial ? orbitAngleFor(headingS) : orbitAngle + orbitSpeed * (t - shotStart);
                V3 off = new V3(Math.cos(a) * 7.0, 0, Math.sin(a) * 7.0);
                return new Desired(p.add(off).up(2.4), chest, 62, 0.08);
            }
            case FIXED_AHEAD: {
                V3 anchor = routeAnchor(s, f, p);
                return new Desired(onGround(anchor.add(r.scale(side * (6 + 10 * rndA))), p.y(), 1.0 + 2.0 * rndB), chest, 26 + 12 * rndC, 0.3);
            }
            case FIXED_SIDE:
                return new Desired(onGround(p.add(f.scale(8 + 12 * rndA)).add(r.scale(side * (13 + 10 * rndB))), p.y(), 1.5 + 1.8 * rndC), chest, 26 + 10 * rndC, 0.3);
            case FIXED_HIGH: {
                V3 anchor = routeAnchor(s, f, p);
                V3 spot = onGround(anchor.add(r.scale(side * (8 + 6 * rndA))), p.y(), 2.0);
                return new Desired(new V3(spot.x(), Math.max(spot.y(), p.y() + 6 + 5 * rndB), spot.z()), chest, 38 + 8 * rndC, 0.3);
            }
            case FIXED_LOW: {
                V3 anchor = routeAnchor(s, f, p);
                return new Desired(onGround(anchor.add(r.scale(side * (4 + 5 * rndA))), p.y(), 0.4 + 0.4 * rndB), chest, 30 + 8 * rndC, 0.3);
            }
            case FIXED_BEHIND:
                return new Desired(onGround(p.add(f.scale(-(16 + 10 * rndA))).add(r.scale(side * 4 * rndB)), p.y(), 1.6 + 1.4 * rndC), chest, 34, 0.3);
            case FIXED_VISTA: {
                V3 anchor = routeAnchor(s, f, p);
                V3 spot = onGround(anchor.add(r.scale(side * (14 + 12 * rndA))).add(f.scale(-6 * rndB)), p.y(), 2.0);
                return new Desired(new V3(spot.x(), Math.max(spot.y(), p.y() + 6 + 8 * rndC), spot.z()), chest, 52, 0.3);
            }
            case FIXED_NEAR_MOB: {
                if (poi == null) return new Desired(p.add(f.scale(-14)).up(2), chest, 40, 0.3);
                // Sit a few blocks on the far side of the creature from the walker, so it stands in the foreground of the shot.
                V3 away = poi.sub(p);
                V3 dir = away.horizontal() < 1e-6 ? f : new V3(away.x() / away.horizontal(), 0, away.z() / away.horizontal());
                V3 lateral = new V3(-dir.z(), 0, dir.x());
                V3 xz = poi.add(dir.scale(3.2 + 3.0 * rndB)).add(lateral.scale((rndC - 0.5) * 4));
                return new Desired(onGround(xz, poi.y(), 1.1 + 0.8 * rndC), chest, 36 + 10 * rndC, 0.3);
            }
            case FIXED_SUN: {
                // Low, a good way back from the route and on the far side of it from the sun, looking toward the sun's glow.
                V3 u = s.sun() == null ? f : s.sun();
                V3 far = routeAnchor(s, f, p);
                V3 anchor = p.add(far.sub(p).scale(0.5)); // halfway down the route ahead: the walker has room on both sides of it
                V3 cam = onGround(anchor.sub(u.scale(18 + 10 * rndA)), p.y(), 1.1);
                return new Desired(cam, new V3(anchor.x() + u.x() * 40, cam.y() + 5 + 3 * rndC, anchor.z() + u.z() * 40), 42 + 6 * rndC, 0.3);
            }
            case FIXED_TATAMI: {
                // ~90 cm up, to one side of the route, aimed level at a point on it that the walker is about to reach.
                V3 anchor = routeAnchor(s, f, p);
                V3 cam = onGround(anchor.add(r.scale(side * (8 + 5 * rndA))).add(f.scale(-(2 + 4 * rndB))), p.y(), 0.9);
                return new Desired(cam, new V3(anchor.x(), cam.y(), anchor.z()), 30 + 8 * rndC, 0.3);
            }
            case FIXED_TELE: {
                // Far off to the side and ahead, so the route cuts diagonally through the long, compressed view.
                V3 anchor = routeAnchor(s, f, p);
                V3 spot = onGround(anchor.add(r.scale(side * (30 + 16 * rndA))).add(f.scale(18 + 14 * rndB)), p.y(), 2.0 + 4.0 * rndC);
                return new Desired(spot, chest, 14 + 6 * rndC, 0.3);
            }
            case FIXED_FAR: {
                // Far out on high ground with an extreme lens. Needs real, loaded terrain under it: otherwise reject (NaN).
                // Placed inside its own distance band ({@link #farBand}), 60-90 degrees off the way ahead (the walker crosses the frame rather
                // than walking up to the lens, so it stays far): offsets from a point ahead on the
                // route put most spots outside it (124 of 159 tries turned down for distance in a forest).
                double[] band = farBand();
                double dist = band[0] + (band[1] - band[0]) * (0.3 + 0.55 * rndA), ang = Math.toRadians(side * (60 + 30 * rndB));
                V3 xz = p.add(f.scale(dist * Math.cos(ang))).add(r.scale(dist * Math.sin(ang)));
                V3 g = occ.surfaceBelow(new V3(xz.x(), p.y() + 40, xz.z()), 100);
                if (g == null) return new Desired(new V3(Double.NaN, 0, 0), chest, 10, 0.3);
                return new Desired(new V3(xz.x(), g.y() + 5 + 8 * rndC, xz.z()), chest, 8.5 + 4 * rndC, 0.3);
            }
            case FIXED_AXIS: {
                // On the line of the route, ahead of the walker, level: the walker walks straight at the lens.
                V3 anchor = routeAnchor(s, f, p);
                return new Desired(onGround(anchor.add(f.scale(14 + 16 * rndA)).add(r.scale((rndB - 0.5) * 0.6)), p.y(), 1.5 + 0.7 * rndB), chest, 44, 0.3);
            }
            case OVER_SHOULDER: {
                // Just behind and above one shoulder, looking level down the way the walker is heading: the walker sits in the
                // lower corner of the frame, the route opens up ahead.
                V3 cam = p.add(f.scale(-1.7)).add(r.scale(0.7 * side)).up(1.95);
                return new Desired(cam, new V3(cam.x() + f.x() * 14, p.y() + 1.6, cam.z() + f.z() * 14), 64, 0.2);
            }
            case LEG_TRACK: {
                // A rigid low tracking shot beside the legs. The camera looks mostly along the direction of travel, turned so the
                // legs land about two thirds out to one side of the frame, and a little upward so they sit low in the frame.
                V3 cam = p.add(r.scale(2.1 * side)).add(f.scale(-0.7)).up(0.35);
                V3 legs = p.up(0.55);
                double toLegs = Math.toDegrees(Math.atan2(-(legs.x() - cam.x()), legs.z() - cam.z()));
                double camYaw = toLegs + side * LEG_THIRD_DEG;
                V3 dir = V3.forward(camYaw);
                return new Desired(cam, new V3(cam.x() + dir.x() * 10, cam.y() + 0.9, cam.z() + dir.z() * 10), 76, 0.02);
            }
            case HEAD_CAM: {
                V3 eye = p.up(1.62).add(f.scale(0.1)); // the player's own model is not drawn in this shot
                return new Desired(eye, eye.add(f.scale(8)).up(-0.6), 80, 0.03);
            }
            case LONG_LENS:
                return new Desired(p.add(f.scale(-26.0)).add(r.scale(5.0 * side)).up(5.0), chest, 26, 1.0);
            default:
                return new Desired(p.add(f.scale(-5)).up(2), chest, 70, 0.3);
        }
    }

    /** World angle (x = cos a, z = sin a) of a point behind the walker and a little to one side. */
    /** The point at {@code xz} standing {@code h} above the terrain surface there (falls back to {@code refY + h} where the terrain is unknown). */
    private V3 onGround(V3 xz, double refY, double h) {
        V3 from = new V3(xz.x(), refY + 16, xz.z());
        // Dry walker: rest on whatever is topmost (ground, or the water's surface). Swimming: rest on the floor, underwater.
        V3 g = fluidWanted() ? occ.floorBelow(from, 44) : occ.surfaceBelow(from, 44);
        return new V3(xz.x(), (g != null ? g.y() : refY) + h, xz.z());
    }

    /** A spot on the route some way ahead of the walker (from the planned path when known). */
    private static V3 routeAnchor(Subject s, V3 f, V3 p) {
        return s.ahead() != null && s.ahead().dist(p) > 13 ? s.ahead() : p.add(f.scale(19));
    }

    private double orbitAngleFor(double heading) {
        V3 f = V3.forward(heading);
        return Math.atan2(-f.z(), -f.x()) + side * 0.9;
    }

    // ---- smoothing -------------------------------------------------------------------------------------------

    /** Critically damped spring toward {@code target} (Unity-style SmoothDamp). Returns {value, velocity}. */
    static double[] smoothDamp(double current, double target, double velocity, double smoothTime, double dt) {
        smoothTime = Math.max(1e-4, smoothTime);
        double omega = 2.0 / smoothTime;
        double x = omega * dt;
        double exp = 1.0 / (1.0 + x + 0.48 * x * x + 0.235 * x * x * x);
        double change = current - target;
        double temp = (velocity + omega * change) * dt;
        double newVel = (velocity - omega * temp) * exp;
        double out = target + (change + temp) * exp;
        return new double[] {out, newVel};
    }

    static V3[] smoothDamp(V3 current, V3 target, V3 velocity, double smoothTime, double dt) {
        double[] a = smoothDamp(current.x(), target.x(), velocity.x(), smoothTime, dt);
        double[] b = smoothDamp(current.y(), target.y(), velocity.y(), smoothTime, dt);
        double[] c = smoothDamp(current.z(), target.z(), velocity.z(), smoothTime, dt);
        return new V3[] {new V3(a[0], b[0], c[0]), new V3(a[1], b[1], c[1])};
    }

    static double angleDiff(double a, double b) {
        double d = (a - b) % 360;
        if (d >= 180) d -= 360;
        if (d < -180) d += 360;
        return d;
    }
}
