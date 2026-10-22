---
name: nightwalk
description: Run the Autowalk night-walk survival test (real random world, constant midnight, natural monsters, land route, 5 minutes, zero damage wanted) and analyse why it was damaged or stuck. Use when tuning monster avoidance, fight-back, armor, auto-bed or any change that affects safety in the dark, or when asked to "run the night test", "test hostile avoidance" or "walk in the dark".
---

# Night-walk test

One command runs a seed in a real client and stops early, so iterate fast:

```bash
tools/nightwalk.sh <tag> <seed> [<seed> ...]        # e.g. tools/nightwalk.sh try1 101 202 303 404   (~3-4 min per seed that runs the full 5 min; far less when it fails early)
```

Needs a display (it opens a real window; the script wakes a sleeping screen with `caffeinate`). Run it with `run_in_background` and poll `build/nightwalk/<tag>/summary.txt` (ends with `DONE`).

## How a run ends (verdicts)
- `TIMEOUT PASS`: 5 minutes (6000 ticks) walked, moved >= 300 blocks, zero damage.
- `DAMAGED`: stopped 30 s after the FIRST damage. The `.damage` file lists every hit: damage type, attacker and distance, and all monsters within 24 blocks at that moment. **Read it before changing anything.**
- `STUCK`: stood still for 30 s (>3 blocks of movement resets it). The log has a `MAP around` dump and `AROUND` block lists at the stuck spot. Typical causes found so far: bamboo (collision Baritone ignores), cobwebs in caves, narrow shafts.
- `DIED` / `FAILED`: died, or Baritone gave up ("no path"). Look for `retry`, `swimming toward the goal`, `digging` lines.

The kit is iron armor + sword, plenty of food, boats, a bed, NO golden apples (so damage is not hidden). Env switches: `MINUTES`, `AFTER`, `TICKRATE`, and the A/B switches `AUTOWALK_AVOID=0`, `AUTOWALK_FIGHT=0`, `AUTOWALK_AVOID_COEF=`, `AUTOWALK_AVOID_RADIUS=`.

## Method (what worked, what did not)
1. Run 3-4 seeds, read the first-damage lines per seed, name the cause (zombie caught up? arrow from how far? creeper? stuck?).
2. Change ONE thing aimed at that cause; rerun the SAME seeds. Results are noisy (monsters are random): repeat before believing a small difference.
3. Measured so far: Baritone's own mob avoidance (coef 5 / radius 14) beats no avoidance; stronger values make Baritone give up; custom flee/reflex layers were worse than doing nothing; standing still to fight near creepers or shooters is lethal.
4. Never fix by eating golden apples in these tests, and keep fixes out of `ClientWorldTest` unless it is a harness bug.
5. After a fix that touches walking code, run `./verify.sh` (30 s) and, for Baritone/walking changes, `./verify.sh client`.
