package dev.joost.autowalk.cinematic;

import java.util.List;

/**
 * What the camera is filming this frame.
 *
 * @param pos        feet position
 * @param headingDeg direction of travel (Minecraft yaw degrees), steady even when standing still
 * @param ahead      a point on the planned route some way ahead, or null if unknown
 * @param friendly   feet positions of nearby friendly creatures, which planted cameras like to sit near
 * @param sun        unit vector toward the sun on the horizon while it is rising or setting, else null
 * @param sunEvent   which dawn/dusk this is (so each gets at most one sun shot), or -1
 * @param biome      the terrain character here; scales how likely each shot is
 * @param inWater    the subject is UNDERWATER (head submerged). Then every shot must be underwater too; a walker swimming on the
 *                   surface counts as dry and gets ordinary above-water shots.
 * @param route      feet positions further along the planned route (nearest first), where the walker will be over the next seconds:
 *                   a camera must keep seeing those too, or the shot ends with the walker behind a tree. Empty if unknown.
 */
public record Subject(V3 pos, double headingDeg, V3 ahead, List<V3> friendly, boolean inWater, BiomeKind biome, V3 sun, int sunEvent, List<V3> route) {
    public Subject(V3 pos, double headingDeg, V3 ahead, List<V3> friendly, boolean inWater, BiomeKind biome, V3 sun, int sunEvent) {
        this(pos, headingDeg, ahead, friendly, inWater, biome, sun, sunEvent, List.of());
    }

    public Subject(V3 pos, double headingDeg, V3 ahead, List<V3> friendly, boolean inWater, BiomeKind biome) {
        this(pos, headingDeg, ahead, friendly, inWater, biome, null, -1);
    }

    public Subject(V3 pos, double headingDeg, V3 ahead, List<V3> friendly, boolean inWater) {
        this(pos, headingDeg, ahead, friendly, inWater, BiomeKind.OTHER);
    }

    public Subject(V3 pos, double headingDeg, V3 ahead) {
        this(pos, headingDeg, ahead, List.of(), false);
    }

    public Subject(V3 pos, double headingDeg, V3 ahead, List<V3> friendly) {
        this(pos, headingDeg, ahead, friendly, false);
    }

    public V3 chest() {
        return pos.up(1.0);
    }
}
