package dev.joost.autowalk.client;

import dev.joost.autowalk.cinematic.ShotType;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AutowalkConfigTest {
    @Test
    void settingsSurviveDiskRoundTripAndIgnoreDamagedValues(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        var original = dir.resolve("original.properties");
        var saved = dir.resolve("config/autowalk.properties");
        AutowalkConfig.saveTo(original);
        String property = System.getProperty("autowalk.lookahead");
        try {
            AutowalkConfig.set("lookahead", "17");
            AutowalkConfig.set("backend", "own");
            AutowalkConfig.saveTo(saved);
            AutowalkConfig.set("lookahead", "1");
            AutowalkConfig.set("backend", "auto");
            AutowalkConfig.loadFrom(saved);
            assertEquals(17, AutowalkConfig.lookAheadNodes);
            assertEquals(AutowalkConfig.Backend.OWN, AutowalkConfig.backend);
            System.setProperty("autowalk.lookahead", "23");
            AutowalkConfig.lookAheadNodes = 23;
            AutowalkConfig.loadFrom(saved);
            assertEquals(23, AutowalkConfig.lookAheadNodes, "JVM properties beat the file");
            double length = AutowalkConfig.shotLength;
            java.nio.file.Files.writeString(saved, "backend=invalid\nshotlength=NaN\nmousecancel=-10\n");
            AutowalkConfig.loadFrom(saved);
            assertEquals(AutowalkConfig.Backend.OWN, AutowalkConfig.backend);
            assertEquals(length, AutowalkConfig.shotLength);
            assertEquals(0, AutowalkConfig.mouseCancelPx);
        } finally {
            if (property == null) System.clearProperty("autowalk.lookahead");
            else System.setProperty("autowalk.lookahead", property);
            AutowalkConfig.loadFrom(original);
        }
    }

    @Test
    void nonFiniteCameraValuesCannotPoisonTheDirector() {
        double length = AutowalkConfig.shotLength;
        double weight = ShotType.FIXED_SIDE.weight;
        try {
            for (String bad : new String[]{"NaN", "Infinity", "-Infinity"}) {
                assertThrows(IllegalArgumentException.class, () -> AutowalkConfig.set("shotlength", bad));
                assertThrows(IllegalArgumentException.class, () -> AutowalkConfig.set("shots", "fixed_side=" + bad));
                assertEquals(length, AutowalkConfig.shotLength);
                assertEquals(weight, ShotType.FIXED_SIDE.weight);
            }
            AutowalkConfig.set("shotlength", "100");
            assertEquals(4, AutowalkConfig.shotLength);
        } finally {
            AutowalkConfig.shotLength = AutowalkConfig.applyLength(length);
            ShotType.FIXED_SIDE.weight = weight;
        }
    }

    @Test
    void enumSettingsAreIndependentOfThePlayersLocale() {
        Locale locale = Locale.getDefault();
        var backend = AutowalkConfig.backend;
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            AutowalkConfig.set("backend", "baritone");
            assertEquals(AutowalkConfig.Backend.BARITONE, AutowalkConfig.backend);
        } finally {
            Locale.setDefault(locale);
            AutowalkConfig.backend = backend;
        }
    }
}
