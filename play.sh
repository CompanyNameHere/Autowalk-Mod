#!/usr/bin/env bash
# Launch the game for hands-on trying. First run creates a peaceful survival world (seed 20261016, a frozen ocean spawn);
# later runs reopen it. You drive; a cheat-sheet appears in chat. See PLAY.md.
cd "$(dirname "$0")"
exec ./gradlew --console=plain runClientPlay "$@"
