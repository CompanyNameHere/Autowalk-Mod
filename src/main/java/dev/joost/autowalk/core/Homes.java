package dev.joost.autowalk.core;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Named places to walk back to. Pure data (no Minecraft types) so it can be unit-tested: names are case-insensitive,
 * kept in the order they were added, and stored one per line as {@code name TAB dimension TAB x TAB y TAB z}.
 */
public final class Homes {
    public record Home(String name, String dimension, int x, int y, int z) {
        public Pos pos() {
            return new Pos(x, y, z);
        }
    }

    public static final int MAX_NAME = 24;

    private final Map<String, Home> homes = new LinkedHashMap<>();

    /** Null when {@code name} is fine, otherwise the reason it isn't. */
    public static String checkName(String name) {
        if (name == null || name.isBlank()) return "a home needs a name";
        if (name.length() > MAX_NAME) return "keep names to " + MAX_NAME + " characters";
        for (char c : name.toCharArray()) {
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.')) return "use letters, digits, _ - . only";
        }
        return null;
    }

    private static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    /** Adds or moves a home. Returns true if it replaced an existing one. */
    public boolean set(String name, String dimension, int x, int y, int z) {
        String bad = checkName(name);
        if (bad != null) throw new IllegalArgumentException(bad);
        boolean existed = homes.containsKey(key(name));
        homes.put(key(name), new Home(name, dimension, x, y, z));
        return existed;
    }

    public Optional<Home> get(String name) {
        return name == null ? Optional.empty() : Optional.ofNullable(homes.get(key(name)));
    }

    public boolean remove(String name) {
        return name != null && homes.remove(key(name)) != null;
    }

    /** Renames keeping position and order. False if {@code from} is unknown or {@code to} is taken by another home. */
    public boolean rename(String from, String to) {
        if (checkName(to) != null) throw new IllegalArgumentException(checkName(to));
        Home h = homes.get(key(from));
        if (h == null || (homes.containsKey(key(to)) && !key(from).equals(key(to)))) return false;
        Map<String, Home> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Home> e : homes.entrySet()) {
            if (e.getKey().equals(key(from))) copy.put(key(to), new Home(to, h.dimension(), h.x(), h.y(), h.z()));
            else copy.put(e.getKey(), e.getValue());
        }
        homes.clear();
        homes.putAll(copy);
        return true;
    }

    public List<Home> all() {
        return new ArrayList<>(homes.values());
    }

    public int size() {
        return homes.size();
    }

    public void clear() {
        homes.clear();
    }

    public String serialize() {
        StringBuilder sb = new StringBuilder();
        for (Home h : homes.values()) {
            sb.append(h.name()).append('\t').append(h.dimension()).append('\t').append(h.x()).append('\t').append(h.y()).append('\t').append(h.z()).append('\n');
        }
        return sb.toString();
    }

    /** Lenient: lines that don't parse are skipped, so a hand-edited file never breaks the game. */
    public static Homes parse(String text) {
        Homes out = new Homes();
        for (String line : text.split("\n")) {
            String[] f = line.strip().split("\t");
            if (f.length != 5) continue;
            try {
                out.set(f[0], f[1], Integer.parseInt(f[2]), Integer.parseInt(f[3]), Integer.parseInt(f[4]));
            } catch (RuntimeException ignored) {
                // skip the bad line
            }
        }
        return out;
    }

    public static Homes load(Path file) {
        try {
            return Files.exists(file) ? parse(Files.readString(file, StandardCharsets.UTF_8)) : new Homes();
        } catch (IOException e) {
            return new Homes();
        }
    }

    public void save(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(tmp, serialize(), StandardCharsets.UTF_8);
        Files.move(tmp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
