#!/bin/zsh
# tools/grimrun.sh <tag> <course 0|1|2|5|6> <attempts> [extra gradle -P args]: walks a parkour course on the local Paper + GrimAC server
# (server/ running, courses built with tools/grimcourse.py at x0=0 y0=200 z0=440+40*course; course 0 = a 100x11 stone floor at y 199, z 395-405).
# YAW=90 starts facing away from the course (a big flick first). Writes build/grim/<tag>.client.log (client, incl. [autowalk-join] results) and build/grim/<tag>.grim.log (server lines during the run).
cd "$(dirname "$0")/.."
tag=$1; course=$2; n=$3; shift 3
mkdir -p build/grim
if [[ $course == 0 ]]; then start="1.5 200 401.5"; goal="99 200 401"
else
  start=$(python3 tools/grimcourse.py info $course 0 200 $((440 + course * 40)) | awk '/start/{print $2,$3,$4}')
  goal=$(python3 tools/grimcourse.py info $course 0 200 $((440 + course * 40)) | awk '/goal/{print $2,$3,$4}')
fi
cmd="autowalk debug on;autowalk parkour ${PARKOUR:-on}"
for i in $(seq $n); do cmd="$cmd;tp @s $start ${YAW:--90} 0;wait 40;autowalk goto $(echo $goal | awk "{print \$1,\$3,\$2}");waitwalk;wait 10"; done
cmd="$cmd;wait 40;quit"
from=$(wc -l < server/server.log)
caffeinate -u -t 2
caffeinate -d -i ./gradlew --console=plain runClientPlay -Pautowalk.server=127.0.0.1:25565 "-Pautowalk.joincmd=$cmd" "$@" > build/grim/$tag.client.log 2>&1 &
gpid=$!
limit=$((240 + n * 75)); t=0  # seconds: a hung client is killed
while kill -0 $gpid 2>/dev/null && (( t < limit )); do sleep 5; t=$((t + 5)); done
if kill -0 $gpid 2>/dev/null; then
  echo "   (time limit: killing the client)"
  pkill -f "fml.modFolders=autowalk%%$PWD/build" ; sleep 5; kill $gpid 2>/dev/null
fi
wait $gpid 2>/dev/null
tail -n +$((from + 1)) server/server.log > build/grim/$tag.grim.log
echo "== $tag course $course: $(grep -h '\[autowalk-join\]' build/grim/$tag.client.log | sed 's/.*walk ended //' | cut -d' ' -f1-4 | tr '\n' ';')"
echo "   grim lines: $(grep -c 'failed\|Grim' build/grim/$tag.grim.log)  by check: $(grep -o 'failed [A-Za-z]*' build/grim/$tag.grim.log | sort | uniq -c | tr '\n' ' ')"
