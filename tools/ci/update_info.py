"""Tells the apps already installed of the version that is being published: where it is, and what each commit changed (AppUpdater reads it).

    python3 tools/ci/update_info.py Health-Traxk-debug.apk 100283 build.100283+8ff79c6 COMMIT > update.json

The app looks in the list for the commit it was built from. What stands before it is what it doesn't have yet, told by the title of each pull
request. A commit that changes nothing in the app is listed without a text.
"""
import argparse
import hashlib
import json
import re
import subprocess
import sys
from pathlib import Path

RELEASES = "https://github.com/ChrnX0/Health-Traxk/releases/download"
# How far back an app may be and still be told only what it lacks. The clone has to hold one more: git can't tell what the last one it has changed.
LAST = 200
# What the APK is made of.
MADE_OF = re.compile(
    r"(app|protocol)/src/(main|published)/|(\w+/)?build\.gradle\.kts$|gradle/libs\.versions\.toml$|bandapp/(?!README)|tools/build-band-apps\.sh$",
)
# The titles that Dependabot gives its own.
LIBRARY = re.compile(r"(Bump|Update) \S+ (requirement )?from |Bump the \S+ group")


def text(title):
    return "Bibliotecas atualizadas" if LIBRARY.match(title) else re.sub(r" \(#\d+\)$", "", title)


def commits(newest):
    log = subprocess.run(
        ["git", "-c", "core.quotePath=off", "log", f"-{LAST}", "--first-parent", "--diff-merges=first-parent", "--no-renames", "--name-only",
         "--format=%x00%H%x00%P%x00%s", newest],
        check=True, capture_output=True, encoding="utf-8",
    ).stdout.split("\0")[1:]
    for commit, parents, rest in zip(log[::3], log[1::3], log[2::3]):
        title, *files = rest.splitlines()
        # Where the clone ends, or the history begins: it would look as if this one had made everything.
        if parents:
            yield {"id": commit[:7]} | ({"text": text(title)} if any(map(MADE_OF.match, files)) else {})


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apk", type=Path)
    parser.add_argument("code", type=int)
    parser.add_argument("name")
    parser.add_argument("commit")
    given = parser.parse_args()
    content = given.apk.read_bytes()
    told = {
        "versionCode": given.code,
        "versionName": given.name,
        # Of the release that never changes: in the one that everyone has a link to, another APK may take its place during a download.
        "url": f"{RELEASES}/debug-{given.commit}/{given.apk.name}",
        "sha256": hashlib.sha256(content).hexdigest(),
        "size": len(content),
        "commits": list(commits(given.commit)),
    }
    sys.stdout.buffer.write(json.dumps(told, ensure_ascii=False, indent=1).encode() + b"\n")


if __name__ == "__main__":
    main()
