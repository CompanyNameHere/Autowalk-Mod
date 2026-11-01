package dev.joost.autowalk.cinematic;

/** The camera set-ups the director cuts between, in the spirit of GTA San Andreas' cinematic camera. */
/** Weights are percentages of the cuts (they add up to 100). */
public enum ShotType {
    // The look: patient, mostly static cameras planted well away from the walker and locked on with a human sway, placed
    // inventively (a long lens down the route, a high vista, low in the grass, behind a grazing animal). Following shots
    // are the rarer change of scene.
    /** Planted ahead on the route with a long lens, panning to follow the walker past. */
    FIXED_AHEAD(12, true),
    /** Planted beside the route, far off, long lens. */
    FIXED_SIDE(10, true),
    /** Planted up high, looking down at the walker. */
    FIXED_HIGH(5, true),
    /** Planted at ground level: a low, flattened angle as the walker strides past. */
    FIXED_LOW(6, true),
    /** Planted behind, watching the walker leave. */
    FIXED_BEHIND(6, true),
    /** A far, elevated, wide landscape shot with the walker small in it. */
    FIXED_VISTA(9, true),
    /** Planted just behind a friendly creature, so it sits in the foreground while the walker passes in the distance. */
    FIXED_NEAR_MOB(1, true),
    /**
     * Ozu's "tatami shot": about 90 cm off the ground, level, locked off (it never pans), a normal lens, ordered and
     * symmetrical. The walker simply crosses the still frame.
     */
    FIXED_TATAMI(3, true),
    /** Kurosawa-style: very far, very long lens, compressing depth; the walker moves diagonally through layered space. */
    FIXED_TELE(7, true),
    /** Rare: a distant observer on high ground with an extreme lens. The walker is tiny but always in sight. */
    FIXED_FAR(5, true),
    /**
     * Sunrise / sunset only (weight 0: never drawn from the normal mix, at most once per dawn and per dusk): a locked-off camera
     * low on the ground, looking toward the sun on the horizon, the walker crossing the glow.
     */
    FIXED_SUN(0, true),
    /** One-point perspective: on the route's axis, level, the walker centred and walking straight toward the lens. */
    FIXED_AXIS(5, true),

    /** Just behind one shoulder, looking down the route the walker is heading along. */
    OVER_SHOULDER(3, false),
    /** Low and close beside the walker, filming the legs and feet as they stride. */
    LEG_TRACK(3, false),

    /** Behind and just above the walker, looking at them. */
    CHASE_LOW(0, false), // (out of the mix: the user finds it ugly, 2026-11-01; still there to cut to or turn on in Shot mix)
    /** Behind and to one side (three-quarter rear view). */
    CHASE_QUARTER(2, false),
    /** Further back and higher, looking slightly ahead of the walker. */
    CHASE_HIGH(1, false),
    /** Beside the walker, tracking along with them. */
    SIDE(2.5, false),
    /** In front, low, looking back at the walker coming towards the lens. */
    FRONT_LOW(1.5, false),
    /** In front and high, looking down the route back at the walker. */
    FRONT_HIGH(0.5, false),
    /** Slowly circling the walker. */
    ORBIT(1, false),
    /** From the walker's own eyes. */
    HEAD_CAM(3, false),
    /** Far behind with a telephoto lens: compressed, floaty. */
    LONG_LENS(1.5, false);

    /**
     * Share of all cuts this shot gets in this biome (null = ignore the biome), in percent. The planted/following split is the same everywhere (planted
     * stays the main look); the biome only reshuffles the shots inside each family.
     */
    public static double percent(ShotType t, BiomeKind biome) {
        double all = 0, fam = 0, famAll = 0;
        for (ShotType s : values()) {
            all += s.weight;
            if (s.fixed == t.fixed) {
                famAll += s.weight;
                fam += s.weight * s.factorOrOne(biome);
            }
        }
        if (all <= 0 || fam <= 0) return 0;
        return 100 * (famAll / all) * (t.weight * t.factorOrOne(biome) / fam);
    }

    /**
     * How much likelier (>1) or rarer (<1) this shot is in a biome, by what makes sense there: long lenses and vistas where the
     * view is open, shoulder and head shots where trees close in, nothing low in swamps, and the leg shot only on plain grass.
     */
    public double factorOrOne(BiomeKind b) {
        return b == null ? 1 : factor(b);
    }

    public double factor(BiomeKind b) {
        if (this == LEG_TRACK) return b == BiomeKind.PLAINS ? 1 : 0;
        return switch (b) {
            case PLAINS -> switch (this) { case FIXED_VISTA, FIXED_TELE, FIXED_FAR -> 1.2; case FIXED_TATAMI -> 1.5; default -> 1; };
            case FOREST -> switch (this) {
                case FIXED_VISTA -> 0.5; case FIXED_TELE -> 0.4; case FIXED_FAR -> 2.5; case FIXED_AHEAD, FIXED_HIGH -> 0.8; // (far: user's wish, 2026-11-01)
                case FIXED_LOW, FIXED_NEAR_MOB -> 1.3; case OVER_SHOULDER, HEAD_CAM, CHASE_LOW -> 1.5; default -> 1; };
            case JUNGLE -> switch (this) {
                case FIXED_VISTA -> 0.4; case FIXED_TELE, FIXED_FAR -> 0.2; case FIXED_HIGH -> 0.6; case FIXED_AHEAD -> 0.7;
                case FIXED_LOW, FIXED_NEAR_MOB -> 1.3; case OVER_SHOULDER, HEAD_CAM, CHASE_LOW -> 1.8; default -> 1; };
            case DESERT -> switch (this) {
                case FIXED_VISTA, FIXED_AXIS -> 1.5; case FIXED_TELE, FIXED_FAR -> 1.6; case FIXED_LOW, FIXED_TATAMI -> 1.3;
                case FIXED_NEAR_MOB -> 0.5; default -> 1; };
            case SNOWY -> switch (this) {
                case FIXED_VISTA -> 1.4; case FIXED_TELE, FIXED_FAR -> 1.3; case FIXED_LOW -> 0.8; default -> 1; };
            case MOUNTAIN -> switch (this) {
                case FIXED_VISTA, FIXED_FAR -> 1.8; case FIXED_TELE -> 1.5; case FIXED_HIGH -> 1.5; case FIXED_LOW -> 0.5;
                case FIXED_TATAMI -> 0.3; case FIXED_AXIS -> 0.6; default -> 1; };
            case SWAMP -> switch (this) {
                case FIXED_VISTA, FIXED_TELE -> 0.6; case FIXED_FAR, FIXED_LOW -> 0.5; case HEAD_CAM, OVER_SHOULDER -> 1.3; default -> 1; };
            case OCEAN -> switch (this) {
                case FIXED_VISTA -> 1.5; case FIXED_HIGH -> 1.6; case FIXED_AXIS -> 1.2; case FIXED_LOW -> 0.3; case FIXED_TATAMI -> 0.3;
                case FIXED_NEAR_MOB -> 0.5; default -> 1; };
            case OTHER -> 1;
        };
    }

    public static void resetWeights() {
        for (ShotType s : values()) s.weight = s.defaultWeight;
    }

    /** How long this shot is held relative to the usual: intimate ones are brief, grand still ones linger. */
    public double durationFactor() {
        return switch (this) {
            case LEG_TRACK, HEAD_CAM -> 0.5;
            case OVER_SHOULDER -> 0.7;
            case ORBIT, FRONT_LOW, FRONT_HIGH -> 0.7;
            case FIXED_TATAMI -> 1.6;
            case FIXED_VISTA, FIXED_TELE -> 1.2;
            case FIXED_FAR -> 1.4;
            default -> 1.0;
        };
    }

    /** Shots that sit within a block or two of the walker by design (so "too close" and distance rules don't apply). */
    public boolean close() {
        return this == HEAD_CAM || this == OVER_SHOULDER || this == LEG_TRACK;
    }

    /** The share this shot gets in the mix (relative to the others; editable in the Advanced tab). */
    public volatile double weight;
    public final double defaultWeight;
    /** Planted in the world (does not follow the walker). */
    public final boolean fixed;

    /** How much handheld sway the shot gets (1 = a planted operator's wander; following shots move on their own). */
    public double sway() {
        if (this == LEG_TRACK || this == FIXED_TATAMI || this == HEAD_CAM) return 0.0; // bolted to the walker / locked off: no wander at all
        if (this == FIXED_AXIS) return 0.15;
        if (this == OVER_SHOULDER) return 0.2;
        return fixed ? 1.0 : close() ? 0.5 : 0.35;
    }

    ShotType(double weight, boolean fixed) {
        this.weight = weight;
        this.defaultWeight = weight;
        this.fixed = fixed;
    }
}
