package dev.joost.autowalk.client;

/**
 * Tiny runtime config. Everything here is also reachable from in-game commands, so nothing needs a restart.
 */
public final class AutowalkConfig {
    private AutowalkConfig() {}

    /**
     * View follow: the view glides along the route like a person looking where they walk. Always on for players (not a setting:
     * a walker staring one way while it walks reads as a bot); -Dautowalk.follow=false only for test A/Bs.
     */
    public static volatile boolean follow = Boolean.parseBoolean(System.getProperty("autowalk.follow", "true"));

    /** Auto-eat while walking: {@code /autowalk autoeat on|off}, or -Dautowalk.autoeat=false. */
    public static volatile boolean autoEat = Boolean.parseBoolean(System.getProperty("autowalk.autoeat", "true"));

    /** Eat when the hunger bar (0-20) is at or below this. {@code /autowalk autoeat at <n>}. 14 = 7 of 10 drumsticks. */
    public static volatile int autoEatAt = Integer.getInteger("autowalk.autoeat.at", 14);

    /** Auto-boat: row across water wider than {@link #autoBoatMin} when a boat is in the inventory. {@code /autowalk autoboat on|off}. */
    /** Hit back at melee monsters that get within reach (with the best sword or axe carried). */
    public static volatile boolean fightBack = !"false".equals(System.getProperty("autowalk.fightback"));
    /** Last-resort digging out of a pit (breaks and places blocks). Off: mining is slow, noisy and walks into more monsters. -Dautowalk.digout=true to allow. */
    public static volatile boolean digOut = Boolean.getBoolean("autowalk.digout");
    /** Wear the best armor from the inventory while walking. */
    public static volatile boolean autoArmor = !"false".equals(System.getProperty("autowalk.autoarmor"));
    /** Steer clear of hostile creatures (route around them, run from the ones that get close). */
    public static volatile boolean avoidMonsters = !"false".equals(System.getProperty("autowalk.avoid"));
    /** Sleep through the night in a carried bed (off by default: it also moves your spawn point). */
    public static volatile boolean autoBed = Boolean.parseBoolean(System.getProperty("autowalk.autobed", "false"));
    /** Fast mode: sprint-jump along straight, level, safe stretches of the route ({@link SprintJumper}). {@code /autowalk fast on|off}. */
    public static volatile boolean fast = Boolean.getBoolean("autowalk.fast");
    public static volatile boolean autoBoat = Boolean.parseBoolean(System.getProperty("autowalk.autoboat", "true"));

    /** Smallest stretch of water (blocks along the route) worth getting the boat out for. {@code /autowalk autoboat min <blocks>}. */
    public static volatile int autoBoatMin = Integer.getInteger("autowalk.autoboat.min", 50);

    /** Who does the path-finding. AUTO (the default) = Baritone whenever it is installed, otherwise our own planner. */
    public enum Backend { AUTO, BARITONE, OWN }

    /**
     * Debug mode: narrate what the walker is doing in chat (plans, extensions, dead ends, replans, swimming, a status
     * line every few seconds). Toggle in game with {@code /autowalk debug [on|off]}.
     * To ship with it off, leave this {@code false}; to default it on, set -Dautowalk.debug=true.
     */
    public static volatile boolean debug = Boolean.getBoolean("autowalk.debug");

    /** {@code /autowalk backend auto|baritone|own}, or -Dautowalk.backend=... */
    public static volatile Backend backend = enumProperty("backend", Backend.class, Backend.AUTO);

    /**
     * Follow-view only: how many path steps ahead of the player the camera looks, so it swings into a turn a moment
     * before the body does, like a person who looks where they are going. Fixed (not a setting); -Dautowalk.lookahead=N for tests.
     */
    public static volatile int lookAheadNodes = Integer.getInteger("autowalk.lookahead", 8);

    /**
     * Cinematic mode: while a walk is under way the camera cuts between GTA-style shots instead of showing the player's
     * view. On by default (off in test runs). {@code /autowalk cinematic [on|off]}, or -Dautowalk.cinematic=true|false.
     */
    public static volatile boolean cinematic = System.getProperty("autowalk.cinematic") != null ? Boolean.getBoolean("autowalk.cinematic") : !testRun();

    /** What the cinematic camera films: just the player, or the player with cutaways to nearby creatures. */
    public enum CinematicTarget { PLAYER, NEARBY }

    /** {@code /autowalk cinematic target player|nearby}, or -Dautowalk.cinematic.target=... */
    public static volatile CinematicTarget cinematicTarget =
            enumProperty("cinematic.target", CinematicTarget.class, CinematicTarget.NEARBY);

    private static <E extends Enum<E>> E enumProperty(String key, Class<E> type, E fallback) {
        try {
            return Enum.valueOf(type, System.getProperty("autowalk." + key, fallback.name()).trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    /** The small ETA pill in the corner while walking. {@code /autowalk eta [on|off]}, or -Dautowalk.noeta=true. */
    public static volatile boolean eta = !Boolean.getBoolean("autowalk.noeta");

    /**
     * During a walk, mouse movement adding up to more than this many pixels within one second hands control back
     * ("I want to look around myself"). 0 turns it off. {@code /autowalk mousecancel <px>}, or -Dautowalk.mousecancel=N.
     */
    public static volatile int mouseCancelPx = Integer.getInteger("autowalk.mousecancel", 450);

    /** Entity type ids the cinematic camera never films or cuts to (bats flit too fast to frame, fish are mostly out of sight). */
    public static final java.util.Set<String> ignoredMobs = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final String[] DEFAULT_IGNORED = {"minecraft:bat", "minecraft:cod", "minecraft:salmon", "minecraft:tropical_fish",
            "minecraft:pufferfish", "minecraft:tadpole", "minecraft:bee", "minecraft:allay"};

    static {
        resetIgnoredMobs();
    }

    public static void resetIgnoredMobs() {
        ignoredMobs.clear();
        java.util.Collections.addAll(ignoredMobs, DEFAULT_IGNORED);
    }

    /** How long cinematic shots are held, as a multiple of the base length. "Long" (2.2) by default. */
    public static volatile double shotLength = applyLength(2.2);

    public static double applyLength(double v) {
        dev.joost.autowalk.cinematic.ShotDirector.lengthScale = v;
        return v;
    }

    /** Raise a shield (off hand) for the moment a shot or a creeper blast is coming ({@link AutoShield}). */
    public static volatile boolean autoShield = !"false".equals(System.getProperty("autowalk.shield")) && !"0".equals(System.getenv("AUTOWALK_SHIELD"));

    /** Parkour mode: jump gaps (1-4 blocks, and up a block across a gap) instead of walking round; off by default. {@code /autowalk parkour on|off}. */
    public static volatile boolean parkour = Boolean.getBoolean("autowalk.parkour");

    /** Hunt food animals (cows, pigs, sheep, chickens, rabbits) when food runs short ({@link AutoFight}). OFF by default: attacking animals
     * is the player's call, not something a walk should do unasked. {@code /autowalk hunt on|off}, Travel tab "Hunt for food". */
    public static volatile boolean hunt = Boolean.getBoolean("autowalk.hunt");

    /** Sprint only when the food carried pays for it (keeping a healing reserve), or when a monster is close ({@link dev.joost.autowalk.core.FoodBudget}). */
    public static volatile boolean saveFood = !"false".equals(System.getProperty("autowalk.savefood"));

    /** Baritone's route line and goal pillar in the world during a walk (off: a clean view; always hidden while the movie camera films). */
    public static volatile boolean showRoute = Boolean.getBoolean("autowalk.route");

    /** Developer mode: Advanced shows the tweaking tools (shot readout, debug chat, pathfinder, shot mix, cut buttons). {@code /autowalk dev}. */
    public static volatile boolean devMode = Boolean.getBoolean("autowalk.dev");

    /** Developer mode: the shot readout in the top-left corner ({@link DevHud}). {@code /autowalk dev overlay on|off}. */
    public static volatile boolean devOverlay = !"false".equals(System.getProperty("autowalk.devoverlay"));
    /** The one-time "press H" hint has been shown (saved, so it appears on the very first join only). Test runs never show it. */
    public static volatile boolean welcomed = testRun();

    /** "Take paths": routes prefer roads and floors people built (village streets, planks, cobblestone...) where they lead roughly the
     * right way ({@link dev.joost.autowalk.core.RoadBlocks}). OFF by default. {@code /autowalk paths on|off}, Travel tab "Take paths". */
    public static volatile boolean takePaths = Boolean.getBoolean("autowalk.paths");

    /** During a walk, pressing a movement key (or shift) hands control back. */
    public static volatile boolean keyCancel = !"false".equals(System.getProperty("autowalk.keycancel"));

    // ---- saved between game sessions (config/autowalk.properties). Test runs never read or write it. ----

    private static final String[] KEYS = {"autoeat", "autoeat.at", "autoboat", "autobed", "avoid", "fightback", "autoarmor", "autoboat.min", "eta", "cinematic",
            "cinematic.target", "mousecancel", "keycancel", "fast", "route", "savefood", "shield", "hunt", "parkour", "paths", "ignoredmobs", "shotlength", "shots", "backend", "debug", "dev", "devoverlay", "welcomed"};
    private static boolean loaded;
    /** Bumped when defaults change on purpose: a file from before keeps the player's other settings but takes the new defaults of {@link #RESET_AT_2}. */
    private static final String DEFAULTS = "2";
    /** Movie camera on, filming animals too, long shots (2026-11-01): files from before had the old defaults saved in them. */
    private static final java.util.Set<String> RESET_AT_2 = java.util.Set.of("cinematic", "cinematic.target", "shotlength");

    private static java.nio.file.Path file() {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("autowalk.properties");
    }

    private static boolean testRun() {
        // The play client (runClientPlay) is a real game, just started from the dev tree: it keeps its settings.
        return System.getProperty("autowalk.verifyDir") != null && !Boolean.getBoolean("autowalk.playworld");
    }

    /** Reads the saved settings once. A -Dautowalk.* property always wins over the file. */
    public static synchronized void load() {
        if (loaded) return;
        loaded = true;
        if (testRun() || !java.nio.file.Files.exists(file())) return;
        loadFrom(file());
    }

    static void loadFrom(java.nio.file.Path source) {
        var props = new java.util.Properties();
        try (var in = java.nio.file.Files.newBufferedReader(source)) {
            props.load(in);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("could not read {}: {}", source, e.toString());
            return;
        }
        for (String k : KEYS) {
            String v = props.getProperty(k);
            if (v == null || System.getProperty("autowalk." + k) != null) continue;
            if (!DEFAULTS.equals(props.getProperty("defaults")) && RESET_AT_2.contains(k)) continue;
            try {
                set(k, v.trim());
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger("autowalk").warn("ignoring {}={} in {}", k, v, source);
            }
        }
    }

    static void set(String k, String v) {
        switch (k) {
            case "autoeat" -> autoEat = Boolean.parseBoolean(v);
            case "autoeat.at" -> autoEatAt = Math.max(0, Math.min(19, Integer.parseInt(v)));
            case "autoboat" -> autoBoat = Boolean.parseBoolean(v);
            case "autobed" -> autoBed = Boolean.parseBoolean(v);
            case "avoid" -> avoidMonsters = Boolean.parseBoolean(v);
            case "fightback" -> fightBack = Boolean.parseBoolean(v);
            case "autoarmor" -> autoArmor = Boolean.parseBoolean(v);
            case "autoboat.min" -> autoBoatMin = Math.max(5, Integer.parseInt(v));
            case "eta" -> eta = Boolean.parseBoolean(v);
            case "route" -> showRoute = Boolean.parseBoolean(v);
            case "savefood" -> saveFood = Boolean.parseBoolean(v);
            case "shield" -> autoShield = Boolean.parseBoolean(v);
            case "hunt" -> hunt = Boolean.parseBoolean(v);
            case "parkour" -> parkour = Boolean.parseBoolean(v);
            case "paths" -> takePaths = Boolean.parseBoolean(v);
            case "cinematic" -> cinematic = Boolean.parseBoolean(v);
            case "cinematic.target" -> cinematicTarget = CinematicTarget.valueOf(v.toUpperCase(java.util.Locale.ROOT));
            case "mousecancel" -> mouseCancelPx = Math.max(0, Integer.parseInt(v));
            case "keycancel" -> keyCancel = Boolean.parseBoolean(v);
            case "fast" -> fast = Boolean.parseBoolean(v);
            case "ignoredmobs" -> {
                ignoredMobs.clear();
                for (String id : v.split(",")) if (!id.isBlank()) ignoredMobs.add(id.trim());
            }
            case "shotlength" -> shotLength = applyLength(finiteRange(v, 0.5, 4));
            case "shots" -> {
                for (String part : v.split(",")) {
                    String[] kv = part.split("=");
                    if (kv.length == 2) dev.joost.autowalk.cinematic.ShotType.valueOf(kv[0].trim().toUpperCase(java.util.Locale.ROOT)).weight = finiteRange(kv[1], 0, 100);
                }
            }
            case "backend" -> backend = Backend.valueOf(v.toUpperCase(java.util.Locale.ROOT));
            case "debug" -> debug = Boolean.parseBoolean(v);
            case "dev" -> devMode = Boolean.parseBoolean(v);
            case "devoverlay" -> devOverlay = Boolean.parseBoolean(v);
            case "welcomed" -> welcomed = Boolean.parseBoolean(v);
            default -> { }
        }
    }

    private static double finiteRange(String value, double min, double max) {
        double number = Double.parseDouble(value);
        if (!Double.isFinite(number)) throw new IllegalArgumentException("expected a finite number");
        return Math.max(min, Math.min(max, number));
    }

    private static String get(String k) {
        return switch (k) {
            case "autoeat" -> String.valueOf(autoEat);
            case "autoeat.at" -> String.valueOf(autoEatAt);
            case "autoboat" -> String.valueOf(autoBoat);
            case "autobed" -> String.valueOf(autoBed);
            case "avoid" -> String.valueOf(avoidMonsters);
            case "fightback" -> String.valueOf(fightBack);
            case "autoarmor" -> String.valueOf(autoArmor);
            case "autoboat.min" -> String.valueOf(autoBoatMin);
            case "eta" -> String.valueOf(eta);
            case "route" -> String.valueOf(showRoute);
            case "savefood" -> String.valueOf(saveFood);
            case "shield" -> String.valueOf(autoShield);
            case "hunt" -> String.valueOf(hunt);
            case "parkour" -> String.valueOf(parkour);
            case "paths" -> String.valueOf(takePaths);
            case "cinematic" -> String.valueOf(cinematic);
            case "cinematic.target" -> cinematicTarget.name().toLowerCase(java.util.Locale.ROOT);
            case "mousecancel" -> String.valueOf(mouseCancelPx);
            case "keycancel" -> String.valueOf(keyCancel);
            case "fast" -> String.valueOf(fast);
            case "ignoredmobs" -> String.join(",", new java.util.TreeSet<>(ignoredMobs));
            case "shotlength" -> String.valueOf(shotLength);
            case "shots" -> {
                var sb = new StringBuilder();
                for (var t : dev.joost.autowalk.cinematic.ShotType.values()) {
                    if (t.weight != t.defaultWeight) sb.append(sb.length() > 0 ? "," : "").append(t.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(t.weight);
                }
                yield sb.toString();
            }
            case "backend" -> backend.name().toLowerCase(java.util.Locale.ROOT);
            case "debug" -> String.valueOf(debug);
            case "dev" -> String.valueOf(devMode);
            case "devoverlay" -> String.valueOf(devOverlay);
            case "welcomed" -> String.valueOf(welcomed);
            default -> "";
        };
    }

    /** Writes every setting (called after any change from the screen or a command). */
    public static synchronized void save() {
        if (testRun()) return;
        saveTo(file());
    }

    static void saveTo(java.nio.file.Path target) {
        var props = new java.util.Properties();
        for (String k : KEYS) props.setProperty(k, get(k));
        props.setProperty("defaults", DEFAULTS);
        try {
            java.nio.file.Files.createDirectories(target.getParent());
            var temporary = target.resolveSibling(target.getFileName() + ".tmp");
            try (var out = java.nio.file.Files.newBufferedWriter(temporary)) {
                props.store(out, "Autowalk settings (also changeable in game: press H, or /autowalk ...)");
            }
            java.nio.file.Files.move(temporary, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("could not save {}: {}", target, e.toString());
        }
    }
}
