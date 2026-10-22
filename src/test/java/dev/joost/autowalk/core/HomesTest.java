package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class HomesTest {
    @Test
    void addReplaceRemoveAreCaseInsensitiveAndOrdered() {
        Homes h = new Homes();
        assertFalse(h.set("Base", "minecraft:overworld", 10, 64, -20));
        h.set("mine", "minecraft:overworld", 1, 12, 3);
        assertTrue(h.set("BASE", "minecraft:overworld", 11, 65, -21));
        assertEquals(2, h.size());
        assertEquals("BASE", h.all().get(0).name());
        assertEquals(11, h.get("base").orElseThrow().x());
        assertTrue(h.remove("MINE"));
        assertFalse(h.remove("mine"));
    }

    @Test
    void roundTripsThroughAFileAndSkipsGarbage() throws Exception {
        Homes h = new Homes();
        h.set("a", "minecraft:the_nether", -5, 70, 8);
        h.set("b-2", "minecraft:overworld", 100, -3, 0);
        Path f = Files.createTempDirectory("homes").resolve("sub/homes.tsv");
        h.save(f);
        Files.writeString(f, Files.readString(f) + "garbage line\nx\ty\tz\n", java.nio.charset.StandardCharsets.UTF_8);
        Homes back = Homes.load(f);
        assertEquals(h.all(), back.all());
        assertEquals(0, Homes.load(f.resolveSibling("missing")).size());
    }

    @Test
    void namesAreValidated() {
        assertNotNull(Homes.checkName(""));
        assertNotNull(Homes.checkName("has space"));
        assertNotNull(Homes.checkName("x".repeat(40)));
        assertNull(Homes.checkName("My_base-1.2"));
        assertThrows(IllegalArgumentException.class, () -> new Homes().set("bad name", "d", 0, 0, 0));
    }

    @Test
    void renameKeepsPositionAndOrderAndRefusesClashes() {
        Homes h = new Homes();
        h.set("one", "d", 1, 2, 3);
        h.set("two", "d", 4, 5, 6);
        h.set("three", "d", 7, 8, 9);
        assertTrue(h.rename("two", "Deux"));
        assertEquals("Deux", h.all().get(1).name());
        assertEquals(5, h.get("deux").orElseThrow().y());
        assertFalse(h.rename("one", "three"));
        assertFalse(h.rename("nope", "x"));
        assertTrue(h.rename("one", "ONE"));
    }
}
