#!/bin/zsh
# Night-walk survival test on random worlds. Usage:  tools/nightwalk.sh <tag> <seed> [<seed> ...]   (env vars below tune it)
# Per seed: real overworld, constant midnight, natural mob spawns, land route (driest of the 4 compass directions), iron kit, NO golden apples.
# A run ends at the first of: 6000 ticks (5 min) walked with zero damage = PASS; 30 s after the first damage = DAMAGED; no movement for 30 s = STUCK; death; arrival.
# Results: build/nightwalk/<tag>/summary.txt (one line per seed), <seed>.damage (every hit with the attacker and all monsters within 24 blocks), <seed>.log (full output).
#   MINUTES=5        how long a clean run must last (default 5)
#   AFTER=600        ticks to keep running after the first damage (default 600 = 30 s)
#   TICKRATE=40      server ticks per second (default 40)
#   EXTRA="-Pautowalk.wild.start=37,-61"   any extra gradle -P arguments (start at an exact x,z to reproduce a stuck spot)
#   AUTOWALK_AVOID=0 / AUTOWALK_FIGHT=0 / AUTOWALK_AVOID_COEF= / AUTOWALK_AVOID_RADIUS=   experiment switches (read by the mod / harness)
cd "$(dirname "$0")/.." || exit 1
tag=${1:?tag}; shift
(( $# )) || { echo "give at least one seed"; exit 1; }
out=build/nightwalk/$tag; mkdir -p $out; rm -f $out/summary.txt $out/*.damage
for seed in "$@"; do
  caffeinate -u -t 2                       # wake a sleeping display: a dark screen means "Failed to locate a primary monitor"
  caffeinate -d -i ./gradlew runClientWorldTest -Pautowalk.seed=$seed -Pautowalk.wild=true -Pautowalk.wild.night=true \
      -Pautowalk.wild.timed=true -Pautowalk.wild.land=true -Pautowalk.distance=3000 -Pautowalk.routes=1 \
      -Pautowalk.timeout=$(( ${MINUTES:-5} * 1200 )) -Pautowalk.tickRate=${TICKRATE:-40} -Pautowalk.wild.afterdamage=${AFTER:-600} -Pautowalk.debug=true ${=EXTRA} \
      > $out/$seed.log 2>&1
  python3 - "$seed" "$out" <<'PY' >> $out/summary.txt
import json,sys
seed,out=sys.argv[1],sys.argv[2]
try:
    r=[json.loads(l) for l in open('build/verify/world.jsonl')][-1]
    print(f"seed {seed}: {r['status']:8} {'PASS' if r['pass'] else 'FAIL'}  damage {r['damage']:.1f}  ticks {r['ticks']}  at {r['x']:.0f},{r['z']:.0f}  {r['reason'][:90]}")
except Exception as e:
    print(f"seed {seed}: no result ({e})")
PY
  echo "  seed $seed: $(grep -o 'UNDERGROUND [0-9.]*% of [0-9]* ticks' $out/$seed.log | tail -1)" >> $out/summary.txt
  grep "autowalk-world\] DAMAGE" $out/$seed.log | sed 's/\[autowalk-world\] //' | cut -c1-300 > $out/$seed.damage
done
echo DONE >> $out/summary.txt
cat $out/summary.txt
