#!/bin/bash
# tour.sh SCRIPT OUTDIR [DB]: draws the screens SCRIPT names into OUTDIR. See README.md.
set -u
cd "$(dirname "$0")/../.."
export TOUR=$(realpath "$1") TOUR_OUT=$(realpath -m "$2") TOUR_DB=${3:+$(realpath "$3")} TZ=America/Sao_Paulo
mkdir -p "$TOUR_OUT"
./gradlew :app:testDebugUnitTest --tests '*ScreenTour*' --rerun --console=plain -i | grep -E "TOUR|DUMP|^e: |BUILD|FAILED"
