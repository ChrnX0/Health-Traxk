#!/usr/bin/env bash
# The APK that was published from the first of these commits that has one, because each merge ends the publication of the one before.
#
#   git rev-list --first-parent -n 50 origin/main | tools/phone/published.sh app.apk
set -euo pipefail
releases="https://github.com/${GITHUB_REPOSITORY:-ChrnX0/Health-Traxk}/releases/download"
while read -r commit; do
  if said="$(curl -fsSL --retry 3 -o "$1" "$releases/debug-$commit/Health-Traxk-debug.apk" 2>&1)"; then
    git log -1 --format="$1: %h of %cs, %s" "$commit"
    exit 0
  fi
done
echo "None of these commits was published. For the last one GitHub said: ${said:-nothing}" >&2
exit 1
