"""Brings recordings of people lifting weights to the one shape that measure.mjs reads.

python recordings.py recofit exercise_data.50.0000_multionly.mat FOLDER     needs scipy and 2 GB of memory
python recordings.py mmfit   THE_UNPACKED_ZIP                    FOLDER
python recordings.py gym     archive.zip                         FOLDER

Where each comes from is in README.md. A piece is a set with up to a minute of what came before it and 12 s of what came after, none of it from the sets beside it, or up to a minute with nothing to count.
FOLDER gets readings.f64, x, y and z in g, ten times a second, and pieces.json, in the order they were done: who, a person's number, a workout's name or nobody; arm, what; reps, 0 for nothing to count, and wrote, the number that a person puts down when the arms took turns;
begins and ends, in seconds from the first reading of the piece, where somebody noted them; first and n, its readings in the other file; apart, for the people of kept-apart.txt."""
import csv, io, json, sys, zipfile
from pathlib import Path

import numpy as np

# What isn't lifted for repetitions, or is counted in another way: jumps, punches, throws, and steps that take turns.
OTHER = ("spans both", "Punches", "Twist", "Lunge", "lunge", "Burpee", "Jump", "jump", "Slam", "Wall Ball")
QUIET = ("Non-Exercise", "Rest", "Walk", "Static stretch", "Static Stretch (at your own pace)", "Plank", "Wall Squat", "Side Plank Left side", "Side Plank Right side", "Power Boat pose", "Running (treadmill)",
         "Elliptical machine", "Rowing machine", "Jump Rope", "Dynamic Stretch (at your own pace)", "Repetitive Stretching")
BETWEEN = ("Non-Exercise", "Arm Band Adjustment", "Note", "Rest")
lifted = lambda what: not any(w in what for w in OTHER)


def tenths(t, a):
    """The time of the first reading and the mean of each tenth of a second, those without any bridged by a line."""
    o = np.argsort(t, kind="stable")
    t, a = t[o], a[o]
    b = np.floor((t - t[0]) * 10).astype(int)
    n = np.bincount(b)
    s = np.stack([np.bincount(b, a[:, k]) for k in range(3)], 1)
    i, ok = np.arange(len(n)), n > 0
    return float(t[0]), np.stack([np.interp(i, i[ok], s[ok, k] / n[ok]) for k in range(3)], 1).astype(np.float32)


def fifties(t, a):
    """Fifty readings a second at even times: those of a watch come in bursts."""
    ok = np.concatenate([[True], np.diff(t) > 0])
    n = np.arange(t[0], t[-1], .02)
    return np.stack([np.interp(n, t[ok], a[ok, k]) for k in range(3)], 1).astype(np.float32)


def fives(a):
    """From fifty to ten a second."""
    return a[:len(a) // 5 * 5].astype(float).reshape(-1, 5, 3).mean(1)


def around(before, start, end, after):
    """From when to when a set is heard: [before] is when the one before it ended, [after] when the next one began."""
    return max(min(before + 3, start - .5), start - 60), min(end + 12, max(end + 2, after - 1))


def recofit(path):
    """A sensor on each forearm. Two boxes round everything, as Matlab puts them."""
    from scipy.io import loadmat
    apart = set(map(int, (Path(__file__).parent / "kept-apart.txt").read_text().split()))

    def out(o):
        while isinstance(o, np.ndarray) and o.size == 1: o = o.flat[0]
        return None if isinstance(o, np.ndarray) and not o.size else o

    for person in loadmat(path, variable_names=["subject_data"])["subject_data"][:, 0]:
        for visit in person.flat:
            who, data = int(out(visit["subjectID"])), visit["data"].flat[0]
            done = [(str(out(r[0])), float(out(r[1])), float(out(r[2])), int(out(r[4]) or 0)) for r in visit["activityStartMatrix"]]
            arms = []
            for arm, name, other in (("right", "accelDataMatrix", "(left arm)"), ("left", "slaveAccelDataMatrix", "(right arm)")):
                m = data[name]
                if len(m) < 100: continue
                first, a = tenths(m[:, 0], m[:, 1:].astype(np.float32).astype(float))
                arms.append((arm, first, a, sorted((d for d in done if d[3] > 0 and other not in d[0] and d[1] >= first and d[2] + 4 <= first + len(a) / 10), key=lambda d: d[1])))
            for arm, first, a, sets in arms:
                def piece(what, reps, start, end, t0, t1):
                    i, j = (max(0, int(round((t - first) * 10))) for t in (t0, t1))
                    return dict(who=who, arm=arm, what=what, reps=reps, apart=who in apart, begins=start - first - i / 10, ends=end - first - i / 10), a[i:j]

                for k, (what, start, end, reps) in enumerate(sets):
                    if not lifted(what): continue
                    before = max((d[2] for d in done if d[2] <= start + .5 and d[0] not in BETWEEN), default=first)
                    yield piece(what, reps, start, end, *around(before, start, end, sets[k + 1][1] if k + 1 < len(sets) else 1e9))
                if not any(s for *_, s in arms): continue
                for what, start, end, _ in done:
                    t, end = start + 3, end - 3
                    while what in QUIET and end - t >= 20:
                        yield piece(what, 0, t, min(t + 60, end), t, min(t + 60, end))
                        t += 60


def mmfit(path):
    """A watch on each wrist. The labels are in frames of the camera, and each reading has the frame and the milliseconds."""
    for labels in sorted(Path(path).rglob("w??_labels.csv")):
        workout = labels.name[:3]
        done = [(what, int(f0), int(f1), int(reps)) for f0, f1, reps, what in csv.reader(labels.open())]
        for arm in ("left", "right"):
            d = np.load(labels.with_name("%s_sw_%s_acc.npy" % (workout, arm[0])), allow_pickle=False)
            d = d[np.isfinite(d).all(1)]
            t = (d[:, 1] - d[0, 1]) / 1000
            o = np.argsort(t, kind="stable")
            t, frames, a = t[o], d[o, 0], fifties(t[o], d[o, 2:5])
            at = [(what, float(np.interp(f0, frames, t)), float(np.interp(f1, frames, t)), reps) for what, f0, f1, reps in done]
            sets = [k for k, s in enumerate(at) if lifted(s[0])]
            for n, k in enumerate(sets):
                what, start, end, wrote = at[k]
                t0, t1 = around(at[k - 1][2] if k else 0., start, end, at[sets[n + 1]][1] if n + 1 < len(sets) else 1e9)
                i, j = (max(0, int((x - t[0]) * 50)) for x in (t0, t1))
                # In the curls the arms take turns, so each wrist does half of what is written down.
                yield dict(who=workout, arm=arm, what=what, reps=round(wrote / 2) if "curl" in what else wrote, wrote=wrote, begins=start - t[0] - i / 50, ends=end - t[0] - i / 50), fives(a[i:j]) / 9.81


def gym(path):
    """A watch on the left wrist, a file for each set, with nothing round it. Gravity and the movement come apart."""
    names = ["wristMotion_%s%s" % (of, axis) for of in ("gravity", "acceleration") for axis in "XYZ"]
    with zipfile.ZipFile(path) as z:
        for name in sorted(n for n in z.namelist() if n.lower().endswith(".csv")):
            rows = [r for r in csv.DictReader(io.TextIOWrapper(z.open(name), "utf-8")) if r["secondsElapsed"] and all(r[c] for c in names)]
            try: reps = int(float(rows[0]["reps"]))
            except ValueError: continue
            t, m = np.array([float(r["secondsElapsed"]) for r in rows]), np.array([[float(r[c]) for c in names] for r in rows])
            a = fives(fifties(t, (m[:, :3] + m[:, 3:]) / np.median(np.linalg.norm(m[:, :3], axis=1))))
            yield dict(who=None, arm="left", what=rows[0]["activity"].strip().lower(), reps=reps, begins=None, ends=None), a


if __name__ == "__main__":
    kind, source, folder = sys.argv[1], sys.argv[2], Path(sys.argv[3])
    folder.mkdir(parents=True, exist_ok=True)
    pieces, first = [], 0
    with open(folder / "readings.f64", "wb") as f:
        for piece, a in {"recofit": recofit, "mmfit": mmfit, "gym": gym}[kind](source):
            pieces.append({**piece, "first": first, "n": len(a)})
            first += len(a)
            f.write(np.asarray(a, "<f8").tobytes())
    (folder / "pieces.json").write_text(json.dumps(pieces))
    sets = [p for p in pieces if p["reps"]]
    print("%d recordings of sets, %d pieces with nothing to count, %.1f hours" % (len(sets), len(pieces) - len(sets), first / 36000))
