#!/usr/bin/env python3
"""Divides the app's tests among GitHub's machines by what they took in the last checks, and in the end checks that each ran once.

    python3 tools/ci/test_parts.py divide TIMES
    python3 tools/ci/test_parts.py check REPORTS PARTS

TIMES has the artifacts "test-times" of the last checks, as GitHub gives them. Of the division, "list" is what app/build.gradle.kts reads
in app/test-parts.txt, and "parts" are the numbers of all of them, the last one included, which has every class that the list doesn't name.

REPORTS has Gradle's XML reports: tests-all from `--test-dry-run`, which lists every test, and tests-1, tests-2... from PARTS. What each
class took goes to test-times.json, for the next checks.
"""
import json
import sys
from collections import Counter
from datetime import datetime, timedelta
from pathlib import Path
from random import Random
from statistics import mean, median
from xml.etree import ElementTree
from zipfile import ZipFile, is_zipfile

SOURCES = Path("app/src/test/kotlin")
# As in app/build.gradle.kts.
PROCESSES = 3
# In seconds. With tests for five minutes a part ends together with lint, which the check waits for too.
ENOUGH = 300
MOST_PARTS = 8


def divide(times):
    seconds = expected(times)
    for parts in range(2, MOST_PARTS + 1):
        listed, longest = share_out(seconds, parts)
        if longest <= max(ENOUGH, *seconds.values()):
            break
    print(f"parts={json.dumps(list(range(1, parts + 1)))}")
    print("list<<END")
    for number, names in enumerate(listed, 1):
        for name in names:
            print(number, name.rpartition(".")[2])
    print("END")
    print(f"{len(seconds)} classes, {sum(seconds.values()) / 60:.0f} min in all, the longest part {longest / 60:.1f} min", file=sys.stderr)
    return True


def expected(times):
    """The seconds that each class of these files takes: the middle one of its last times, and for a new one the average of the others."""
    checks = []
    for file in filter(is_zipfile, times.iterdir()):
        with ZipFile(file) as artifact:
            checks.append(json.loads(artifact.read("test-times.json")))
    files = {".".join(file.relative_to(SOURCES).with_suffix("").parts): file.read_text() for file in SOURCES.rglob("*.kt")}
    everything = "\n".join(files.values())
    known = {name: median(check[name] for check in checks if name in check) for name in set().union(*checks)
             if f"class {name.rpartition('.')[2]}" in everything}
    average = mean(known.values()) if known else 14
    return {name: average for name, text in files.items() if "@Test" in text} | known


def share_out(seconds, parts):
    """The classes of every part but the last, and how long the longest part takes.

    Gradle deals the classes of a part to its processes in turns, by their names and whatever they take, so that one more moves all those
    after it to another process. The order they are handed out in changes a lot: this takes the best of a hundred.
    """
    draw, slowest, listed, longest = Random(0), max(seconds.values()), None, float("inf")
    for _ in range(100):
        order = sorted(seconds, key=lambda name: seconds[name] * draw.uniform(.6, 1), reverse=True)
        while longest > slowest and (found := hand_out(order, seconds, parts, max(longest - 1, slowest))):
            listed, longest = found
    return listed, longest


def hand_out(order, seconds, parts, limit):
    """Each class in the part that it makes the least longer, until the last part can take the rest too without going over the limit.

    How Gradle deals the classes of the last part can't be told, because it goes through the files that have no tests as well: that took up
    to 1.2 times as long as equal shares.
    """
    listed, rest = [[] for _ in range(parts - 1)], sum(seconds.values())
    for name in order:
        if rest / PROCESSES * 1.2 <= limit:
            return listed, max(rest / PROCESSES * 1.2, *seconds.values(), *(length(names, seconds) for names in listed))
        lengths = [length([*names, name], seconds) for names in listed]
        if min(lengths) <= limit:
            listed[lengths.index(min(lengths))].append(name)
            rest -= seconds[name]


def length(names, seconds):
    """How long the listed classes of a part take together."""
    return max(sum(seconds[name] for name in sorted(names)[first::PROCESSES]) for first in range(PROCESSES))


def check(folder, parts):
    listed = {(test.get("classname"), test.get("name")) for report in reports(folder / "tests-all") for test in report.iter("testcase")}
    ran, failed, seconds = Counter(), [], {}
    for part in json.loads(parts):
        ends = []
        for report in reports(folder / f"tests-{part}"):
            seconds[report.get("name")] = float(report.get("time"))
            began = datetime.fromisoformat(report.get("timestamp"))
            ends += [began, began + timedelta(seconds=float(report.get("time")))]
            for test in report.iter("testcase"):
                name = (test.get("classname"), test.get("name"))
                ran[name] += 1
                if test.find("failure") is not None or test.find("error") is not None:
                    failed.append(name)
        print(f"Part {part}: {len(ends) // 2} classes in {(max(ends) - min(ends)).total_seconds() / 60:.1f} min" if ends else f"Part {part}: nothing")
    Path("test-times.json").write_text(json.dumps(seconds))

    problems = [("Failed", failed), ("Not run", listed - ran.keys()), ("Run twice", [name for name, times in ran.items() if times > 1])]
    for problem, names in problems:
        for name in sorted(names):
            print(f"::error::{problem}: {name[0]} > {name[1]}")
    print(f"\n{len(listed)} tests listed, {len(ran)} run")
    return bool(listed) and not any(names for _, names in problems)


def reports(folder):
    """One report for each class."""
    return [ElementTree.parse(file).getroot() for file in sorted(folder.rglob("*.xml"))]


if __name__ == "__main__":
    command, folder, *rest = sys.argv[1:]
    sys.exit(0 if {"divide": divide, "check": check}[command](Path(folder), *rest) else 1)
