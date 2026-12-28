#!/usr/bin/env bash
# The APK that was published from the first of these commits that has one, because each merge ends the publication of the one before. Beside it, in
# app.tools, the tools of that commit, whose made-up days fit its tables. And, if asked for, what R8 wrote beside it, which says where in the code
# each line of a stack trace is.
#
#   git rev-list --first-parent -n 50 origin/main | tools/phone/published.sh app.apk [mapping.txt]
set -euo pipefail
releases="https://github.com/${GITHUB_REPOSITORY:-ChrnX0/Health-Traxk}/releases/download"
while read -r commit; do
  if said="$(curl -fsSL --retry 3 -o "$1" "$releases/debug-$commit/Health-Traxk-debug.apk" 2>&1)"; then
    git log -1 --format="$1: %h of %cs, %s" "$commit"
    rm -rf "${1%.apk}.tools"
    mkdir "${1%.apk}.tools"
    git archive "$commit:tools" | tar -x -C "${1%.apk}.tools"
    # What was published before R8 took part has no such file.
    [ -z "${2:-}" ] || curl -fsSL --retry 3 "$releases/debug-$commit/mapping.txt.gz" 2> /dev/null | gunzip > "$2" 2> /dev/null || rm -f "$2"
    exit 0
  fi
done
echo "None of these commits was published. For the last one GitHub said: ${said:-nothing}" >&2
exit 1
