"""Makes a year of made-up data as uneven as real use: python3 mess.py FROM.db TO.db SEED

Gaps, days without a summary, trips to other time zones, two bands on one day, imported nights and readings, nights
without stages, values the band leaves out or sends as zero, and readings taken by hand.
"""
import random, shutil, sqlite3, sys

source, target, seed = sys.argv[1], sys.argv[2], int(sys.argv[3])
shutil.copy(source, target)
db = sqlite3.connect(target)
r = random.Random(seed)
days = [d for d, in db.execute("SELECT ts FROM summaries ORDER BY ts")]
columns = [c[1] for c in db.execute("PRAGMA table_info(summaries)")]
numbers = [c for c in columns if c not in ("ts", "tz", "band", "updated_at")]

# Hours, days and weeks nothing was worn.
for _ in range(60):
    at = r.choice(days) + r.randrange(86400)
    db.execute("DELETE FROM minutes WHERE ts >= ? AND ts < ?", (at, at + r.choice([1800, 7200, 30000, 90000, 400000])))
# Readings that are missing, zero or came from an import.
for column in ("hr", "steps", "spo2", "stress", "active_kcal", "distance", "intensity"):
    for value in ("NULL", "0"):
        for _ in range(40):
            at = r.choice(days) + r.randrange(86400)
            db.execute(f"UPDATE minutes SET {column} = {value} WHERE ts >= ? AND ts < ?", (at, at + r.choice([600, 3600, 20000, 100000])))
for _ in range(30):
    at = r.choice(days)
    db.execute("UPDATE minutes SET hr_origin = 2, spo2_origin = 2, stress_origin = 2, intensity = NULL WHERE ts >= ? AND ts < ?", (at, at + 86400 * r.randrange(1, 4)))
for _ in range(400):
    at = r.choice(days) + r.randrange(86400)
    kind = r.randrange(3)
    db.execute("INSERT OR IGNORE INTO manual (ts, kind, value, value2, origin) VALUES (?, ?, ?, NULL, 1)", (at, kind, r.randrange(50, 99)))
# Days without a summary, with an import's, or missing some of its fields.
for day in r.sample(days, 40): db.execute("DELETE FROM summaries WHERE ts = ?", (day,))
for day in r.sample(days, 40): db.execute("UPDATE summaries SET updated_at = NULL WHERE ts = ?", (day,))
for day in r.sample(days, 120):
    for column in r.sample(numbers, 5): db.execute(f"UPDATE summaries SET {column} = {r.choice(['NULL', '0'])} WHERE ts = ?", (day,))
# A second band on some days.
db.execute("INSERT OR IGNORE INTO bands (number, address) VALUES (1, 'AA:AA:AA:AA:AA:AA'), (2, 'BB:BB:BB:BB:BB:BB')")
for day in r.sample(days, 50):
    row = db.execute("SELECT * FROM summaries WHERE ts = ?", (day,)).fetchone()
    if not row: continue
    row = dict(zip(columns, row))
    for band in (1, 2):
        copy = dict(row, band=band, steps_band=r.randrange(0, 9000), kcal_band=r.randrange(0, 500), steps_offset=r.choice([0, 0, 900]), kcal_offset=0)
        db.execute(f"INSERT OR REPLACE INTO band_summaries ({', '.join(copy)}) VALUES ({', '.join('?' * len(copy))})", list(copy.values()))
# Trips: a stretch of days dated by another midnight, and one date seen from both zones.
for _ in range(4):
    first = r.randrange(5, len(days) - 25)
    tz = r.choice([-18000, 0, 3600, 19800, 32400, 46800])
    for day in days[first:first + r.randrange(4, 15)]:
        row = db.execute("SELECT * FROM summaries WHERE ts = ?", (day,)).fetchone()
        if not row: continue
        row = dict(zip(columns, row))
        moved = day + row["tz"] - tz
        if r.random() < 0.8: db.execute("DELETE FROM summaries WHERE ts = ?", (day,))
        db.execute(f"INSERT OR REPLACE INTO summaries ({', '.join(row)}) VALUES ({', '.join('?' * len(row))})", [moved if k == "ts" else tz if k == "tz" else v for k, v in row.items()])
        db.execute("UPDATE sleep SET tz = ? WHERE start >= ? AND start < ?", (tz, day, day + 86400))
        db.execute("UPDATE minutes SET tz = ? WHERE ts >= ? AND ts < ?", (tz, day, day + 86400))
# Nights: gone, imported, without stages or without the band's own figures.
nights = [n for n, in db.execute("SELECT start FROM sleep ORDER BY start")]
for night in r.sample(nights, 20):
    db.execute("DELETE FROM sleep WHERE start = ?", (night,)); db.execute("DELETE FROM sleep_stages WHERE session = ?", (night,))
for night in r.sample(nights, 25): db.execute("UPDATE sleep SET file = 'mifitness-export', source = 3 WHERE start = ?", (night,))
for night in r.sample(nights, 25):
    db.execute("DELETE FROM sleep_stages WHERE session = ?", (night,))
    db.execute("UPDATE sleep SET deep_min = NULL, light_min = NULL, rem_min = NULL, awake_min = NULL WHERE start = ?", (night,))
for night in r.sample(nights, 60):
    for column in r.sample(["score", "avg_hr", "avg_spo2", "in_bed"], 2): db.execute(f"UPDATE sleep SET {column} = NULL WHERE start = ?", (night,))
for table in ("hrv", "sleep_motion"):
    for night in r.sample(nights, 30): db.execute(f"DELETE FROM {table} WHERE start BETWEEN ? AND ?", (night - 3600, night + 3600))
db.commit()
print({t: db.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0] for t in ("minutes", "summaries", "band_summaries", "sleep", "sleep_stages", "manual", "hrv")})
