#!/bin/zsh
# Creeper sandbox: 1-4 hunting creepers x 3 layouts x 2 repeats, real speed, autowalk 110 blocks, no armor; counts explosion hits. A/B: AUTOWALK_CREEPER=0 turns the run-away reflex off.
cd "$(dirname "$0")/.." || exit 1
tag=${1:?tag}; mkdir -p build/skel; out=build/skel/$tag.log
caffeinate -u -t 2
AUTOWALK_ONLY=creep_ caffeinate -d -i ./gradlew runClientSelfTest -Pautowalk.featuretest=true -Pautowalk.debug=true > $out 2>&1
grep -E "autowalk-travel\] SKELETON" $out | sed 's/.*autowalk-travel\] //'
grep -E "autowalk-travel\] creep" $out | sed 's/.*autowalk-travel\] //' | awk '{print $2,$3,$4,$5}' | tr '\n' ';'; echo
