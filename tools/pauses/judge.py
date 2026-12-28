"""Tells how well weights find the pauses that specialists noted, against limits written before anybody looked.

python judge.py pauses.bin FOLDER [--healthy FOLDER] [--apart] [--cut 30]

FOLDER holds nights as recordings.py writes them. Those of --healthy are of people taken as without pauses, whose recordings nobody noted: they only count for false signs. --apart keeps to the nights in kept-apart.txt.
A night comes as the app meets it: from falling asleep to the last waking up, by beats that go wrong as on a wrist. Look at new people once: a limit moved, or weights chosen, after a look tells nothing of the next person."""
import argparse, multiprocessing, os

import numpy as np

import pauses as P

QUARTER = .25
LIMITS = {
    "A1": (.90, True, "ten-minute pieces with 3 or more pauses read higher than those with none, share of the nights"),
    "A2": (.85, True, "how surely one tells such a piece from one with none, half of the nights at least (AUC)"),
    "B": (.85, True, "how surely the share with signs tells 30 or more pauses an hour from fewer than 5 (AUC)"),
    "C": (.80, True, "halves of a night 20 or more an hour apart, share told right"),
    "D1": (.10, False, "nights with fewer than 5 an hour that have signs in over a quarter of the sleep"),
    "D2": (.12, False, "stretches without a pause that have the sign"),
    "E": (.75, True, "stretches with the sign that hold a pause, nights with 15 or more an hour")}


def tells(low, high):
    """How often a value of the second lot is above one of the first; as often as not is a coin's 0.5."""
    low, high = np.asarray(low)[None, :], np.asarray(high)[:, None]
    return float(np.mean((high > low) + .5 * (high == low))) if low.size and high.size else np.nan


def met(night, name, layers, error, lost):
    """A night as the app meets it. For each ten seconds: pauses expected to end, asleep, share with a line, pauses that did end"""
    sleeps = [(a, b) for a, b, stage in night["stages"] if P.asleep(stage)]
    start, end = min(a for a, _ in sleeps), max(b for _, b in sleeps)
    n = int((end - start) // P.STEP)
    t, gaps = P.on_a_wrist(night["beats"], error, lost, P.seed_of(name))
    k = (t > start) & (t <= end)
    expected, clear = P.night(t[k] - start, gaps[k], n, layers)
    slept, ended = np.zeros((2, n))
    for a, b in sleeps: slept[max(round((a - start) / P.STEP), 0):max(round((b - start) / P.STEP), 0)] = 1
    for _, b in night["pauses"]:
        if 0 <= int((b - start) // P.STEP) < n: ended[int((b - start) // P.STEP)] += 1
    return expected, slept, clear, ended


def one(job):
    name, night, layers, errors, cut = job
    out = []
    for error, lost in errors:
        expected, slept, clear, ended = met(night, name, layers, error, lost)
        s = P.stretches(expected, slept, clear, cut)
        at, size, sign = (np.array([v[i] for v in s]) for i in (0, 1, 3))
        held = np.array([ended[i * P.STEPS:(i + 1) * P.STEPS].sum() for i in at])
        # Ten-minute pieces, half of them slept through and half with a line.
        n = len(expected) // 60
        pieces = lambda v: v[:n * 60].reshape(n, 60)
        z = pieces(slept).sum(1)
        ok = (z >= 30) & (pieces(clear).mean(1) >= .5)
        reads, truth = (pieces(expected) * pieces(slept)).sum(1)[ok] / z[ok], pieces(ended).sum(1)[ok]
        none, many = reads[truth == 0], reads[truth >= 3]
        inside = (bool(many.mean() > none.mean()), tells(none, many)) if min(len(none), len(many)) >= 3 else None
        # The two halves of the night, each with half an hour that can be read.
        halves, half = [], len(expected) // P.STEPS // 2
        for k in (at < half, at >= half) if len(at) >= 12 else ():
            if k.sum() < 6: break
            in_it = np.concatenate([np.arange(i * P.STEPS, (i + 1) * P.STEPS) for i in at[k]])
            halves.append(((size * sign)[k].sum() / size[k].sum(), ended[in_it].sum() / (slept[in_it].sum() * P.STEP / 3600)))
        out.append(dict(size=size, sign=sign.astype(bool), held=held, inside=inside, halves=halves if len(halves) == 2 else None))
    return name, P.an_hour(night), out


def measure(people, healthy, level):
    """people, healthy: what `one` gave of each night. -> {limit's name: (value, of how many)}"""
    known = [(rate, out[level]) for _, rate, out in people if len(out[level]["size"])]
    quiet = [(0, out[level]) for _, _, out in healthy if len(out[level]["size"])]
    share = lambda n: (n["size"] * n["sign"]).sum() / n["size"].sum()
    inside = [n["inside"] for _, n in known if n["inside"]]
    apart = [(b[0] - a[0], b[1] - a[1]) for a, b in (n["halves"] for _, n in known if n["halves"])]
    apart = [(said, true) for said, true in apart if abs(true) >= 20]
    few, most = [share(n) for rate, n in known if rate < 5], [share(n) for rate, n in known if rate >= 30]
    calm = few + [share(n) for _, n in quiet]
    joined = lambda nights, key: np.concatenate([n[key] for _, n in nights]) if nights else np.zeros(0)
    empty = joined(known + quiet, "sign")[joined(known + quiet, "held") == 0]
    ill = [(rate, n) for rate, n in known if rate >= 15]
    held = joined(ill, "held")[joined(ill, "sign").astype(bool)] > 0
    mean = lambda v: float(np.mean(v)) if len(v) else np.nan
    return {"A1": (mean([up for up, _ in inside]), "%d nights" % len(inside)), "A2": (float(np.median([auc for _, auc in inside])) if inside else np.nan, "%d nights" % len(inside)),
            "B": (tells(few, most), "%d people and %d" % (len(few), len(most))), "C": (mean([(said * true > 0) + .5 * (said == 0) for said, true in apart]), "%d nights" % len(apart)),
            "D1": (mean([v > QUARTER for v in calm]), "%d of %d" % (sum(v > QUARTER for v in calm), len(calm))), "D2": (mean(empty), "%d of %d" % (empty.sum(), len(empty))), "E": (mean(held), "%d of %d" % (held.sum(), len(held)))}


if __name__ == "__main__":
    ask = argparse.ArgumentParser()
    ask.add_argument("weights")
    ask.add_argument("folder")
    ask.add_argument("--healthy")
    ask.add_argument("--apart", action="store_true")
    ask.add_argument("--cut", type=float, default=30)
    ask = ask.parse_args()
    with open(ask.weights, "rb") as f: layers = P.unpack(f.read())
    only = None
    if ask.apart:
        with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "kept-apart.txt")) as f: only = f.read().split()
    found = []
    with multiprocessing.get_context("fork").Pool(4) as pool:
        for nights in (P.read(ask.folder, only), P.read(ask.healthy) if ask.healthy else {}):
            found.append(pool.map(one, [(name, night, layers, list(P.ERRORS.values()), ask.cut) for name, night in nights.items()], chunksize=4))
    print("%d nights, %d of people taken as without pauses, the sign from %g an hour" % (len(found[0]), len(found[1]), ask.cut))
    for level, error in enumerate(P.ERRORS):
        print(error)
        for name, (value, of) in measure(*found, level).items():
            limit, least, words = LIMITS[name]
            print("  %-2s %.3f %s %.2f %s  %s (%s)" % (name, value, ">=" if least else "<=", limit, "holds" if (value >= limit if least else value <= limit) else "FAILS", words, of))
