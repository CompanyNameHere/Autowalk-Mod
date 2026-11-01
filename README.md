# Autowalk

Pick a destination and let your player walk there, with saved places, automatic food and boat handling, and an optional cinematic camera.

**Release candidate:** 0.1.0, Minecraft **1.21.1**, **NeoForge 21.1.233 or newer within 21.1**, Java **21**. Install on the client. The server does not need Autowalk. Fabric, Forge, and other Minecraft versions are not supported by this build.

## Install

1. Install NeoForge for Minecraft 1.21.1.
2. Put `autowalk-0.1.0.jar` in your instance's `mods` folder.
3. For the recommended pathfinder, install the **NeoForge Baritone 1.11.3 api** jar (`baritone-api-neoforge-1.11.3.jar`) from its [official release](https://github.com/cabaletta/baritone/releases/tag/v1.11.3). The standalone obfuscated jar does not expose the API Autowalk needs. Baritone is optional; without a compatible API, Autowalk uses its simpler built-in pathfinder.
4. Optionally install **Xaero's World Map 1.47.0** or **JourneyMap 1.21.1-6.0.9** for the map's **Autowalk here** menu. This candidate's optional dependency ranges are pinned to these tested versions; other versions need separate compatibility testing.

Download dependencies separately. They are not bundled in Autowalk's jar.

## Start a walk

- Press **H** to open Places, Travel, Camera, and Advanced settings. The key can be rebound in Minecraft's controls.
- Right-click in either supported map and choose **Autowalk here**.
- Type `/autowalk goto 1000 -30` for X/Z, `/autowalk goto 1000 -30 70` for X/Z with an exact Y of 70, or `/autowalk goto ~100 ~` for a relative destination. The optional Y comes last.
- Stop with `/autowalk stop`, the menu's Stop walking button, a movement key, or a deliberate mouse movement. Movement-key cancellation can be disabled in settings; a separate Stop Autowalk key can also be bound.

## Features

| Feature | Behavior |
| --- | --- |
| Saved places | Save, rename, delete, and walk to named coordinates. Places record their dimension and reject walks from another dimension. |
| Food | Eats carried food, restores the hotbar, and budgets sprinting for the journey. May use a golden apple in an emergency. |
| Boats | Places, boards, rows, and recovers a carried boat for long crossings. A water destination can end with you seated in the boat. |
| Survival | Avoids monsters, fights nearby melee threats, equips armor, and uses a carried shield. These reduce risk; they do not make travel safe from every encounter. |
| Beds | Optionally places a carried bed, sleeps, and collects it. Off by default because sleeping changes your respawn point. |
| Hunting | Optionally hunts nearby food animals when supplies are low. Off by default. |
| Fast mode | Sprint-jumps where the route permits. Off by default. |
| Parkour | Optional gap and obstacle jumping. Experimental; off by default. |
| Camera | Smooth view following, cinematic shots, shot weights and duration, and animal cutaways. |
| HUD | Distance, progress, ETA, and travel activity. ETA is an estimate. |

## Commands

All commands start with `/autowalk`. Most on/off commands also toggle when called without an argument.

| Command | Purpose |
| --- | --- |
| `gui`, `status`, `config`, `stop` | Open settings, inspect the walk/settings, or stop |
| `home set <name>`, `home go <name>`, `home list` | Save this spot, walk to it, list places |
| `home rename <from> <to>`, `home remove <name>`, `home clear` | Manage places |
| `autoeat on/off`, `autoeat at <0-19>` | Food handling and hunger threshold |
| `autoboat on/off`, `autoboat min <5-1000>` | Boat handling and minimum crossing length |
| `autobed`, `autoarmor`, `fightback`, `avoid`, `shield`, `hunt` + `on/off` | Survival controls |
| `fast`, `parkour`, `savefood` + `on/off` | Travel mode and food budget |
| `follow on/off`, `lookahead <1-40>` | View following |
| `cinematic on/off`, `cinematic target player/nearby` | Cinematic mode and subjects |
| `cinematic cut [shot]`, `shots`, `shots reset`, `shotlength <0.5-4>` | Shot control; use tab completion for shot names and weights |
| `animals`, `animals ignore <type>`, `animals film <type>`, `animals reset` | Animal cutaway preferences |
| `eta`, `route`, `debug`, `keycancel` + `on/off` | HUD, route overlay, diagnostics, and keyboard cancellation |
| `mousecancel <pixels>` | Mouse cancellation threshold; 0 disables it |
| `backend auto/baritone/own` | Choose the pathfinder |
| `setting search/get/set/reset ...` | Advanced Baritone settings when installed |

Settings are saved in `config/autowalk.properties`; places in `config/autowalk-homes.tsv`; Baritone overrides in `config/autowalk-baritone.properties`.

## Limitations

- Start with short routes in a safe world. Unloaded terrain, dangerous drops, monsters, and complex structures can still stop or harm the walker.
- The built-in pathfinder has fewer movement capabilities than Baritone. Parkour remains experimental.
- Places currently share one file across worlds and servers. The dimension is checked, but world/server identity is not: choose distinct names and verify coordinates before walking.
- Autowalk applies a walker profile to Baritone settings for the game session, including disabling its chat commands and ordinary block breaking/placing. Advanced overrides can enable world-changing actions; use them deliberately.
- Multiplayer automation must be permitted by the server. Anticheat compatibility is not guaranteed.
- This candidate has no verified compatibility matrix for large modpacks, shaders, or other map versions.

## Build and verify

Install the compile-time jars listed in [libs/README.md](libs/README.md), then use Java 21:

```sh
./gradlew build
./verify.sh                   # unit and dedicated-server GameTests
./verify.sh client            # full real-client movement catalogue
./gradlew runClientSelfTest -Pautowalk.releasetest=true
./gradlew runClientSelfTest -Pautowalk.maps=true
./gradlew runClientSelfTest -Pautowalk.featuretest=true
./gradlew runClientSelfTest -Pautowalk.parkourtest=true -Pautowalk.parkour.attempts=3
./gradlew runClientSelfTest -Pautowalk.noBaritone=true -Pautowalk.backend=own
```

Client runs open Minecraft and create disposable test worlds. `./play.sh` opens the persistent manual play world; see [PLAY.md](PLAY.md). Results and traces are under `build/verify`, logs under `build/logs`. The jar in `build/libs` excludes the GameTest source set and third-party dependencies.

## License and credits

Autowalk is released under the [MIT license](LICENSE). Baritone is a separate LGPL-3.0 project by its contributors. Xaero's World Map and JourneyMap are separate optional mods by their respective authors; their licenses do not change Autowalk's license.
