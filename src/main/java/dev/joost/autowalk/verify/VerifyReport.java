package dev.joost.autowalk.verify;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Writes machine-readable verification output under {@code build/verify} (override: -Dautowalk.verifyDir). */
public final class VerifyReport {
    private VerifyReport() {}

    public static Path dir() {
        return Path.of(System.getProperty("autowalk.verifyDir", "build/verify"));
    }

    public static void reset(String layer) {
        try {
            Files.createDirectories(dir().resolve("traces"));
            Files.deleteIfExists(dir().resolve(layer + ".jsonl"));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static synchronized void append(String layer, String jsonLine) {
        try {
            Files.createDirectories(dir());
            Files.writeString(dir().resolve(layer + ".jsonl"), jsonLine + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static void trace(String layer, String scenario, List<String> csvRows) {
        try {
            Path d = dir().resolve("traces");
            Files.createDirectories(d);
            Files.write(d.resolve(layer + "-" + scenario + ".csv"), csvRows, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static String json(String layer, String scenario, boolean pass, String status, int ticks,
                              double x, double y, double z, int hazardTicks, double damage, int replans,
                              double planMs, String reason) {
        return String.format(java.util.Locale.ROOT,
                "{\"layer\":\"%s\",\"scenario\":\"%s\",\"pass\":%b,\"status\":\"%s\",\"ticks\":%d,"
                        + "\"x\":%.2f,\"y\":%.2f,\"z\":%.2f,\"hazardTicks\":%d,\"damage\":%.1f,\"replans\":%d,"
                        + "\"planMs\":%.0f,\"reason\":\"%s\"}",
                layer, scenario, pass, status, ticks, x, y, z, hazardTicks, damage, replans, planMs,
                reason.replace("\"", "'"));
    }
}
