"""Makes the numbers of CompetedLifts.kt: what people who compete in powerlifting lift, by sex, age and body weight.

    python3 tools/strength/marks.py openpowerlifting-latest.zip

Needs numpy and pandas, 2 GB of memory and a minute. The file, 130 MB, comes from https://openpowerlifting.gitlab.io/opl-csv/bulk-csv.html and
stays out of the repository: it holds names of people. Its data are in the public domain. The project asks to be named as in docs/metricas-novas.md.

Who counts: 18 to 74 years old, with no equipment but belt and sleeves ("Raw"), at sanctioned meets that test for drugs, in the five years up to
LAST. The middle rises from year to year, so older results would set lower marks. Each person counts once in each age band and lift, by the best of
the entries for the weight of that day.

How: ln(kg) = middle + spread x z(share). The middle has a number for each age band and follows the logarithm of the body weight up to its cube, the
two youngest bands with a bend of their own; the spread has a number for each band and follows the logarithm of the weight up to its square; z, one
for each twentieth of the people, is read off what is left. The middle is a median regression, so that nobody with an odd result pulls it.

It prints the table, how far the marks are from what they should be on people left out of the fit, and marks to try the Kotlin code with."""
import sys, zipfile
import numpy as np, pandas as pd

FIRST, LAST = "2021-12-16", "2026-12-15"
LIFTS = {"SQUAT": "Best3SquatKg", "BENCH_PRESS": "Best3BenchKg", "DEADLIFT": "Best3DeadliftKg"}
EDGES = [18, 20, 25, 30, 35, 40, 45, 50, 55, 60, 65, 70, 75]
BANDS = [f"{a}-{b - 1}" for a, b in zip(EDGES, EDGES[1:])]
SHARES = np.arange(5, 100, 5) / 100
MIDDLE = {"M": 80.0, "F": 65.0}  # Body weights that the logarithms are counted from.
FITTED = {"M": (50, 200), "F": (40, 170)}  # Body weights that the fit takes in.
ENOUGH, NEAR = 100, 0.10  # A body weight is offered with as many people as this within so much of it, in each of the lifts.


def read(path):
    """The results that count, with a number in place of each name."""
    columns = ["Name", "Sex", "Equipment", "Age", "BodyweightKg", *LIFTS.values(), "Place", "Tested", "Date", "Sanctioned"]
    text = {c: str for c in ("Name", "Sex", "Equipment", "Place", "Tested", "Date", "Sanctioned")}
    kept = []
    with zipfile.ZipFile(path) as z:
        name = next(n for n in z.namelist() if n.endswith(".csv"))
        with z.open(name) as f:
            for c in pd.read_csv(f, usecols=columns, chunksize=400_000, dtype=text):
                c = c[(c.Equipment == "Raw") & (c.Tested == "Yes") & (c.Sanctioned == "Yes") & c.Sex.isin(["M", "F"]) & (c.Place != "DD")]
                c = c[c.Date.between(FIRST, LAST) & c.Age.between(EDGES[0], EDGES[-1] - 0.1) & (c.BodyweightKg > 0)]
                kept.append(c.assign(person=pd.util.hash_array(c.Name.fillna("").to_numpy(dtype=object)))[["person", "Sex", "Age", "BodyweightKg", *LIFTS.values()]])
    d = pd.concat(kept, ignore_index=True)
    return name, d.assign(band=np.digitize(d.Age, EDGES) - 1)


def of(d, sex, lift):
    s = d[(d.Sex == sex) & (d[LIFTS[lift]] > 0) & d.BodyweightKg.between(*FITTED[sex])]
    return s.person.values, s.band.values, s.BodyweightKg.values, np.log(s[LIFTS[lift]].values)


def terms(sex, band, weight):
    """What the middle is made of: bands, three powers of the weight, and two more of each of the two youngest bands."""
    lb = np.log(weight / MIDDLE[sex])
    return np.column_stack([np.eye(len(BANDS))[band], lb, lb ** 2, lb ** 3] + [lb ** p * (band == b) for b in (0, 1) for p in (1, 2)])


def spread_terms(sex, band, weight):
    lb = np.log(weight / MIDDLE[sex])
    return np.column_stack([np.eye(len(BANDS))[band], lb, lb ** 2])


def best(person, band, left):
    """The entry of each person in each band that stands highest over the middle."""
    order = np.lexsort((-left, person, band))
    first = np.r_[True, (person[order][1:] != person[order][:-1]) | (band[order][1:] != band[order][:-1])]
    return order[first]


def median_fit(X, y, beta):
    beta = np.linalg.lstsq(X, y, rcond=None)[0] if beta is None else beta
    for _ in range(25):
        w = 1 / np.maximum(np.abs(y - X @ beta), 2e-3)
        beta = np.linalg.solve((X.T * w) @ X + 1e-9 * np.eye(X.shape[1]), (X.T * w) @ y)
    return beta


def spread_fit(X, far):
    g = np.linalg.lstsq(X, np.log(np.maximum(far, 5e-3)), rcond=None)[0]
    for _ in range(20):
        g = g + np.linalg.lstsq(X, far / np.exp(X @ g) - 1, rcond=None)[0]
    return g


def fit(sex, person, band, weight, y):
    X = terms(sex, band, weight)
    middle, beta = X @ np.linalg.lstsq(X, y, rcond=None)[0], None
    for _ in range(3):  # Whose entry is best depends on the middle, and the middle on whose entries count.
        k = best(person, band, y - middle)
        beta = median_fit(X[k], y[k], beta)
        middle = X @ beta
    k = best(person, band, y - middle)
    S = spread_terms(sex, band[k], weight[k])
    g = spread_fit(S, np.abs(y[k] - middle[k]))
    return beta, g, np.quantile((y[k] - middle[k]) / np.exp(S @ g), SHARES), len(np.unique(person)), len(k)


def marks(sex, f, band, weight, shares=SHARES):
    b, w = np.array([band]), np.array([float(weight)])
    z = np.interp(shares, SHARES, f[2])
    return np.exp((terms(sex, b, w) @ f[0])[0] + np.exp((spread_terms(sex, b, w) @ f[1])[0]) * z)


def off(sex, f, person, band, weight, y):
    """How far the shares of these people under each mark are from what they should be, in points of a hundred, in groups of 200 and more."""
    k = best(person, band, y - terms(sex, band, weight) @ f[0])
    z = (y[k] - terms(sex, band[k], weight[k]) @ f[0]) / np.exp(spread_terms(sex, band[k], weight[k]) @ f[1])
    cuts = np.quantile(weight[k], np.linspace(0, 1, 9))
    out = []
    for a in range(0, len(BANDS), 2):
        for lo, hi in zip(cuts, cuts[1:]):
            i = (band[k] // 2 == a // 2) & (weight[k] >= lo) & (weight[k] < hi)
            if i.sum() >= 200:
                far = 100 * (np.array([(z[i] < t).mean() for t in f[2]]) - SHARES)
                out.append((np.abs(far).max(), (far ** 2).mean(), 1e4 * (SHARES * (1 - SHARES)).mean() / i.sum()))
    worst, square, chance = np.array(out).T
    return len(out), np.sqrt(max(0, square.mean() - chance.mean())), np.median(worst), worst.max()


def offered(d, sex, band):
    """From which to which body weight there are enough people to stand among, in whole kilograms."""
    s = d[(d.Sex == sex) & (d.band == band)]
    ends = []
    for column in LIFTS.values():
        l = s[s[column] > 0]
        ok = [w for w in range(35, 221) if l.person[l.BodyweightKg.between(w * (1 - NEAR), w * (1 + NEAR))].nunique() >= ENOUGH]
        assert ok == list(range(ok[0], ok[-1] + 1)), (sex, BANDS[band], column)
        ends.append((ok[0], ok[-1]))
    return max(e[0] for e in ends), min(e[1] for e in ends)


def main():
    name, d = read(sys.argv[1])
    print(f"// {name}, {FIRST} to {LAST}: {len(d)} entries of {d.person.nunique()} people")
    numbers = lambda a: ", ".join(f"{x:.4f}" for x in a)
    fits, lines = {}, []
    for sex in "MF":
        print(f"// {sex}: body weights " + ", ".join("%d..%d" % offered(d, sex, b) for b in range(len(BANDS))))
        for lift in LIFTS:
            person, band, weight, y = of(d, sex, lift)
            f = fits[sex, lift] = fit(sex, person, band, weight, y)
            n = len(BANDS)
            print(f"// {sex} {lift}: {f[3]} people, {f[4]} counting each band")
            for a in (f[0][:n], f[0][n:n + 3], f[0][n + 3:], f[1][:n], f[1][n:], f[2]):
                print(f"doubleArrayOf({numbers(a)}),")
            half = person % 2 == 0
            told = [off(sex, fit(sex, *(v[h] for v in (person, band, weight, y))), *(v[~h] for v in (person, band, weight, y))) for h in (half, ~half)]
            lines.append(f"{sex} {lift}: on people left out, {sum(t[0] for t in told)} groups: beyond chance {np.sqrt(np.mean([t[1] ** 2 for t in told])):.2f} points, "
                         f"worst mark of a group {np.mean([t[2] for t in told]):.1f} in the middle and {max(t[3] for t in told):.1f} at most")
    print("\n".join("// " + l for l in lines))
    print("// To try the code with: sex, lift, band, body weight, people within 4%, marks of 5, 10, 25, 50, 75, 90 and 95 in 100; the same read off those people")
    seven = np.array([5, 10, 25, 50, 75, 90, 95]) / 100
    for sex, lift, band, w in (("M", "BENCH_PRESS", 5, 78), ("M", "SQUAT", 5, 78), ("M", "DEADLIFT", 5, 78), ("M", "SQUAT", 1, 75), ("M", "DEADLIFT", 0, 120),
                               ("M", "BENCH_PRESS", 9, 95), ("F", "BENCH_PRESS", 3, 70), ("F", "SQUAT", 1, 58), ("F", "DEADLIFT", 9, 72)):
        person, b, weight, y = of(d, sex, lift)
        i = (b == band) & (np.abs(weight / w - 1) <= 0.04)
        raw = pd.Series(np.exp(y[i])).groupby(person[i]).max()
        print(f"// {sex} {lift} {BANDS[band]} {w}: {np.round(marks(sex, fits[sex, lift], band, w, seven), 1).tolist()} of {len(raw)}: {np.round(raw.quantile(seven).values, 1).tolist()}")


if __name__ == "__main__":
    main()
