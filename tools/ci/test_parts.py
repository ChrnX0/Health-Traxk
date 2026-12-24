#!/usr/bin/env python3
"""Checks that the parts GitHub divides the tests into ran every one of them once, and prints app/test-parts.txt again.

    python3 tools/ci/test_parts.py FOLDER

FOLDER has Gradle's XML reports: tests-all from `--test-dry-run`, which lists every test, and tests-1, tests-2... from the parts.
"""
import sys
from collections import Counter
from datetime import datetime, timedelta
from itertools import count
from pathlib import Path
from xml.etree import ElementTree

# As in app/build.gradle.kts.
PROCESSES = 3


def main(folder):
    listed = {(test.get("classname"), test.get("name")) for report in reports(folder / "tests-all") for test in report.iter("testcase")}
    ran, failed, seconds = Counter(), [], {}
    parts = sorted(folder.glob("tests-[0-9]*"))
    for part in parts:
        ends = []
        for report in reports(part):
            seconds[report.get("name")] = float(report.get("time"))
            began = datetime.fromisoformat(report.get("timestamp"))
            ends += [began, began + timedelta(seconds=float(report.get("time")))]
            for test in report.iter("testcase"):
                name = (test.get("classname"), test.get("name"))
                ran[name] += 1
                if test.find("failure") is not None or test.find("error") is not None:
                    failed.append(name)
        print(f"{part.name}: {len(ends) // 2} classes in {(max(ends) - min(ends)).total_seconds() / 60:.1f} min" if ends else f"{part.name}: nothing")

    if seconds:
        print("\napp/test-parts.txt with the times of this run:")
        for part, name in divide(seconds, len(parts)):
            print(part, name.rpartition(".")[2])

    problems = [("Failed", failed), ("Not run", listed - ran.keys()), ("Run twice", [name for name, times in ran.items() if times > 1])]
    for problem, names in problems:
        for name in sorted(names):
            print(f"::error::{problem}: {name[0]} > {name[1]}")
    print(f"\n{len(listed)} tests listed, {len(ran)} run")
    return bool(listed) and not any(names for _, names in problems)


def reports(folder):
    """One report for each class."""
    return [ElementTree.parse(file).getroot() for file in sorted(folder.rglob("*.xml"))]


def divide(seconds, parts):
    """The slowest classes, each in the part that it makes the least longer, until the last part can take the rest in the same time.

    Gradle deals the classes of a part to its processes in turns, by their names and whatever they take. How it deals those of the last
    part can't be told, because it goes through the files that have no tests as well: that took up to 1.2 times as long as equal shares.
    """
    slowest = sorted(seconds, key=seconds.get, reverse=True)
    for limit in count(int(seconds[slowest[0]])):
        listed, rest = [[] for _ in range(parts - 1)], sum(seconds.values())
        for name in slowest:
            if rest / PROCESSES * 1.2 <= limit:
                part = {name: number for number, names in enumerate(listed, 1) for name in names}
                return [(part[name], name) for name in slowest if name in part]
            lengths = [length(names + [name], seconds) for names in listed]
            shortest = min(lengths, default=limit + 1)
            if shortest <= limit:
                listed[lengths.index(shortest)].append(name)
                rest -= seconds[name]


def length(names, seconds):
    """How long the listed classes of a part take together."""
    return max(sum(seconds[name] for name in sorted(names)[first::PROCESSES]) for first in range(PROCESSES))


if __name__ == "__main__":
    sys.exit(0 if main(Path(sys.argv[1])) else 1)
