#!/bin/bash
# band.sh FOLDER: puts the simulated band of the tests on the Bluetooth that the emulators of this computer share, and leaves it there. In FOLDER
# go its Python, the keys of the phones it was paired with and what the band and its radio say. See README.md.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"; mkdir -p "$1"; to="$(cd "$1" && pwd)"
cd "$here/../.."
[ -x "$to/python/bin/python" ] || { python3 -m venv "$to/python"; "$to/python/bin/pip" install -q --disable-pip-version-check 'bumble[android]==0.0.236'; }
./gradlew -q -I tools/phone/band.gradle :app:bandOutside
# In the time zone that walk.py gives the phone: the band dates by it what it writes down.
nohup java -Xmx400m -Duser.timezone=America/Sao_Paulo @app/build/band.args club.touchtech.openmemeband.data.BandOutside 9544 9545 > "$to/band.txt" 2>&1 & band=$!
nohup "$to/python/bin/python" -u tools/phone/radio.py "$to/keys.json" > "$to/radio.txt" 2>&1 & radio=$!
while kill -0 $band && kill -0 $radio; do
  grep -q ready "$to/band.txt" && grep -q 'on the air' "$to/radio.txt" && exit 0
  [ $SECONDS -lt 300 ] || break
  sleep 0.5
done 2> /dev/null
kill $band $radio 2> /dev/null || true
tail -n 30 "$to/band.txt" "$to/radio.txt"
exit 1
