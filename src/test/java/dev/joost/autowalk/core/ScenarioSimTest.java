package dev.joost.autowalk.core;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.joost.autowalk.verify.VerifyReport;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** Layer 1: every catalogue scenario against the approximate kinematic sim. Seconds, no Minecraft. */
class ScenarioSimTest {
    static final StringBuilder report = new StringBuilder();

    static Stream<Scenario> scenarios() {
        return Scenarios.selected().stream();
    }

    @BeforeAll
    static void clear() {
        report.setLength(0);
    }

    @AfterAll
    static void write() throws IOException {
        Path out = Path.of("build", "verify");
        Files.createDirectories(out.resolve("traces"));
        Files.writeString(out.resolve("unit.jsonl"), report.toString());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("scenarios")
    void scenario(Scenario s) throws IOException {
        GridWorld grid = new GridWorld(s);
        LoadRadiusView loaded = s.chunkRadius() > 0 ? new LoadRadiusView(grid, s.chunkRadius()) : null;
        WorldView seen = new BoundedView(new MemoryView(loaded != null ? loaded : grid),
                0, -s.below(), 0, s.sizeX() - 1, s.sizeY() - 1, s.sizeZ() - 1);
        KinematicSim sim = new KinematicSim(grid, s.start()); // physics always sees the whole world
        Navigator nav = new Navigator(seen, s.goal(), 1, Navigator.DEFAULT_MAX_NODES);

        List<String> trace = new ArrayList<>();
        trace.add("tick,x,y,z,onGround,status");
        int ticks = 0;
        while (ticks < s.timeoutTicks() && nav.status() == Navigator.Status.RUNNING) {
            if (loaded != null) loaded.center(sim.x, sim.z);
            sim.yaw = 33f + 80f * (float) Math.sin(ticks * 0.07); // the camera does its own thing; travel must not care
            sim.tick(nav.tick(sim.state()));
            if (ticks % 5 == 0) {
                trace.add(String.format(java.util.Locale.ROOT, "%d,%.2f,%.2f,%.2f,%b,%s", ticks, sim.x, sim.y, sim.z, sim.onGround, nav.status()));
            }
            ticks++;
        }
        boolean arrived = nav.status() == Navigator.Status.ARRIVED;
        double damage = sim.fallDamage;
        boolean pass = sim.hazardTicks == 0 && damage == 0
                && (s.expectArrival() ? arrived : nav.status() == Navigator.Status.FAILED);
        String reason = pass ? "" : sim.hazardTicks > 0 ? "touched hazard" : damage > 0 ? "fell too far"
                : nav.status() == Navigator.Status.RUNNING ? "timeout" : nav.failReason();
        synchronized (report) {
            report.append(VerifyReport.json("unit", s.name(), pass, nav.status().name(), ticks, sim.x, sim.y, sim.z,
                    sim.hazardTicks, damage, nav.replans(), nav.maxPlanMillis(), reason)).append('\n');
        }
        VerifyReport.trace("unit", s.name(), trace);

        String detail = s.name() + ": " + reason + " " + nav.status() + " " + nav.failReason() + " at "
                + String.format("%.1f,%.1f,%.1f", sim.x, sim.y, sim.z) + " after " + ticks + " ticks";
        assertTrue(pass, detail);
    }

    @Test
    void pathfinderFindsDetourAroundWall() {
        Scenario s = Scenarios.byName("wall_with_gap");
        Pathfinder.Result r = new Pathfinder(new GridWorld(s), 20000).find(s.start(), s.goal(), 1);
        assertTrue(r.complete());
        assertTrue(r.path().stream().anyMatch(p -> p.x() == 10 && (p.z() == 14 || p.z() == 15)), "path must use the door");
    }
}
