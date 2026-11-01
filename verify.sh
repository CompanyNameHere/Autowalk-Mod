#!/usr/bin/env bash
# Verification loop entry point.
#   ./verify.sh            unit + gametest   (~20s, headless)  <- default inner loop
#   ./verify.sh unit       pure-Java layer only (~2s)
#   ./verify.sh gametest   real server + vanilla physics (~15s, headless)
#   ./verify.sh client     real client window, real input path (~1-2 min, needs a display)
#   ./verify.sh world      real generated overworld, fixed seed, 1000-block routes (slow, minutes; not part of 'all')
#                          options: ROUTES=4 DISTANCE=1000 SEED=123 ./verify.sh world
#   CAMERA=THIRD_PERSON_BACK ./verify.sh client   (FIRST_PERSON default; also THIRD_PERSON_FRONT)
#   WOBBLE=true ./verify.sh client   sweeps the camera +-80 deg while walking (independence stress; looks wild on purpose)
#   FOLLOW=false ...                 don't let the view follow the travel direction (default in tests: follow, so it looks natural)
#   BARITONE_JAR=api|unoptimized|standalone|none ./verify.sh client   which Baritone jar the clients install (default api, what players use)
#   BACKEND=own|baritone ./verify.sh client   which path-finder drives the real client (default auto = Baritone when installed)
#   CINEMATIC=true TICKRATE=20 DISTANCE=300 ROUTES=1 ./verify.sh world   film the walk with the cinematic camera; screenshots + stats land in build/verify
#   TIMEOUT=26000 DISTANCE=1500 ./verify.sh world   long routes need a bigger tick budget than the 12000 default
#   ./verify.sh all        unit + gametest + client
# Results: build/verify/<layer>.jsonl (one line per scenario), build/verify/traces/<layer>-<scenario>.csv
# Exit code is non-zero if any layer fails.
set -u
cd "$(dirname "$0")"
want="${1:-fast}"
case "$want" in
  fast) layers=(unit gametest) ;;
  unit|gametest|client|world) layers=("$want") ;;
  all) layers=(unit gametest client) ;;
  *) echo "usage: $0 [fast|unit|gametest|client|all]"; exit 64 ;;
esac

mkdir -p build/verify build/logs
# The client layers open a real window; a sleeping display makes GLFW fail with "Failed to locate a primary monitor".
case " ${layers[*]} " in *" client "*|*" world "*) caffeinate -d -u -i -t 7200 >/dev/null 2>&1 & KEEPAWAKE=$! ;; esac
trap '[ -n "${KEEPAWAKE:-}" ] && kill "$KEEPAWAKE" 2>/dev/null' EXIT
rc=0
for layer in "${layers[@]}"; do
  rm -f "build/verify/$layer.jsonl"
  case "$layer" in
    unit)     task=test ;;
    gametest) task=runGameTestServer ;;
    client)   task=runClientSelfTest ;;
    world)    task=runClientWorldTest ;;
  esac
  ./gradlew --console=plain -q "$task" ${ROUTES:+-Pautowalk.routes=$ROUTES} ${DISTANCE:+-Pautowalk.distance=$DISTANCE} ${SEED:+-Pautowalk.seed=$SEED} ${CAMERA:+-Pautowalk.camera=$CAMERA} ${WOBBLE:+-Pautowalk.wobble=$WOBBLE} ${FOLLOW:+-Pautowalk.follow=$FOLLOW} ${BACKEND:+-Pautowalk.backend=$BACKEND} ${FAST:+-Pautowalk.fast=$FAST} ${PARKOUR:+-Pautowalk.parkour=$PARKOUR} ${PATHS:+-Pautowalk.paths=$PATHS} ${CINEMATIC:+-Pautowalk.cinematic=$CINEMATIC} ${TARGET:+-Pautowalk.cinematic.target=$TARGET} ${SHOTS:+-Pautowalk.cinematic.shots=$SHOTS} ${HUDSHOT:+-Pautowalk.hudshot=$HUDSHOT} ${TIMEOUT:+-Pautowalk.timeout=$TIMEOUT} ${TICKRATE:+-Pautowalk.tickRate=$TICKRATE} ${BARITONE_JAR:+-Pautowalk.baritoneJar=$BARITONE_JAR} > "build/logs/$layer.log" 2>&1
  grc=$?
  if [ ! -s "build/verify/$layer.jsonl" ]; then
    echo "[$layer] NO RESULTS (gradle exit $grc) - see build/logs/$layer.log"
    grep -E "error:|Exception|FAILED|Missing" "build/logs/$layer.log" | head -8
    rc=1
    continue
  fi
  python3 - "$layer" "$grc" <<'PY' || rc=1
import json, sys
layer, grc = sys.argv[1], int(sys.argv[2])
rows = [json.loads(l) for l in open(f"build/verify/{layer}.jsonl") if l.strip()]
bad = [r for r in rows if not r["pass"]]
print(f"[{layer}] {len(rows)-len(bad)}/{len(rows)} passed (gradle exit {grc})")
for r in sorted(rows, key=lambda r: r["scenario"]):
    mark = "ok  " if r["pass"] else "FAIL"
    dmg = f" dmg={r['damage']:.0f}" if r.get("damage") else ""
    print(f"   {mark} {r['scenario']:<26} {r['status']:<8} {r['ticks']:>5}t  end=({r['x']:.0f},{r['y']:.0f},{r['z']:.0f}) replans={r['replans']} plan<={r.get('planMs',0):.0f}ms{dmg} {r.get('reason','')}")
sys.exit(1 if bad or grc != 0 else 0)
PY
done
exit $rc
