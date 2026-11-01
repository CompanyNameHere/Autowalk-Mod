#!/usr/bin/env bash
# Reproducible release passes. Each run preserves its own report and log.
# Usage: bash tools/release-check.sh [build gametest walking ui maps features parkour advanced fallback incompatible camera world stress]
set -u
cd "$(dirname "$0")/.."
mkdir -p build/release-checks build/logs
if [ "$#" -eq 0 ]; then
  set -- build gametest walking ui maps features parkour advanced fallback incompatible camera world
fi
rc=0
run() {
  local name="$1" layer="$2"
  shift 2
  local out="build/release-checks/$name"
  mkdir -p "$out"
  if [ "$layer" != build ]; then rm -f "build/verify/$layer.jsonl" "$out/results.jsonl"; fi
  echo "[$name] starting"
  "$@" > "$out/run.log" 2>&1
  local grc=$?
  if [ "$layer" = build ]; then
    if [ "$grc" -eq 0 ]; then echo "[$name] PASS"; else echo "[$name] FAIL: $out/run.log"; rc=1; fi
    return
  fi
  if [ -f "build/verify/$layer.jsonl" ]; then cp "build/verify/$layer.jsonl" "$out/results.jsonl"; fi
  python3 - "$name" "$out/results.jsonl" "$grc" <<'PY' || rc=1
import json, pathlib, sys
name, path, code = sys.argv[1], pathlib.Path(sys.argv[2]), int(sys.argv[3])
rows = [json.loads(line) for line in path.read_text().splitlines() if line.strip()] if path.exists() else []
bad = [r for r in rows if not r['pass']]
print(f'[{name}] {len(rows)-len(bad)}/{len(rows)} passed, Gradle exit {code}')
for r in bad:
    print(f"  FAIL {r['scenario']}: {r.get('reason', '')}")
sys.exit(1 if not rows or bad or code else 0)
PY
}
if command -v caffeinate >/dev/null 2>&1; then
  caffeinate -d -u -i -t 14400 >/dev/null 2>&1 & keepawake=$!
  trap 'kill "$keepawake" 2>/dev/null || true' EXIT
fi
for suite in "$@"; do
  case "$suite" in
    build) run build build ./gradlew --console=plain build ;;
    gametest) run gametest gametest ./gradlew --console=plain runGameTestServer ;;
    walking) run walking client ./gradlew --console=plain runClientSelfTest ;;
    ui) run ui client ./gradlew --console=plain runClientSelfTest -Pautowalk.releasetest=true ;;
    maps) run maps client ./gradlew --console=plain runClientSelfTest -Pautowalk.maps=true ;;
    features) run features client env AUTOWALK_ONLY=mobs_,shield_speed,skel_1_0_0,skel_4_2_1,creep_1_0_0,creep_4_2_1,bed_night,lake_from_shore,sea_from_water ./gradlew --console=plain runClientSelfTest -Pautowalk.featuretest=true ;;
    stress) run stress client env AUTOWALK_ONLY= ./gradlew --console=plain runClientSelfTest -Pautowalk.featuretest=true ;;
    parkour)
      run parkour-1 client ./gradlew --console=plain runClientSelfTest -Pautowalk.parkourtest=true -Pautowalk.parkour.attempts=3 -Pautowalk.parkour.course=1
      run parkour-3 client ./gradlew --console=plain runClientSelfTest -Pautowalk.parkourtest=true -Pautowalk.parkour.attempts=3 -Pautowalk.parkour.course=3
      ;;
    advanced)
      run advanced-5 client ./gradlew --console=plain runClientSelfTest -Pautowalk.parkourtest=true -Pautowalk.parkour.attempts=1 -Pautowalk.parkour.course=5
      run advanced-6 client ./gradlew --console=plain runClientSelfTest -Pautowalk.parkourtest=true -Pautowalk.parkour.attempts=1 -Pautowalk.parkour.course=6
      ;;
    fallback) run fallback client env AUTOWALK_ONLY=flat_,step_up,river_swim,pool_goal,ice_,cave_winding ./gradlew --console=plain runClientSelfTest -Pautowalk.noBaritone=true -Pautowalk.backend=own ;;
    incompatible) run incompatible client env AUTOWALK_ONLY=flat_straight,river_swim ./gradlew --console=plain runClientSelfTest -Pautowalk.baritoneVariant=standalone ;;
    camera) run camera client env AUTOWALK_ONLY=flat_,wall_with_gap,pool_goal ./gradlew --console=plain runClientSelfTest -Pautowalk.fast=true -Pautowalk.camera=THIRD_PERSON_FRONT -Pautowalk.cinematic=true ;;
    world) run world world ./gradlew --console=plain runClientWorldTest -Pautowalk.routes=1 -Pautowalk.distance=300 -Pautowalk.tickRate=20 -Pautowalk.cinematic=true ;;
    *) echo "Unknown suite: $suite" >&2; exit 64 ;;
  esac
done
exit "$rc"
