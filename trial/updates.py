"""The app updates itself on an emulator, in each of the ways that this can go. Says and pictures what happens. Only for this trial.

    python3 -u trial/updates.py emulator-5554 VERSIONS OUT [only]
"""
import json
import re
import shlex
import subprocess
import sys
import tempfile
import time
import traceback
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
sys.path[:0] = [str(HERE / "tools/phone"), str(HERE / "tools/speed"), str(HERE / "trial")]
from emulator import APP, HOME, SCREEN, TEMPORARY, Emulator  # noqa: E402
from server import Server  # noqa: E402
from walk import WALK, build, days, nights, stored  # noqa: E402

BAND = "02:00:00:00:00:01"
LISTENER = f"{APP}/club.touchtech.openmemeband.features.BandNotificationListener"
REAL = "https://github.com/ChrnX0/Health-Traxk/releases/download/"
LOCAL = "http://10.0.2.2:8000/"
# What Android's own log says of the app's end, its return and of what isn't let.
TELLS = re.compile(
    rf"Background activity|BAL_|am_kill|am_proc_died|am_proc_start.*{re.escape(APP)}|Displayed {re.escape(APP)}|START u0 .*{re.escape(APP)}|"
    rf"PackageInstaller|installPackage|Force stopping {re.escape(APP)}|notification_enqueue.*{re.escape(APP)}|FATAL|package_(added|replaced|changed)|ActivityTaskManager.*block",
    re.I,
)
PAGE = "tap Controle ;; tap O aplicativo ;; tap Atualizações"
ANEW = f"sh am start -W --activity-clear-task -n {SCREEN}"


class Trial:
    def __init__(self, serial, versions, out):
        self.phone, self.versions, self.out = Emulator(serial), Path(versions), Path(out)
        self.server = Server(self.versions)
        self.out.mkdir(parents=True, exist_ok=True)
        self.wrong = []

    def apk(self, code):
        return self.versions / json.loads((self.versions / f"{code}.json").read_text(encoding="utf-8"))["url"].removeprefix(LOCAL)

    def begin(self):
        phone = self.phone
        phone.prepare()
        phone.sh("cmd alarm set-timezone America/Sao_Paulo; settings put global hide_error_dialogs 1; settings put secure immersive_mode_confirmations confirmed; "
                 "for scale in window_animation_scale transition_animation_scale animator_duration_scale; do settings put global $scale 0; done; logcat -G 16M")
        self.server.newest = self.versions / "100001.json"
        phone.sh("svc wifi enable; svc data enable")
        for _ in range(60):
            if "there" in phone.sh("toybox nc -w 2 10.0.2.2 8000 </dev/null && echo there"):
                break
            time.sleep(1)
        print("network:", phone.sh("dumpsys connectivity | grep -E 'NetworkAgentInfo\\{' | head -n 3 | cut -c1-400").strip(), flush=True)
        days(phone, self.apk(100001), 30)
        phone.sh(f"am force-stop {APP}; rm -f {HOME}/shared_prefs/updates.xml")
        phone.keep()
        with tempfile.TemporaryDirectory() as folder:
            phone.adb("uninstall", WALK)
            print(phone.adb("install", "-t", "-g", build(Path(folder))).strip().splitlines()[-1], flush=True)

    def fresh(self, code=100001, how="", releases=LOCAL, newest=f"{LOCAL}latest-debug/update.json"):
        """The app of someone who never updated it by itself."""
        phone = self.phone
        phone.sh(f"am force-stop {APP}")
        phone.adb("uninstall", APP)
        phone.adb("push", self.apk(code), f"{TEMPORARY}.apk")
        print("installed:", phone.sh(f"pm install -t -g {how} {TEMPORARY}.apk").strip(), flush=True)
        phone.sh(f"cmd locale set-app-locales {APP} --user 0 --locales pt-BR")
        phone.restore()
        phone.sh(f"printf '%s\\n%s\\n' {releases} {newest} > {HOME}/files/releases.txt")
        phone.own()

    def offers(self, code, speed=3_000_000, cuts=()):
        self.server.newest, self.server.speed, self.server.cuts = self.versions / f"{code}.json", speed, list(cuts)

    def state(self):
        phone = self.phone
        said = phone.sh(f"dumpsys package {APP}")
        services = phone.sh(f"dumpsys activity services {APP}")
        notes = phone.sh("dumpsys notification --noredact")
        mine = [part for part in re.split(r"(?=NotificationRecord\()", notes) if part.startswith("NotificationRecord(") and f"pkg={APP}" in part[:300]]
        return {
            "version": int(re.search(r"versionCode=(\d+)", said)[1]),
            "installed by": " ".join(sorted(set(re.findall(r"(?:installer|initiating|originating|updateOwner)PackageName=\S+", said)))),
            "may install": phone.sh(f"appops get {APP} REQUEST_INSTALL_PACKAGES").strip(),
            "process": phone.sh(f"pidof {APP}").strip(),
            "services": re.findall(r"\* ServiceRecord\{\S+ u0 [^/]+/(\S+)", services),
            "in the foreground": re.findall(r"isForeground=(\w+)", services),
            "on the screen": phone.sh("dumpsys activity activities | grep -m 1 -E 'ResumedActivity|topResumed'").strip(),
            "notifications": sorted({f"{re.search(r'id=(-?[0-9]+)', part)[1]}: {(re.search(r'android.title=[^(]*[(](.*)[)]', part) or [0, '?'])[1]}" for part in mine}),
            "may read notifications": phone.sh("settings get secure enabled_notification_listeners").strip(),
            "reads them": " ".join(re.findall(rf"{re.escape(APP)}/\S*NotificationListener\S*", notes[notes.find("Live notification listeners"):][:1500])),
            "restricted": phone.sh(f"appops get {APP} ACCESS_RESTRICTED_SETTINGS").strip(),
            "compiled": " ".join(re.findall(r"\[status=[^\]]+\]", phone.sh(f"dumpsys package dexopt | grep -A 8 -F '[{APP}]'"))),
        }

    def goes(self, name, wanted, *steps):
        """One way, from the page it begins on. [wanted] is the version that has to be there in the end."""
        phone, out = self.phone, self.out / name
        print(f"\n===== {name}", flush=True)
        out.mkdir(parents=True, exist_ok=True)
        since = phone.sh("date '+%m-%d %H:%M:%S.000'").strip()
        lines = int(phone.sh(f"cat {HOME}/files/logs/app.log 2>/dev/null | wc -l").strip() or 0)
        self.server.asked.clear()
        phone.sh(f"rm -rf /sdcard/Android/data/{WALK}/files/walk; input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
        begun = time.monotonic()
        done = subprocess.run(
            ["adb", "-s", phone.serial, "shell", f"am instrument -w -e app {APP} -e steps {shlex.quote(' ;; '.join(steps))} {WALK}/.Steps"],
            capture_output=True, text=True, timeout=600,
        ).stdout
        print(done.strip(), flush=True)
        phone.adb("pull", f"/sdcard/Android/data/{WALK}/files/walk/.", out)
        after = self.state()
        log = phone.adb("logcat", "-b", "main,system,crash,events", "-v", "time", "-d", "-T", since)
        (out / "log.txt").write_text(log, encoding="utf-8")
        print("--- Android:")
        for line in [line for line in log.splitlines() if TELLS.search(line)][:70]:
            print("  ", line[:330])
        print("--- the app:")
        print(phone.sh(f"tail -n +{lines + 1} {HOME}/files/logs/app.log | grep -E 'Update|Installer|CRASH|started|permission' | tail -n 30").strip())
        print("--- the server was asked:")
        print("\n".join(self.server.asked[:30]))
        print("--- afterwards:")
        for what, is_ in after.items():
            print(f"   {what}: {is_}")
        print(f"   {time.monotonic() - begun:.0f} s", flush=True)
        if after["version"] != wanted:
            self.wrong.append(f"{name}: version {after['version']}, and not {wanted}")
        if "END" not in done:
            self.wrong.append(f"{name}: the hand stopped")
        return after

    def kept(self, name):
        """The days are all there."""
        with tempfile.TemporaryDirectory() as folder:
            count = nights(stored(self.phone, Path(folder)))
        print(f"--- nights in the database after {name}: {count}", flush=True)
        if count < 20:
            self.wrong.append(f"{name}: {count} nights")


def main():
    serial, versions, out = sys.argv[1:4]
    trial = Trial(serial, versions, out)
    trial.begin()
    only = set(sys.argv[4].split(",")) if len(sys.argv) > 4 and sys.argv[4] else None

    def way(name):
        def run(does):
            if only and name[0] not in only:
                return
            try:
                does(name)
            except Exception:
                traceback.print_exc(file=sys.stdout)
                trial.wrong.append(f"{name} broke")
        return run

    phone = trial.phone

    @way("a-first-time")
    def _(name):
        trial.fresh()
        trial.offers(100002)
        trial.goes(name, 100002, "open", PAGE, "see Atualizações", "shot page", "tap Procurar", "see Versão 100002", "shot offered", "tap Atualizar",
                   "see Permitir a instalação", "shot sheet", f"sh pidof {APP}", "tap Abrir configurações", "see Health-Traxk", "shot settings", "flip",
                   "shot allowed", f"sh pidof {APP}", "key KEYCODE_BACK", "watch 45", "shot end")
        trial.kept(name)

    @way("b-card")
    def _(name):
        phone.sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        trial.offers(100003)
        trial.goes(name, 100003, "open", PAGE, "tap Procurar", "see Versão 100003", ANEW, "see Nova versão do app", "shot card", "tap Atualizar", "watch 45", "shot end")

    @way("c-associated")
    def _(name):
        trial.offers(100004)
        print("associated:", phone.sh(f"cmd companiondevice associate 0 {APP} {BAND}; cmd companiondevice list 0").strip())
        trial.goes(name, 100004, "open", PAGE, "tap Procurar", "see Versão 100004", ANEW, "see Nova versão do app", "tap Atualizar", "watch 45", "shot end")

    @way("d-leaves")
    def _(name):
        """They go to their home screen in the middle of the download, and come back later. The app may read notifications before and after."""
        trial.fresh()
        phone.sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow; cmd notification allow_listener {LISTENER}")
        trial.offers(100005, speed=1_000_000)
        print("before:", trial.state())
        trial.goes(name, 100005, "open", PAGE, "tap Procurar", "see Versão 100005", "tap Atualizar", "see % de ", "shot downloads", "key KEYCODE_HOME", "watch 45",
                   "shot end", "open", "shot after")
        trial.kept(name)

    @way("e-cut")
    def _(name):
        print("not associated:", phone.sh(f"cmd companiondevice disassociate 0 {APP} {BAND}; cmd companiondevice list 0; pm revoke {APP} android.permission.POST_NOTIFICATIONS").strip())
        trial.offers(100006, cuts=[4_000_000, 3_000_000, 100_000])
        trial.goes(name, 100006, "open", PAGE, "tap Procurar", "see Versão 100006", "tap Atualizar", "watch 60", "shot end")
        trial.kept(name)

    @way("f-question")
    def _(name):
        trial.fresh(how="-i com.android.settings --update-ownership")
        phone.sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        trial.offers(100007)
        print(trial.state())
        trial.goes(name, 100001, "open", PAGE, "tap Procurar", "see Versão 100007", "tap Atualizar", "watch 25", "shot question", "key KEYCODE_BACK", "watch 8", "shot refused")
        trial.goes(f"{name}-yes", 100007, "tap Atualizar", "watch 20", "shot question", "tap Update", "watch 40", "shot end")

    @way("g-github")
    def _(name):
        trial.fresh(releases=REAL)
        phone.sh(f"appops set {APP} REQUEST_INSTALL_PACKAGES allow")
        trial.server.newest = trial.versions / "real.json"
        code = json.loads(trial.server.newest.read_text(encoding="utf-8"))["versionCode"]
        trial.goes(name, code, "open", PAGE, "tap Procurar", f"see Versão {code}", "shot offered", "tap Atualizar", "watch 60", "shot end")
        trial.kept(name)

    print("\n===== WRONG" if trial.wrong else "\n===== ALL OF THEM WENT AS THEY SHOULD")
    print("\n".join(trial.wrong), flush=True)
    raise SystemExit(1 if trial.wrong else 0)


if __name__ == "__main__":
    main()
