#!/bin/zsh
# Arrow sandbox: 1-4 skeletons x 3 layouts x 2 repeats on a flat night world at REAL speed (20 TPS; a faster server skews the result), counts arrow hits
# while autowalking 110 blocks east, no armor. About 8-9 minutes.   tools/skelsandbox.sh <tag>      A/B: AUTOWALK_DODGE=0 turns the dodge off
cd "$(dirname "$0")/.." || exit 1
tag=${1:?tag}; mkdir -p build/skel; out=build/skel/$tag.log
caffeinate -u -t 2
AUTOWALK_ONLY=skel_ caffeinate -d -i ./gradlew runClientSelfTest -Pautowalk.featuretest=true -Pautowalk.debug=true > $out 2>&1
grep -E "autowalk-travel\] SKELETON" $out | sed 's/.*autowalk-travel\] //'
