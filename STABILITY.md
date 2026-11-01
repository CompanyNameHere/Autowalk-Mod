# Stability review — 2026-10-25

**Status: alpha candidate; the zero-damage survival gate is failing.** Verification is complete for the scope below. See RELEASE.md for upload metadata and platform eligibility.

## Environment

Minecraft 1.21.1, NeoForge 21.1.233, Java 21, macOS on Apple M1. Client tests use the existing development JVM setting `-XX:TieredStopAtLevel=1` and a four-chunk render distance. Optional integration jars: Baritone unoptimized NeoForge 1.11.3, Xaero's World Map 1.47.0, JourneyMap 1.21.1-6.0.9.

## Results

| Check | Result | Evidence |
| --- | --- | --- |
| Initial complete client movement catalogue | 27/27 passed, zero recorded damage; includes the 1,000-block route | `build/release-checks/baseline/results.jsonl` |
| Dedicated-server vanilla physics | 27/27 passed after hardening | `build/release-checks/gametest/results.jsonl` |
| Unit and config persistence tests | 149 passed | `build/test-results/test/` and `build/logs/final-unit-build.log` |
| Xaero and JourneyMap menu integration | 8/8 passed | `build/release-checks/maps/results.jsonl` |
| Homes, UI, absolute/relative destination commands, settings, hunting, armor, cancellation, camera restoration, death, actual disconnect | 86/86 passed | `build/release-checks/ui/results.jsonl` |
| Survival features, isolated fixtures | 50/54 assertions passed; all destination and alive checks passed; four zero-damage assertions failed | `build/release-checks/features/results.jsonl` |
| Basic parkour and shortcuts | Courses 1 and 3 each completed 3/3 attempts, zero damage, zero missed jumps | `build/release-checks/parkour-1/` and `parkour-3/` |
| Advanced obstacles | Courses 5 and 6 each completed one attempt without falls, stuck skips, or stall skips; 2/2 assertions each | `build/release-checks/advanced-5/` and `advanced-6/` |
| No Baritone installed | 10/10 movement checks passed, including water-arrival cleanup and caves | `build/release-checks/fallback/results.jsonl` |
| Obfuscated standalone Baritone installed | 2/2 passed using the built-in fallback; incompatible API logged once | `build/release-checks/incompatible/results.jsonl` |
| Fast mode, cinematic camera, third-person front | 4/4 selected movement checks passed | `build/release-checks/camera/results.jsonl` |
| Generated overworld | 300-block east route, seed 20261016, arrived in 2108 ticks, zero damage | `build/release-checks/world/results.jsonl` |
| Jar contents | License, expanded metadata, exact Minecraft version, Java 21 bytecode, no test code or bundled dependencies | `./gradlew verifyReleaseJar` |

The original baseline preceded the cleanup fixes. Later targeted runs validate the changed behavior; do not represent the baseline as a full repeat on the final artifact.

The isolated survival suite exercised nine hostile encounter layouts, shield movement, representative one/four-skeleton and one/four-creeper layouts, sleeping/bed recovery, and two boat crossings. Eating, safe-food selection, hotbar restoration, rowing, boat recovery, sleeping, arrival, and survival assertions passed. The remaining failures were:

| Scenario | Health damage recorded | Outcome |
| --- | --- | --- |
| Mixed monsters | 3 | Arrived alive |
| Gauntlet | 5 | Arrived alive |
| Close-range creepers | 1 | Arrived alive |
| Waves of hunters | 7 | Arrived alive |

These results do not support a promise of damage-free unattended travel. The release runner correctly returns a non-zero exit code for the failed zero-damage gate.

Raw screenshots of menus at GUI scales 1, 3, and 4, both map menus, and the generated-world cinematic shots were inspected. Selected unchanged screenshots are copied to `build/release-assets/`.

## Test corrections and discarded evidence

The first UI attempt omitted Minecraft's level-disconnect step and stalled in the test harness. The completed pass uses the normal disconnect sequence. The first survival pass could leave entities and explosion craters between tests, and let bears attack during setup; its death and shore-landing failure are not evidence of an isolated gameplay regression. Both pass in the corrected suite. Original reports remain in `ui-harness-attempt/` and `features-before-isolation/` for diagnosis.

The first multi-suite wrapper was edited while running and hit a shell read error after its individual checks finished. Its per-suite reports were retained. The corrected runner passes `bash -n`; the final rechecks ran without editing that executing script.

## Changes made during review

- Stop walks on client world unload, respawn, death, and disconnect. Explicit stop now also releases water-treading and arrival effects.
- Restore the previous perspective, view bobbing, and follow preference when leaving with the cinematic camera active.
- Clear hunting, loot, mouse, and pending inventory state on cancellation, including when a player/controller is absent.
- Switching hunting off also releases an animal already being attacked.
- Detect Baritone's API instead of trusting its mod ID; an incompatible obfuscated build uses the built-in fallback.
- Reject NaN/infinite camera settings, use locale-independent enum parsing, and write config through a temporary file. Added file round-trip, corrupt-value, and override tests.
- Limit Minecraft metadata to 1.21.1 and NeoForge to the tested minimum within the 21.1 line. Added the previously declared MIT license to the repository and jar.
- Pin optional integration ranges to the tested versions and correct destination examples to the actual X/Z/[Y] command order.
- Corrected test simulation distance and report reset behavior, and added a repeatable release script with separate reports per suite. Added assertions to combat sandbox cases that previously only printed results. Fixed entity-removal iteration and reset explosion damage to the test terrain between cases; bears cannot attack during their pre-walk settling interval.

## Known limits and upload blockers

- Saved places are shared across worlds/servers, with dimension checking only. Users must distinguish names and verify coordinates.
- Parkour is experimental. This review does not certify every obstacle layout or random seed, or safety against every hostile encounter. The exhaustive combat parameter grid is available through the optional `stress` suite and was not run in full.
- Baritone's walker profile changes its settings for the session. This behavior is documented; coexistence with independent Baritone control is limited.
- No fresh large-modpack, shader, Windows/Linux, actual Nether portal, optional dig/build, or multiplayer-anticheat matrix has been completed by this pass. The level-unload regression posts the real event; it is not a portal traversal. Mouse-threshold logic has unit coverage; device-level mouse movement was not automated.
- The assembled jar is structurally checked; the feature runs use the development client runtime.
- Publisher inputs remain: an original human-made icon, a distinct public name (Autowalk already exists on both platforms), source/issue URLs, and review of the listing assets. Primary platform links are in RELEASE.md.
- The author confirmed the mod was mostly AI-generated through prompting/testing. Modrinth's current rules restrict a public listing on that history; an honestly disclosed unlisted release may be possible. See the linked official policy in RELEASE.md. CurseForge submission remains subject to its own review.

## Reproduce

`bash tools/release-check.sh` runs the standard release suites. Individual suites can be selected, for example `bash tools/release-check.sh ui incompatible`. The optional `stress` suite runs every combat sandbox combination. Results and full logs are archived under `build/release-checks/<suite>/`; screenshots are under `build/verify/screenshots/`.
