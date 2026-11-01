# Trying it yourself

```
./play.sh
```
First launch builds, creates the world `autowalk-play` (peaceful survival, cheats on, seed 20261016 — a frozen-ocean spawn
with icebergs, water crossings and hills; the same terrain the tests walk), and prints a cheat-sheet in chat. Later launches reopen it.

## Commands (all `/autowalk ...`, tab-complete everything)
| Command | What it does |
|---|---|
| `goto ~500 ~` / `goto 1000 -30` / `goto 1000 70 -30` | walk to x z (`~` = relative to you; a third number is an exact y) |
| `stop` | stop (W/A/S/D/Shift also stop it, so does moving the mouse a lot) |
| `cinematic on|off` | GTA-style camera cuts while walking; `cinematic cut [shot]` forces a cut, `cinematic target nearby` adds cutaways to animals |
| `eta on|off` | the small ETA pill, bottom-right |
| `debug on|off` | narrates plans, replans, progress in grey chat |
| `follow on|off` | the view glides along the route, looking a few steps ahead like a person (on by default). It pulls back against small mouse movements; a big one takes control (see `mousecancel`) |
| `mousecancel <px>` | how much mouse movement hands control back (default 450 px/s, 0 = never) |
| `lookahead <n>` | how far ahead the follow-view looks |
| `backend baritone|own|auto` | who finds the path (Baritone by default) |
| `setting search|get|set|reset <name>` | any of Baritone's ~250 settings, live |

## Good things to try
* `goto ~600 ~` from spawn: ice, water, hills. Swim across and see it keep treading water at the end.
* Walk into a lake and stop the walk: you should keep floating.
* `cinematic on` then a long walk; after arriving, touch any key and the camera should snap back instantly.
* Move the mouse a lot mid-walk: it should hand control back.
* `goto` somewhere in a cave/forest to see how it handles awkward terrain.

## Tell me
Anything that feels wrong: too slow/fast, camera shots you dislike (name the shot), jerky turns, wrong ETA, anywhere it got stuck
(roughly where, and whether `debug on` said anything). Logs: `run/play/logs/latest.log`.


## Homes and the GUI
Press **H** (or `/autowalk gui`) for the homes screen. Save where you stand, double-click a home to walk there.
Commands: `/autowalk home set <name> [x z [y]]`, `home go <name>`, `home list`, `home rename <a> <b>`, `home remove <name>`, `status`, `config`.

## Installing it in your own game (NeoForge 1.21.1)
Put two jars in the instance's `mods` folder:
* `autowalk-<version>.jar` (this mod: `./gradlew build` -> `build/libs/`)
* **`baritone-api-neoforge-1.11.3.jar`** from https://github.com/cabaletta/baritone/releases/tag/v1.11.3 (optional but recommended: it does the path-finding).
  Take the **api** jar: it is the full Baritone, made for mods that use it. The `standalone` jar hides Baritone from other mods, so Autowalk falls back
  to its own simpler pathfinder and says "Wrong Baritone jar (standalone)". The `unoptimized` jar also works but is meant for bug reports.
Without Baritone Autowalk still walks, with its built-in pathfinder. The Advanced tab (key H) shows whether Baritone was found.
