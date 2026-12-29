"""Changes the day again and again where the days lie side by side, with the cards of the next day made ahead or not. Only for this trial.

    python3 -u trial/sides.py emulator-5554 APP.apk OUT measure ROUNDS      how long the frames take
    python3 -u trial/sides.py emulator-5554 APP.apk OUT hurry MINUTES       whether the app closes, for so many minutes in each way
"""
import contextlib
import json
import random
import re
import statistics
import sys
import time
import traceback
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(HERE / "tools/phone"), str(HERE / "tools/speed")]
from emulator import APP, HOME, SCREEN, TEMPORARY, Emulator  # noqa: E402
from walk import days, filled, pictured  # noqa: E402

# While this file is there, the app doesn't make the cards of the next page ahead.
PLAIN = f"{HOME}/files/plain"
WAYS = {"as it is": f"rm -f {PLAIN}", "not ahead": f"touch {PLAIN}"}
BACK, ON = "Dia anterior", "Próximo dia"
PULSE, NIGHTS = "Frequência em repouso", "Sono · média por noite"


class Sides:
    def __init__(self, serial, apk, out):
        self.phone, self.apk, self.out = Emulator(serial), Path(apk), Path(out)
        self.out.mkdir(parents=True, exist_ok=True)
        self.places = {}

    def begin(self, count):
        phone = self.phone
        phone.prepare()
        phone.sh("cmd alarm set-timezone America/Sao_Paulo; settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed; logcat -G 16M")
        days(phone, self.apk, count)
        phone.open()
        phone.settle()

    def nodes(self):
        """What is on the screen, with its place. Android can't describe a screen that is moving."""
        for _ in range(8):
            said = self.phone.sh(f"rm -f {TEMPORARY}.xml; uiautomator dump {TEMPORARY}.xml >/dev/null; cat {TEMPORARY}.xml")
            found = []
            for node in re.findall(r"<node [^>]*>", said):
                words = (re.search(r' text="([^"]*)"', node)[1] or re.search(r' content-desc="([^"]*)"', node)[1]).replace("\u00a0", " ").replace("&#160;", " ")
                left, top, right, bottom = map(int, re.search(r'bounds="\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]"', node).groups())
                if words:
                    found.append((words, (left + right) // 2, (top + bottom) // 2))
            if found:
                return found
            time.sleep(1)
        raise SystemExit("Android doesn't describe the screen")

    def place(self, words, last=False):
        """Where to touch what is called so, or begins so, and what had to be done to have it in sight. It is looked for down the page too."""
        moves = ""
        for _ in range(12):
            # Under the last quarter of a hand's breadth is the bar with the tabs.
            seen = [(name, x, y) for name, x, y in self.nodes() if last or 60 < y < 2050]
            there = [(x, y) for name, x, y in seen if name == words] or [(x, y) for name, x, y in seen if name.startswith(words)]
            if there:
                return *there[-1 if last else 0], moves
            down = "input swipe 540 1500 540 1000 300; sleep 1; "
            self.phone.sh(down)
            moves += down
        pictured(self.phone, self.out / "not-found.png")
        raise SystemExit(f"nothing on the screen is called {words}: {[name for name, *_ in self.nodes()][:60]}")

    def touch(self, words, last=False):
        """Gives back what was done, for the next time."""
        x, y, moves = self.place(words, last)
        tap = f"input tap {x} {y}; sleep 2"
        self.phone.sh(tap)
        return moves + tap

    def opened(self, way, page):
        """The app from nothing, on the page of one day: where its two arrows are."""
        phone = self.phone
        phone.sh(f"am force-stop {APP}; {WAYS[way]}; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; am start -W -n {SCREEN}; sleep 3")
        if page not in self.places:
            way_there = "; ".join([self.touch("Histórico", last=True), self.touch(page), self.touch("Dia")])
            self.places[page] = way_there, self.place(BACK)[:2], self.place(ON)[:2]
            print(f"the way to {page}: {self.places[page]}", flush=True)
        else:
            phone.sh(self.places[page][0])
        return self.places[page][1:]

    def there(self):
        """Whether the page is still that of one day."""
        return any(name == BACK for name, *_ in self.nodes())

    def frames(self, act, rest):
        """Of what [act] sets off: ms that the main thread worked in each frame, and ms from when the frame was due until it was done with it."""
        said = self.phone.sh(f"dumpsys gfxinfo {APP} reset >/dev/null; {act}; sleep {rest}; dumpsys gfxinfo {APP} framestats")
        worked, late = [], []
        for table in re.findall(r"---PROFILEDATA---\s*(Flags.*?)---PROFILEDATA---", said, re.S):
            names, *rows = [line.rstrip(",\r").split(",") for line in table.strip().splitlines()]
            for row in rows:
                due, begun, ended = (int(row[names.index(name)]) for name in ("IntendedVsync", "HandleInputStart", "SyncQueued"))
                if 0 < due <= begun <= ended < 1 << 62:
                    worked.append((ended - begun) / 1e6)
                    late.append((ended - due) / 1e6)
        return worked, late

    def measure(self, way, page, times):
        back, on = self.opened(way, page)
        name_ = "pulse" if page == PULSE else "night"
        figures = {}
        for name, (x, y), rest in (("a day back", back, 1.6), ("back in a hurry", back, 0.35), ("a day on", on, 1.6)):
            longest, total, latest, over, count = [], [], [], [], []
            for _ in range(times):
                worked, late = self.frames(f"input tap {x} {y}", rest)
                if worked:
                    longest.append(max(worked))
                    total.append(sum(worked))
                    latest.append(max(late))
                    over.append(sum(ms > 16.7 for ms in late))
                    count.append(len(worked))
            if not longest:
                raise RuntimeError(f"no frame was drawn for {name}")
            name = f"{name_}, {name}"
            figures[f"{name}: longest work in a frame ms"] = round(statistics.median(longest), 1)
            figures[f"{name}: longest of all ms"] = round(max(longest), 1)
            figures[f"{name}: all work ms"] = round(statistics.median(total), 1)
            figures[f"{name}: latest frame ms"] = round(statistics.median(latest), 1)
            figures[f"{name}: frames late"] = round(statistics.mean(over), 1)
            figures[f"{name}: frames"] = round(statistics.mean(count), 1)
        worked = []
        for throw in ["input swipe 540 1750 540 650 60", "input swipe 540 650 540 1750 60"] * 4:
            worked += self.frames(throw, 1.3)[0]
        figures[f"{name_}, thrown: longest work in a frame ms"] = round(max(worked), 1)
        figures[f"{name_}, thrown: frames over 8.3 ms"] = sum(ms > 8.3 for ms in worked)
        figures[f"{name_}, thrown: frames"] = len(worked)
        if not self.there():
            pictured(self.phone, self.out / f"elsewhere-{way.replace(' ', '-')}-{name_}.png")
            raise RuntimeError(f"it is no longer on the page of one day: {[name for name, *_ in self.nodes()][:40]}")
        return figures

    def crashes(self):
        return self.phone.adb("logcat", "-b", "crash", "-v", "time", "-d")

    def hurry(self, way, minutes):
        """
        Presses without waiting for the page to rest, over days that this app has not read yet, from the start again and again. Every other time
        the phone is full, as it was when this was seen.
        """
        phone, chance = self.phone, random.Random(7)
        phone.adb("logcat", "-b", "crash", "-c")
        closed = {"with room": 0, "full": 0}
        presses = dict(closed)
        end, turn = time.monotonic() + minutes * 60, 0
        while time.monotonic() < end:
            state, page = "full" if turn % 4 > 1 else "with room", PULSE if turn % 2 == 0 else NIGHTS
            turn += 1
            with filled(phone) if state == "full" else contextlib.nullcontext():
                (x, y), (ox, oy) = self.opened(way, page)
                before = phone.sh(f"pidof {APP}").strip()
                line = []
                for step in range(100):
                    wait = chance.choice((0, 0.02, 0.05, 0.1, 0.15, 0.2, 0.3, 0.5))
                    line.append(f"input tap {ox} {oy}; sleep {wait:g}" if step % 9 == 8 else f"input tap {x} {y}; sleep {wait:g}")
                phone.sh("; ".join(line))
                presses[state] += len(line)
                after = phone.sh(f"pidof {APP}").strip()
                if before and after != before:
                    closed[state] += 1
                    print(f"   closed, {state}, {page}, after {sum(presses.values())} presses in all", flush=True)
                elif not self.there():
                    pictured(phone, self.out / f"elsewhere-{turn}.png")
                    print(f"   not on the page of a day any more, {state}, {page}: {[name for name, *_ in self.nodes()][:25]}", flush=True)
        said = self.crashes()
        (self.out / f"crashes-{way.replace(' ', '-')}.txt").write_text(said, encoding="utf-8")
        for block in re.split(r"(?m)^(?=.*FATAL EXCEPTION)", said)[1:]:
            lines = [re.sub(r"^.*?AndroidRuntime[^:]*: ", "", line) for line in block.splitlines()]
            print("\n".join(f"      {line[:200]}" for line in lines[:14]), flush=True)
        return {"presses": presses, "closed": closed}


def main():
    serial, apk, out, what, much = sys.argv[1:6]
    sides = Sides(serial, apk, out)
    sides.begin(400 if what == "hurry" else 120)
    if what == "hurry":
        for way in WAYS:
            print(f"\n===== {way}", flush=True)
            print(way, json.dumps(sides.hurry(way, float(much))), flush=True)
        return
    all_figures = {way: [] for way in WAYS}
    for turn in range(int(much)):
        for page in (PULSE, NIGHTS):
            for way in list(WAYS)[:: -1 if turn % 2 else 1]:
                try:
                    figures = sides.measure(way, page, 8)
                except Exception:
                    traceback.print_exc(file=sys.stdout)
                    print(sides.crashes()[-3000:], flush=True)
                    continue
                if turn == 0:
                    pictured(sides.phone, sides.out / f"{way.replace(' ', '-')}-{'pulse' if page == PULSE else 'night'}.png")
                all_figures[way].append(figures)
                print(json.dumps({"way": way, "turn": turn, **figures}, ensure_ascii=False), flush=True)
    print("\nThe median of the rounds, with the lowest and the highest")
    for name in dict.fromkeys(name for all_ in all_figures.values() for one in all_ for name in one):
        print(f"{name:52}", *(f"{way}: {statistics.median(v):g} ({min(v):g} to {max(v):g})".ljust(40) for way in WAYS if (v := [one[name] for one in all_figures[way] if name in one])), flush=True)


if __name__ == "__main__":
    main()
