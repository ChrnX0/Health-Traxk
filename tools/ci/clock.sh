#!/bin/bash
# Makes a clock for the tests, to run them as if it were another day or hour in São Paulo, and says where it is. On Linux:
#   ./gradlew :app:testDebugUnitTest -PtestClock="$(tools/ci/clock.sh '06:29 saturday')" --tests '*UsualTest'
# It takes what "date -d" takes, also "2026-12-31 23:40". Each process of the tests starts at that very minute.
set -e
at="$(TZ=America/Sao_Paulo date -d "${1:?the day and hour}" +%s)"
clock="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/test-clock-$at.so"
gcc -shared -fPIC -O2 -Wall -DSTARTS_AT="$at" -o "$clock" "$(dirname "$0")/clock.c" -ldl
echo "$clock"
