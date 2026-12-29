"""Opens the app on an emulator, presses everything once on every page, and fails if it closes by itself. See README.md.

    python3 walk.py emulator-5554 days older.apk [--days 120]
    python3 walk.py emulator-5554 band [--out walk]
    python3 walk.py emulator-5554 walk newer.apk [--seconds 900] [--kills] [--look largest] [--band] [--mapping mapping.txt] [--out walk]
    python3 walk.py emulator-5554 walk newer.apk --see 'Histórico > Sono · média por noite > Dia'

The first installs a version and gives it made-up days. The second, once band.sh has put a band on the air, pairs the phone with it and goes
through the app's setup. The third puts another version over the one that is there and goes through it. When both were published, the app fetches
the newer one by itself, by its own button. The last goes straight to one page instead, and keeps pictures of it.
"""
import argparse
import contextlib
import datetime
import json
import os
import re
import shlex
import shutil
import socket
import sqlite3
import subprocess
import sys
import tempfile
import time
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
TOOLS = HERE.parent
sys.path.insert(0, str(TOOLS / "speed"))
from emulator import APP, HOME, SCREEN, TABS, Emulator  # noqa: E402

WALK = "com.healthtraxk.walk"
# How the names of the app's own classes begin.
CODE = "club.touchtech.openmemeband"
# The band that band.sh puts on the air: its name, the key that it accepts and where it takes orders.
BAND, KEY, ORDERS = "Xiaomi Smart Band 10 BB01", "00112233445566778899aabbccddeeff", 9545
# How many minutes it records just before the app is updated.
RECORDED = 595
# What opens a window that the app doesn't open again, on purpose: one that asks for a password, a pairing under way. And a page beside the
# app's own, which its icon closes. A window whose title is out of sight has another name: they are told by the press that led to them.
FORGETS = {"Entrar na conta do myAir", "Parear com este celular", "Como o Health-Traxk usa dados de saúde"}
# What Hoje says once a damaged history was brought back.
MENDED = "O seu histórico foi recuperado"
# What it says while the phone has no room for what was changed, the pile that fills the phone, and where something always fits: in its memory.
FULL, PILE, SHELF = "O celular está sem espaço", "/data/local/tmp/pile", "/mnt/walk"
# Where WorkManager writes down what the app leaves for later.
PLANS = "no_backup/androidx.work.workdb"
# What people choose is kept in files of three kinds. On a full phone one choice of each kind is made, by these ways, and lands in these files.
CHOICES = {
    "Treinos > Planejar > Planejar treino > Salvar": "files/training_plan.json",
    "Controle > Clima e música > Mostrar °F na pulseira": "files/datastore/features.preferences_pb",
    "Controle > Conexão > Economizar bateria ao sincronizar": "shared_prefs/activity_sync.xml",
}
# Where what was typed is a secret: Android would write it down.
SECRETS = {"Conectar à pulseira", "Webhook HTTPS"}

# How people set a phone: letters and everything else as large as Android makes them, on its side and dark, or a tablet.
LOOKS = {
    "usual": "true",
    "largest": "settings put system font_scale 2.0; settings put secure font_weight_adjustment 300; wm density 540",
    # Also where an app asks to stand, as the home screen does: Android would take that for the end of the lying down.
    "turned": "cmd uimode night yes; cmd window fixed-to-user-rotation enabled; cmd window user-rotation lock 1",
    "tablet": "wm size 1600x2560; wm density 320",
}


def tool(*line):
    done = subprocess.run([str(part) for part in line], capture_output=True, text=True)
    if done.returncode:
        raise SystemExit(f"{line[0]} failed: {(done.stdout + done.stderr)[-2000:]}")
    return done.stdout


def build(into):
    """The app that walks, without Gradle: a few classes and their manifest."""
    sdk = Path(os.environ["ANDROID_HOME"])
    tools, android = sdk / "build-tools/37.0.0", sdk / "platforms/android-37.1/android.jar"
    tool("javac", "-nowarn", "--release", "17", "-cp", android, "-d", into / "classes", *HERE.glob("*.java"))
    tool(tools / "d8", "--min-api", "34", "--lib", android, "--output", into, *(into / "classes").rglob("*.class"))
    tool(tools / "aapt2", "link", "-o", into / "bare.apk", "--manifest", HERE / "AndroidManifest.xml", "-I", android)
    with zipfile.ZipFile(into / "bare.apk", "a") as apk:
        apk.write(into / "classes.dex", "classes.dex")
    tool(tools / "zipalign", "-f", "4", into / "bare.apk", into / "walk.apk")
    key = into / "walk.keystore"
    tool("keytool", "-genkeypair", "-keystore", key, "-storepass", "android", "-keypass", "android", "-alias", "walk", "-keyalg", "RSA", "-dname", "CN=Walk")
    tool(tools / "apksigner", "sign", "--ks", key, "--ks-pass", "pass:android", into / "walk.apk")
    return into / "walk.apk"


def close(phone):
    """Closes the app and sees that it stays closed: a work that Android was about to run opens it again at once, and only that once."""
    if phone.sh(f"for i in 1 2 3 4 5 6 7 8 9; do am force-stop {APP}; sleep 0.7; pidof {APP} || break; done").split()[8:]:
        raise SystemExit("Android goes on opening the app that was closed")


def stored(phone, folder):
    """The app's database as it is now, with the app closed."""
    close(phone)
    return pulled(phone, folder, "databases/health.db")


def pulled(phone, folder, name):
    """A database of the app and what it hasn't written into it yet."""
    for part in ("", "-journal", "-wal"):
        here = folder / (Path(name).name + part)
        here.unlink(missing_ok=True)
        phone.adb("pull", f"{HOME}/{name}{part}", here)
    return folder / Path(name).name


def nights(database):
    with sqlite3.connect(database) as days:
        return days.execute("select count(*) from sleep").fetchone()[0]


def days(phone, apk, count, every=5):
    """
    Installs this version, and in the database that it makes puts made-up days, with a pulse every so many minutes. They are made by the scripts
    of its own commit if published.sh left them beside it: later ones may fill a column that its tables don't have.
    """
    own = apk.with_suffix(".tools")
    print("installed:", phone.install(apk), flush=True)
    phone.open()
    phone.settle()
    with tempfile.TemporaryDirectory() as folder:
        database = stored(phone, Path(folder))
        for script in (["tour/seed.py", database, count, every], ["tour/seed_extra.py", database, count], ["speed/raw_days.py", database]):
            tool(sys.executable, (own if own.exists() else TOOLS) / script[0], *script[1:])
        phone.fill(database)
        print("made-up nights:", nights(database), flush=True)


def declared(apk, *what):
    """What an APK says of itself, in its manifest."""
    return tool(Path(os.environ["ANDROID_HOME"]) / "build-tools/37.0.0/aapt2", "dump", *what, apk)


def number(apk):
    return int(re.search(r"versionCode='(\d+)'", declared(apk, "badging"))[1])


def by_itself(phone, apk, out, folder):
    """
    The app's own way to a newer version: its button, GitHub, and Android, which closes it and opens it again. Gives back what went wrong. Or None
    where there is no such way: what a check has built isn't published, and the app has had that button only since PR 305.
    """
    there = folder / "there.apk"
    phone.adb("pull", phone.sh(f"pm path {APP}").strip().removeprefix("package:"), there)
    before, newest = number(there), number(apk)
    if before >= newest or "update.InstallerReceiver" not in declared(there, "xmltree", "--file", "AndroidManifest.xml"):
        return None
    phone.sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow; svc wifi enable; svc data enable; "
             "for i in $(seq 60); do toybox nc -w 2 github.com 443 </dev/null && break; sleep 1; done")
    said = hand(phone, "Update", out)
    phone.sh("svc wifi disable; svc data disable")
    after = int(re.search(r"versionCode=(\d+)", phone.sh(f"dumpsys package {APP}"))[1])
    print(f"the app updated itself from {before} to {after}. The newest one is {newest}", flush=True)
    close(phone)
    # Another one may have been published meanwhile.
    return [] if after >= newest and any(line.startswith("END") for line in said) else [f"it had {before}, was offered {newest} and has {after}"]


def update(phone, apk):
    """What the app has stored stays. An APK signed with another key, as those of a fork are, can't do that: there the data are carried over."""
    said = phone.adb("install", "-r", "-d", "-t", "-g", apk)
    if "Success" in said:
        return "over the other version"
    if "INSTALL_FAILED_UPDATE_INCOMPATIBLE" not in said:
        raise SystemExit(f"{apk} was not installed: {said[-400:]}")
    phone.keep()
    phone.install(apk)
    phone.restore()
    return "anew, with the data of the other version, because it is signed with another key"


def closings(phone, out):
    """What Android wrote down each time the app closed by itself, or stopped answering."""
    (out / "log.txt").write_text(phone.adb("logcat", "-b", "main,system,crash,events", "-d"), encoding="utf-8")
    crashes = re.split(r"(?m)^(?=.*FATAL EXCEPTION)", phone.adb("logcat", "-b", "crash", "-d"))[1:]
    found = [crash for crash in crashes if f"Process: {APP}" in crash]
    events = [line for line in phone.adb("logcat", "-b", "events", "-d").splitlines() if APP in line]
    # Where something else than Java's code ended the app there is no exception, only Android's line about it.
    ended = [line for line in events if "am_crash" in line]
    return found + (ended if len(ended) > len(found) else []) + [line for line in events if "am_anr" in line]


def readable(crash, mapping):
    """With the files and lines of the code. Those in the published APK are of what R8 made of it."""
    if not mapping or not mapping.exists():
        return crash
    retrace = shutil.which("retrace") or Path(os.environ["ANDROID_HOME"]) / "cmdline-tools/latest/bin/retrace"
    done = subprocess.run([retrace, mapping], input=crash, capture_output=True, text=True)
    return done.stdout if done.returncode == 0 else f"{crash}\n(its lines are R8's: {done.stderr[-400:]})"


def called(phone):
    """The app's works that Android is going to call: the space and the number of each. And all that Android tells of works."""
    waiting = phone.sh("dumpsys jobscheduler")
    # One of WorkManager's has the name of its space before the number of the app. Its own name and its space come before the app's too.
    return dict.fromkeys(re.findall(rf"JOB (?:(\S+?):)?#?u\d+a\d+/(\d+): \S+ \S*?{re.escape(APP)}/", waiting)), waiting


def run(phone):
    """
    On the next day, has Android run every work that the app left for later. Gives back since when, how many Android knew of, how many began, what
    WorkManager said of them, the whole log and what Android told of them before.
    """
    # WorkManager sends back a work whose time has not come, whatever Android says. The hour is worked out here: Android's shell counts in 32 bits.
    tomorrow = int(phone.sh("date +%s")) + 26 * 3600
    phone.sh(f"settings put global auto_time 0; cmd alarm set-time {tomorrow * 1000}")
    if int(phone.sh("date +%s")) < tomorrow:
        raise SystemExit("the emulator's clock did not move to the next day")
    since = phone.sh("date '+%m-%d %H:%M:%S.000'").strip()
    time.sleep(5)
    found, waiting = called(phone)
    for space, job in found:
        phone.sh(f"cmd jobscheduler run -f {'-n ' + space if space else ''} {APP} {job}")
    begun = -1
    for _ in range(20):
        time.sleep(3)
        before, said = begun, phone.adb("logcat", "-b", "main", "-d", "-T", since)
        mine = [line for line in said.splitlines() if " WM-" in line and CODE in line]
        begun = sum("Starting work for" in line for line in mine)
        if before == begun <= sum(bool(re.search("Worker result|failed because|was cancelled", line)) for line in mine):
            break
    return since, len(found), begun, mine, said, waiting


def planned(phone, folder):
    """How what the app left for later stands, by the name of each: done, waiting for Android to call it, or forgotten, for as long as the app stays open."""
    # At the same moment, as the app is open. What is copied goes into the phone's memory.
    there = f"{SHELF}.plans"
    phone.sh(f"rm -f {there}*; for part in '' -wal; do cp {HOME}/{PLANS}$part {there}$part; done")
    for part in ("", "-wal"):
        (folder / f"plans{part}").unlink(missing_ok=True)
        phone.adb("pull", f"{there}{part}", folder / f"plans{part}")
    known = {int(job) for _, job in called(phone)[0]}
    with contextlib.closing(sqlite3.connect(folder / "plans")) as plans:
        return {name: "done" if state in (2, 3, 5) else "waits" if state == 0 and job in known else "forgotten" for name, state, job in plans.execute(
            "select name, state, system_id from workname join workspec on id = workname.work_spec_id left join systemidinfo on systemidinfo.work_spec_id = id")}


def unwritten(phone, folder):
    """
    Has Android run what the app left for later while the phone has no room: WorkManager can't write down then what it did, nor what it is asked. The
    app has to stay open, and with room again it has to have everything planned without being started anew. Gives back what went wrong.
    """
    def plans(seconds, *names):
        since = time.monotonic()
        while True:
            now = planned(phone, folder)
            took = time.monotonic() - since
            missing = [name for name in {*now, *names} if now.get(name, "forgotten") == "forgotten"]
            if not missing and now or took > seconds:
                return [name for name, how in now.items() if how == "waits"], missing, took
            time.sleep(2)

    # What it writes goes first into a file beside its own, which it fills from the beginning again and again. One that has been long there would
    # have room for all of this: it goes into the other one, and is gone.
    close(phone)
    with contextlib.closing(sqlite3.connect(pulled(phone, folder, PLANS))) as old:
        old.execute("pragma wal_checkpoint(truncate)")
    phone.adb("push", folder / Path(PLANS).name, f"{SHELF}.plans")
    phone.sh(f"cat {SHELF}.plans > {HOME}/{PLANS}; rm -f {HOME}/{PLANS}-wal {HOME}/{PLANS}-shm")
    phone.open()
    names, never, _ = plans(60)
    before = phone.sh(f"pidof {APP}").split()
    with filled(phone):
        _, asked, begun, _, said, _ = run(phone)
    refused = sum(bool(re.search("SQLITE_FULL|disk is full", line)) for line in said.splitlines())
    after = phone.sh(f"pidof {APP}").split()
    phone.sh(f"input keyevent KEYCODE_HOME; sleep 1; am start -W -n {SCREEN}")
    _, gone, took = plans(90, *names)
    print(f"works on a full phone: {asked} asked for, {begun} begun, {refused} lines of the log say that there was no room; "
          f"{took:.0f} s later {len(names) - len(gone)} of {len(names)} are planned: {', '.join(sorted(names))}", flush=True)
    return [f"{name} was not even planned before" for name in never] + [f"{name} is not planned any more" for name in gone] + (
        [] if before and before == after else ["the app was closed as its works ran"])


def works(phone, out):
    """On the next day, has Android run every work that the app left for later, and opens the app. Gives back the works that broke."""
    since, asked, begun, mine, said, waiting = run(phone)
    (out / "jobs.txt").write_text(waiting, encoding="utf-8")
    (out / "works.txt").write_text(said, encoding="utf-8")
    print(f"the next day, {since}: {asked} works asked for, {begun} begun", flush=True)
    for line in sorted({re.sub(r"^.*? WM-\w+\s*: |\bid=[0-9a-f-]+, ", "", line) for line in mine}):
        print("  ", line[:200], flush=True)
    print("opens on that day:", phone.open(), flush=True)
    lines = said.splitlines()
    return ["\n".join(lines[i:i + 30]) for i, line in enumerate(lines) if line in mine and re.search("failed because|Could not (create|instantiate)", line)]


def waited(phone, seconds, done):
    """Looks at the page in front until it is as it has to be. Gives back whether it came to that, and after how many seconds."""
    since = time.monotonic()
    while True:
        there = done(phone.sh(f"rm -f {SHELF}.xml; uiautomator dump {SHELF}.xml >/dev/null; cat {SHELF}.xml"))
        took = time.monotonic() - since
        if there or took > seconds:
            return there, took
        time.sleep(1)


def pictured(phone, to):
    phone.sh(f"screencap -p {SHELF}.png")
    phone.adb("pull", f"{SHELF}.png", to)


def damaged(phone, out, folder):
    """
    Writes other bytes over one page of the app's minutes, as a bad spot in the memory of a phone does, and opens the app. It has to be there again
    without anyone's help, say so on its first page, and have every minute: what was on that page is still in the files that the band sent.
    Gives back what went wrong.
    """
    count = "select count(*) from minutes"
    database = stored(phone, folder)
    with sqlite3.connect(database) as days:
        before, size = days.execute(count).fetchone()[0], days.execute("pragma page_size").fetchone()[0]
        page = [number for number, in days.execute("select pageno from dbstat where name = 'minutes' and pagetype = 'leaf' order by path")][-2]
    with open(database, "r+b") as file:
        file.seek((page - 1) * size)
        file.write(b"\xA5" * size)
    phone.sh(f"rm -f {HOME}/databases/health.db-journal")
    phone.adb("push", database, f"{HOME}/databases/health.db")
    phone.own()
    phone.sh(f"am start -W -n {SCREEN}")
    mended, took = waited(phone, 120, lambda said: MENDED in said)
    pictured(phone, out / "damaged.png")
    with sqlite3.connect(stored(phone, folder)) as days:
        after = days.execute(count).fetchone()[0]
    print(f"a damaged page: {before} minutes before, {after} after, {took:.0f} s", flush=True)
    print(phone.sh(f"grep -hE 'history|CRASH|recovered' {HOME}/files/logs/app.log | tail -n 8"), flush=True)
    return [*([] if mended else ["Hoje doesn't say that it was brought back"]), *([] if after >= before else [f"{before - after} minutes are gone"])]


@contextlib.contextmanager
def filled(phone):
    """
    The phone as full as pictures and films make it: only what Android keeps for itself is left. What the app or Android gives back meanwhile is
    taken at once.
    """
    def left():
        # By someone who has no right to what Android keeps.
        return int(phone.sh("su shell df -k /data | tail -n 1").split()[3])

    phone.sh(f"rm -rf {PILE}; su shell mkdir -p {PILE}/on")
    said = phone.sh(f"su shell fallocate -l {(left() - 4096) * 1024} {PILE}/most")
    more = f"while [ -d {PILE}/on ]; do head -c 1048576 /dev/zero; sleep 0.1; done >> {PILE}/more 2>/dev/null"
    filling = subprocess.Popen([os.environ.get("ADB", "adb"), "-s", phone.serial, "shell", f"su shell sh -c {shlex.quote(more)}"])
    try:
        for _ in range(60):
            if left() < 16:
                break
            time.sleep(0.5)
        else:
            raise SystemExit(f"the phone did not get full: {left()} KB are left. {said}")
        yield
    finally:
        # First the one that fills, or it would begin again.
        phone.sh(f"rm -rf {PILE}/on; sleep 1; rm -rf {PILE}")
        filling.wait(60)


def full(phone, out, seconds):
    """
    Changes something and goes through the app on a phone that has no room left. It has to open and to stay open, to say so on its first page,
    and to write what was changed meanwhile as soon as there is room. Gives back what went wrong.
    """
    def kept():
        return set(phone.sh(f"cd {HOME} && md5sum files/*.json files/datastore/* shared_prefs/*").splitlines())

    def since(then):
        return sorted({line.split()[-1] for line in kept() - then})

    first = kept()
    with filled(phone):
        print("opens on a full phone:", phone.open(), flush=True)
        said = hand(phone, "Walk", None, tabs=",".join(TABS), seconds=seconds, choices=";".join(CHOICES))
        phone.sh(f"am start -W --activity-clear-task -n {SCREEN}")
        told, _ = waited(phone, 20, lambda page: FULL in page)
        pictured(phone, out / "full.png")
        before = kept()
    phone.sh(f"input keyevent KEYCODE_HOME; sleep 1; am start -W -n {SCREEN}")
    gone, took = waited(phone, 90, lambda page: TABS[0] in page and FULL not in page)
    written, changed = since(before), since(first)
    print(f"a full phone: {len(written)} files written within {took:.0f} s of having room again: {', '.join(written)}", flush=True)
    # What the app or Android throws away meanwhile leaves room for a moment, and a small file may fit there before the pile takes it.
    print(f"found room all the same: {', '.join(file for file in CHOICES.values() if file in changed and file not in written) or 'none'}", flush=True)
    return [wrong for wrong, right in {
        "nobody came to the end of the walk": any(line.startswith("END") for line in said),
        "Hoje doesn't say that there is no room": told,
        "Hoje still says it with room again": gone,
        **{f"what was changed by {way} was never written": file in changed for way, file in CHOICES.items()},
    }.items() if not right] + [line for line in said if line.startswith(("NOT PRESSED", "CLOSED"))]


def hand(phone, does, out, **asked):
    """
    Has the app that walks do one of the things it does (the classes of this folder). Gives back what it said, line by line. Without
    out the phone is full: it goes with the one that is installed already, and only says what it sees.
    """
    if out:
        with tempfile.TemporaryDirectory() as folder:
            # Each one has a key of its own, and Android doesn't put one over another.
            phone.adb("uninstall", WALK)
            print(phone.adb("install", "-t", "-g", build(Path(folder))).strip().splitlines()[-1], flush=True)
    asked = " ".join(f"-e {name} {shlex.quote(str(what))}" for name, what in {"app": APP, "keep": str(bool(out)).lower(), **asked}.items())
    said = []
    with subprocess.Popen([os.environ.get("ADB", "adb"), "-s", phone.serial, "shell", f"am instrument -w {asked} {WALK}/.{does}"],
                          stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True) as doing:
        for heard in doing.stdout:
            if heard.strip() == "KILL":
                phone.sh(f"kill -9 $(pidof {APP})")
                continue
            said.append(heard.rstrip())
            print(said[-1], flush=True)
    if out:
        phone.adb("pull", f"/sdcard/Android/data/{WALK}/files/walk/.", out)
    return said


def order(what):
    """Has the band outside do something, and gives back its answer (BandOutside.kt)."""
    with socket.create_connection(("127.0.0.1", ORDERS), timeout=20) as band:
        band.sendall(f"{what}\n".encode())
        return band.makefile().readline().strip()


def begin(phone, out):
    """The app as someone has it who begins with a band: pairs the phone, chooses the band, gives its key. Says whether the two are connected."""
    phone.sh(f"cmd bluetooth_manager enable; cmd bluetooth_manager wait-for-state:STATE_ON; am force-stop {APP}; "
             f"rm -f {HOME}/files/datastore/band.preferences_pb {HOME}/shared_prefs/setup.xml")
    said = hand(phone, "Begin", out, band=BAND, key=KEY)
    return any(line.startswith("END") for line in said)


def wear():
    """Has the band count, and record some hours with a night among them, for the app to fetch. Gives back when the hours and the night began."""
    order("counts 6543 234 71 9")
    return int(order(f"minutes 600 {RECORDED} 12 1 9 64")), int(order("night 540 1:60 2:90 3:40 1:120 2:50 3:60 0:5 1:30"))


def strained(out):
    """What is wrong between the app and the band by now. When Android has just closed the app, it has a minute to find the band again."""
    for _ in range(60):
        band = json.loads(order("state"))
        if band["connected"]:
            break
        time.sleep(1)
    print("the band:", {what: found for what, found in band.items() if what != "kinds"}, flush=True)
    found = [f"{what}: {band[what]}" for what in ("broke", "unreadable", "impossible") if band[what]]
    pressed = out / "pressed.txt"
    if not band["apps"] and pressed.exists() and re.search("> Instalar$", pressed.read_text("utf-8"), re.MULTILINE):
        found.append("the walk had an app installed on it, and it has none")
    return found if band["connected"] else [*found, "it is not connected"]


def unfetched(database, hours, night):
    """What the band recorded and the app doesn't have."""
    with sqlite3.connect(database) as days:
        minutes = days.execute("select count(*) from minutes where ts between ? and ? and hr = 64", (hours - 60, hours + RECORDED * 60)).fetchone()[0]
        slept = days.execute("select count(*) from sleep where start = ?", (night,)).fetchone()[0]
    has = f"the app has {minutes} of its {RECORDED} minutes and {slept} of its 1 night"
    print("the band:", has, flush=True)
    return [] if minutes >= RECORDED and slept else [has]


def forgotten(line):
    """What the app should have opened with again, once Android had closed it, and did not. Nothing for what it forgets on purpose."""
    if not line.startswith("NOT KEPT "):
        return ""
    page, path = line.removeprefix("NOT KEPT ").split(" <- ")
    if path.split(" > ")[-1].split(" | ")[0] in FORGETS or page.removeprefix("what was typed on ") in SECRETS:
        return ""
    return line.removeprefix("NOT KEPT ")


def walked(phone, given, look):
    """Installs the app over the one that is there and goes through it. Says whether it came to the end with nothing lost."""
    with tempfile.TemporaryDirectory() as folder:
        folder = Path(folder)
        before = nights(stored(phone, folder))
        alone = by_itself(phone, given.apk, given.out, folder)
        worn = wear() if given.band else ()
        if alone != []:
            print("installed", update(phone, given.apk), flush=True)
        print("opens:", phone.open(), flush=True)
        see = {"see": given.see} if given.see else {}
        said = hand(phone, "Walk", given.out, tabs=",".join(TABS), seconds=given.seconds, kills=str(given.kills).lower(), **see)
        wrong = strained(given.out) if given.band else []
        lost = [] if given.see else damaged(phone, given.out, folder)
        stuck = [] if given.see else unwritten(phone, folder) + full(phone, given.out, given.seconds // 3)
        broke = [] if given.see else works(phone, given.out)
        database = stored(phone, folder)
        after = nights(database)
        print(f"nights: {before} before, {after} after", flush=True)
        if given.band:
            wrong += unfetched(database, *worn)
    forgot = [*filter(None, map(forgotten, said))]
    for line in forgot:
        print("\nTHE APP FORGOT, once Android had closed it:", line, flush=True)
    elsewhere = [line for line in said if re.match("CHANGED |MOVED ", line)]
    for line in elsewhere:
        print("\nTHE APP OPENED SOMEWHERE ELSE, once Android had closed it:", line, flush=True)
    for one in alone or []:
        print("\nTHE APP DID NOT UPDATE ITSELF:", one, flush=True)
    for one in broke:
        print("\nA WORK IN THE BACKGROUND BROKE:\n" + readable(one, given.mapping), flush=True)
    for one in lost:
        print("\nAFTER A DAMAGED PAGE IN THE HISTORY:", one, flush=True)
    for one in stuck:
        print("\nON A FULL PHONE:", one, flush=True)
    for one in wrong:
        print("\nTHE BAND:", one, flush=True)
    end = next((dict(re.findall(r"(\w+)=(\d+)", line)) for line in said if line.startswith("END")), None)
    stood = end and look == "turned" and int(end["lying"]) < 0.9 * int(end["pages"])
    if stood:
        print(f"\nTHE PHONE DID NOT STAY ON ITS SIDE: {end['lying']} of {end['pages']} pages were seen so", flush=True)
    unseen = [line for line in said if line.startswith(("NOT SEEN", "CLOSED"))]
    faults = (alone, forgot, elsewhere, broke, lost, stuck, wrong, stood, unseen)
    return end and after >= before and not any(faults)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("what", choices=["days", "band", "walk"])
    parser.add_argument("apk", type=Path, nargs="?")
    parser.add_argument("--days", type=int, default=120)
    parser.add_argument("--seconds", type=int, default=900)
    parser.add_argument("--kills", action="store_true", help="on each page Android closes the app, and it has to open there again")
    parser.add_argument("--see", metavar="WAY", help="goes straight to this page instead, and keeps a picture of each part of it; more than one with ; between them")
    parser.add_argument("--band", action="store_true", help="the app is connected to the band of band.sh: what that one records has to reach it")
    parser.add_argument("--look", choices=[*LOOKS, "day"], default="usual", help="how the phone is set; day: each day another one")
    parser.add_argument("--mapping", type=Path, help="what R8 wrote beside this APK, to say where in the code it closed")
    parser.add_argument("--out", type=Path, default=Path("walk"))
    given = parser.parse_args()
    if not given.serial.startswith("emulator-"):
        parser.error("only on an emulator: this erases what the app has stored")
    if (given.apk is None) != (given.what == "band"):
        parser.error("days and walk need an APK, and band takes none")
    phone = Emulator(given.serial)
    phone.prepare()
    if given.what == "days":
        # Without the last one, Android's own notice covers the first page that fills the screen, as it does on a new phone.
        phone.sh("cmd alarm set-timezone America/Sao_Paulo; settings put global hide_error_dialogs 1; "
                 "settings put secure immersive_mode_confirmations confirmed; "
                 "for scale in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $scale 0; done")
        return days(phone, given.apk, given.days)
    given.out.mkdir(parents=True, exist_ok=True)
    if given.what == "band":
        raise SystemExit(0 if begin(phone, given.out) else 1)
    look = given.look if given.look in LOOKS else [*LOOKS][datetime.date.today().toordinal() % len(LOOKS)]
    print("look:", look, phone.sh(LOOKS[look]).strip(), flush=True)
    phone.sh("logcat -G 16M; logcat -b all -c")
    done = False
    try:
        done = walked(phone, given, look)
    finally:
        # Also when it did not get that far: an app that closes as it opens says so only here.
        closed = closings(phone, given.out)
        for one in closed:
            print("\nTHE APP CLOSED:\n" + readable(one, given.mapping), flush=True)
    if closed or not done:
        raise SystemExit(1)


if __name__ == "__main__":
    main()
