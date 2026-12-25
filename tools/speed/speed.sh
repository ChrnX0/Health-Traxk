#!/bin/bash
# speed.sh figures|pages|sync DB OUT [PAGES]: measures the app over the years in DB and writes the results to OUT. See README.md.
set -eu
cd "$(dirname "$0")/../.."
export SPEED_DB=$(realpath "$2") SPEED_OUT=$(realpath -m "$3") SPEED_ONLY=${4:-} TZ=America/Sao_Paulo
mkdir -p "$(dirname "$SPEED_OUT")"
./gradlew :app:testDebugUnitTest --tests "*SpeedMeter.$1" --rerun --console=plain -q
if [ "$1" = figures ]; then wc -l "$SPEED_OUT"; else cat "$SPEED_OUT"; fi
