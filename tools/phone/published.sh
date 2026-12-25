#!/usr/bin/env bash
# The APK that was published from the first of these commits that has one, because each merge ends the publication of the one before.
#
#   git rev-list --first-parent -n 50 origin/main | tools/phone/published.sh app.apk [mapping.txt]
set -euo pipefail
while read -r commit; do
  if gh release download "debug-$commit" -p Health-Traxk-debug.apk -O "$1" 2>/dev/null; then
    [ -z "${2:-}" ] || gh release download "debug-$commit" -p mapping.txt.gz -O - | gunzip > "$2"
    git log -1 --format="$1: %h of %cs, %s" "$commit"
    exit 0
  fi
done
echo "None of these commits was published." >&2
exit 1
