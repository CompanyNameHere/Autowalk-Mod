package dev.joost.autowalk.cinematic;

/** Where the camera is and what it sees this frame. Pitch follows Minecraft: positive looks down. Angles in degrees. */
public record Pose(V3 pos, double yaw, double pitch, double roll, double fov, ShotType shot, boolean cut) {}
