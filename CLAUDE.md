# Autowalk (NeoForge 1.21.1)

Goal: pick a destination (Xaero's World Map, or chat) and the player autowalks there, intelligently.

## Backends (decided: Baritone is the default)
- **Baritone 1.11.3** (LGPL-3.0, official release, NeoForge 1.21.1) does the path-finding/walking whenever it is installed (`AutowalkConfig.backend = AUTO`).
  It is configured as a *walker*: no breaking/placing/inventory/buckets/parkour, `freeLook` (camera untouched), its '#' chat control off, cactus/bushes/magma/etc. in `blocksToAvoid`.
  Code: `backend/BaritoneSession` (+ `BaritoneLoader` isolates every Baritone class reference; `BaritoneSettingsCommand`).
- Our own planner (`core/`, `backend/OwnSession`) stays as the fallback when Baritone is absent, and as a benchmark: `BACKEND=own ./verify.sh client`.
- Same harness for both: 26/26 on the real client with either. Baritone is similar or faster (marathon 4396 vs ~5200-5700 ticks, cave 412 vs 461, fails no-path scenarios sooner).
- Jars live in `libs/` (gitignored, see `libs/README.md`).
- **Players install `baritone-api-neoforge-1.11.3.jar`** (answered 2026-10-22). It is the FULL Baritone (not compile-only) with everything outside `baritone.api` ProGuard-obfuscated;
  Baritone's SETUP.md: "if another one of your mods has a Baritone integration, you want the api jar"; it is also the most downloaded NeoForge 1.11.3 asset (api 2265, standalone 1216, unoptimized 552).
  `standalone` obfuscates `baritone.api` too (no `BaritoneAPI` class): `BaritoneLoader.available()` checks the API class, not just the mod id, so the mod falls back to its own planner and
  says "Wrong Baritone jar (standalone): install baritone-api-neoforge-1.11.3.jar" (notice + Advanced tab + log). Without that check the first Baritone call threw NoClassDefFoundError.
  `unoptimized` also works (readable stack traces) but is not meant for players. Dev runs stage the **api** jar by default: `-Pautowalk.baritoneJar=api|unoptimized|standalone|none` (`BARITONE_JAR=` in verify.sh).
  Not bundled (jar-in-jar would be legal under LGPL-3.0 with notices + source offer, but it forces Baritone on every player, clashes with a Baritone they install themselves, and the mod works without it).
- What the api jar's obfuscation broke, and the fixes: (1) `BaritoneSession` reflection on LookBehavior's private `target`/`rotation` (both are named `a` there): now found by TYPE (the instance
  field whose type holds a `Rotation` field), logged as "Baritone look target: baritone.f.a". (2) `BaritoneWaterFallMixin` targets readable names: a second mixin `BaritoneApiWaterFallMixin` targets the
  api jar's names (`MovementDescend` = `baritone.dd`, 1.11.3 only; the rule itself is in `compat/BaritoneWaterFall`, logged once as "Baritone water-fall rule active (api|named jar)").
  It REDIRECTS the call in `cost` instead of injecting at the fall method's RETURN: ProGuard reuses the `below` argument's local slot for an int, the callback's reload of the arguments failed
  verification and Baritone's path thread died with a VerifyError (CALC_STARTED, nothing ever moved, 0/27). Lesson: inject into obfuscated code only where no locals are read.
  `compat/CompatMixinPlugin` applies that mixin only when Baritone is 1.11.3 with `baritone/api/BaritoneAPI.class` and `baritone/dd.class` in its jar (in the standalone jar `baritone.dd`
  is an unrelated interface: InvalidMixinException in the log).
- Evidence (dev client, only that Baritone jar in mods): api 27/27 (marathon 4676 ticks); unoptimized as before; standalone 2/2 on the built-in planner, no exception.
  Feature scenario `waterfall_cliff` (13-block cliff over a 3-deep pool, stairs round the side; `AUTOWALK_ONLY=waterfall_cliff ./gradlew runClientSelfTest -Pautowalk.featuretest=true`):
  rule on = arrived with longest fall 2.7 on both api and unoptimized jars; `-Pautowalk.waterfall=false` = 12-block fall, red, on both. NOT yet run: a true production
  client (Prism instance "Autowalk prodtest" holds the built jar + api jar, `-Dautowalk.joincmd` walks on join; blocked on the Microsoft sign-in in Prism).
- `/autowalk setting search|get|set|reset <name> [value]` exposes all 249 Baritone settings live (tab-complete); `/autowalk backend [auto|baritone|own]`; `/autowalk lookahead <n>`; `/autowalk follow on|off`; `/autowalk debug`.
- Follow camera (optional, off by default): looks `lookAheadNodes` (default 8) path steps ahead, read from Baritone's current path (own planner: its heading).

## Verification loop — run what matches the change
Fast layers (`./verify.sh`, ~30 s) after any change. Slow real-client runs only when walking logic, backends or build wiring changed; for an isolated
feature use `AUTOWALK_ONLY=name1,name2 ./verify.sh client` (about a minute) plus a unit test. Don't re-run the full catalogue "just in case".

```
./verify.sh            # unit + gametest, ~30s, headless   <- default inner loop
./verify.sh unit       # ~3s
./verify.sh gametest   # ~15s
./verify.sh client     # ~90s, opens a real MC window, needs a display
./verify.sh all
```
Exit code != 0 on any failure. Per-layer results: `build/verify/<layer>.jsonl`; per-tick position traces:
`build/verify/traces/<layer>-<scenario>.csv` (read these to see *where* a walk went wrong); raw logs: `build/logs/<layer>.log`.

| Layer | What runs | Fidelity |
|---|---|---|
| unit (`src/test`) | `Navigator` vs `KinematicSim` on a `GridWorld` | approximate physics, no MC |
| gametest (`src/gametest/.../gametest`) | real ServerPlayer, vanilla physics, NeoForge GameTest server | real physics, server-driven |
| client (`src/gametest/.../clienttest`) | real `LocalPlayer`, real `MovementInputUpdateEvent` path, integrated server, flat survival world | the real thing |

All three run the **same scenarios** (`core/Scenarios.java`) and the **same `Navigator`**. Add a scenario there and every layer
picks it up. Layers should agree within a few ticks; if they diverge, the sim or an adapter is wrong.

## Layout
- `core/` — Minecraft-free: `Pathfinder` (A*), `Navigator` (follow / stuck / lazy extension / dead-end memory), `Scenario(s)`, `Marathon`,
  `GridWorld`, `KinematicSim`, and world-view decorators: `BoundedView` (arena edge = wall), `LoadRadiusView` (simulated chunk loading),
  `MemoryView` (remembers everything ever seen).
- `mc/` — adapters: `McWorldView` (Level -> `Cell`), `McBlocks`.
- `client/AutowalkClient` — the actual feature: `/autowalk goto x y z`, `/autowalk stop`, injects controls via `MovementInputUpdateEvent`; any manual movement key cancels.
- `verify/VerifyReport` — result/trace writers (main source set; tiny).
- `src/gametest` is a second source set of the same mod: test-only code, not in the shipped jar.
- `tools/make_arena_nbt.py` regenerates the empty GameTest arena structures; **add a size there when a scenario uses a new arena size** (template name `arena_WxHxD`).

## Cinematic camera (GTA San Andreas style)
`/autowalk cinematic [on|off]` (or `-Dautowalk.cinematic=true`): while a walk runs, the camera hard-cuts between shots, slowly (8-14 s planted, 6-12 s others).
**The look (user's choice, ~2/3 of the screen time; composition-driven, see below):** patient static cameras planted FAR from the walker (15-50 blocks, long lens) and *locked on* with a handheld-style sway:
`FIXED_AHEAD / SIDE / HIGH / LOW / BEHIND`, `FIXED_VISTA` (far, high, wide), and `FIXED_NEAR_MOB` (camera a few blocks behind a friendly creature so it fills the foreground while the walker crosses behind it).
Placement snaps the camera to the terrain surface; the director first picks planted vs following by weight, then searches up to ~150 spots inside that family (dense forest rejects ~85% of sightlines, so
searching one shot at a time starved the planted look). Shots hold 16-28 s, end when the walker gets <6 blocks from the lens or >64 away, and tolerate a walker passing behind trees for ~2 s.
**Intimate tracking shots:** `OVER_SHOULDER` (just behind a shoulder, level view down the route, walker in the lower corner) and `LEG_TRACK` (low, beside the legs,
rigid to the player with NO sway/lag, aimed so the legs sit in the left or right third of the frame). Chase/side/front/orbit/head-cam/long-lens are rare extras. NO overhead/top-down shots (user dislikes them): the director rejects any non-close shot that looks more than 38 deg down at the walker.
`/autowalk cinematic cut [shot]` forces a shot (a forced shot gets 8 tries, both sides); `/autowalk cinematic target player|nearby` adds cutaways to nearby non-hostile creatures.
After the walk it lingers on an orbit for 4 s, then hands the view back.
- `cinematic/ShotDirector` (MC-free, unit-tested in `CinematicDirectorTest`): weighted random, never the same shot twice in a row, validated against terrain,
  cuts early when blocked or cramped (close shots are judged against their own intended distance). Springs are slowed by `PACE`; sway = layered slow sines on yaw/pitch/roll.
- `client/CinematicCamera` + `mixin/CameraMixin`: the pose overwrites the finished camera (incl. roll). The player STAYS the camera entity: swapping it
  (spectator style) makes vanilla ignore the player's input - Baritone then plans forever and nothing moves. Third-person camera type so the model draws.
  Also: FOV per shot, no hand, HUD hidden except chat, toasts cleared, Baritone path/goal overlays hidden.
- Tuning loop (works for an AI too): `CINEMATIC=true TICKRATE=20 DISTANCE=150 ROUTES=1 ./verify.sh world` saves a screenshot 1.5 s after every cut to
  `build/verify/screenshots/cin_*.png` + per-shot stats (hidden %, out of frame %, distance). Add `SHOTS=LEG_TRACK,OVER_SHOULDER` to force specific shots in turn,
  `TARGET=nearby` for creature cutaways. Downscale with `sips -Z 760` and look at them. Only the snowy/ice spawn biome has been filmed so far.

## Taking over / handing back (user-facing behaviour)
- **During a walk:** a movement key or shift cancels it; so does moving the mouse more than `mouseCancelPx` (default 450 px of cursor travel within one second; small bumps never add up to it;
  `/autowalk mousecancel <px>`, 0 = off; test runs set it to 0). Logic is `core/MouseCancel` (unit-tested).
- **Arriving in water:** the walk ends but the player keeps jumping to stay afloat (`treadWater` in `AutowalkClient`), until the user takes over or they are on land for 2 s.
- **After arriving:** ANY input (keys, jump, mouse buttons, a screen opening, mouse movement) instantly releases everything left over: the closing cinematic orbit, the "Arrived" pill,
  water-treading. Verified by the `pool_goal` client scenario (ends in 3-deep water; checks it stays afloat for 100 ticks, presses a key, checks the release).

## View follow (first person feel)
On by default (`/autowalk follow on|off`, with chat feedback). The view turns like a PERSON aims (`core/HumanAim`, stepped per rendered frame): a 0.12-0.22 s reaction delay,
then minimum-jerk submovements (bell-shaped speed: slow start, fast middle, soft landing; a 90 deg turn takes ~1.3 s), big moves land a few percent off and are tidied by small
corrective moves, overlapping submovements track a moving target, and even when settled it makes tiny micro-adjustments (never frozen, never shaky). It always starts from where the
view really is, so a mouse nudge is pulled back (the view fights small movements) and only a big move disengages the walk (mousecancel). Target = Baritone's path `lookAheadNodes`
steps ahead. Real client, far_wall_detour: peak turn 420 -> ~150 deg/s (bell-shaped), peak accel 8.8 -> 2.7 deg/tick^2. `core/ViewSpring` (plain critically damped spring) is kept but unused.
The old per-tick `TurnSmoother` is still used for the OWN planner's travel heading, not for the view.

## ETA pill (`client/EtaHud`, `core/Eta`)
Bottom-right "ETA ~4:15 . 612 blocks" with a hairline progress bar; fainter during cinematic, gone a few seconds after arriving; `/autowalk eta on|off`.
Closing speed over the last 60 s (blended with a 3.4 b/s prior until the window fills), planner estimate clamped to 0.6-1.6x and weighted 35%, hidden until the walker has really moved,
rounded coarsely when long (`~12 min`). Measured on a 1500-block walk: median error ~35% (hills/ice/swimming change the pace; unknowable terrain ahead), ~18% in the last 2 minutes;
a 500-block run was 32% median. `ClientWorldTest` writes `traces/world-*.eta.csv` (eta vs reality, speed-only and planner components) so changes can be evaluated offline.

## How it moves (feel)
- **Camera-independent.** `Controls` carries a world-space `heading` + `move/jump/sprint`, never a view yaw. The client adapter converts the
  heading to forward/strafe impulses relative to wherever the player's view currently points, so mouse, third person or a future cinematic
  camera all work. The camera is only touched in *follow* mode (`/autowalk follow on|off`; ON by default since the user wants the view to look ahead along the line like a person; the gametest/world tests also run with it on). The gametest layer sweeps the view +-80 deg the whole time to prove independence; `WOBBLE=true ./verify.sh client` does it on the real client.
- Pure-pursuit steering: aims at the nearest path node (so it lines up with steps), or at the furthest node across a *verified* straight
  corner cut (<=10 nodes, 0.45 slack, only while actually on that segment). Node tracking = nearest in a forward window, never skipping a pending step-up.
- Heading eases (`TurnSmoother`: rate follows error, acceleration-limited). In "careful" spots it turns crisply and lines up (<12 deg) first.
- Sprints on open ground; never near ice/drops/lava; vanilla needs a forward input component, so sprint needs heading within 80 deg of the view.
- Swims along the surface (never dives): water nodes need air above, +cost 3/block; holds jump while in water. Climbs out via ordinary step-ups.
- Ice (`Cell.SLIPPERY`): walkable, +cost, no sprint, avoids edges beside lava/drops (water beside ice is fine - sliding in = swimming).
- Drops <= 3, priced 1/block, and the landing needs a 2-cell platform (falling carries you ~2 blocks onward).
- Planning is asynchronous on the client (`autowalk-planner` thread); tests use a synchronous executor except the client layers.

## Debug mode
`/autowalk debug [on|off]` (or `-Dautowalk.debug=true`; flag lives in `AutowalkConfig.debug`, default off). Narrates in grey chat:
plans (nodes, complete/partial, nodes searched), extensions, dead ends/explores, replans with reasons, failures, plus a status line every ~5 s
(mode, position, node i/n, heading vs view, best approach). Also written to the game log. Navigator history is `Navigator.events()`.

## How long-distance navigation works
1. Plan A* over what is known (live view + `MemoryView`). Goal beyond it -> *partial* path to the known node closest to the goal.
2. Walk it. With <=14 nodes left, re-plan from here (terrain has streamed in) — `Navigator.extend`.
3. Standing 40 ticks at the end of a partial path with no better extension = dead end. Mark a 3x3 block of 8x8 cells tabu and from then on
   only *frontier* nodes (bordering unknown terrain) are eligible partial targets. After 7 dead ends: FAILED "explored N dead ends".
4. `Pos.ANY_Y` goals (Xaero gives x/z only) arrive on horizontal proximity.
5. Safety: only standable on SOLID; drops <=3 (priced 1/block); never stand adjacent to `CONTACT` (berry bush, cactus, magma, cobweb...);
   lava/fire = `HAZARD` (not passable, +cost nearby); water not walkable yet (goes around).

## Scenario catalogue (core/Scenarios.java, Marathon.java)
basic movement (8), long-haul with chunk streaming (far_*; incl. hidden door that needs dead-end memory), hazards (cactus, chasm bridge,
lake, pit), caves (roofed 2x2 tunnels, dead end, stairs; with and without a small view window), `marathon_1000` (rolling hills + wall, lake,
lava, pocket, cactus lattice, mountain tunnel, terraced ridge, decoy wall over 1050 blocks, goal Y unknown).
`AUTOWALK_ONLY=cave,far_flat ./verify.sh gametest` runs a substring-filtered subset (all layers).
Pass = arrived (or cleanly FAILED if `expectNoPath`) AND zero hazard ticks AND zero damage. Damage is real health loss in the gametest and
client layers (survival), and a fall/contact model in the sim.

## Real-world run (`./verify.sh world`, slow, not in `all`)
Normal overworld, seed 20261016, 1000 blocks from spawn per route (`ROUTES=n`, `DISTANCE=`, `SEED=`), any-height goal, survival/peaceful.
East route = a frozen ocean (ice sheets, open water): passes in ~8400 ticks, 0 damage. On failure it writes `traces/world-*.events.csv`
(the Navigator history) and prints a top-down classification map around the player (`MAP around ...`) - that is how the ice/water traps were found.
"Close enough": a dead end within 8 blocks of an unreachable goal (water, cliff top...) counts as ARRIVED.

## Gotchas learned the hard way
- Client runs open a real window: tests write fullscreen + music off into `options.txt`, and `verify.sh` runs `caffeinate -d -i` so the display/system don't sleep (GLFW dies with "Failed to locate a primary monitor" otherwise).
- Hunger: sprinting 1000 blocks starves a survival player; gametests keep the player fed; real survival relies on auto-eat (client only, needs food in the inventory). Peaceful refills hunger by itself, so the feature test runs on easy.
- Position-based checks (extend/stuck/off-path) must treat swimming as supported, not only `onGround`.
- Mock server players are not ticked by anything: GameTest calls `player.doTick()` itself, **and** `doCheckFallDamage` (ServerPlayer leaves fall damage to the packet handler).
- Test arenas sit in an open world; planner views are wrapped in `BoundedView` or paths escape around walls.
- Stairs/ledges need 3-high headroom to jump up (cave stairs carve 3 high).
- Gradle `test` must never be up-to-date (verify.sh deletes the jsonl first) — configured in build.gradle.
- Client self-test needs `pauseOnLostFocus:false` (written by `prepareSelfTest`); it exits via `Runtime.halt` so the exit code carries pass/fail;
  it raises the tick rate (`-Dautowalk.tickRate`, default 100) so the 1000-block walk doesn't take 5 real minutes.
- macOS ARM: `-XX:TieredStopAtLevel=1` on client runs (C2 SIGBUS).
- Mutation-check new scenarios: break the thing it guards and confirm the loop goes red. Done for: MAX_DROP (fall damage, both layers),
  MAX_TABU_ROUNDS=0 (far_hidden_door), CONTACT passable (real berry-bush damage in marathon_1000). Cactus *clearance* alone is not red-checkable (vanilla cactus has a 1/16 inset, so hugging it doesn't hurt); contact scenarios use age-3 sweet berry bushes (cactus pops off stone).

## Auto-eat and auto-boat (both ON by default; Travel tab / `/autowalk autoeat|autoboat`)
- **Auto-eat** (`client/AutoEat`, choice logic `core/FoodChoice`, unit-tested in `AutoTravelTest`): only while a walk runs. Eats when hunger <= `autoEatAt` (default 14/20) or when hurt below 18.
  Picks the food that fills the gap with least waste; never harmful-effect food, chorus fruit, suspicious stew or golden apples. Swaps it into the selected hotbar slot, holds `keyUse` while eating
  (excluded from the "user is active" check), swaps back and restores the selected slot. `/autowalk autoeat [on|off|at <0-19>]`.
- **Auto-boat** (`client/AutoBoat`, geometry `core/WaterCrossing` + steering `core/BoatPilot`): **Baritone has no boat movement** (1.11.3: walk/ascend/descend/fall/parkour/pillar only), so we do it.
  Every 5 ticks of a walk: sample the route (`WalkSession.pointAhead` 1..160), if water starts within 5 blocks measure the run along the route, then march toward the goal past the planned end.
  If >= `autoBoatMin` (default 50) and a boat is carried: stop the session, then SETTLE -> APPROACH (walk to where open 3x3 water is in reach) -> PLACE (aim + `useItem`, the packet carries yaw/pitch) -> BOARD (`interact`)
  -> ROW (A* over the water surface, pure pursuit, `BoatPilot` lets go early because spin coasts ~9x) -> DISMOUNT (shift) -> BREAK (punch at full charge) -> COLLECT (walk to the dropped item) -> a fresh session to the same goal.
  Far shore not loaded yet = row toward the goal and re-measure every second. Without a boat it says so once and swims. `/autowalk autoboat [on|off|min <blocks>]`.
- **Baritone gives up on open sea** ("found no path" at the shore: the far side is not loaded). Then `AutoBoat.maybeStartDirect` looks along the straight line to the goal (water within 12 blocks)
  and rows that way; water running on past everything loaded counts as a sea even if under `autoBoatMin`. While that is being decided (or a meal finishes) the walk is kept alive (`deciding` in `AutowalkClient`).
- Gotchas: `ClientLevel.hasChunk` is always true; test "loaded" with `level.getChunkSource().hasChunk(cx, cz)` (unloaded reads as void_air).
  A server faster than the client (tickRate > 20) heals the boat between punches (breaks only above 40 damage, -1 per server tick): boat tests run at 20 TPS.
- Verify (shared checks in `clienttest/TravelChecks`: ate bread, never the rotten flesh, hotbar restored, rowed, arrived, boat back and none left in the world, no damage):
  - `./gradlew runClientSelfTest -Pautowalk.featuretest=true` (~2 min), two simulated crossings: `lake_from_shore` (80x161 lake, 3 deep) and `sea_from_water` (220-block walled sea, 7 deep,
    starting while swimming, far shore beyond render distance). Screenshots `boat_<name>.png`.
  - `./gradlew runClientWorldTest -Pautowalk.boatroute=true [-Pautowalk.boat.from=x,z]` (~4 min): real overworld, seed 20261016; from (51,1621) (the user's play spot) it finds the nearest
    100-450 block water crossing along 16 directions (currently: 324 blocks of ocean east, start 95,63,1621 -> goal 450,1621). Writes `world.jsonl` + `boat_overworld.png`.

## Roadmap / known gaps
- Planning is async now (client), but reads chunks off-thread without a snapshot; fine in practice (Baritone does it) but unaudited. `plan<=` column = worst search time.
- Ladders/vines, doors, fences/walls (>1 high collision), slabs/stairs, gap jumps, parkour, mobs, bridging/digging, deep diving (swimming is surface-only), night.
- Real overworld terrain (trees, rivers, ravines, cliffs, lava lakes in caves, gravel/sand falling) is not generated by scenarios yet — consider a
  client-layer run on a real generated world with a seed and fixed far coordinates.
- Goal chunk far beyond anything loaded: works via heuristic + extension; Xaero's map explored-region data could seed a coarse route (not started).
- World maps: DONE for Xaero's World Map and JourneyMap (see "World maps" below). VoxelMap: no NeoForge 1.21.1 build exists.
- Smooth turning (yaw snaps), sprinting, jump timing, stuck heuristics are v0.


## Homes, GUI, key
- `core/Homes` (pure, tested in `HomesTest`) stores named places; `client/HomeBook` persists them to `config/autowalk-homes.tsv`.
- Parity rule: **every GUI control has a command twin**, so the dev loop needs no mouse. `/autowalk home [list|set <name> [x z [y]]|go|remove|rename|clear]`,
  `/autowalk gui` (opens the screen), `/autowalk status`, `/autowalk config`, plus the older toggles. Key `H` opens `AutowalkScreen` (rebindable; a second key "Stop Autowalk" is unbound by default).
- `AutowalkScreen` is aimed at non-technical players: vanilla tab bar with **Places** (list, Walk there/Delete, save this spot, go to typed X Z), **Travel** (auto-eat + when, auto-boat + min water,
  arrival time, mouse-stops-walk presets, "you carry N boats and N food"), **Camera** (look ahead + distance, movie camera + subjects), **Advanced** (pathfinder, debug chat). Plain words, a tooltip on every control,
  presets instead of numbers (a value set by command shows as the nearest preset). Footer: Stop walking / Done.
- Settings persist in `config/autowalk.properties` (`AutowalkConfig.load/save`; saved on every change from screen or command). A `-Dautowalk.*` property beats the file; test runs (`autowalk.verifyDir` set) never read or write it.
  The homes test also screenshots each tab: `screen_travel.png`, `screen_camera.png`, `screen_advanced.png`.
- Verify: `./gradlew runClientSelfTest -Pautowalk.homestest=true` (scripted by tick in `ClientSelfTest.homesStep`; writes `build/verify/screenshots/eta_hud.png` and `homes_screen.png`).
- Style: chat via `Msg` (gold [Autowalk] tag), ETA drawn as a vanilla tooltip box with an XP-green strip, screen made of vanilla widgets only.
- New rare shot `FIXED_FAR` (60-110+ blocks, extreme lens, high ground, strict in-sight cut rule); unit-tested in `CinematicDirectorTest`.

## Shot mix (percent of cuts, `ShotType.weight`; sums to 100)
Planted/static ~78%: AHEAD 12, NEAR_MOB 10 (0 without creatures, renormalised), SIDE 10, VISTA 9, TELE 7, LOW 6, BEHIND 6, HIGH 5, AXIS 5, FAR 5, TATAMI (Japanese) 3.
Following ~22%: OVER_SHOULDER 3, LEG_TRACK 3, HEAD_CAM 3, CHASE_LOW 3, SIDE 2.5, CHASE_QUARTER 2, FRONT_LOW 1.5, LONG_LENS 1.5, ORBIT 1, CHASE_HIGH 1, FRONT_HIGH 0.5.
HEAD_CAM (first person) draws a clean frame: player model, crosshair, chat and ETA are all hidden (`CinematicCamera.firstPerson()`).

## Later additions (menu pass)
- **Menu:** Travel/Camera/Advanced tabs are scrolling lists (any GUI scale). Advanced has `Shot mix...` (`ShotMixScreen`: per-shot weights + per-terrain view) and `Animals to film...` (`AnimalsScreen`, `AutowalkConfig.ignoredMobs`, bats/fish off by default). Twins: `/autowalk shots`, `shotlength`, `animals`, `keycancel`, `autobed`.
- **Chat stays quiet:** walk status goes to the corner readout (`EtaHud`: ETA floats up -> "Arrived" rises in, `AutowalkClient.endNote`); heads-ups ("no boat", "no food") are `AutowalkClient.notice` (small strip above the hotbar). Chat only for commands and `/autowalk debug`.
- **Cinematic:** shot odds scale per biome (`ShotType.factor`, `BiomeKind`; leg shot plains only; planted share fixed ~78%); underwater camera only when the walker is fully submerged and ~0.5% of cuts; per-shot durations (`durationFactor`) times `shotLength`; the still "tatami" shot must be crossed by the walker; animals only by day; closing orbit is held until input; player always drawn (`EntityRendererMixin`), selection box and water tint hidden.
- **Auto-bed** (`client/AutoBed`, off by default): at night with a bed in the pack: place, sleep, break, collect, resume. Test: `AUTOWALK_ONLY=bed_night ./gradlew runClientSelfTest -Pautowalk.featuretest=true`.
- Baritone setting changes persist in `config/autowalk-baritone.properties` (`BaritoneOverrides`); `reset` returns to the walker profile.
- **Sun shot** (`FIXED_SUN`, weight 0, never in the normal mix or the Shot mix screen): at sunrise (t 23000-1200) and sunset (11000-13000) a locked-off low camera looking toward the sun, walker crossing in front; at most one per dawn/dusk (`Subject.sunEvent`, `ShotDirector.sunDone`). Unit-tested; not yet filmed in a real world.

## Survival layer (monsters, gear, long trips) — measured, not guessed
Goal: walk far through the real overworld (night, mobs, ocean) without dying. What exists, and the evidence behind each choice:
- **Avoid monsters** (`AutowalkConfig.avoidMonsters`, default on): Baritone's own mob avoidance (`avoidance`=true, coefficient 5, radius 14), set per session in `BaritoneSession`.
  A/B on a 26-hunter gauntlet (flat night world, no armor, `mobs_gauntlet`): ON = always arrives (9-16 damage); OFF = dies every time. Coefficient 12/radius 20 or more makes Baritone
  give up ("no path") when monsters crowd the route, so keep it moderate. My own reactive layers (EvadeGoal flee, straight-away reflex, forced replans) were all measured: none beat plain avoidance, some were worse (dithering near
  monsters is lethal). They were deleted; don't re-add them without an A/B (`AUTOWALK_ONLY=mobs_ ./gradlew runClientSelfTest -Pautowalk.featuretest=true`; scenarios `mobs_*` in `ClientSelfTest`, noisy: repeat 3x).
- **Auto-armor** (`client/AutoArmor`, default on): wears the best armor in the pack. **Fight back** (`client/AutoFight`, default on): stops and hits melee monsters within reach (best sword/axe). It NEVER fights creepers or shooters, never
  stands still with a shooter within 24 blocks or a creeper within 8 (both killed long walks), and runs straight from a creeper that is within 5 blocks or fusing. **Emergency heal** (`AutoEat`): golden apple at <= 5 hearts; no ordinary meal while being hit.
- **Auto-bed** (`client/AutoBed`, off by default): see above. Lessons: only the HEAD half of a bed drops the item (break that); never start with a hostile within 10 blocks; abort and pack up if hurt or monsters come within 7.
- **Auto-boat fixes found in the wild:** the server only accepts hits within 3.0 blocks (walk to < `entityInteractionRange()`-0.35 first); a bare fist never breaks a boat on a fast server (heals 1/tick), so the best sword is taken out for it (60 damage > 40).
  Ice floes count as LAND for rowing (a boat in water cannot climb onto ice; treating them as water made boats sit still for 1500 ticks).
- **Baritone "no path" escalation** (`BaritoneSession`): retry 4x (first without mob avoidance) -> if swimming, hand-swim toward the goal and re-ask every ~1 s (Baritone cannot plan from open deep water) -> dig/build mode (`allowBreak/Place/Inventory/autoTool`, needs a pickaxe + cobblestone, auto-restored) -> FAILED.
- **Wild test harness** (`ClientWorldTest`, `-Pautowalk.wild=true`): real overworld seed 20261016, normal difficulty, natural spawns, kit = iron armor+sword, 256 food, 16 golden apples, 6 boats, bed, pickaxe+cobblestone. `-Pautowalk.wild.night=true` holds midnight, `-Pautowalk.wild.cycle=true`
  lets days pass (auto-bed on), `-Pautowalk.route=1` (0 east, 1 south, 2 west, 3 north), `-Pautowalk.distance=`, `-Pautowalk.tickRate=100` for a fast server, `-Pautowalk.timeout=`. Run under `caffeinate -u -t 2; caffeinate -d -i ./gradlew runClientWorldTest ...` (a sleeping display = "Failed to locate a primary monitor").
  Pass = arrived and alive (damage is reported, not failed).
- **Results:** 1500 blocks south at constant midnight: arrives (71 damage, lowest health 5). **10,000 blocks south with day/night cycle: ARRIVED** (50,718 ticks at 100 TPS, alive, 6/6 boats kept, 16 golden apples used, 146 total damage, slept every night).
  Deaths seen on the way (each fixed): trident drowned while swimming (now: boats for water >= 20 blocks in the test, emergency apples), creeper blast while standing to fight, skeleton nest while standing to fight, bed trip started with monsters adjacent.
  NOT achieved: zero damage in the wild. Arrows/tridents/creepers still land; survival comes from armor, regeneration (keep hunger >= 18: test sets eat-at 17) and the emergency apples.

## Night-walk test + what it showed (`tools/nightwalk.sh`, skill `.claude/skills/nightwalk`)
`tools/nightwalk.sh <tag> <seed...>`: real random world, constant midnight, natural spawns, driest of the 4 compass routes, iron kit, NO golden apples, 5 minutes wanted with ZERO damage.
Ends early so iteration is fast: 30 s after the first damage (`DAMAGED`, with a per-hit attacker/distance/monster list in `build/nightwalk/<tag>/<seed>.damage`), `STUCK` after 30 s standing still, or death. Harness details: starts on real ground (not on a bamboo stalk/tree: that fall counted as damage),
`-Pautowalk.wild.start=x,z[,top]` reproduces a spot, `EXTRA="-P..."` passes extra gradle args.
Results (seeds 101/202/303/404): in DAYLIGHT the 5-minute walk is damage-free (seed 404: 1243 blocks, 0 damage). In the dark every seed is damaged, typically within 4 minutes and usually within seconds: skeleton arrows from 5-17 blocks, creeper blasts from 2-6 blocks,
zombie hits when the walker is slowed (water, hills). Avoidance strength, staged fallbacks, fight-back on/off: no reliable difference between runs (monsters are random; repeat before believing anything).
A raised shield would block arrows, melee and explosions, but it slows walking to **21%** of normal (measured, `shield_speed` scenario in `ClientSelfTest`), so it cannot be held while walking.
Boats are now broken from right next to the boat (the drop lands in pickup range); dig-out mode is off unless `-Dautowalk.digout=true`; bamboo is in Baritone's avoid list (a bamboo "stuck" could not be reproduced once the harness bug above was fixed).

## Sandboxes, real speed, and strategies tried (night walk follow-up)
- **Never run behaviour tests on a fast server:** at 40+ ticks/s monsters act relatively faster than the walker (the client cannot keep pace); skeleton sandbox hits went 10 -> 135 at 40 TPS. Real speed = 20. `tools/nightwalk.sh` defaults to 20 now; earlier night numbers measured at 40/100 TPS were pessimistic.
- **Sandboxes** (`ClientSelfTest`, flat night world, no armor, 24 trials each): `tools/skelsandbox.sh <tag>` (1-4 skeletons) and `tools/creepsandbox.sh <tag>` (1-4 hunting creepers). Findings: arrows hit a walking player only 2-3% of the time (3/99 vs 2/70 with the sideways `ArrowDodge`, no real difference -> dodge is off by default, `AUTOWALK_DODGE=1`);
  creepers hit a walker that just keeps going 0/24 times, but 4/24 with a run-away reflex -> reflex removed. A walker is only hurt when it is slowed or boxed in (water, hills, groups).
- **Strategies from player guides, tried** (night harness, same 4 seeds, first-damage time in ticks): baseline 174/351 died/258/232; Speed II 1567/289 died/1345/251; invisibility without armor (mobs notice you from ~2.5 blocks; armor brings the range back) ~3700/none in 2374/7 dmg at 3313/1984 and two clean 6000-tick passes in a later run. Shield: blocks arrows, melee and explosions but holding it forces sneak speed (measured 21%), 5-tick delay -> not for walking.
  Invisibility is a rare potion, so it is only supported passively: `AutoFight` never attacks while invisible. Not tried: camping/sheltering through the night, sprint-jumping.
- **Surface preference:** `BaritoneSession.undergroundPenalty` makes Baritone's search treat positions >4 blocks below the ground height as farther from the goal (caves/mineshafts are dark, slow and full of cobwebs that Baritone refuses: one run failed "no path" in a cobweb tunnel). 0% of ticks underground in all runs with it; no run without it went underground either, so not proven. `AUTOWALK_SURFACE=0` switches it off.

## Fast mode: sprint-jumping (`AutowalkConfig.fast`, off by default; Travel tab "Fast mode", `/autowalk fast [on|off]`, `-Dautowalk.fast=true`, `FAST=true ./verify.sh client`)
Baritone 1.11.3 has no sprint-jump setting, so `client/SprintJumper` holds jump on top of the backend whenever `core/SprintJump` (MC-free, `SprintJumpTest`) says:
already sprinting (>= 0.25 b/tick of REAL displacement: `getDeltaMovement()` is friction-cut to 0.15 at input time and `xo == x` there), velocity within 20 deg of the run, walker within 0.3 of the run's centre line,
and the jump's ARC, simulated tick by tick (vanilla jump/gravity/drag, measured horizontal burst) against the route's heights (`pointAhead` 1..14), clears every step edge (0.45 body reach), lands on the middle of a step (not its lip)
and leaves 1.5 blocks of same-level straight route after the landing (4.5 on ice). So it sprint-jumps up a 1-block step (taking off 1.3-3 blocks before the edge) and down one, never +-2.
Every flown-over step: solid OR ice underfoot, 3 air above, NO `CONTACT`/`HAZARD` in the 3x3x3 around it (5x5 on ice). Why: Baritone's own step-up jump lets go of sprint (0.28 -> 0.16 b/tick), and ice was never jumped although ice sprint-jumping is
9.2 b/s vs 7.1 on stone (measured, 5.5 blocks per hop). `AUTOWALK_JUMPLOG=1` prints every tick (ground, real speed, keys, floor) and the rule that refused a jump (`SprintJump.whyNot`).
While airborne from its own jump it steers along the run itself (`WalkSession.steer`: Baritone's free-look target via `ILookBehavior.updateTarget`, so movement and the jump boost turn without the camera) and keeps sprint on,
because Baritone lets go of every key while the feet are above the block it expects (~6 ticks per jump) or steers back to a block it flew past; without that, jumping was SLOWER than sprinting (far_flat 586 vs 520).
Measured on the real client (Baritone, ticks, baseline -> fast): far_* 9-20% faster (far_flat 520 -> 414), marathon_1000 4394 -> ~3810 (-13%) -> 3616 with the arc model (-18%), short arenas 2-16% faster.
Real world seed 147322246 east 400 blocks (ice + hills): 2006 -> 1886 ticks, 24 -> 55 jumps (3 up steps). Still refused most often: "slow"/"angle"/"offset" (Baritone's zigzag diagonals and the ticks after its turns). Uses more food (a jump costs 0.2 exhaustion).
Lesson: a jump taken 0.4 off centre landed in the berry bush beside the route (marathon, 10 damage); that is what the centre-line and 3x3x3 contact rules are for. `ClientSelfTest` now prints `[autowalk-damage]` (tick, position, damage source) per hit.

## World maps ("Autowalk here")
- **Xaero's World Map** (no API): `mixin/compat/XaeroGuiMapMixin` (own config `autowalk.compat.mixins.json`, `required: false`, `@Pseudo`) appends `compat/XaeroWalkOption`
  to `GuiMap.getRightClickOptions()`; the block is Xaero's own `rightClickX/Z` (+ `rightClickDim`).
- **JourneyMap** (official API v2): `compat/JourneyMapCompat` (`@journeymap.api.v2.common.JourneyMapPlugin`, the client one is deprecated) adds the item to
  `FULLSCREEN_POPUP_MENU_EVENT` (clicked block) and `WAYPOINT_POPUP_MENU_EVENT` (the waypoint). Its version string is "1.21.1-6.0.9": the optional
  dependency range must be `[1.21.1-6.0,)` (a plain `[6.0,)` refuses to start the game).
- Both go through `client/MapWalk.walkTo` (x/z, any height; another dimension is refused with a notice; closes the map).
- Verify: `./gradlew runClientSelfTest -Pautowalk.maps=true` (~1 min): opens each map with its own key, right-clicks the middle, checks our item was offered
  (`MapWalk.offered`), runs it (`MapWalk.lastOffered`) and checks the walk goal. Screenshots `map_xaero_menu.png`, `map_journeymap_menu.png`. JourneyMap shows an
  "About" splash the first time: the test closes it and opens the map again.

## HUD (walk readout, `client/EtaHud`)
Two short right-aligned lines in the bottom-right corner, beside the hotbar: top = what is going on ("ETA 4:15"; "Finding the way" until moving, "Walking" until the pace
is known; "Rowing" / "Eating" / "Sleeping" / "Fighting" in soft yellow while busy), bottom = distance (grey), then an XP-green hairline that fills with progress.
Moves up above the status bars only if the corner is too narrow; while the movie camera films: 80% opacity on a faint dark backing (light grey text vanished over sunlit grass). Baritone's in-world route line and red goal pillar are OFF
by default (`AutowalkConfig.showRoute`, Camera tab "Show route line", `/autowalk route on|off`; always hidden while filming; synced in `AutowalkClient.clientTick`).
Screenshots from the homes test: `eta_hud_start.png`, `eta_hud.png`, `eta_hud_s4.png`.

## Follow view, vertically (`core/LookPitch`)
The view pitch aims half a block above the look-ahead route node: ~8 deg down on the level (as before), up the stairs going up, down going down (clamped -35..45, level
pitch when the node is < 2.5 blocks away). Smoothed by the same `HumanAim` as the yaw.

## Boat trip ending at a goal on the water (fixed)
5000-block runs east of seed 147322246 end in open sea (5016,0). The boat reached the goal and stayed seated ("the goal is on the water"), but nothing ended the walk:
a fresh Baritone session started from inside the boat, could not plan, retried forever (40,000+ ticks frozen; in fast mode it rowed 300 blocks away).
Now `AutoBoat.takeArrivedOnWater()` -> `AutowalkClient.arrivedOnWater()` swaps in a `backend/FinishedSession` (state ARRIVED, keeps goal/history) so the normal
arrival handling runs. Repro (~1 min): `-Pautowalk.wild.start=4691,-1 -Pautowalk.distance=325` on that seed -> ARRIVED in ~1000 ticks.

## Performance measuring
`core/PerfMeter` times our own client code per section (tick, input, frame, hud; inside them boat, eat, fight, session, jump): the world test prints `[autowalk-perf]` every 6000 ticks and at the end (mean and worst
microseconds, mean FPS). `-Pautowalk.jfr=/abs/path.jfr` records a JFR CPU profile of a world-test run (`jfr print --events jdk.ExecutionSample`).

## Test harness fix (gametest hang)
The GameTest framework forces an arena's chunks when it places it and only starts that test once they are loaded. Our harness used to un-force any chunk it had
forced when a test ended, including ones the framework had forced for a neighbouring, not yet started big arena: 1 full run in 3 hung with marathon/cave tests
never starting. `AutowalkGameTests.forceChunk` now leaves chunks it did not force first alone (5/5 runs clean, ~34 s).

### What the profile says (1500-block fast day walk, JFR, 20 TPS)
- 80% of all CPU samples are the integrated server generating terrain (`Worker-Main`); a multiplayer client does not pay that. Our code: under 1% of samples.
- Baritone: ~4% in `Avoidance.applySpherical` via `Favoring.<init>`, ON THE CLIENT THREAD, every time a path segment starts (a third of the client thread's
  samples). Cause: Baritone 1.11.3 avoids every `Mob` (cows, squid, fish...), a 14-block sphere each. A mixin passing only monsters (`Enemy`) was tried and REMOVED:
  mobs_zombies died 3/7 (no distance cut) and 3/4 (96-block cut) vs 1/8 with Baritone's default. Not significant, but not worth the risk; re-test before retrying.
- Baritone chunk caching (~3%) is kept: it lets a walk home plan across terrain seen before, beyond render distance.
- Our own code, before -> after (mean per call): sprint-jump 51 -> 11 us (cheap geometry first, cactus/lava scan only when a jump is otherwise on, one McWorldView
  per level), movement input 41 -> 10 us, HUD 105 -> 79 us per frame (one `drawManaged` batch; text formatted once per tick, not per frame), client tick 61 -> 54 us,
  auto-boat 17.6 -> 12 us (looks for water in the first 6 blocks before collecting 160 route points; worst spike 14 -> 8 ms).

## Fight back against whatever hits you (neutral animals)
A 5000-block day walk died to a polar bear guarding its cub while swimming: `AutoFight` only fought monsters (`Enemy`). The client cannot see a neutral
mob's anger, only the hit: `AutoFight.attacker()` takes `getLastDamageSource()` (about 2 s) and fights that entity too, except iron golems, wardens,
creepers and shooters. `AUTOWALK_FIGHT_ATTACKERS=0` switches it off. Sandbox `mobs_bears` (2 angry polar bears 3 blocks ahead + 1 further on, iron sword):
the bears rarely attack in a flat sandbox even with anger set, so it did NOT prove the change (on: 0 damage in 6 runs; off: 6 damage once in 6). Kept
because the rule is narrow and no run showed harm; the real evidence would be the frozen-ocean stretch of the 5000-block route.

## Surviving a 5000-block walk at midnight (light kit: iron sword, shield, 5 bread, 1 boat, NO armor) - ACHIEVED
`build/litekit/long.sh <tag>` (CFGS="normal_night normal_night_noshield ..."): seed 147322246 east 5000, constant midnight, 20 TPS, JFR + `[autowalk-perf]`.
First success: WITH shield ARRIVED 27,132 ticks, 3 damage; WITHOUT shield ARRIVED 27,603 ticks, 39 damage (end hp 5). Before: died at 545-2818 blocks.
RELIABILITY: final code 6/6 ARRIVED (night16-18: 3 with shield, 3 without; 15-39 damage each), plus the coast check run. Earlier code: 4/8,
then 2/6. Each step below came from a death in those batches (`build/litekit/night*/` logs: DAMAGE lines name the attacker and everything within 24).
Food math: healing costs ~1.5 hunger per health point, so the light kit (5 bread) heals ~40 points: hunting + rotten flesh are what pay for the rest.
What made the difference (each found from a death in these runs):
- **Food budget** (`core/FoodBudget`, `AutowalkConfig.saveFood`, `/autowalk savefood`, Travel "Save food"): sprinting costs ~1 hunger per 40 blocks, walking 0.
  Sprint only if the food carried pays for the rest of the way with a 12-point healing reserve, or a monster is within 12 blocks. Before: out of bread at
  ~2500 blocks, hunger 6, no healing, killed by arrows. Switches Baritone's `allowSprint` live (restored when the walk stops).
- **Rotten flesh / raw chicken as last resort** (`FoodChoice.LAST_RESORT_LEVEL` = 6, `Food.lastResort`): only with nothing else and hunger <= 6.
- **Food drops picked up after a kill** (`AutoFight.collecting()`, 6 blocks, 3 s): zombies' rotten flesh (food count 5 -> 7 in the no-shield run).
- **Fight back from the boat** (`AutoBoat.rowing`): a polar bear swam to a sitting rower and killed it.
- **No standing fights against a pack** (`AutoFight.PACK_RANGE` = 6): with 2+ monsters that close it walks (sprints) on and breaks off a fight;
  a 3-4 zombie pack killed a walker that stood 20 s fighting the first one (human aim + crosshair-only swings make fights slower).
- **Wounded = vulnerable** for the shield: below 12 health it blocks shots and blasts even in open ground.
- **Canyon pools** (`mixin/compat/BaritoneWaterFallMixin`): Baritone takes a fall of ANY height into water; every run that died around x 2700
  fell 12 blocks from a ridge into a walled canyon pool it cannot climb out of (walker mode) and drowned or starved there. Falls > 5 blocks into
  water now cost infinity (Baritone walks down instead); from the same start it keeps to the ridge and arrives. Escape layers kept for other traps:
  jump reflex when the eyes are under water or no path is being followed (`AutowalkClient`, Baritone plans swimming only from the surface),
  "next segment failed" x40 -> fresh plan, trapped (3 fresh plans or 60 s, only after 48+ blocks of progress, goal 48+ away, in/near water)
  -> swim to the nearest climbable bank (`findExit`) -> detours at +-90/135/180 deg -> dig mode for 2 min (bare hands; once).
  The progress/water conditions keep cliff_six/sealed_room/far_sealed reporting "no path" quickly.
- **Islands rowed round** (`WaterCrossing.islandBeyond`, `AutoBoat` `via`): a shore with water again within 40 blocks toward the goal is an
  island; if a water route reaches the water behind it, the boat rows round instead of landing. Five of six runs had died on one islet off the
  final coast (x ~4553) to a crowd of drowned while getting out / breaking / re-placing the boat. Now 6-24 islands skipped per run, 0 coast deaths.
- **Hunting** (`AutoFight.hunt`): food carried < ~3 bread (`CARRIED_SHORT`, env `AUTOWALK_HUNT_SHORT` for tests), no monster within 12, not in
  water: kill the nearest cow/pig/sheep/chicken/rabbit within 12 blocks (human aim) and pick up the meat; up to 16 hunts per run. HUD "Hunting".
  Test: `AUTOWALK_ANIMALS=1 AUTOWALK_HUNT_SHORT=1000` world test (animals spawned along the route).
- **Tridents**: a drowned winding up a trident is a shooter (shield always raised: ~8 damage a throw); fight-back never stands near one.
- **Point-blank creeper**: a fusing creeper within 4 blocks always gets the shield (a blast from there is ~20).
- **Rotten flesh when hurt** below hunger 18 with nothing else (`FoodChoice.pick(..., wounded)`): a walker sat at 13 health, hunger 15 -> 7, for
  10,000 ticks with flesh in the pack.
- **Hit back whatever hits you** (`AutoFight.attacker`): neutral mobs (polar bears) - see above.
- **Auto-shield** (`client/AutoShield`, `/autowalk shield`, Travel "Auto-shield", default on, off hand; moved there at walk start if the hand is empty):
  raised for arrows and fusing creepers ONLY when the walker cannot get away (creepers too: stopping to block let one blow a crater into the route
  and mobs_pointblank ended "no path"; walking on: 0 creeper hits in 24 sandbox trials either way). That is, only (in water, climbing, or real speed < 0.12 b/tick
  over the last second), 12 ticks into a skeleton's 20-tick draw (a shield blocks from 5 ticks after raising). Measured in the skeleton sandbox
  (24 trials each): raised for every draw in open ground it cost more than it saved (8 hits of 357 arrows, 698 ticks avg vs no shield 5 of 66, 417);
  with the camera only facing the shooter (server facing = Baritone's walk direction) it blocked nothing and the walker died 6/24.
- **Human look** (`WalkSession.humanLook`, `AutowalkClient.humanLook()`, needs the follow view; `AUTOWALK_HUMANLOOK=0` = Baritone's own free look):
  the rotation sent to the server (head/body other players see, and what a shield blocks by) is the human-aimed view; Baritone's intended direction
  (its private look target, read by reflection; falls back to its own free look if the field is missing) is re-expressed as keys relative to the view.
  Shield and fight-back turn the view through the same `HumanAim` in quick mode (`setQuick`: 90 deg ~0.4 s, a flick, vs 1.3 s calm look) via
  `AutowalkClient.lookAt`, and fight-back swings only with the crosshair on the target (`mc.hitResult`). Client 27/27 unchanged with it on.
- Multiplayer: the mod's main code never touches the integrated server (audited); Baritone itself is client-only. Not run against a dedicated server yet.

## Multiplayer + anticheat (tested on a local Paper 1.21.1 + GrimAC 2.3.74 server, `server/`, gitignored)
- `server/start.sh` (console: append lines to `server/console.txt`); `./play.sh -Pautowalk.server=127.0.0.1:25565` joins it as AutowalkTester (no play world, settings save
  normally); `-Pautowalk.joincmd="autowalk goto ~300 ~;..."` types commands 5 s after joining (tests). Grim flags appear in `server/logs/latest.log` ("failed Simulation").
- **Keys, not analog input** (`core/KeyInput`, `AutowalkClient.asKeys`, last step of movement input): every axis -1/0/1 like a keyboard. Analog impulses (human look,
  shield/fight steering, sprint-jump air control) made GrimAC flag "Simulation" ~380x in 2 minutes and set the walker back until stuck; 0 flags after.
  Finer steering = `KeyInput.Dither` (tapping: alternate the two nearest key directions so the average is exact; plain snapping grazed berry bushes).
- **Tight spots**: CONTACT/HAZARD within 2 blocks -> the follow view aims at Baritone's own intended direction (`WalkSession.intendedYaw`), quick, so plain W is exact.
- **Setbacks noticed** (`mixin/ClientPacketListenerMixin` -> `AutowalkClient.serverSetback`, `core/SetbackMeter`): 3 server corrections within 10 s during a walk ->
  "careful" for the rest of the walk (no sprint-jumping) + a notice.
- **Fast mode always sprints** (the food budget does not stop it: speed is the point); far_flat 418-425 / marathon 3658-3731 ticks with human look + keys (ref 417 / 3616-3810).
- **Hunting is opt-in** (`AutowalkConfig.hunt`, default OFF, Travel "Hunt for food", `/autowalk hunt`): it attacked pigs/chickens on a fresh character. The wild harness turns it on.
- Not done: AutoBoat/AutoBed still set rotations directly (snaps) for placing/boarding.

### Parkour mode vs GrimAC (2026-10-29): clean, nothing to fix
Simulated jumps (`AdvancedJump`: exact -1/0/1 keys tick by tick, flicks applied with `setYRot` in whole mouse counts, up to 30 deg a tick) on the
local Paper 1.21.1 + GrimAC 2.3.74 server, every flag printed (my `server/` copy: all `[alert]` thresholds 1:1, verbose to console). Grim flags per run:
- plain walking (100-block floor, parkour on and off): 0 (one `Timer` x1 at login, before the walk).
- planned jumps, planner drives the course (courses 1/2/5/6 x3): 0 flags, all ARRIVED; ticks 167-171 / 225-234 / 293-296 / 158-169 (local runs: 164-168 /
  216-219 / 296-298 / 166-167). Fence posts, walls, iron bars, trapdoor, low ceiling, slabs and both ladders included.
- Baritone's gap jumps + JumpAssist (`-Pautowalk.parkour.planall=false`, courses 1/2/5/6 x2): 0 flags (c1 210-226, c2 322-338 ticks).
- flicks: starts facing away (yaw 90/135) and a zigzag course 7: 44 flicks logged (`parkour: flick N deg in T ticks`), up to 180 deg in 6 ticks: 0 flags.
- positive control `AUTOWALK_ANALOG=1` (skips `asKeys`, analog impulses reach the server): 32 `Simulation` flags on the same 100-block walk. So Grim is live.
Why it is clean: Grim 2.3.74 has no GCD/sensitivity or snap aim check (only `AimDuplicateLook`); its prediction uses the yaw of the movement packet, and the flick
is applied in the movement-input event before vanilla's travel, so packet yaw and movement agree; no keys are pressed during a flick tick anyway.
Not covered: newer Grim builds or other anticheats (Vulcan/Polar have aim heuristics a 30 deg/tick flick may trip; slow the flick, `MovePlanner.TURN_RATE`, if one does).
Harness: `tools/grimcourse.py build <course> 0 200 <440+40*course>` >> `server/console.txt` builds courses 1/2/5/6/7 (+ a floor at z 395-405 for course 0, see
`tools/grimrun.sh`); `tools/grimrun.sh <tag> <course> <attempts> [-P...]` (env `YAW=`, `PARKOUR=off`) joins, runs the attempts via joincmd and writes
`build/grim/<tag>.{client,grim}.log`. joincmd now takes `wait N`, `waitwalk` (prints `[autowalk-join] walk ended STATE after N ticks`, 60 s max) and `quit`,
and respawns a test player saved dead (a death screen once blocked a run for days). `autowalk goto` takes `x z [y]`.

## Follow view = a hand on a mouse (`core/MouseHand`, `AutowalkClient.frame`)
Wanted view change -> whole mouse counts per frame through `player.turn()` (exactly vanilla's mouse path), sensitivity-scaled, sub-count remainder carried, a slight
wrist arc on sideways sweeps. Measured on a 300-block forest walk: 0% of rotation changes off the mouse grid. `HumanAim.setQuick` = a flick (90 deg ~0.4 s) for: something
to face, tight spots, parkour, turns > 60 deg, and the first second of a walk (a calm 1.3 s turn at the start cost every walk ~8 ticks). Glances: every 12-30 s on calm straight
going, 25-55 deg aside or at an animal for ~1 s. `[autowalk-aim]` line in the world test: moves, off-grid %, peak deg/tick.

## Cinematic: the walker not hidden behind blocks (measured with `build/litekit/film.sh <tag> <biome>` / `filmavg.sh`)
`-Pautowalk.biome=<word>` starts the world test in the nearest matching biome (waits for the terrain to load); `-Pautowalk.cinematic.seed` varies the director.
- `ShotDirector.visibility`: 5 points (feet, chest, head, both shoulders); chest AND head required. Planted shots need 0.8 now and `futureVisibility` 0.8 along the route
  (`Subject.route`: route points every 5 steps up to 70, ~15 s); following shots 0.6; a relaxed second pass (0.6/0.6) after 120 tries beats falling back to first person.
- Cut when visibility < 0.4 for 1.0 s (0.6 following), and BEFORE the walker disappears (the route point ~1.5 s ahead hidden). A "back soon" tolerance (1.8 s) was
  measured and REMOVED (more hidden time). First person as a fallback lasts only 5-7 s.
- `lensClear`: nothing solid within 0.5 of the lens and the first 3 blocks toward the walker clear (a camera pressed into leaves filled the frame). Score: -0.8 per ray
  of a 5-ray fan across the middle 60% of the frame hitting something closer than 55% of the walker distance (a trunk in the centre). Following shots are checked at the
  next 4 route points too (`followingStaysClear`, "cramped" cuts). Steep views ahead rejected. Planted shots watch the walker leave to 44 blocks (was 34).
- Results (3-run averages, dark forest): hidden 8.9% -> 5.6%, partly 9.9% -> 6.4%; cherry grove 2.6%; desert 1.3% at 4.7 cuts/min. Cut reasons are logged
  (`cut: why`, `cutby SHOT: why` in "rejected spots").

## Parkour mode (`AutowalkConfig.parkour`, default OFF, Travel "Parkour", `/autowalk parkour on|off`)
User's rule: a mode to switch on when needed (stays OFF by default); with it on, **the quickest way wins, except where it would cost health**.
- **Shortcuts** (`ParkourJump.shortcut`, `JumpAssist.maybeShortcut`, every 5 ticks while Baritone walks a route): a jump to one of the next 30 route blocks that saves
  >= 20 ticks over walking the route there (route length / speed vs back-step + run + flight + 15 ticks of line-up and replanning). Only landings that cost no health,
  margin >= 0.3, no CONTACT/HAZARD in the 3x3x3 round the landing, no lava under the flight line, no monster within 10, not in water, not "careful", health >= 10.
  `-Dautowalk.parkour.shortcuts=false` = own jumps only when stuck (A/B).
- **Fall damage of a jump** (`ParkourJump.fallDamage`): counted from the top of the arc (1.25 up) but WITHOUT the landing tick (vanilla adds the fall per tick only
  while airborne): down 1 and 2 are free (2.1 / 2.7 blocks; course 2's down-2 jumps: 0 damage in 30 runs), down 3 and 4 cost a heart (measured: 2 damage on a mountain).
  No own jump ever lands where it hurts, stuck or not (then the walk ends "no path" and the player decides).
- **Marginal jumps** that only a good run-up makes (`landsAt(..., marginal)`, e.g. up 1 across gap 3: 19/20 on course 2, but 0/2 as a shortcut from a walk) only when
  stuck and only where a miss falls into water or at most a block down (`JumpAssist.harmlessMiss`). Shortcuts never take them.
- Arc model fix: vanilla moves vertically BEFORE sideways, so on the tick the feet drop below the landing's top what counts is where the body was before that tick's step
  (judging by the position after it promised ~0.29 too much: the "up 1 across gap 3" shortcut hit the side). The run starts from where the walker is when it is on the
  jump line and the run-up start is ahead (no back-step that kills the momentum); a jump planned from a neighbouring block still walks there first.
- Course 3 (`-Pautowalk.parkour.course=3`: every gap can also be walked round, ~20 blocks more; down 1 across 3, up 1 across 3, down 2 across 2, down 3 across 2):
  shortcuts ON 8/8, 236 ticks avg, 0 damage, 2 shortcuts a run (down 1 and down 2; up 1 across 3 is marginal, down 3 hurts: both walked round) vs OFF 383 ticks (-38%).
  Course 1 10/10, course 2 10/10 (0 damage). Generated world, seed 147322246: east/south 600 blocks 3034/3850 ticks (0 shortcuts found, normal terrain rarely
  has a gap the route walks round); jagged peaks 400 blocks: ARRIVED 3 of 4 runs with 0 damage (1903-2517 ticks), once "no path" where the only way on was a drop
  that costs a heart. Shortcut search: client tick mean ~94 us (was ~54), worst 11 ms.

### Advanced parkour: fences, walls, bars, ladders, slabs, trapdoors (courses 5 and 6) - simulated, not modelled
Whole-block models cannot do these (a fence is 1.5 high and 0.25 wide, a ladder is a thin plate you climb inside, a slab is half a step): course 5's
baseline was 25 falls, 2 "no path", 7 stalls per run (2380 ticks). So parkour mode now plans them by TRYING them in a copy of vanilla's physics:
- `core/BodySim`: the player's movement tick for tick, as 1.21.1 does it (LocalPlayer sprint rules, LivingEntity.aiStep/travel, Entity.move/collide
  with Y then X/Z, step-up 0.6 from the boxes' own heights, ground/air acceleration and drag, the sprint-jump boost, the 10-tick held-jump delay,
  ladders: 0.15 clamp, 0.2 climb on collision or held jump). `mc/McShapes` gives it the real collision boxes (cached per state; `prefetch` + frozen
  so a worker thread never reads the level). `BodySimTest`: sprint 0.2806, walk 0.2158, take-off tick 0.48, 0.288 in the air, 12 ticks per level
  jump, post landing, ladder 2.35 m/s, slab step-up, ceiling cut.
- Checked against the real game every tick (`-Pautowalk.simcheck=true`, `client/SimCheck`: predict one tick from the real state and keys, compare):
  course 4 1903 ticks, mean error 0.06 mm, worst 3 cm; course 5 mean 0.06-0.19 mm. The only misses: vanilla's double-tap-W sprint start (key dither).
  Baritone holds the game's sprint key (sprint starts after our input event) - the check reads `keySprint.isDown()` for that.
- `core/MovePlanner`: landings = box tops a standing body fits on within 7 blocks (`targets`); scripts = back-step 0/4/7 ticks (+3 still), run
  0-12 ticks, jump, forward held or let go at tick 2-10, ladder keys (W, W+A, W+D, A, D, S+A, S+D with jump held, kept over the top), brake (S) on
  landing; yaws at the target (and at nearby ladders) +-3/7 deg. Searched with shared prefixes (run once per length, flight once per release,
  ladder keys only for flights that reach a ladder). A plan must still land with the aim 0.6 deg off and the start 0.03 off, never fall 3+ or touch
  cactus/berries/magma/lava. `MovePlannerTest`: post to post, stone onto a post and off, ladder across a gap, ladder from its side (S+D), slab hops.
- `client/AdvancedJump` (parkour mode, stuck, standing still 3 ticks, something non-whole within 6 blocks, once per spot; before the whole-block
  planners): plan on a worker thread (`autowalk-parkour`, <= 1.5 s, the walker waits), turn to the yaw (human aim), and once the view is still
  re-plan for exactly where it ended up (mouse counts never land on the planned yaw), then FREEZE the view and play the script tick for tick
  (`MovePlanner.Runner`, the same code the search used). A shadow simulation logs the drift. The whole-block planners no longer take a non-whole
  block as a landing (`JumpAssist.ground` `whole()`).
- Course 5 (`-Pautowalk.parkour.course=5`: fence posts 3 and 2 apart, up and down 0.5, a fence line, a ladder across a 2-gap climbing 4, a ladder on a
  pillar's side reached along the wall, slab hops) and course 6 (cobblestone wall posts, an iron-bars post 0.125 wide, the top of an open trapdoor,
  a gap under a ceiling 2.5 up, fence posts diagonally apart): course 5 2380 ticks / 25 falls / 2 no path / 7 stalls -> 534-555 ticks, 0/0/0 in 6 runs
  (3 + 2 ahead, 1 finish); course 6 320-330 ticks, 0/0/0 in 4 runs (3 ahead, 1 finish). Every own jump landed; the shadow simulation drifted 0.000.
  Courses 1-4 unchanged (course 2 10/10, course 4 seed 1 0 falls), `./verify.sh` and `PARKOUR=true ./verify.sh client` (27/27) pass.
- Lessons from those runs (each from a recording):
  - Never hand back to Baritone while standing on a non-whole block: it walked straight off fence posts and iron bars (15 falls of 15 at one post).
    After a landing `AdvancedJump` settles and, while `onOddBlock` (the box whose TOP is at the feet: a fence's box sits in the block below the
    feet), plans the next jump itself (`SETTLE` phase, up to 40 in a row).
  - Nothing from where it stands: try the other blocks of the same platform (150 ms each, `betterSpot`), walk to the first that works, plan again
    there (`SPOT`/`WALK`): the ladder from its side only works from one corner of the ladder wall's top.
  - Never take a landing on the platform it already stands on (`platform`: it walks there): a hop to the far corner left it where no jump worked.
  - With no ladder near, no landing more than 1.6 above the feet: the tops of a low ceiling's slabs filled the candidate list (20 max).
- Seen: it stood on the TOP of the side ladder (a real trick) instead of climbing on to the pillar; it hops along a fence line post by post (planned
  jumps) rather than walking it. Planning 15-60 ms for posts/slabs, 100-250 ms with ladders (1.5 s once before pruning the ladder keys).
- **Neo (round the end of a wall in the air)**: 0 landings in 576k simulated strafe/flick scripts from where the walker stood; the missing piece
  was the step to the right spot first. Now planned (see "Neos" below, course 7), from a run-up strip and from a 1x1 pad.

### Parkour as quick as possible (2026-10-22): flow, planned turns, the planner on every course
Finish-goal ticks (one goal, the real use), before -> now, every run 0 falls from our own jumps: course 1 ~210 -> 164-168 (-22%), course 2 ~310-350
-> 216-219 (-35%), course 3 ~247 -> ~245 (Baritone + old shortcuts: its walkways make one big platform), course 4 seeds 1-4 1460/1305/~1600/1635 ->
1142-1159/873-1024/1050-1117/962-1119 (-20..-33%), course 5 534 -> 296-298 (-45%), course 6 323 -> 166-167 (-49%).
What did it (each measured; per-obstacle CSVs and `parkour:` debug lines in `build/litekit/pk3/*.log`):
- **The turn is part of the script** (`Script.turnTicks/turnCounts`, Runner TURN phase): a flick in whole mouse counts (`MovePlanner.turnStep` from the
  sensitivity), at most 30 deg a tick, no keys meanwhile. No human aim + settle + second plan before each jump any more (those were ~10-30 ticks a jump).
- **Flow**: while a jump is in the air the next one is planned (worker thread, budget = the jump's own ticks) from `MovePlanner.endOf` (the exact
  landing state, momentum included); the script ends ON the landing tick (Runner returns null, no idle tick) and the next one presses that tick's keys
  if reality matches the prediction (5 mm, 2 mm/tick). 22-35 of ~40 jumps a run go straight on; the rest stop (velocity under 0.005) and plan.
- **Landings by time to the goal**: score = script ticks + 5 a block left to the goal; candidates ordered by 4 a block to get there + 5 a block left;
  each landing at most 200 ms of search (an unreachable one ate the budget and the ladder after it was never tried).
- **The planner drives whole courses** (`JumpAssist.PLAN_ALL`, `-Dautowalk.parkour.planall=false` = off): it starts at the very start of a walk
  (`walkAge < 12`, standing) or standing still on a small platform (< 40 blocks) or among odd blocks, before Baritone gets stuck, and keeps going.
  Where the course winds away from the goal the whole-block route planner (`ParkourRoute`) still CHOOSES the landing (`AdvancedJump.startToward`,
  `JumpAssist.nextRouteLanding`) but the simulation makes the jump (its own jumps: 2 of 2 misses on course 4); a landing the simulation finds no
  sure jump to is ruled out for the walk (`JumpAssist.ruleOut`). Landings stood on this walk are never jumped to again (it undid route stretches).
- **Baritone's free look** swaps the player's yaw for its look target during the tick: a stopped session's stale target pushed the first jump after a
  hand-over 25 deg off (0.17 at tick 1, then a miss). `WalkSession.holdLook` NULLS the target (reflection) every tick our jumps drive; setting it to the
  view instead put a small look jitter on every tick (1 cm drifts, ~20% slower).
- **Sim speed**: `BodySim.collect` no longer scans a block of margin sideways (no box reaches out of its block; one block below for fences), boxes
  per position cached as arrays (`World.boxesAt`, `McShapes`): 2-3x faster plans (ladder 245 -> 113 ms).
- **Fall damage the vanilla way** (`BodySim.fallDistance/landedFall`: summed while airborne, not the landing tick, cleared on ladders): a down-2
  jump was refused as half a heart (it is free) and the old code took it instead.
- Plans start from a standstill only (< 0.005/tick), and if the walker moved while one was worked out it settles and plans again (a plan from a
  sliding state drifted 0.85 and the next jump missed). Waiting for vanilla's 0.003 cut-off instead let Baritone set off first (13 hand-backs, not 4).
- Tried, no gain: robustness margins 0.3 deg / 0.015 (course 6 slower: riskier jumps then stops), flicks of 45 deg/tick, 4 or 6 ticks a block.
  Tried and reverted: landings not nearer the goal when none is (the walker wandered round the finish pad: timeouts).
- Physics bounds left: a ladder climbs at 2.35 m/s (course 5's ladder is ~35 of its ~300 ticks); a level sprint-jump covers ~3.6 blocks in 12 ticks.

### Planner follow-up (2026-10-22/23): shortcuts off the route, tiny platforms, neos
Finish-goal ticks, before -> now (final code, batch `b7_*` in `build/litekit/pk3/`): course 1 164-168 -> 167-171,
course 2 216-219 -> 215-216, course 3 254-264 -> 194-203 (-23%, now planner-driven), course 4 seeds 1-4 1142-1159/873-1024/1050-1117/
962-1119 -> 1028/802/937/916, course 5 296-298 -> 256 (-14%), course 6 166-167 -> 166, course 7 (new, three neos) 173-174. Every run 0 falls,
0 own misses (seed 3's 4-gap at #34 is now jumped by simulation from the beam). Marathon (`PARKOUR=true`, real client) 4849 ticks, 0 damage.
- **Shortcuts by simulation** (`AdvancedJump.shortcut/takeShortcut`, `MovePlanner.routeWinds/shortcutTargets/shortcut`,
  `-Dautowalk.parkour.simshortcuts=false` = off): course 3's walkways join every pad into one big platform, so the small-platform rule never let
  the planner drive. While Baritone walks (every 10 ticks): a quick look that reads no blocks (does the route, 40 points ahead, wind round within
  8 blocks so that a jump could win >= 20 ticks?); if so, on its own thread (`autowalk-parkour-weigh`, a real plan never waits behind it) the
  landings near the route (`routeTicks`: along the route to the nearest point on the landing's level within 2 blocks, then straight) are weighed
  by a COARSE search (straight aim, full flight, back 0/4, run-ups to 20: ~1 ms a landing), from where the walker would come to rest if it let
  go now (`MovePlanner.coast`, simulated; a slide that would touch a bush/cactus/fire is refused). If one saves >= 20 ticks (`MIN_SAVED`) after
  the stop: let go, and do the full search for the predicted standstill while coasting (THINK waits for the stop); standing at the start of a
  walk the weighed plan is used as is. Only when `calm`: no monster within 24 (it stands still for a moment), not eating, fighting or shielding.
- **Shortcut mode** (the run of jumps after a shortcut, also after a whole-block shortcut handed to the simulation): next landings must be out of
  walking reach or 6+ blocks round (`MovePlanner.walkDistances`/`notWalkable`: 8-neighbour walk over standable tops, up 1 / down 3), so it never
  hops across open ground; nothing from a landing = Baritone goes on at once (no standing still first).
- **Safety of every planned landing** (as the whole-block jumps ask, `MovePlanner.hazardFree`, `World.harmful/liquid` from `McShapes`): nothing
  harmful (cactus, berry bush, magma, fire, campfire, lava, cobweb...) in the 3x3x3 round the feet, nor under the straight flight line down to
  the first solid block or water; no landing with the feet in water (river beds: the simulation does not swim). Simulation misses count toward
  the walk's 3 (`JumpAssist.countMiss`). No meal starts during a jump's script (eating cuts the keys to a fifth; `AutoEat`).
- **Reach, run-ups, speed** (all plans): landings within 9 blocks and run-ups of up to 20 ticks (`LONG_RUN`; a run that leaves the pad ends there,
  so small pads cost nothing). Block cache +-11 (a landing 9 out may leave the body 0.3 past it; at +-9 a bush just beyond read as air).
  Landings 2.25+ below the feet are dropped without a ladder (`MAX_FREE_DROP`: the arc adds ~0.7, they always hurt; course 3's down-3 finish ate
  1.5 s of search). Prunes: one landing, no ladder: a run whose full flight never gets the body over the landing's near edge while above its top
  skips its other releases; once a plan exists, a longer run-up that cannot beat it even with a 6-tick flight stops the run loop (a pad-to-pad
  search: 2.1 s -> 0.18 s, same plan). Standstill plans stop 100 ms after their first find (`planInSteps`, `SETTLE_NANOS`: each 50 ms standing
  is a tick; a course-1 start plan took ~1 s under load). Tried and dropped: landings within 7 and 12-tick runs first, the long ones only if
  nothing (course 1 a few ticks quicker, course 5 309-325 instead of ~260: its fence line is crossed in one long run).
- **Tiny platforms (course 4 seed 3, "fell at #10")**: Baritone's OWN jump landed on a 1x1 pillar at a sprint and then let go of every key (its
  path had ended); the landing brake sat after `humanLook`'s "no keys: return", so it never braked and the walker slid 0.5 off. Now
  `BaritoneSession.landingBrake` runs first. Before the planner hands back where nothing is walkable within 3 blocks (`walkDistances` <= 4
  places: a pillar, a post; NOT a small flat spot on a slope, where it hopped away from the goal) it looks once more, relaxed: any landing up to
  3 blocks further from the goal (`relaxedBegin`). Course 4: ~10 times a run; hand-backs since on 6+ blocks (debug "handing back on a platform
  of N blocks"). `platform()` and the spot search need room for the body (a wall's or pillar's bottom block has its top at the feet too: it
  joined the strip behind a wall to the walker's platform, and offered spots inside a pillar).
- **Neos** (`Script.strafeIn/outUntil/inFrom/side`, Runner SIDE phase, `MovePlanner.blocked/neos/searchNeo`, `MovePlannerNeoTest`). A scratch
  search over BodySim (2.3M scripts, run-up strip toward a 1x1 pillar, landing right behind it) found 243 robust ones (aim +-0.6, start +-0.03),
  all one shape: aim 0-5 deg out past the face, strafe OUT for 0-4 air ticks, nothing, strafe IN from air tick 3-8 until the landing. So: when
  nothing lands straight and the body's straight line to a landing is blocked, the nearest 3 walled-off landings get a neo search (400 ms each,
  a share of the plan's budget kept for it): aims 5-24 deg either side, strafe in on the side back toward the line, out until tick 1-5, in from
  0-5 ticks later; FIRST a side step of 0/2/4/7 ticks toward the bow side and a back-step of 0/2/4/7/12/18 ticks (the step to the right spot,
  planned so it is exact), then the run; full flight; flights touching anything in the air are dropped (wall-sliding would lean on vanilla's
  "minor horizontal collision" sprint rule, which BodySim does not model). With the side step a neo from a **1x1 pad** round a 1x1 pillar is
  possible too (step to the corner, turn ~14 deg out, standing jump, strafe in) - the old "impossible" came from never stepping first. From a
  1x1 it works from the pad's middle row but only a narrow area elsewhere (map printed by the test), so the walker steps there.
- **Spot steps** (`betterSpot`, WALK): points a quarter block toward each side as well as block centres, only where the body fits (all of it);
  the step holds the view (the spot's jump was worked out for that yaw), presses W/S/A/D as the spot lies from the view, sneaks the last 0.4 and
  stops within 0.08 (walking there with the view turned stopped within 0.2 and with another yaw: the neo from it then failed). Spot plans get
  400 ms through `planInSteps` (at 150 ms the straight pass used all of it and the neo pass never ran).
- **Course 7** (`-Pautowalk.parkour.course=7`, `ParkourCourse.neo`): a 1-wide run-up strip against a 7-long wall 4 above the feet, the next strip
  right behind its open end; the same round a second wall open on the other side (the other strafe key); gap 2 onto a 1x1 pad beside a 1x1
  pillar 5 high, a neo from it onto a 1x1 behind the pillar; gap 2 to the finish. No way round or over. Result: 3/3 runs 173-174 ticks, every neo landed, drift from the simulation 0.000-0.001.
- Harness: `ClientSelfTest` waits (uncounted) for a late teleport before a course walk (under load the client was still at world spawn at tick
  21: "fell at #1"); the stall check is reset per attempt; `autowalk` log lines end in " @<player tick>" for timelines.
- **Dead-end pocket loop (marathon, found by `PARKOUR=true ./verify.sh client`)**: a landing inside the pocket by its 1-thick wall was matched
  to Baritone's route outside the wall (2 blocks away: "saves 120 ticks"), taken, Baritone walked on, taken again... 7000 ticks. `routeTicks`
  now matches a landing only to route points within a block, and a shortcut landing must be 2+ blocks nearer the goal.
- Reviewed adversarially (several lenses, skeptics per finding): the hazard (also under a neo's bow and above mud/slabs), cache-edge, eating,
  shield/fight during scripts, monster, slope, spot-step (sneak the whole step, keep the spot's proven landings, no jumping back to the take-off
  block) and stairs-in-the-walk-map findings above came from it. Kept as they are: the landing brake also fires on ordinary step-downs in parkour
  mode (older behaviour), and a neo run whose plain flight hits the wall is pruned (not pruning made the 1x1 neo 4x slower, course 7 stalled).

### The planner in normal travel (2026-10-29): only on islands or odd blocks, only while calm
PLAN_ALL first let the simulation planner take over at a walk's start or on any platform under 40 blocks. In generated worlds that was wrong:
in villages 10 of 11 takeovers were on `dirt_path` (15/16 high, "odd") with a 1.5 s "worked out nothing" stand each (village 300 blocks east/south:
parkour off 1579/2027 ticks, PLAN_ALL off 1849/2160, PLAN_ALL on 2294/2529); on a 5000-block night a hill terrace (platform 37) set off a 25 s greedy
jump chain toward the goal that ignored Baritone's route and left the walker where Baritone fell into the x ~2660 canyon (FAILED "no path"),
and farmland near open ground started a 22 s hop chain among skeletons (a jump missed as the shield went up; a meal mid-jump drifted a landing 1 block).
What it does now (`AdvancedJump`, `JumpAssist`):
- **Ground-like blocks are not odd** (`groundLike`: one box over the whole footprint, top 13/16..1: dirt path, farmland, soul sand, mud); they count as
  whole for the whole-block planners too.
- **Takes over (stuck or not) only on an island or among odd blocks** (`island`: walking reach (up 1, down 3, 1.8 headroom) ends within 8 blocks and under
  40 surfaces; `smallPlatform` is gone). Proactive takeovers and every next jump also need `JumpAssist.calm`: dry, health >= 10, not careful, no fight/shield/meal,
  no monster within 10, no shooter within 24. Off the course (a landing that is no island/odd spot) or not calm -> "off the course, walking on", back to Baritone.
- **Mid-jump the hands are ours** (`JumpAssist.committed()`): the shield, fight-back and meals (also the emergency apple) wait until the jump has landed; outside a
  jump they win and the planner hands back.
- **Stuck takeovers wait for monsters to leave** (`monsterNear(6)`), and a jump is re-planned ("moved while working it out" / "not where the plan said") at
  most twice: both no-shield nights below died on a snowy ridge (x 1810-1845, spruce slabs = odd) re-planning ~10 jumps in a row with zombies 1-2 blocks
  away pushing it off every plan. NOT A/B proven: in 6 repro runs from x 1700 (3 old, 3 new) the trigger never came up (all ARRIVED, 9-21 damage either way).
- `BaritoneSession.stuck()` needs 10 ticks of session first (a CALC_FAILED at tick 3 handed control to the planner on open ground).
- World test `-Pautowalk.structure=village` starts at the nearest such structure (any structure id); `-Pautowalk.parkour.planall` is passed through.
Results (seed 147322246, 20 TPS, ticks, all 0 damage unless said; machine heavily loaded, +-10% is noise):

| route | parkour off | old PLAN_ALL off | old PLAN_ALL on | now |
|---|---|---|---|---|
| east / south 600 | 3034 / 3850 (earlier) | 3060 / 4117 | 3163 / 4101 | 3029 / 3974 |
| jagged peaks 400 | "no path" (earlier) | 1863 | 2301, 2101 | 1934, 1854, 1857 |
| village 300 east / south | 1579 / 2027 | 1849 / 2160 | 2294 / 2529 (11 takeovers) | 1467-1712 / 2321-2361 |
| courses c2/c4s1/c4s4/c5/c6 | | | 300+226/1184/1143/302/177 | 229+217/1242/1134/299/173 (0 falls, no "off the course" on any course) |
| night 5000, shield | 6/6 ARRIVED (no pk) | | FAILED "no path" (canyon, x 2663) | 2/2 ARRIVED (60, 80 dmg) |
| night 5000, no shield | | | DIED x 3467 (skeletons) | 2/2 DIED x 1808/1845 (ridge, above) |

Earlier parkour nights (night19-21): shield 3/3, no shield 2/3. Without parkour no shield had 3/3. So parkour mode is still NOT for night walks
without a shield; it stays off by default. Unrelated, seen once: the no-shield baseline fell out of its only boat (x ~932-968) and swam ~20 minutes.

### Walking by the mouse, not by tapping A/D (2026-10-30, `mouseSteering`, `-Dautowalk.mousesteer=false` / `AUTOWALK_MOUSESTEER=0` = old)
The user saw the walker "jitter left and right". Cause: with the human look, Baritone's tick-by-tick direction (it saw-tooths by tens of degrees)
was re-expressed as keys relative to a view looking 8 steps on and dithered: strafe down 38% of walking ticks, A<->D ~110 swaps a minute.
- **Steering** (`BaritoneSession.steerYaw`): the furthest point along Baritone's route (centres joined, up to 6 blocks, ends at a step) that a
  straight walk reaches (`walkable`: floor or water, 2 high, 0.3 either side), eased a quarter a tick. The follow view aims there and `humanLook`
  presses plain W while the view is within 30 deg (one steady key combination toward it beyond, while the hand turns; quick turns over 25 deg).
  Off in parkour mode, tight thorny spots (exact view + dithered keys there), fights, shield, boats, or when Baritone wants something else (> 50 deg).
- **Steady keys** elsewhere (`KeyInput.Steady`): a combination stays down until the wanted direction is 40+ deg from it (dither only where exactness matters).
- `core/JitterMeter` -> `[autowalk-jitter]` in the world test: body wobble, path bends left<->right per minute, strafe %, A/D swaps, view reversals, why steering was (not) used.
- Seed 147322246, 300 blocks east/south, 20 TPS (old -> new): path bends left<->right 337/326 -> 83/73 a minute, A/D swaps 115/104 -> 24/36,
  strafe 38/37% -> 21/21%, ticks 1684/1719 -> 1904/1730 (east +13%: the view lags on its winding start). NOT solved: view turn reversals 26 -> ~50 a
  minute (holding the last steer direction through gaps and calmer turns were tried: no better, slower). Client 27/27, run-to-run noise ~+-10%.

### Parkour that looks human (2026-10-30)
- **The script's turn is a hand's flick** (`core/Flick`, `FlickTest`): a minimum-jerk primary movement (bell-shaped speed) that lands 6 % short to
  3 % past, then a small correction onto the exact yaw; 90 deg ~0.4 s (9 ticks), 5 deg ~0.2 s (`MovePlanner.turnTicks`; it was 30 deg a tick, so
  90 deg in 3). Played per RENDERED FRAME in whole mouse counts through `player.turn()` (`AdvancedJump.turnFrame` from `AutowalkClient.frame`);
  before, the view jumped once per tick (a 20 Hz stutter on screen). The simulation presses no keys while it turns, so the path of the turn is
  free: each tick only catches up what the frames have not done (low FPS, follow view off), and the turn is complete at the first tick with keys.
  `-Dautowalk.parkour.humanturn=false` = the old flick (A/B). Debug: "parkour: turn N counts in T ticks" / "last turn moved .. in F frames".
- **The eyes move during a jump** (pitch only: nothing in vanilla's movement reads it): on the landing while running and flying, down at the blocks
  ahead (28 deg) while standing to work one out, through the same `HumanAim` + `MouseHand` as the follow view. The yaw still holds still where the
  script needs it (THINK, SETTLE, spot steps, the run and flight).
- Cost (finish goal, 1 run each): course 1 167-171 -> 174 ticks, course 5 256 -> 266, course 7 173-174 -> 154; 0 falls, 0 misses.

### Long course (course 4) and what it taught (`-Pautowalk.parkour.course=4`)
- `clienttest/ParkourCourse.generated`: seeded (`-Pautowalk.parkour.seed=`, `.length=` default 60) course of obstacles a player can make by the run-up they get: level gaps 1-4,
  up 1 across 1-3, down 1-2 across 1-4, diagonal gaps (landing 1-2 to the side), pillars, 1-wide beams, landings 1x1..3x3, turns; no walk-round. Pads never touch earlier ones.
- Harness (`ClientSelfTest.parkour4`): checkpoints (a fall respawns on the last pad reached; 5 falls or "no path" or 30 s without progress skips the obstacle), per-obstacle
  CSV `build/verify/parkour4.csv` + a per-type table and a 30-tick flight recorder per fall in the log. `-Pautowalk.parkour.goal=ahead` walks to a pad 4 on (moved on once
  the walker has slowed) = jump skill alone; `finish` = the real use (one goal, the path-finder's long-range routing included). Script: `build/litekit/pk3/run4.sh <name> <seed> <attempts> <goal>`.
- Results, 4 seeds x 2 runs (480 obstacles), ahead mode: first version 5 falls + 5 skips on ONE run (1736 ticks); now 2 falls, 0 skips in all 8 runs (99.6% clean, 1319-1619 ticks).
  Finish mode then: seed 2 perfect (1305 ticks), seed 3 1 fall + 1 stuck, seed 1 2 skips where the course doubles back away from the goal (was 4), seed 4 1 skip + 1 stall.
- **Finish mode, after the route fixes below (2026-10-21, `n_*` runs):** seed 1 2/2 runs 0 skips/stalls/falls (1478/1460 ticks, was 1662-1822), seed 4 2/2 clean (1635/1653, was
  2173-2248), seed 2 clean (1331), seed 3 0 stuck + 1 fall (1621). Ahead mode re-run (4 seeds x 2, 480 obstacles): 0 skips/stalls, 5 falls (baseline `l_ah`: 2 in 240). None
  follows a route jump: 3 are Baritone's own jumps, 2 are seed 3's marginal 4-gap (#34, margin 0.19, a known coin flip: it fell in l_ah3/g_s3/i_s3 too).
- What fixed it (each from a flight recording):
  - **Jump styles** (`ParkourJump.Style`, picked by `check`): running or standing take-off (a stop at the lip, `STAND_LIP` 0.15), forward let go at a planned tick (shorter jump),
    brake on landing (back pressed: `SETTLE` phase). Flight model now vanilla's: take-off tick = ground velocity + 0.2 boost + 0.127, ground drag once, then air drag 0.91 with
    0.026 control while forward is held (`fly`, `runSpeed`, `slide`). A full sprint-jump sailed past 1x1 pillars and jumps off a pillar had no run-up.
  - **The view during Baritone's moves** (`BaritoneSession.intendedYaw`, parkour only): source->destination of the current path movement, a jump (a move across 2+ blocks)
    in the next three first. Baritone's look target is cleared after each tick, so frames mostly read none and the view aimed 2 route steps on, swinging up to 90 deg in run-ups;
    Baritone's tick-by-tick steering instead points every way while centring on a pillar (15/15 falls on one pillar run when the view chased it).
  - **Turn first, then move** (`humanLook`): on the ground in parkour mode Baritone's keys wait while the view is > 25 deg off and there is a drop that way (it strafed walkers off
    pillars), and a jump waits while > 12 deg off, but only from near a stop (holding one at the lip at a run made it a standing jump without sprint).
  - **Brake after Baritone lands on a small landing** (edge just ahead at > 0.12 b/t): back for up to 3 ticks.
  - Own jumps: planned only after standing still 3 ticks (not while sliding from a landing); landings from 1.2 blocks (a 1-gap from the front of a pillar is 1.9 away, was
    skipped); headroom over the gap checked for the whole 0.6-wide body; the back-step coasts the last part (pillars). Tried and REVERTED: steering the run-up onto the jump line
    with the keys (W / W+A dither cut the run to 0.22-0.27 b/t, jumps came down short) and with the view (deadlocked at the lip).
  - **Jump routes when stuck** (`core/ParkourRoute`, `ParkourRouteTest`): the platforms within 32 blocks (standable blocks joined by walking), jumps between them
    (`check`, landing on THAT platform, no damage, margin >= 0.2), searched toward the goal first (jumps + distance/4); the first jump of the route that gets nearest the goal is made.
    Tried before the single-jump search, once per spot, <= 120 ms (a hitch while standing still). Gets through courses that double back away from the goal; on the jagged
    mountain route it made both jumps (ARRIVED 1884 ticks, 0 damage).
  - **Route reach and cost** (`ParkourRoute`, `ParkourRouteCourseTest` = the logged pads of seeds 1 and 4): radius 32 (was 20: seed 1's loop north of pad 43 reaches
    z 17, outside a 20 box, so the planner saw no way on and gave up in 30 ms; the budget was never the limit). Every block is asked once (`ParkourRoute.Cached`, a lazily filled
    byte box; a jump check samples the same few hundred blocks over and over), the 120 ms budget covers only the search, a big platform is measured to its bounding box.
    Searches in the game now take 15-45 ms (were 65-130 ms at radius 20). Walker on a pillar's lip with its feet centre over air (seed 4 #34): the planner starts from the
    block under the body's corners (was: no start platform, "no jump", no path).
  - **Jump the whole route** (`JumpAssist.next`, phase `NEXT`): handed back to Baritone after the route's first jump, its partial path toward the goal took the walker back onto
    the platform it came from (that one is nearer the goal), and from there the route started over (seed 1 #44-45, seed 4 #36). Now, while the walker's platform is no nearer
    the goal than the nearest one stood on along the route (`routeFloor`), it stops, re-plans and takes the next jump itself with Baritone off; it hands back once a landing is
    > 1 block nearer than that, or no route leads anywhere better. 14 route jumps per seed 1/4 finish run, all landed; in ahead mode it triggers ~2 times a run.
  - Still open: on seed 4 a standing up-1 jump (to 83,-32,34) never reaches its take-off (EDGE phase times out after 100 ticks, before this change too); the planner then
    picks the block beside it and lands. Costs ~5 s, no fall.
  - Harness lessons: never edit sources while a batch runs (each run recompiles: two seeds of one batch ran other code); keep the display awake for the whole batch
    (`caffeinate -d -i` around the loop: a launch between runs hung on the "no monitor" dialog).
- Baritone's `allowParkour`/`allowParkourAscend` on (gaps of 1-3 air blocks on the level, up 1 across short gaps). The view keeps on Baritone's intended direction
  (a jump's boost goes where the player LOOKS); with no direction (centring on a 1-block pillar) it looks at the route point 2 ahead, or holds still when that is
  underfoot (a view still turning walked a walker off a pillar; holding still always sent the next jump the old way).
- Our own jumps for what Baritone never plans (`core/ParkourJump` + `client/JumpAssist`, only when Baritone is stuck): drops across gaps, a 3-gap up 1, from the lip
  (0.29 past the edge), landing 3 below to 1 above within 10 blocks, tried from the walker's spot and its 8 neighbours. Arc calibrated from a trace: take-off tick 0.47,
  then 0.289/tick (air drag vs sprint air control); the body must be 0.1 over the landing edge before the feet drop below its top. A flat 4-gap is borderline (not planned).
- Courses (`-Pautowalk.parkourtest=true -Pautowalk.parkour.course=1|2 -Pautowalk.parkour.attempts=N`, `clienttest/ParkourCourse`, pool below, flight recorder on a fall):
  course 1 20/20 (208 ticks); course 2 (drops, pillar run, turns both ways, 3-gap up 1) 19/20 (288 ticks).
- In generated worlds (seed 147322246, day, `build/litekit/pkworld.sh`): routes east/south 600 blocks 2910/3943 -> 2825/3727 ticks with parkour (3-5.5% faster,
  Baritone's gap jumps only, 0 damage); jagged peaks 400 blocks: OFF = "no path" at 241 ticks, ON = ARRIVED 1861 ticks, 0 damage (own jumps: 2, one landed).
  A jump that fails (in the air, or the take-off never reached) is not tried again that walk (`JumpAssist` tabu); 3 misses = no more own jumps that walk
  (before that: the same unreachable jump retried 114 times). Client scenarios with PARKOUR=true: 27/27 ("no path" ones still fail cleanly; pit_trap_bypass 164 -> 64).
- 5000-block night, light kit, parkour ON (night19-21, `CFGS="normal_night_pk normal_night_noshield_pk" build/litekit/long.sh`): shield 3/3 ARRIVED (20/30/24 damage,
  29209-30060 ticks), no shield 2/3 (41.7/53.3 damage; night19 died at x=3439 to a zombie pack + skeleton, 1200 blocks after the last own jump). Without parkour
  (night16-18) 6/6, 15-39 damage, 28141-30418 ticks. Own jumps 0-14 per run, all landed, 0 missed; one 1-heart fall hit came from a Baritone drop just before an own jump.
  No death or hit traced to a jump, but no survival gain either (and a bit more damage), so it stays OFF by default.

## Defaults and menu pass (2026-11-01, user's choices)
- Movie camera ON by default (off in test runs: `autowalk.verifyDir` set), filming "Me + animals", shot length Long (2.2). Saved files without `defaults=2`
  take these three new defaults and keep everything else (`AutowalkConfig.RESET_AT_2`).
- Look ahead is not a setting any more (no GUI control, no `/autowalk follow|lookahead`): the follow view is always on; `-Dautowalk.follow/lookahead` stay for tests.
- Travel tab: 8 basics (fast, parkour, auto-eat, auto-boat, auto-bed, auto-armor, fight back, arrival time) + "More options..." (eat when, boat length, save food,
  hunt, avoid monsters, shield, keys/mouse stop). Screenshot `screen_travel_more.png` in the homes test.
- Animal shots very rare: `FIXED_NEAR_MOB` weight 10 -> 1, cutaways to animals every ~240 s on average (were ~20 s).
- HEAD_CAM is the player's own first-person view: vanilla FIRST_PERSON camera type while it is on screen, the pose is not applied (rigid to the head, no
  sway), the arm is drawn, all HUD layers hidden (crosshair, hotbar, chat, readout), the player's own FOV.
- Steady follow view: yaw deadband 3.5 deg / pitch 3, no settled micro-twitches, steering point up to 9 blocks ahead eased 0.15/tick, wrist arc 2%.
  300-block A/B (seed 147322246): yaw reversals 46->31 / 63->53 per min, pitch 38->13 / 44->29, ~5% slower walks. `-Dautowalk.view.rigid=false` = before.
- **Guarding the arrival spot** (`client/ArrivalGuard`): after ARRIVED, until any input, monsters within 12 blocks are fought (`AutoFight.guarding`: packs and
  shooters are no reason to hold back, no hunting) and blocked (`AutoShield`, raises readily: a standing guard is "vulnerable"); a creeper closer than 5 is backed away
  from. After 2 quiet seconds: more than 3 blocks off = a path-finder walk back (`AutowalkClient.returnTo`, no new note/ETA, up to 5 times), less = stepped straight
  onto the spot (within 0.4). The movie camera leaves the orbit for ordinary shots while there is a threat (`CinematicCamera.resumeFilming`, `ShotDirector.unhold`)
  and goes back to the orbit when calm and on the spot. Test `AUTOWALK_ONLY=guard_arrival ./gradlew runClientSelfTest -Pautowalk.featuretest=true` (2 zombies + a
  4-block shove; 2/2 all ok, back on the spot ~240 ticks after they came, 2-4 damage). Not tested: skeletons/creepers at the spot.
  Shooters near the spot (skeletons, pillagers, witches, trident drowned; not blazes/ghasts/guardians: `AutoFight.chaseable`) are run at and hit: a guard that
  stood behind its shield was shot dead by one skeleton 6-11 blocks off (11 raises). `guard_skeleton` scenario: 2/2, killed in 12-22 s, 5-15 damage (chestplate only).
- **Standing still while Baritone "has a path"** (`BaritoneSession`, 30 s within 2 blocks while pathing) = trapped -> swim to a bank / detour. Seen in a swamp after
  a boat trip: 25 re-plans in 2 minutes without moving; the older trap rule needs 48 blocks of progress in the CURRENT session, and every boat trip starts a new one.
- `-Pautowalk.joincmd` runs once per game (a respawn re-ran a kit's `clear`); the play launch respawns only a world that opens with the player already dead.
- **Digging out of a pit** (default, no `digout` flag needed): "no path" after the 4 retries, a pickaxe in the pack, and `core/Pit.enclosed` (flood fill of what
  can be walked, step up 1 / drops <= 3 / 2 high, never gets 16 blocks away; the real crack ran 15+ blocks along its floor, so 6 missed it) -> Baritone's dig/build mode for up to 3000 ticks. Found on a 5000-block night walk: a detour
  went down a 1-2 wide crack in 2-3 block drops and failed "no path" 7 deep (read from the save with a region-file reader). While digging, human look is OFF
  (`WalkSession.digging`): with the human view sent instead of Baritone's aim it never broke a block. The 30 s standing-still rule skips dig mode.
  Scenario `pit_dig` (1x7 slot in 7-high stone walls, stone pickaxe + cobblestone): dug out and arrived in 345 ticks. Unit test `PitTest`.
- **Developer mode** (`AutowalkConfig.devMode`, Advanced > "Developer mode", `/autowalk dev [on|off]`, `/autowalk dev overlay on|off`, `-Pautowalk.dev=true` for
  play/world runs): Advanced then shows Shot readout, Debug chat, Pathfinder, Shot mix..., Animals to film..., Cut now, Cut to <shot>, Reset shot counts.
  The readout (`client/DevHud`, top-left, also in the first-person shot) shows the shot, its % of cuts in this biome (weight x biome factor), seconds on / planned,
  cut #, how it was chosen (`ShotDirector.pickNote`: best of N spots + score, first that fit, forced, fallback, relaxed) and tries, camera distance, lens,
  walker in sight %, sway, why the last shot ended, cuts/min, hidden/out-of-frame %, most-used shots. World-test screenshots (`cin_*.png`) include it with `-Pautowalk.dev=true`.
- **Shot choice pass (2026-11-01, user's rules):** planted / fixed-location pan shots are the film, following shots are B-roll at most 25% of screen time
  (`ShotDirector.FOLLOW_SHARE`, following picked only while under budget and on a coin flip; following shots at most 12 s, `FOLLOW_MAX_S`); a third planted pass
  (attempts 160-230) before any B-roll. Leaves never block a sight line (`Occlusion.blockedSolid`, vanilla's `BlockGetter.traverseBlocks` skipping `LeavesBlock`),
  in the choice, the cut rules and `CinematicStats`. The walker may be hidden 1.5 s in any shot (`HIDDEN_OK_S`); "about to be hidden" needs the route ~1.5 s
  AND ~3 s ahead hidden. FIXED_FAR: forest factor 0.3 -> 2.5, placed inside its distance band (`farBand`: 45-90% of the render distance, max 60-150 blocks) 60-90
  deg off the way ahead, reasons "too near"/"too far". CHASE_LOW weight 0 (user finds it ugly) and out of the fallback list.
  Forest film, seed 147322246, 300 blocks: planted share of screen time ~40% -> 70%, far shot 0 -> 1 placement, shots held up to 30 s.
- **Guard vs a skeleton** (from a death in play: no kit after an earlier death, fought 17 s, gave up, shot): while guarding the walker steps after its fight
  target when it is beyond 2.6 blocks (a skeleton backs off; standing still landed nothing), never gives a fight up (`AutoFight.guarding`), never chases further
  than 24 blocks from the spot (`LEASH`), and below 8 health with no shield up runs from shooters (`RETREAT_HEALTH`). With a sword: skeleton dead in ~9 s, 2-3 damage
  (was 12-22 s, 5-15). Bare-handed (`guard_skeleton_bare`): before 1 death in 2; now alive 3/3 + 1 (19-27 damage), the skeleton survives; pass = alive and within 30 of the spot.

## UX pass (2026-11-01, from a screenshot review of the menus and a filmed 250-block walk)
- Sight lines see through up to 2 leaf blocks (`McOcclusion.LEAVES_SEEN_THROUGH`); a canopy 3+ deep blocks again. With leaves never counting, shots were framed
  through tree crowns (a far shot ~90% leaves). Same seed/route: hidden 11.5% -> 7.4% (one run each).
- First join: two chat lines on how to start (H / `/autowalk goto` / map right-click) and stop a walk, once (`AutowalkConfig.welcomed`, saved; test runs never show it).
- Menu: "Arrival time" moved to the Camera tab, Auto-shield into the Travel basics, "Cinematic shots" renamed "Movie camera"; Shot length / Films are greyed out while it is off.
- `/autowalk status` and `/autowalk config` speak plain words ("Walking to x, z: 340 blocks to go, about 4:15 left."); the backend line only with debug or dev mode.

## Take paths (`AutowalkConfig.takePaths`, default OFF, Travel "Take paths", `/autowalk paths on|off`, `-Dautowalk.paths=true`, `PATHS=true ./verify.sh client`)
Routes prefer floors people built, so the walker keeps to village streets and player roads where they lead roughly the right way.
- **Which blocks** (`core/RoadBlocks`, by registry name, `RoadBlocksTest`; nobody can tell who placed a block): ROAD x0.75 = dirt path, gravel, cobblestone,
  cobbled deepslate, every `*_planks/_slab/_stairs`, `*bricks`, `*_tiles`, `*_concrete`, `polished_/smooth_/cut_/chiseled_*` (not smooth basalt: geodes), quartz, purpur.
  CRAFTED x0.9 = wool, carpet, glass, stripped logs, hay, packed mud, glazed terracotta, concrete powder, metal blocks, trapdoors, mossy cobblestone (taiga boulders).
  NONE = everything natural, incl. plain/coloured terracotta (badlands), sandstone, farmland (trampling), infested blocks, ores. `-Dautowalk.paths.road=/crafted=` for A/B.
- **Baritone** (`compat/BaritoneRoads`, `mixin/compat/BaritoneRoadsMixin` + `BaritoneApiRoadsMixin` for the api jar's ProGuard names): ONE `@Redirect` on the
  `Moves.apply` call in `AStarPathFinder.calculate0`; the move's cost is multiplied by the factor of the block under its end (`res.x, res.y-1, res.z`). Only while an
  Autowalk walk with the option runs (`BaritoneSession.applyPaths`, off in `stop()`). The api-jar twin is mapped by signature (bv/cf/ca/ga) but NOT run yet (dev runs stage the unoptimized jar).
- **The estimate has to come down too** (`RoadBlocks.HEURISTIC_WEIGHT` 0.9, `-Dautowalk.paths.heuristic`): with the normal heuristic A* never even expands a road
  off the straight line (its discount only shows once walked), shown by the own-planner unit test (0 road nodes at 1.0). Baritone: `ArrivalGoal` scales its distance part;
  own planner: `Pathfinder.hWeight` when `WorldView.prefersRoads()`. With 0.9 a road whose way on and off costs under ~1/5 of the distance gets tried.
- **Own planner** (`WorldView.floorFactor`, `McWorldView.preferRoads`, delegated by Bounded/LoadRadius/Memory views): level and step-up moves x factor.
- **Bounded detours by design:** a road route may be at most ~1/0.75 as long as the straight way, minus getting on and off at full price; unit test: a road 3 blocks
  aside is followed, one 15 aside is ignored.
- **Measured** (world test, seed 147322246, `-Pautowalk.structure=village` -> village at 111,63,399, 300 blocks, 20 TPS; script `build/paths/run.sh <tag> <true|false> <route>`;
  `[autowalk-paths]` line = share of ground ticks on ROAD floors overall and within 80 blocks of the start; `traces/world-*.roads.csv` = ASCII map of the first 80 blocks,
  `=` road, `@` walked on road, captured at walk start because the client unloads it later):
  | route | road share near start off -> on | ticks off -> on |
  |---|---|---|
  | north (streets run N-S beside the start) | 6.0/2.0/12.4% -> 19.3/17.2/12.4% | 1332/1523/1413 -> 1278/1381/1283 |
  | east (streets run across the route) | 8.0/9.2/6.1/5.5% -> 13.6/9.1/7.1% | 1474/1527/1595/1686 -> 1512/1710/1646 (+3%, noise-sized) |
  | south (mostly a lake crossing) | 35.7/32.8% -> 60.1/48.3/45.3% | 2015/1963 -> 2007/1982/2136 (+3%) |
  North with paths off: straight over grass, never on the street; on: joins the street and follows it ~12-16 blocks to its end. Heuristic 0.8 (2 runs) was no clear
  improvement (16.9%, 42.6% via another street), so 0.9 stays (wider search costs planning time). Client layer 27/27 with it off and with `PATHS=true`.
- Harness: world-test settle check now accepts 3 blocks (a dirt-path start slid the player 1-3 blocks and failed "never settled"), `-Pautowalk.structure=` ported from parkour-wild.
- Second round: each walk opens with a 4-6 s `OVER_SHOULDER` shot while no route is known yet (a planted camera set up along the player's facing missed
  the walker as it turned onto the route: 2 of 2 filmed walks opened on an empty bank). Places: the greyed "Walk there" says "Pick a place above" /
  "No places saved yet". Advanced: its notes sit under the Developer mode row (they were cut off under the dev tools).
- Auto-boat (place, break) and auto-bed (place, sleep, break) turn the view through the human aim and act once facing it (`AutowalkClient.aimAt`,
  `aimAtAngles`; 2.5 deg for the boat on the water, 6-10 deg otherwise; acts anyway after ~2-4 s). They used to set the rotation in one frame.
- Dedicated server: the GameTest server is one (NeoForge server dist) and loads the mod with its mixins without errors; joining servers was tested on Paper + GrimAC.
