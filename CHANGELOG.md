# Changelog

## 0.1.0 — release candidate

Initial candidate for Minecraft 1.21.1 / NeoForge.

- Destination walking through commands, saved places, Xaero's World Map, and JourneyMap.
- Optional Baritone backend with a built-in fallback pathfinder.
- Automatic eating, boats, armor, shields, monster handling, and optional sleeping and hunting.
- Smooth view following, cinematic camera controls, and ETA/progress display.
- Experimental fast and parkour modes.
- Release hardening: stop walks on world unload, respawn, death, and disconnect; restore camera preferences on logout; clear hunting and inventory state when cancelled.
- Reject non-finite camera configuration values and parse backend settings independently of the system language.
- Fall back to the built-in pathfinder when an installed Baritone build does not expose its API.
- Restrict advertised Minecraft compatibility to 1.21.1, include the MIT license, and build reproducible jars.

Treat this as an alpha candidate until the release checklist and any failing stability checks are resolved.
