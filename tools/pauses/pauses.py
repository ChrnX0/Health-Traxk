"""What the app does with the beats of a night, step by step as NightPauses and PauseNetwork do it, in numpy alone.

A night is a folder's entry: when each beat came (s), the stages [(from, to, "W", "N1", "N2", "N3", "R" or "?")] and the pauses noted [(from, to)], all counted from the start of the recording."""
import json, os, re, struct, zlib

import numpy as np

STEP = 10                  # seconds for which the network says how many pauses it expects to end
POINTS = 20                # points of the line in a step: two a second
HOLE = 5.0                 # seconds between two beats past which there is no line
AROUND = 120               # points on each side whose mean the line is measured from: a minute
UNIT, FURTHEST = .05, 8    # the line's unit, 5 %, and how many of them count at most
NEARER = 68                # of 100 points, how many lie nearer to that mean than the night's own swing
STEPS = 30                 # steps in a stretch: five minutes
ERRORS = {"exact": (0, 0), "10 ms": (10, .02), "20 ms": (20, .05)}    # how a wrist goes wrong: random error in ms, share of the beats lost

# The network's layers in the order they are used: outputs, inputs, width, stride, dilation.
LAYERS = [(16, 3, 9, 2, 1)]
for d in (1, 4, 16): LAYERS += [(16, 16, 7, 1, d), (16, 16, 1, 1, 1)]
LAYERS += [(32, 16, 5, 5, 1)]
for d in (1, 2, 4, 8): LAYERS += [(32, 32, 7, 1, d), (32, 32, 1, 1, 1)]
LAYERS += [(32, 32, 2, 2, 1), (2, 32, 1, 1, 1)]


def seed_of(night):
    """Each night has dice of its own, so that a second run draws the same errors."""
    return int(night[2:4]) * 10000 + int(night[5:]) if re.fullmatch(r"tr\d\d-\d{4}", night) else zlib.crc32(night.encode()) % 2 ** 31


def read(folder, only=None):
    """{name: night} of a folder that recordings.py wrote, or of one in the same shape: nights.json and beats/<name>.npy."""
    with open(os.path.join(folder, "nights.json")) as f: notes = json.load(f)
    out = {}
    for name in sorted(only or notes):
        beats = os.path.join(folder, "beats", name + ".npy")
        if name in notes and os.path.exists(beats): out[name] = dict(notes[name], beats=np.load(beats))
    return out


def asleep(stage): return stage not in ("W", "?")
def hours(night): return sum(b - a for a, b, stage in night["stages"] if asleep(stage)) / 3600
def an_hour(night): return len(night["pauses"]) / hours(night)


def on_a_wrist(beats, error, lost, seed):
    """The beats as a band would give them: each at a random distance of `error` ms, a share `lost` of them missing, the intervals in whole tens of ms. -> when each interval ended (s), its length (ms)"""
    dice = np.random.default_rng(seed)
    t = beats + dice.normal(0, error / 1000, len(beats)) if error else beats.copy()
    t = np.sort(t[dice.random(len(t)) >= lost])
    return t[1:], np.round(np.diff(t) * 1000 / 10) * 10


def normal(t, gaps):
    """SleepBeats.normal: intervals of 300 to 2000 ms with no jump over 20 % from the beat right before."""
    fits = (gaps >= 300) & (gaps <= 2000)
    follows = np.r_[False, (np.diff(t) > 0) & (np.abs(np.diff(t) * 1000 - gaps[1:]) <= 100)]
    jump = follows & np.r_[False, fits[:-1] & (np.abs(np.diff(gaps)) > .2 * gaps[:-1])]
    return t[fits & ~jump], gaps[fits & ~jump]


def line(t, gaps, n):
    """The logarithm of the interval at n points, two a second, on straight lines between the beats, less its mean in the two minutes around. -> the line, where there is none"""
    y = np.log(gaps / 1000)
    at = np.arange(n) / (POINTS / STEP)
    j = np.searchsorted(t, at)
    ok = (j > 0) & (j < len(t))
    a, b = np.clip(j - 1, 0, len(t) - 1), np.clip(j, 0, len(t) - 1)
    apart = t[b] - t[a]
    ok &= (apart <= HOLE) & (apart > 0)
    x = np.where(ok, y[a] + (y[b] - y[a]) * (at - t[a]) / np.where(apart > 0, apart, 1), 0.0)
    total, count = np.r_[0, np.cumsum(x)], np.r_[0, np.cumsum(ok)]
    lo, hi = np.maximum(np.arange(n) - AROUND, 0), np.minimum(np.arange(n) + AROUND + 1, n)
    mean = (total[hi] - total[lo]) / np.maximum(count[hi] - count[lo], 1)
    return np.where(ok, np.clip((x - mean) / UNIT, -FURTHEST, FURTHEST), 0).astype(np.float32), ~ok


def swing(x, none):
    """How far the line of this night stands from its mean."""
    there = ~none
    return float(np.percentile(np.abs(x[there]), NEARER)) + UNIT if there.sum() > 1000 else 1.0


def pack(layers):
    """Weights and shifts of each layer as PauseNetwork reads them: the step they are counted in, 32 bits, and then whole numbers of 16 bits, all with the highest byte first."""
    out = b""
    for weights, shifts, *_ in layers:
        for v in (weights, shifts):
            step = np.abs(v).max() / 32767
            out += struct.pack(">f", step) + np.round(v.ravel() / np.float64(np.float32(step))).clip(-32767, 32767).astype(">i2").tobytes()
    return out


def unpack(data):
    """-> [(weights [output][input][place], shifts [output], stride, dilation)]"""
    out, i = [], 0
    for outputs, inputs, width, stride, dilation in LAYERS:
        both = []
        for shape in ((outputs, inputs, width), (outputs,)):
            size = int(np.prod(shape))
            both.append((np.frombuffer(data, ">i2", size, i + 4).astype(np.float64) * struct.unpack_from(">f", data, i)[0]).reshape(shape))
            i += 4 + 2 * size
        out.append((*both, stride, dilation))
    assert i == len(data), "these aren't the weights of this network"
    return out


def convolve(x, layer, pad=0):
    weights, shifts, stride, dilation = layer
    width = weights.shape[2]
    n = (x.shape[1] + 2 * pad - dilation * (width - 1) - 1) // stride + 1
    x = np.pad(x, ((0, 0), (pad, pad)))
    return shifts[:, None] + sum(weights[:, :, k] @ x[:, k * dilation:k * dilation + stride * n:stride][:, :n] for k in range(width))


def ends(x, layers):
    """x [3][points] -> how many pauses are expected to end in each ten seconds."""
    on = lambda v: np.maximum(v, 0)
    left = iter(layers)
    def blocks(v, how_many):
        for _ in range(how_many):
            wide = next(left)
            v = v + convolve(on(convolve(v, wide, 3 * wide[3])), next(left))
        return v
    v = blocks(on(convolve(x, next(left), 4)), 3)
    v = blocks(on(convolve(v, next(left))), 4)
    v = on(convolve(v, next(left)))
    return np.log1p(np.exp(convolve(v, next(left))[1]))


def night(t, gaps, steps, layers):
    """-> pauses expected to end in each ten seconds, the share of each that has a line"""
    x, none = line(*normal(t, gaps), steps * POINTS)
    k = swing(x, none)
    return ends(np.stack([x / k, none, np.full(len(x), np.log(k))]), layers)[:steps], 1 - none.reshape(steps, POINTS).mean(1)


def stretches(expected, slept, clear, cut):
    """The five minutes slept through for at least half and with at least half of their line: [(place, steps asleep, pauses an hour, has the sign)]"""
    out = []
    for i in range(len(expected) // STEPS):
        k = slice(i * STEPS, (i + 1) * STEPS)
        s = slept[k].sum()
        if s >= STEPS / 2 and clear[k].mean() >= .5:
            rate = (expected[k] * slept[k]).sum() / (s * STEP / 3600)
            out.append((i, s, rate, rate >= cut))
    return out
