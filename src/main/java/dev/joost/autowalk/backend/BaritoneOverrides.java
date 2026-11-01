package dev.joost.autowalk.backend;

import baritone.api.BaritoneAPI;
import baritone.api.Settings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;

/**
 * Baritone settings changed with {@code /autowalk setting set} survive a restart: they are kept in config/autowalk-baritone.properties
 * and applied on top of the walker profile. "reset" goes back to the walker profile value, not to Baritone's own default
 * (which would, for instance, switch block breaking back on).
 */
final class BaritoneOverrides {
    private static final Map<String, Object> profile = new HashMap<>();
    private static final Properties saved = new Properties();

    private BaritoneOverrides() {}

    private static Path file() {
        return net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("autowalk-baritone.properties");
    }

    private static boolean testRun() {
        return System.getProperty("autowalk.verifyDir") != null && !Boolean.getBoolean("autowalk.playworld");
    }

    /** Called right after the walker profile is applied: remember it, then apply the saved changes on top. */
    @SuppressWarnings("unchecked")
    static void applyAfterProfile(Settings settings) {
        for (Settings.Setting<?> s : settings.allSettings) {
            if (simple(s.getValueClass())) profile.put(s.getName().toLowerCase(java.util.Locale.ROOT), s.value);
        }
        if (testRun() || !Files.exists(file())) return;
        try (var in = Files.newBufferedReader(file())) {
            saved.load(in);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("could not read {}: {}", file(), e.toString());
            return;
        }
        for (String name : saved.stringPropertyNames()) {
            Settings.Setting<Object> s = (Settings.Setting<Object>) settings.byLowerName.get(name);
            if (s == null) continue;
            try {
                s.value = parse(s.getValueClass(), saved.getProperty(name));
            } catch (RuntimeException e) {
                org.slf4j.LoggerFactory.getLogger("autowalk").warn("ignoring {}={} in {}", name, saved.getProperty(name), file());
            }
        }
    }

    static boolean simple(Class<?> t) {
        return t == Boolean.class || t == Integer.class || t == Long.class || t == Double.class || t == Float.class || t == String.class;
    }

    static Object parse(Class<?> t, String raw) {
        raw = raw.trim();
        if (t == Boolean.class) {
            if (!raw.equalsIgnoreCase("true") && !raw.equalsIgnoreCase("false")) throw new NumberFormatException(raw);
            return Boolean.parseBoolean(raw);
        }
        if (t == Integer.class) return Integer.parseInt(raw);
        if (t == Long.class) return Long.parseLong(raw);
        if (t == Double.class) return Double.parseDouble(raw);
        if (t == Float.class) return Float.parseFloat(raw);
        return raw;
    }

    /** A setting was set by the user: remember it for next time. */
    static void remember(Settings.Setting<?> s) {
        saved.setProperty(s.getName().toLowerCase(java.util.Locale.ROOT), String.valueOf(s.value));
        write();
    }

    /** Back to the walker profile (not Baritone's default), and forget the saved change. */
    @SuppressWarnings("unchecked")
    static void reset(Settings.Setting<?> s) {
        String name = s.getName().toLowerCase(java.util.Locale.ROOT);
        if (profile.containsKey(name)) ((Settings.Setting<Object>) s).value = profile.get(name);
        else s.reset();
        saved.remove(name);
        write();
    }

    private static void write() {
        if (testRun()) return;
        try {
            Files.createDirectories(file().getParent());
            try (var out = Files.newBufferedWriter(file())) {
                saved.store(out, "Baritone settings changed with /autowalk setting set (applied on top of the walker profile)");
            }
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("autowalk").warn("could not save {}: {}", file(), e.toString());
        }
    }
}
