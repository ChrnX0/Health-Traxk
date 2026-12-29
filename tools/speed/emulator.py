"""Compares versions of the app on an emulator with years of data: installing, opening, scrolling and memory. See README.md.

    python3 emulator.py emulator-5600 health.db before.apk after.apk [--rounds 3]

The oldest version comes first: every one of them starts from the data that it leaves once it has done all that it does with data it
has not seen before. The versions take turns, so what the computer does meanwhile weighs on all alike. The emulator has to allow
`adb root` (an image without Google Play).
"""
import argparse
import json
import os
import re
import statistics
import subprocess
import time
from pathlib import Path

APP = "com.healthtraxk.app.debug"
HOME = f"/data/data/{APP}"
SCREEN = f"{APP}/club.touchtech.openmemeband.MainActivity"
TEMPORARY = "/data/local/tmp/speed"
TABS = ["Hoje", "Histórico", "Saúde", "Treinos", "Controle"]
# A version of before the end of 2026 may be one of those compared, and hasn't got these.
NEW = {"Saúde"}
# Down the page and up again, as fast as a finger throws it, on a screen of 1080 by 2340. Only down, and a short page stays at its end.
THROWS = ["input swipe 540 1750 540 650 60", "input swipe 540 650 540 1750 60"] * 6
# An app that uses less of a processor than this has nothing left to do.
CALM = 0.08


class Emulator:
    def __init__(self, serial):
        self.serial = serial

    def adb(self, *arguments):
        done = subprocess.run([os.environ.get("ADB", "adb"), "-s", self.serial, *map(str, arguments)], capture_output=True, timeout=900)
        return (done.stdout + done.stderr).decode("utf-8", "replace")

    def sh(self, line):
        return self.adb("shell", line)

    def prepare(self):
        """No network, or the notice of a new version would cover the screen."""
        self.adb("root")
        self.adb("wait-for-device")
        self.sh("svc wifi disable; svc data disable; svc power stayon true; wm size 1080x2340; wm density 450")

    def install(self, apk):
        """From nothing. Android compiles the app here, so the time says what that costs."""
        self.sh(f"am force-stop {APP}")
        self.adb("uninstall", APP)
        self.adb("push", apk, f"{TEMPORARY}.apk")
        said = self.sh(f"t=$(date +%s%3N); pm install -t -g {TEMPORARY}.apk; echo took $(( $(date +%s%3N) - t ))")
        if "Success" not in said:
            raise SystemExit(f"{apk} was not installed: {said[-400:]}")
        self.sh(f"cmd locale set-app-locales {APP} --user 0 --locales pt-BR")
        state = re.search(re.escape(f"[{APP}]") + r".*?\[status=([^\]]+)\]", self.sh("dumpsys package dexopt"), re.S)
        return int(re.search(r"took (\d+)", said)[1]), state[1] if state else "?"

    def fill(self, database):
        """The app of someone with a paired band and years of data."""
        self.sh(f"mkdir -p {HOME}/files/datastore {HOME}/databases {HOME}/shared_prefs")
        self.adb("push", database, f"{HOME}/databases/health.db")
        band = Path(f"{database}.band")
        band.write_bytes(preferences(address="02:00:00:00:00:01", name="Xiaomi Smart Band 10 TEST"))
        self.adb("push", band, f"{HOME}/files/datastore/band.preferences_pb")
        band.unlink()
        self.sh(f"""echo '<map><boolean name="skipped" value="true" /></map>' > {HOME}/shared_prefs/setup.xml""")
        self.own()

    def keep(self):
        self.sh(f"am force-stop {APP}; cd {HOME} && tar cf {TEMPORARY}.tar databases files shared_prefs")

    def restore(self):
        self.sh(f"am force-stop {APP}; cd {HOME} && rm -rf databases files shared_prefs && tar xf {TEMPORARY}.tar")
        self.own()

    def own(self):
        """What adb writes belongs to root, and the app can't open it."""
        said = self.sh(f"cd {HOME} && chown -R $(stat -c %u:%g .) databases files shared_prefs && chcon -R $(stat -c %C .) databases files shared_prefs && ls databases")
        if "health.db" not in said:
            raise SystemExit(f"the data are not in place: {said[-400:]}")

    def settle(self):
        """Waits for ten calm seconds: what the app does only once with new data must not be measured with the rest."""
        used = self.processor()
        for seconds in range(10, 1210, 10):
            time.sleep(10)
            before, used = used, self.processor()
            if used - before < CALM * 10_000:
                return seconds
        raise SystemExit("the app is still working after twenty minutes")

    def processor(self):
        """In ms, since the app was opened."""
        return sum(map(int, self.sh(f"cut -d' ' -f14,15 /proc/$(pidof {APP})/stat").split())) * 10

    def open(self, watch=7, asks=""):
        """
        From nothing: ms until the first frame, until the day is on the page (where the version tells it), until it is calm, and ms of processor
        until then. The intent may ask for more.
        """
        # Not the log of the closings (crash), which logcat -c empties too: the walk reads at its end why the app closed, and it opens it more than once.
        self.sh(f"am force-stop {APP}; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard; logcat -b main,system -c; sleep 1")
        said = self.sh(
            f"echo from $(cut -d' ' -f1 /proc/uptime); am start -W -n {SCREEN} {asks}; p=$(pidof {APP}); i=0; "
            f"while [ $i -lt {watch * 5} ]; do echo at $(cut -d' ' -f1 /proc/uptime) $(cut -d' ' -f14,15 /proc/$p/stat); sleep 0.2; i=$((i+1)); done"
        )
        frame, begun = re.search(r"TotalTime: (\d+)", said), float(re.search(r"from (\S+)", said)[1])
        if not frame:
            told = "\n".join(line for line in said.splitlines() if not line.startswith("at "))
            raise SystemExit(f"the app did not open: {told[-400:]}\n{self.adb('logcat', '-b', 'crash', '-d')[-3000:]}")
        looks = [((float(at) - begun) * 1000, (int(own) + int(system)) * 10) for at, own, system in re.findall(r"at (\S+) (\d+) (\d+)", said)]
        # Android counts the processor in steps of 10 ms, and two looks are 0.2 s apart: only a whole second says whether it is calm.
        calm = 0
        for i, (at, used) in enumerate(looks):
            second = next((look for look in looks[i:] if look[0] >= at + 1000), looks[-1])
            if second[1] - used >= CALM * 1000:
                calm = i + 1
        if looks[-1][0] - looks[calm][0] < 1000:
            print(f"the app was still working {looks[-1][0] / 1000:.0f} s after this opening: it settles later than the figures say", flush=True)
        full = re.search(rf"Fully drawn {APP}/\S+ \+(?:(\d+)s)?(\d+)ms", self.sh("logcat -d -s ActivityTaskManager"))
        return dict(frame=int(frame[1]), full=full and int(full[1] or 0) * 1000 + int(full[2]), settled=round(looks[calm][0]), processor=looks[calm][1])

    def tabs(self):
        """Where to touch each tab. Android can't describe a screen that is moving, so it is asked a few times."""
        for _ in range(5):
            found = {}
            for node in re.findall(r"<node [^>]*>", self.sh(f"rm -f {TEMPORARY}.xml; uiautomator dump {TEMPORARY}.xml >/dev/null; cat {TEMPORARY}.xml")):
                words = re.search(r' text="([^"]*)"', node)[1] or re.search(r' content-desc="([^"]*)"', node)[1]
                left, top, right, bottom = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', node).groups())
                if words in TABS and top > 1900:
                    found[words] = f"{(left + right) // 2} {(top + bottom) // 2}"
            if set(TABS) - set(found) <= NEW:
                return found
        raise SystemExit(f"only these tabs were found: {found}")

    def scroll(self, tab):
        """How long the main thread took in each frame, in ms, as the tab is thrown down and up."""
        self.sh(f"input tap {tab}; sleep 2")
        frames = []
        for throw in THROWS:
            said = self.sh(f"dumpsys gfxinfo {APP} reset >/dev/null; {throw}; sleep 1.3; dumpsys gfxinfo {APP} framestats")
            for table in re.findall(r"---PROFILEDATA---\s*(Flags.*?)---PROFILEDATA---", said, re.S):
                names, *rows = [line.rstrip(",\r").split(",") for line in table.strip().splitlines()]
                for row in rows:
                    begun, ended = int(row[names.index("HandleInputStart")]), int(row[names.index("SyncQueued")])
                    if 0 < begun <= ended < 1 << 62:
                        frames.append((ended - begun) / 1e6)
        return frames

    def memory(self):
        """In MB, with the app's share of what it uses together with others."""
        return int(re.search(r"TOTAL PSS:\s+(\d+)", self.sh(f"dumpsys meminfo {APP}"))[1]) // 1024

    def measure(self, apk):
        took, state = self.install(apk)
        self.restore()
        figures = {"install ms": took}
        first = self.open()
        self.settle()
        openings = [self.open() for _ in range(4)]
        for what, name in (("frame", "first frame ms"), ("full", "day on the page ms"), ("settled", "settled after ms"), ("processor", "processor ms")):
            if None not in [opening[what] for opening in [first, *openings]]:
                figures[f"first opening, {name}"] = first[what]
                figures[f"opening, {name}"] = statistics.median(opening[what] for opening in openings)
        figures["memory opened MB"] = self.memory()
        places = self.tabs()
        for tab in TABS[:-1]:
            if tab not in places:
                continue
            frames = self.scroll(places[tab])
            figures[f"{tab}, frames"] = len(frames)
            figures[f"{tab}, frames over 8.3 ms"] = sum(frame > 8.3 for frame in frames)
            figures[f"{tab}, worst frame ms"] = round(max(frames), 1)
        figures["memory used MB"] = self.memory()
        self.sh("input keyevent KEYCODE_HOME; sleep 60")
        figures["memory a minute after leaving MB"] = self.memory()
        return state, figures


def preferences(**values):
    """The file of a DataStore with these texts."""
    def field(tag, content):
        return bytes([tag, len(content)]) + content
    return b"".join(field(0x0A, field(0x0A, name.encode()) + field(0x12, field(0x2A, text.encode()))) for name, text in values.items())


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("database", type=Path)
    parser.add_argument("apks", nargs="+", type=Path)
    parser.add_argument("--rounds", type=int, default=3)
    given = parser.parse_args()
    if not given.serial.startswith("emulator-"):
        parser.error("only on an emulator: this erases what the app has stored")
    emulator = Emulator(given.serial)
    emulator.prepare()
    emulator.install(given.apks[0])
    emulator.fill(given.database)
    print("the oldest version opens the data for the first time:", emulator.open(), flush=True)
    print(f"and after {emulator.settle()} s more it had done all that it does with new data", flush=True)
    emulator.keep()
    rounds = []
    for turn in range(given.rounds):
        for apk in given.apks[::-1] if turn % 2 else given.apks:
            state, figures = emulator.measure(apk)
            rounds.append((apk.name, figures))
            print(json.dumps({"apk": apk.name, "compiled": state, **figures}, ensure_ascii=False), flush=True)
    print("\nThe median of the rounds, with the lowest and the highest")
    for name in dict.fromkeys(name for _, figures in rounds for name in figures):
        print(f"{name:44}", *(f"{apk.name}: {spread([figures[name] for of, figures in rounds if of == apk.name and name in figures]):28}" for apk in given.apks))


def spread(values):
    return f"{statistics.median(values):g} ({min(values):g} to {max(values):g})" if values else "-"


if __name__ == "__main__":
    main()
