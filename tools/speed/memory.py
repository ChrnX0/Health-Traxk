"""Where the memory of versions of the app goes, on an emulator with a year of data. Beside emulator.py.

    python3 memory.py emulator-5600 health.db before.apk after.apk

The oldest version comes first, as there. Of each one: Android's own account of its memory just opened, after its tabs were scrolled and a minute after
leaving it; and how many objects of each class it holds just opened and after use, with what the last version has more than the first. Of the last one,
too, where the processor goes the first time that it opens what the oldest one left. All of it stays in the folder memoria.
"""
import re
import struct
import sys
import time
from collections import Counter
from pathlib import Path

from emulator import APP, SCREEN, TABS, TEMPORARY, Emulator

SUMMARY = ["Java Heap", "Native Heap", "Code", "Stack", "Graphics", "Private Other", "System", "TOTAL PSS"]
SIZES = {2: 4, 4: 1, 5: 2, 6: 4, 7: 8, 8: 1, 9: 2, 10: 4, 11: 8}
KINDS = {4: "boolean", 5: "char", 6: "float", 7: "double", 8: "byte", 9: "short", 10: "int", 11: "long"}


def held(path):
    """Of each class, in the app's own heap: how many objects there are and their bytes."""
    data = memoryview(Path(path).read_bytes())
    at = bytes(data[:64]).index(0) + 1
    wide = struct.unpack_from(">I", data, at)[0]
    at += 12
    one = {4: ">I", 8: ">Q"}[wide]

    def ident(where):
        return struct.unpack_from(one, data, where)[0]

    texts, names, count, size = {}, {}, Counter(), Counter()
    heap = "app"
    while at < len(data):
        tag, _, length = struct.unpack_from(">BII", data, at)
        at += 9
        end = at + length
        if tag == 0x01:
            texts[ident(at)] = bytes(data[at + wide:end]).decode("utf-8", "replace")
        elif tag == 0x02:
            names[ident(at + 4)] = ident(at + 8 + wide)
        elif tag in (0x0C, 0x1C):
            while at < end:
                kind = data[at]
                at += 1
                if kind in (0xFF, 0x05, 0x07, 0x89, 0x8A, 0x8B, 0x8C, 0x8D, 0x90):
                    at += wide
                elif kind == 0x01:
                    at += 2 * wide
                elif kind in (0x02, 0x03, 0x08, 0x8E):
                    at += wide + 8
                elif kind in (0x04, 0x06):
                    at += wide + 4
                elif kind == 0xFE:
                    heap = texts.get(ident(at + 4), "?")
                    at += 4 + wide
                elif kind == 0x20:
                    at += 7 * wide + 8
                    for of in range(3):
                        entries = struct.unpack_from(">H", data, at)[0]
                        at += 2
                        for _ in range(entries):
                            at += 2 if of == 0 else wide
                            typed = data[at]
                            at += 1
                            if of < 2:
                                at += wide if typed == 2 else SIZES[typed]
                elif kind == 0x21:
                    of, length = ident(at + wide + 4), struct.unpack_from(">I", data, at + 2 * wide + 4)[0]
                    at += 2 * wide + 8 + length
                    if heap == "app":
                        count[of] += 1
                        size[of] += length
                elif kind == 0x22:
                    entries, of = struct.unpack_from(">I", data, at + wide + 4)[0], ident(at + wide + 8)
                    at += 2 * wide + 8 + entries * wide
                    if heap == "app":
                        count[of] += 1
                        size[of] += entries * wide
                elif kind == 0x23:
                    entries, typed = struct.unpack_from(">IB", data, at + wide + 4)
                    at += wide + 9 + entries * SIZES[typed]
                    if heap == "app":
                        count[KINDS[typed] + "[]"] += 1
                        size[KINDS[typed] + "[]"] += entries * SIZES[typed]
                else:
                    raise SystemExit(f"{path}: 0x{kind:02x} isn't known, at {at}")
        at = end
    return {of if isinstance(of, str) else texts.get(names.get(of), "?"): (count[of], size[of]) for of in count}


def compare(what, before, after):
    print(f"\n{what}: {sum(b for _, b in before.values()) / 1e6:.1f} MB in {sum(n for n, _ in before.values())} objects before, "
          f"{sum(b for _, b in after.values()) / 1e6:.1f} MB in {sum(n for n, _ in after.values())} after")
    none = (0, 0)
    for of in sorted(before.keys() | after.keys(), key=lambda of: -abs(after.get(of, none)[1] - before.get(of, none)[1]))[:45]:
        (n0, b0), (n1, b1) = before.get(of, none), after.get(of, none)
        print(f"  {(b1 - b0) / 1000:+9.0f} kB  {n0:7} -> {n1:7}  {of}")


def main():
    serial, database, *apks = sys.argv[1:]
    if not serial.startswith("emulator-"):
        raise SystemExit("only on an emulator: this erases what the app has stored")
    out = Path("memoria")
    out.mkdir(exist_ok=True)
    e = Emulator(serial)
    e.prepare()
    e.install(apks[0])
    e.fill(Path(database))
    e.open()
    e.settle()
    e.keep()
    accounts, heaps = {}, {}

    def look(apk, when, turn):
        said = e.sh(f"dumpsys meminfo {APP}")
        (out / f"{Path(apk).stem}-{when}-{turn}.txt").write_text(said, encoding="utf-8")
        figures = {name: int(re.search(re.escape(name) + r":\s+(\d+)", said)[1]) / 1024 for name in SUMMARY}
        accounts.setdefault((when, apk), []).append(figures)

    def dump(apk, when):
        e.sh(f"rm -f {TEMPORARY}.hprof; am dumpheap -g {APP} {TEMPORARY}.hprof; sleep 15")
        file = out / f"{Path(apk).stem}-{when}.hprof"
        e.adb("pull", f"{TEMPORARY}.hprof", file)
        heaps[when, apk] = held(file)

    def profile(apk):
        """In place of the first opening."""
        e.sh(f"am force-stop {APP}; am start -W -n {SCREEN}; simpleperf record -p $(pidof {APP}) -e cpu-clock -f 500 -g --duration 15 -o {TEMPORARY}.perf")
        said = e.sh(f"simpleperf report -i {TEMPORARY}.perf --children --sort symbol --percent-limit 1 | cut -c1-220")
        (out / f"{Path(apk).stem}-first.txt").write_text(said, encoding="utf-8")

    for turn, order in enumerate((apks, apks[::-1])):
        for apk in order:
            e.install(apk)
            e.restore()
            if turn == 0 and apk == apks[-1]:
                profile(apk)
            else:
                e.open()
            e.settle()
            e.open()
            time.sleep(20)
            look(apk, "opened", turn)
            places = e.tabs()
            for tab in TABS[:-1]:
                if tab in places:
                    e.scroll(places[tab])
            look(apk, "used", turn)
            e.sh("input keyevent KEYCODE_HOME; sleep 60")
            look(apk, "left", turn)
            if turn == 0:
                dump(apk, "left")
                e.open()
                time.sleep(20)
                dump(apk, "opened")
            print(f"{apk}, turn {turn + 1}: done", flush=True)
    for when in ("opened", "used", "left"):
        print(f"\n{when}, in MB")
        for name in SUMMARY:
            print(f"  {name:14}", *(f"{Path(apk).stem}: " + " ".join(f"{figures[name]:6.1f}" for figures in accounts[when, apk]) for apk in apks), sep="   ")
    for when in ("opened", "left"):
        compare(when, heaps[when, apks[0]], heaps[when, apks[-1]])


if __name__ == "__main__":
    main()
