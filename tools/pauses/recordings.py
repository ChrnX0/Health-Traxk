"""Fetches the training set of the PhysioNet/CinC Challenge 2018 and keeps of each night only when the heart beat, the stages and the pauses that the specialists noted.

python recordings.py FOLDER [NIGHT ...]     without names, all 994 nights: some 140 GB to read, 190 MB to keep; run again, it goes on from where it stopped"""
import concurrent.futures, json, os, sys, threading, time

import numpy as np
import requests
from scipy import signal

SITE = "https://physionet.org/files/challenge-2018/1.0.0/training/"
RATE, CHANNELS, HEART, HEAD = 200, 13, 12, 24     # samples a second; channels side by side, the ECG last; bytes before the first sample
PAUSES = ("resp_obstructiveapnea", "resp_centralapnea", "resp_mixedapnea", "resp_hypopnea")
own = threading.local()


def get(path):
    for again in range(5):
        try:
            if not hasattr(own, "session"): own.session = requests.Session()
            answer = own.session.get(SITE + path, timeout=180)
            answer.raise_for_status()
            if len(answer.content) == int(answer.headers.get("Content-Length", len(answer.content))): return answer.content
            wrong = "cut short"
        except requests.RequestException as e: wrong = e
        own.session = requests.Session()
        time.sleep(5 * (again + 1))
    raise IOError("%s: %s" % (path, wrong))


def noted(data):
    """The annotations of a file in MIT's format that carry words: [(second, words)]"""
    words, at, now, i = [], [], 0, 0
    while i + 1 < len(data):
        low, high = data[i], data[i + 1]
        kind, size = high >> 2, (high & 3) << 8 | low
        i += 2
        if kind == 0 and size == 0: break
        if kind == 59:                                                             # a long way to the next one, in two words, the upper first
            now += int.from_bytes(data[i:i + 2], "little", signed=True) << 16 | int.from_bytes(data[i + 2:i + 4], "little")
            i += 4
        elif kind == 63:                                                           # the words of the one before
            words[-1] = data[i:i + size].decode("latin1").replace("\0", "").strip()
            i += size + size % 2
        elif kind < 50:
            now += size
            at.append(now / RATE)
            words.append("")
    return list(zip(at, words))


def told(notes):
    """-> the stages [(from, to, stage)] and the pauses [(from, to)] of a night"""
    starts, pauses, open_ = [], [], {}
    for t, word in notes:
        if word in ("W", "N1", "N2", "N3", "R"): starts.append((t, word))
        elif word.startswith("("): open_[word[1:]] = t
        elif word.endswith(")") and word[:-1] in open_:
            begun = open_.pop(word[:-1])
            if word[:-1] in PAUSES: pauses.append((begun, t))
    last = notes[-1][0] if notes else 0
    return [(t, starts[i + 1][0] if i + 1 < len(starts) else last, stage) for i, (t, stage) in enumerate(starts)], pauses


def heartbeats(x, rate=RATE):
    """When each beat came (s): the peaks of the 8 to 30 Hz part of an ECG that stand over 0.45 of the upper fifth of those within 8 s, each at its sharpest point, between two samples."""
    y = signal.sosfiltfilt(signal.butter(3, [8, 30], btype="band", fs=rate, output="sos"), x.astype(float))
    size = np.convolve(np.abs(y), np.ones(int(.1 * rate)) / int(.1 * rate), "same")
    peaks, _ = signal.find_peaks(size, distance=int(.35 * rate))
    height, t = size[peaks], peaks / rate
    first, last = np.searchsorted(t, t - 8), np.searchsorted(t, t + 8)
    high = np.zeros(len(peaks), bool)
    for i in range(len(peaks)):
        near = np.sort(height[first[i]:last[i]])
        high[i] = height[i] > .45 * near[int(.8 * (len(near) - 1))]
    peaks, w = peaks[high], int(.08 * rate)
    if not len(peaks): return np.zeros(0)
    up = np.median([y[max(0, p - w):p + w + 1].max() for p in peaks[:2000]])
    down = np.median([-y[max(0, p - w):p + w + 1].min() for p in peaks[:2000]])
    if up < down: y = -y
    out = []
    for p in peaks:
        a = max(1, p - w)
        k = a + int(np.argmax(y[a:p + w + 1]))
        if k + 1 >= len(y): continue
        bend = y[k - 1] - 2 * y[k] + y[k + 1]
        out.append((k + (.5 * (y[k - 1] - y[k + 1]) / bend if bend else 0)) / rate)
    out = np.unique(out)
    return out[np.r_[True, np.diff(out) > .25]]


def fetch(folder, name):
    beats = os.path.join(folder, "beats", name + ".npy")
    stages, pauses = told(noted(get("%s/%s.arousal" % (name, name))))
    if not os.path.exists(beats):
        x = np.frombuffer(get("%s/%s.mat" % (name, name)), "<i2", offset=HEAD)
        np.save(beats + ".part.npy", heartbeats(x[:len(x) // CHANNELS * CHANNELS].reshape(-1, CHANNELS)[:, HEART]))
        os.replace(beats + ".part.npy", beats)
    return dict(stages=stages, pauses=pauses)


if __name__ == "__main__":
    folder, names = sys.argv[1], sys.argv[2:]
    os.makedirs(os.path.join(folder, "beats"), exist_ok=True)
    names = names or sorted(n.strip("/") for n in get("RECORDS").decode().split())
    nights, begun = {}, time.time()
    with concurrent.futures.ThreadPoolExecutor(3) as pool:
        for name, night in zip(names, pool.map(lambda n: fetch(folder, n), names)):
            nights[name] = night
            if len(nights) % 25 == 0: print("%d of %d nights, %.0f min" % (len(nights), len(names), (time.time() - begun) / 60), flush=True)
    with open(os.path.join(folder, "nights.json"), "w") as f: json.dump(nights, f)
    print(len(nights), "nights in", folder)
