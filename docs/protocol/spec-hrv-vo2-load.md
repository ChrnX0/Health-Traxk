# HRV, VO₂ max, training load and related metrics (Band 10)

What the Xiaomi Smart Band 10 (M2459B1, firmware 3.2.7) records and sends for HRV, VO₂ max, training load, recovery time, training effect and Vitality, and what OpenMemeBand computes on the phone where the band gives no number.

Related specs: [spec-activity-sync.md](spec-activity-sync.md), [spec-activity-daily.md](spec-activity-daily.md), [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) and [spec-mi-fitness-export.md](spec-mi-fitness-export.md).

Verification labels:

- **Confirmed on a Band 10**: seen on a test band, in OpenMemeBand's logs or through its parsers.
- **Not yet confirmed on hardware**: the format is known, but it has not been seen on a test Band 10.

Notation follows the other specs. `daily/0/1 v5` means type daily, subtype 0, detail type 1, version 5. "Slot n" is a daily-summary slot ([spec-activity-daily.md](spec-activity-daily.md) §3.2). "Field n" is a workout-summary field ID ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.2).

---

## 0. At a glance

| Metric | Where the band puts it | Computed by | OpenMemeBand | Mi Fitness export key |
|---|---|---|---|---|
| **HRV** | No HRV number in any file. Raw **RR intervals** (sleep-algorithm packet `0x01`) inside the all-day sleep file `daily/8/1 v5`. | **OpenMemeBand** (nightly RMSSD, §8.3) | Stored per night, shown, exported to Health Connect | none |
| **Breathing during sleep** | No breathing number in any file. The same RR intervals. | **OpenMemeBand** (§8.3) | Stored per night, shown, exported to Health Connect | `avg_breath` in sleep rows, not read |
| **VO₂ max** | Workout summary field 27 (u8, mL/kg/min) and field 109 (level), only in the run, walk, cycling and treadmill families. Also slot 4 of the user-profile file `daily/5`, which the band does not list. | Band (per workout) | Stored and shown when valid, with a level (§3.2) | `vo2_max`; `vo2_max`, `vo2_max_level` in sport rows |
| **Training load (day / 7-day)** | Daily summary slots 21 (day), 22 (7 days), 23 (level 0–4), from v4 | Band | Stored and shown | `training_load` |
| **Training load (per workout)** | Workout field 110 (u16), 111 (level) | Band | Stored and shown | `train_load`, `train_load_level` in sport rows |
| **Recovery time** | Daily slot 14 (u16, hours, from v2); workout field 29 (u16, hours) | Band | Stored and shown | `recover_time` in sport rows |
| **Training effect** | Workout fields 25 aerobic (f32), 26 anaerobic (f32), 107 and 108 (levels), 163 and 164 "top" TE (newer versions) | Band | Stored and shown, with a level (§6) | `train_effect`, `anaerobic_train_effect` in sport rows |
| **Vitality** (PAI-like) | Daily slots 24–29 (from v5); workout field 117 (points gained) | Band | Stored and shown | `vitality` |
| **Fitness status / fatigue** | Daily slots 30–33, **v6 only** | Band | Parsed and stored if they ever arrive. The Band 10 sends v5, so they don't. | `physical_fitness_status` |
| **Fitness / fatigue / form** | — | **OpenMemeBand** (Banister model, §8.3) | Shown in Trends | — |
| **HR recovery after a workout** | Sport detail type 3 file | Band | No parser | — |

Every one of these numbers except HRV, breathing and fitness/fatigue/form is **computed on the band** and arrives in files the phone already fetches.

---

## 1. What a test Band 10 sends

From OpenMemeBand's logs over many syncs:

| File kind | type/subtype/detail | Version | Notes |
|---|---|---|---|
| daily details | daily/0/0 | v4 | — |
| daily summary | daily/0/1 | **v5** | Every copy is **69 bytes** = 8 + 4 validity + **53 body** + 4 CRC (**Confirmed on a Band 10**) |
| sleep details | daily/8/1 | v5 | HR/SpO₂/snore flags at validity bit 8 (expected for v5) |
| workout summary | sport/8/1 (FreeTraining family; sport code 308, strength training) | **v10** | The FreeTraining v10 field list fits with no bytes left over (**Confirmed on a Band 10**) |
| workout details | sport/8/0 | v3 | — |

- No parse failures. The band listed no other kinds: no user profile (`daily/5`), no abnormal record (`daily/9`), no night-sleep report (`daily/3`), no nap file (`daily/2`) and no heart-rate recovery file (sport detail 3). OpenMemeBand logs each list before it filters out profiles, so a profile file would have shown up.
- Which training slots and fields the band marks valid is logged as a census line (§8.2), validity only.

---

## 2. HRV

### 2.1 What the band records

- **No file carries an HRV value** (RMSSD, SDNN or a score): not the daily details, daily summary, manual samples, sleep or workout files.
- **The all-day sleep file carries raw RR intervals.** Inside `daily/8` (v5 on the Band 10), after the HR, SpO₂ and snore series, the band appends raw sleep-algorithm packets ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.5). Packet type **`0x01`** holds RR intervals:
  - The payload is a list of **u8, one per beat, in units of 10 ms**, so up to 2.55 s. A Band 10 fills them in steps of **40 ms**: it looks at the light on the wrist 25 times a second and takes the look at the top of each wave as the beat (read in the program of firmware 3.2.7). Every interval looked at so far is a multiple of 40 (**Confirmed on a Band 10**). What this does to the HRV is in §8.3.
  - Read in the same program: of two tops less than 520 ms apart it keeps one, so a heart above 115 a minute comes out slower than it is, and an early beat makes one longer interval. No beat is marked as uncertain: movement and a loose strap give intervals like any other. After 2.5 s without a wave it starts again, with no sign of the hole: the beats after it in the same packet stand too early by its length.
  - The packet header's u64 timestamp is in **milliseconds** (read in the same program; in the nights of a Band 10 it is too small for nanoseconds, which this document once gave). It marks roughly the start of a group of beats. OpenMemeBand picks the unit (ns, µs, ms or s) by size, in case another firmware writes another one.
  - The band collects RR intervals in **groups of about 10 minutes**, one packet per group. The header time can jitter or drift by several seconds against the sum of the intervals. Keep a running "last beat" clock across packets, and resync to the header time when the two differ by more than about 30 s.
  - Type `0x00` packets in the same stream say in which seconds the wrist moved, and could help pick clean RR stretches. Type `0x0A` says how still the wrist was. This document once took it for breathing rates, which it doesn't hold ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.5).
- **Presence is Confirmed on a Band 10.** `0x01` packets appear every night, with hours of beats per night.
- **Band settings.** RR collection may depend on **advanced sleep monitoring** (`Health.8.5.1`), and maybe on **breathing score** (`Health.8.9`) or **sleep respiratory rate** (`Health.8.11`). **Not yet confirmed on hardware.** Each file says which of the three were on that night (packets `0x0C`, `0x0D` and `0x12`), so a night with one of them off will tell.
- **Live RR**: the realtime stream (8/45–47) gives bpm only, so there is no live RR over the protobuf channel.
- The band's per-minute **body energy** (daily details G5) is the band's own score. It is not an HRV value.

### 2.2 Export

The Mi Fitness export has no HRV key. Imported history cannot fill HRV.

---

## 3. VO₂ max

### 3.1 What the band records

- **Workout summary field 27** (u8, mL/kg/min) and **field 109** (u8, level). The field exists only in these layout families:

  | Family (file subtype) | Field 27 present |
  |---|---|
  | OutdoorStep (22): outdoor run, walk, hike, trail run | v1+ (109 from v2) |
  | OutdoorNoStep (23): outdoor cycling and similar | v1+ (109 from v2) |
  | IndoorRun (3): treadmill | v1+ (109 from v7) |
  | IndoorBiking (7) | v7+ |
  | Old OutdoorSport (1, 2, 4, 5) and OutdoorBiking / Hiking (6, 15) | v1+ |
  | FreeTraining (8), HIIT (16), Rowing (13), Elliptical (11), Yoga (12), Rope (14), Swimming (9, 10) | **never** |

  So a strength workout (FreeTraining v10) can never carry VO₂ max (**Confirmed on a Band 10**: the v10 field list has no field 27).
- Whether the Band 10 fills field 27 at all, and for which sports, is **Not yet confirmed on hardware**.
- **User-profile file (`daily/5`)** is a one-dimensional record:

  | Slot | Field | Size | From version |
  |---|---|---|---|
  | 0 | height | 1 byte | 1 |
  | 1 | weight | 4-byte float | 1 |
  | 2 | birth date | 4 bytes | 1 |
  | 3 | gender | 1 byte | 1 |
  | 4 | **VO₂ max** | 1 byte | 1 |
  | 5 | max HR | 2 bytes | 1 |
  | 6 | historic min HR | 1 byte | 1 |
  | 7 | historic max HR | 2 bytes | 1 |
  | 8 | calorie goal | 2 bytes | 1 |
  | 9 | step goal | 2 bytes | 1 |
  | 10 | **maximal MET** | 4-byte float | 2 |
  | 11 | stand goal | 1 byte | 3 |
  | 12 | sleep goal | 2 bytes | 3 |
  | 13 | intensity-minutes goal | 2 bytes | 4 |

  The validity bitmap is 2 bytes for v1–v4 ([spec-activity-sync.md](spec-activity-sync.md) §5.1). This would be the band's current VO₂ max, but a test Band 10 has never listed the file, and OpenMemeBand does not request it.
- Whether the Band 10 has a VO₂ max screen is **Not yet confirmed on hardware**.

### 3.2 VO₂ max level

- When field 109 is set (non-zero), use the band's level.
- OpenMemeBand also rates a VO₂ max value against standard sex- and age-banded norms: the Cooper Institute's 40th, 60th, 80th and 95th percentiles as reprinted in ACSM's *Guidelines for Exercise Testing and Prescription*. Below the 40th percentile is "poor", then fair, good, excellent and superior. Rows cover ages 20–29 to 70–79; other ages use the nearest row (`Training.vo2Rating`), and the page says so. A value is rated by the age on its day.

### 3.3 Export

- `hlth_center_fitness_data`, key `vo2_max`: `time`, `vo2_max` (mL/kg/min), `vo2_max_level`. OpenMemeBand imports it into a separate VO₂ max table.
- `hlth_center_sport_record` JSON: `vo2_max` and `vo2_max_level` per workout. Imported with the workout.

---

## 4. Training load

### 4.1 Daily and 7-day load (daily summary)

| Slot | Size | Meaning | From |
|---|---|---|---|
| 21 | u16 | Today's training load | v4 |
| 22 | u16 | Training load over the last 7 days | v4 |
| 23 | u8 | Level: 0 unknown, 1 low, 2 optimal, 3 high, 4 very high | v4 |

- The Band 10 sends v5, which includes these slots. The layout is **Confirmed on a Band 10** (69-byte files, parser in step).
- **Units**: the band's own load points. The model behind them is not documented by the band.
- **No optimal range is sent**, only the level. Show the band's level, with no range.
- The **daily summary is rewritten during the day.** Today's file is listed and fetched again on every sync, so slots 21–23 are snapshots taken when the band last wrote them. Keep the newest copy per day.

### 4.2 Per-workout load

- Workout field **110** (u16, load) and **111** (u8, level). In FreeTraining both exist from v7, so they are present in the Band 10's v10 files (**Confirmed on a Band 10**, layout). They are also in every other family from various versions.

### 4.3 Fitness status, fatigue (v6 only)

- Daily summary **v6** adds slots 30 (**i16**, signed "physical fitness status"), 31 (u16, fitness level), 32 (u16, fatigue level) and 33 (u16, "physical status stress").
- Slot 30 is most likely a training-stress balance (fitness minus fatigue, hence signed). Slots 31 and 32 are probably fitness (chronic load) and fatigue (acute load), and slot 33 the latest training stress. A fitness-status level runs from −1 (none) to 3. The mapping is **Not yet confirmed on hardware**.
- **The Band 10 sends v5, so none of this arrives** (**Confirmed on a Band 10**, version). A firmware update could switch to v6. OpenMemeBand's parser already sizes v6 correctly and stores slots 30–33.

### 4.4 Export

- `hlth_center_fitness_data`, key `training_load`, one row per day keyed by `date_time` (UTC midnight): `current_day_train_load`, `current_train_load_level`, `wtl_sum` (7-day load), plus optimal-range and overreaching fields that are expected to be empty for a Band 10. OpenMemeBand imports it.
- Sport rows: `train_load` and `train_load_level`. Both imported.
- Key `physical_fitness_status` carries `physical_fitness_status`, `physical_fitness_level`, `fatigue_level` and `training_stress`. Not expected for v5 firmware.

---

## 5. Recovery time

- **Workout field 29** (u16) is in every family, including FreeTraining v1+ (present in the Band 10's v10 layout). Unit: **hours**. It is the band's recommended recovery after that workout.
- **Daily summary slot 14** (u16, from v2). Hours. Most likely the **remaining** recovery time when the band wrote the summary (**Not yet confirmed on hardware**). For display, pair it with the time of the newest summary copy: "as of HH:MM".
- Export: sport `recover_time` (hours). There is no daily recovery key in the export.
- **Not the same thing:** the sport detail type 3 file is **heart-rate recovery** after a workout. Its body is a u32 time, a u8 recovery rate, a u8 ratio (in tenths), a u16 count, then that many u8 HR samples, with no validity bitmap. Workout field 57 (f32, "HR recovery rate", HIIT family) is related. A test Band 10 has not listed a detail-3 file.

---

## 6. Training effect (aerobic / anaerobic)

| Field | Type | Meaning | FreeTraining from |
|---|---|---|---|
| 25 | f32 | Aerobic TE, 0.0–5.0 | v1 |
| 107 | u8 | Aerobic TE level | v7 |
| 26 | f32 | Anaerobic TE, 0.0–5.0 | v3 |
| 108 | u8 | Anaerobic TE level | v7 |
| 163 / 164 | f32 / u8 | "Top" (peak) TE and level | v11 |
| 152 | u8 | "Training experience" | v10 |
| 114 | u8 | Training period/status (enum, not mapped) | not in FreeTraining; OutdoorStep v3+, IndoorRun v8+ |
| 165 | u16 | "Training pressure" | v11 |
| 30–34 | u32 ×5 | Seconds in HR zones (extreme, anaerobic, aerobic, fat burn, warm-up) | v1 |
| 158–162 | u8 ×5 | Lower bpm bound of each zone | v11 |

- Computed by the **band**.
- **Levels** run 1–6: none, minor, maintaining, improving, highly improving, overreaching. OpenMemeBand uses the band's level when it is 1–6. When it is missing or 0, it takes the value's whole-number bucket: below 1.0 → 1, 1.x → 2, 2.x → 3, 3.x → 4, 4.x → 5, 5.0 → 6 (`Training.effectLevel`).
- Export: sport `train_effect` and `anaerobic_train_effect`. Both imported.

---

## 7. Vitality score (PAI-like)

- **Daily summary slots 24–29 (v5)**: 24, 25 and 26 are the low, medium and high-intensity points earned today (u8 each); 27 is the 7-day total (u16); 28 is the suggested activity type (0 none, 1 running); 29 is the suggested duration (u8, probably minutes). Layout **Confirmed on a Band 10** for v5.
- **Workout field 117** (u8): Vitality points earned in that workout (FreeTraining v8+, so present in the Band 10's v10 files).
- Computed by the **band**. It works like PAI (Personal Activity Intelligence, Nes et al. 2017): points earned from heart-rate activity over a rolling 7 days, with 100 as the weekly target.
- **Shown on the band**: a "Vitality score" face slot. The band setting is `Health.14` (8/35 get, 8/36 set: `{1 sevenDay bool, 2 dailyProgress bool}`; `SettingKind.VITALITY`, shown in Profile and goals once the band answers). **Not yet confirmed on hardware.**
- Export: `hlth_center_fitness_data` key `vitality`, one row per day: `latest_accumulated_vitality`, `daily_low_intensity_vitality`, `daily_medium_intensity_vitality`, `daily_high_intensity_vitality`, `suggested_activity_type`, `suggested_activity_duration`. OpenMemeBand imports it.

---

## 8. What OpenMemeBand does

### 8.1 Fields stored from the band

All of these are in files the phone already fetches, stores raw and parses. Because the raw bytes are kept, a schema change plus a re-parse backfills history without a sync.

- **Daily summary** (health store schema 2 added these columns): slot 14 recovery hours, slot 23 load level, slots 24, 25 and 26 separately, slots 28–29 (suggested activity), and v6 slots 30–33 (slot 30 signed), plus the time the newest copy arrived. Slots 21, 22 and 27 were stored before.
- **Workout summary** (schema 2): field 27 (VO₂ max, kept when 10–100) and 109 (level), field 29 (recovery hours), field 26 (anaerobic TE), fields 107 and 108 (TE levels), field 111 (load level) and field 117 (Vitality gain). Fields 25 (aerobic TE) and 110 (load) were stored before. HR-zone seconds (30–34), zone limits (158–162) and the zone method (91) are read from the stored summary file for the workout screen ([sport-types-and-hr-zones.md](sport-types-and-hr-zones.md) §4).
- **Health Connect**: `Vo2MaxRecord` from workout field 27, `HeartRateVariabilityRmssdRecord` from the nightly RMSSD and `RespiratoryRateRecord` from the night's breathing (both §8.3). Training load, TE, recovery and Vitality have no Health Connect types; they stay in the app database.

### 8.2 Census logging (validity only, never values)

So it is possible to learn which metrics the Band 10 actually fills without logging health values, the parsers write one census line per file:

- **Daily summary**: which of slots 14 and 21–33 are valid, invalid, or absent in this version.
- **Workout summary**: the same for fields 25, 26, 27, 29, 107, 108, 109, 110, 111, 117 and 152.
- **All-day sleep**: the count of each packet type and, for `0x01`, the number of beats and their summed duration in minutes. No intervals or other values.

Any new file kind the band lists (a sport detail-3 file, `daily/5`, `daily/9`, `daily/2` or `daily/3`) shows up in the logged file list, and its raw bytes are kept.

### 8.3 Computed on the phone

**Nightly HRV (RMSSD).** The band gives no HRV number, so OpenMemeBand computes one from the RR intervals in each all-day sleep file (`NightlyHrv`):

1. **Beat times.** Convert each u8 to ms (× 10). Place beats with a running clock that adds each interval, resynced to the packet header time when the two drift apart by more than 30 s (§2.1). Beats before the first usable header time are dropped.
2. **Range filter.** Keep intervals within 300–2000 ms (30–200 bpm). Anything else is a missed or split beat.
3. **Successive-change filter.** Drop a beat that differs from the beat before it by more than 20 % of that beat. Only beats that directly follow each other (within 100 ms of the expected time) are compared; after a gap the first beat is judged on its range alone.
4. **Asleep time only.** Only beats during light, deep, REM or plain "asleep" stages count. With no stages, the whole session counts.
5. **5-minute windows.** Cut the session into 5-minute windows from its start. A window counts when its clean beats span at least 60 % of it and give at least 50 differences between one interval and the next, each between adjacent clean beats of the same window. RMSSD, the root of the mean square of these differences, and the 5-minute length follow the Task Force of the ESC and NASPE (1996).
6. **The band's own error.** The band puts each beat a little early or late, and that alone makes a heart look livelier than it is. How much of the mean square comes from it is read in the night itself (below).
7. **Night value.** The **median** window's mean square, less the band's part, given at least 12 windows (an hour of clean data). Its root is the RMSSD of the night. The median is used because RMSSD across windows is right-skewed and some noisy windows (movement, a loose strap) cannot be spotted without per-window signal quality. When less than 5 % of the mean square is left, the heart varied less than the band can tell from its own error: the night has no number, and its page says why.
8. **The way through the night.** With the band's part off, one window is too short to be told alone. Each point is the RMSSD of a quarter of an hour: the window, the one before and the one after, where these count.
9. **What is usual** is told as for every other measure of a night (`PersonalRange`), on the natural logarithm of the RMSSD (Plews et al. 2013).

Each stored night keeps the number of the account that told it (`NightlyHrv.ACCOUNT`). When the account changes, the nights are worked out again from their files, for the numbers of two accounts must never stand side by side.

**The band's own error** (`BeatNoise`). A beat is put off its time for two reasons:

- **The steps of 40 ms** (§2.1). A beat lands on the nearest look at the light, up to 20 ms away. Off by that much or less, all alike, is a variance of 40² / 12 = 133 ms².
- **The light.** The top of the wave on the wrist doesn't always come the same time after the heart's own beat. In 58 still stretches of 16 people awake, with a sensor on the wrist and a strap on the chest (GalaxyPPG, Park et al. 2025), it was off by 8.2 ms (SD) in the middle stretch, and by 6.5 to 10.1 ms in eight out of ten.

An error of each beat's own enters three differences in a row, as 1, −2 and 1 times itself. So it adds six times its variance to their mean square: 800 ms² for the steps, and about 400 for the light. The steps alone turn an RMSSD of 25 ms into 38. The error also makes the differences jump back and forth from one beat to the next. A sleeping heart is quiet there: it sways with the breath, over a few beats. That is how the two are told apart:

1. How the differences follow one another, up to 24 beats apart, over the half of the windows that lies in the middle by mean square.
2. Out of that, how strong each pace of sway is, from one in 4 beats to one in 2, against what errors alone would give at that pace (a spectrum with Parzen's window). The **floor** is the level that a quarter of these paces stay under.
3. The floor holds the steps' part, which is known, nine tenths of the light's, and a fifth of what the heart itself does. That gives the light's part.
4. The livelier the heart, the less the floor says about the light. So the light's part is drawn towards what it usually adds, 400 ms² with a spread of 600, as if the reading were off by 15 % of what the heart does and by 100 ms² at least.

Where fewer than a quarter of the differences have the two before them, the two can't be told apart, and the night has no number.

**How far off it is.** Measured on 154 public nights with the beats of the heart's electric signal: 109 of ISRUC-Sleep (Khalighi et al. 2016) and 25 of DOD-H (Guillot et al. 2020), with an ECG in a sleep laboratory, and 20 of MMASH (Rossi et al. 2020), young men who wore a chest strap for a day and a night. Each beat was put off by the errors that the light had in the 16 people above, and then on steps of 40 ms, as a Band 10 stores them. The last three columns are 224 nights that went through a model of the band's sensor and of its program, made apart from this account. "Before" is the account that left the band's error in. These are the mean errors, night by night, of the app's own code. Six nights of the model, all under 18 ms, varied too little for a number, and count as 100 % off:

| RMSSD of the ECG | Nights | Before | Now | The light half as far off | The light 1.5 times as far off | Model: nights | Before | Now |
|---|---|---|---|---|---|---|---|---|
| up to 12 ms | 10 | 346 % | 59 % | 20 % | 116 % | 13 | 406 % | 53 % |
| 12 to 18 ms | 25 | 171 % | 20 % | 7 % | 42 % | 33 | 199 % | 31 % |
| 18 to 25 ms | 19 | 99 % | 13 % | 6 % | 29 % | 38 | 113 % | 13 % |
| 25 to 35 ms | 26 | 56 % | 6 % | 6 % | 9 % | 45 | 79 % | 14 % |
| 35 to 50 ms | 38 | 31 % | 7 % | 5 % | 10 % | 50 | 42 % | 9 % |
| 50 to 75 ms | 31 | 15 % | 3 % | 3 % | 5 % | 37 | 17 % | 9 % |
| over 75 ms | 5 | 8 % | 2 % | 3 % | 1 % | 8 | 6 % | 9 % |

- **Half of the nights chose the numbers of the account.** On the other half the mean error, over every size of the light's error and the model, was 12.1 %, against 12.3 % on all of them.
- **Real beats of a wrist beside a chest strap.** In the 16 people of GalaxyPPG, awake and on steps of 40 ms, the account before was 61 % off on the mean, and this one 14 %.
- **Real nights of a wrist.** In 113 nights of 16 people with a sensor that looks 64 times a second (BIG IDEAs Lab, Cho et al. 2023), the light put a beat off by 8.8 ms in the middle night, and by 5.9 to 13.3 ms in nine out of ten. With those beats on steps of 40 ms, the account came 1.3 ms, on the mean, from what it told of the finer times.
- **A sleeping wrist beside an ECG.** 13 people slept one night in a laboratory with a sensor on the wrist (Empatica E4) and an ECG at once (AAUWSS, Djanian et al. 2026). Nothing of the account was chosen on them. The light was read 25 times a second and each beat put on steps of 40 ms, as the band's program does, and the app's own code told the night. In 12 nights it was 6.7 % off on the mean, 3.3 % in the middle one and 20.9 % in the worst; the account before was 36.0 % off. The 13th gave no number, for 28 % of its beats lay off the ECG's. In nine nights the sensor's files have some 0.17 s too much about once a minute; without those intervals the error was 7.3 %.

**What it can't do:**

- **Under 18 ms the number is less certain**, and the app says so. Such a night tells little of how far off the light is. With the light as in the 16 people the number came out too high on 34 of 35 nights, by 25 % in the middle one; with the light half as far off, by 3 %. In the model it was too high on 20 of 46 nights. From 25 ms up the middle night was within 5 % of the ECG in all of them.
- A heart whose every interval is drawn by itself, with no sway from beat to beat, would be read far too low: 38 ms as 14. No sleeping heart of the nights above was like that. With fibrillation the filter of step 3 leaves too few beats, and the night has no number.
- It is wrist pulse-rate variability (PPG), not ECG HRV: fine for a nightly figure and its trend, not for a single short reading (Schäfer & Vagedes 2013).
- What the band's own beats give has **not been compared with an ECG of the same night yet**.

**Breathing during sleep.** The band gives no breathing number either. The heart quickens a little as we breathe in and slows as we breathe out, so the time between beats sways at the pace of the breathing. OpenMemeBand reads that pace from the same RR intervals (`NightBreathing`). The way there, averaged spectra with the background taken off, was published for a wrist device (Natarajan et al. 2021); the steps and their numbers are this app's own:

1. **Beats.** Steps 1 to 4 above, in the same 5-minute windows. A window is read when its beats span at least 60 % of it.
2. **How strong each pace is.** The mean of nine spectra of one minute each, half a minute apart, from 0.04 to 0.5 a second in steps of 0.005. Each minute loses its line of best fit, fades in and out (a Hann window) and is measured at the times of the beats themselves, as they come unevenly.
3. **What can be breathing.** Paces from 7.8 to 30 a minute, and up to half the heart rate, beyond which a sway can't be told from a slower one. What counts is the height: how far the logarithm of the strength stands above the straight line between the two paces 3.6 a minute to each side, less the middle of all the heights of the window. The heart sways more the slower the pace, breathing or not, and this takes that away.
4. **The way through the night.** The pace of each window that together make the greatest sum of heights, where a jump from one window to the next costs 1 for every 0.3 a minute, and 6 at most. After windows that couldn't be read a jump costs less.
5. **Clear windows.** A window counts when its height, averaged with those of the windows beside it at half weight, is at least 0.8 near that pace. Its rate is the middle of the peak there. The others say nothing and aren't guessed.
6. **Night value.** The **median** of the clear windows, given at least 6 of them (half an hour) and a fifth of the windows that hold a beat of asleep time. The range shown holds the middle eight tenths of them. A night with less has no number.

How far off it is was measured on public recordings with the heart and the breathing side by side, from PhysioNet: [Fantasia](https://physionet.org/content/fantasia/1.0.0/) (at rest, awake), [Apnea-ECG](https://physionet.org/content/apnea-ecg/1.0.0/), the [MIT-BIH Polysomnographic Database](https://physionet.org/content/slpdb/1.0.0/) and [UCDDB](https://physionet.org/content/ucddb/1.0.0/) (asleep), 91 recordings of 89 people. The method was chosen on 47 of them. These are the clear windows of the 42 people whom it had never met, with their beats in steps of 10 ms. The other two columns add what a sensor on the wrist gets wrong: a random error of each beat, and beats lost. A Band 10 lies between these two: its steps of 40 ms and the light together put a beat about 14 ms off (SD).

| | As recorded | Error of 10 ms (SD), 2 % lost | Error of 20 ms (SD), 5 % lost |
|---|---|---|---|
| Mean error, breaths a minute | 0.35 | 0.37 | 0.42 |
| Windows off by more than 1 | 6.3 % | 7.1 % | 5.6 % |
| Windows off by more than 2 | 1.1 % | 1.5 % | 2.0 % |

Over all the recordings with sleep stages, deep sleep is read best (90 % of its windows clear, off by 0.15 on average), then light sleep (85 %, 0.32), and REM worst (63 %, 0.66).

A breathing slower than about 8 a minute can't be told, nor one faster than half the heart rate: with a slow heart and a fast breathing the number is wrong and still looks clear. What the band's own beats give has **not been compared with another device yet**.

**Fitness, fatigue and form.** The v5 summary has no fitness/fatigue slots, so OpenMemeBand computes them from daily load with the Banister impulse-response model in its usual form (Banister et al. 1975; Morton, Fitz-Clarke & Banister 1990) (`FitnessFatigue`):

- **Daily load** = the band's day load (slot 21; the largest value among that day's summary copies). For a day with no summary load, the sum of that day's workout loads (field 110). Days with no load count as 0, from the first day with a load.
- **Fitness** and **fatigue** are exponentially weighted averages of daily load with time constants of **42** and **7** days: each day, x += (load − x) × (1 − e^(−1/N)). Both start at 0.
- **Form** = fitness − fatigue.
- **Zone**, from form as a share of fitness (so it does not depend on the scale of the band's load points): above +20 % fresh / detraining, above +5 % fresh, from −10 % neutral, from −30 % building, below that overreaching. No zone while fitness is below 1, or before 42 days of history.

**VO₂ max at rest.** For who has no value from a workout, and beside one, OpenMemeBand estimates it from what is known at rest (`RestingVo2`), with the equation that Jurca et al. (2005) made from 1,863 people measured by NASA:

- METs = 18.07 + 2.77 (men) − 0.10 × age − 0.17 × BMI − 0.03 × resting heart rate + 0, 0.32, 1.06, 1.76 or 3.03 for the exercise of a usual week, which the person answers. One MET is 3.5 mL/kg/min.
- It is only for ages 20 to 70, as in the study, and is told as a range, one standard error (1.45 METs) to each side: about two people in three have theirs measured inside it.
- Of 27 equations of this kind tried on 987 adults it agreed most with the measured value. None told the changes from one test to the next: they were right about it having gone up, gone down or stayed (within 5 %) in 39 % to 61 % of the people (Peterman et al. 2020). So it has no history nor chart, and never goes to Health Connect.

**Not computed:**

- **Training effect, recovery time and Vitality.** The band sends them. OpenMemeBand only fills in a missing training-effect level (§6).
- **VO₂ max of a workout.** Only the band's value (or an imported one) is shown as one. Apart from it, and never as one number, the page of the VO₂ max gives an estimate at rest (`RestingVo2`, §8.3).
- **HR recovery** (detail-3 file). If the band ever sends one, it can be shown. The usual reference is the 1-minute HR drop after exercise (Cole et al. 1999).

### 8.4 Signs of pauses in the breathing

While the breathing stands still the heart slows down, and when the air comes back it speeds up at once (Guilleminault et al. 1984). Pauses one after the other make the time between the beats swing. OpenMemeBand looks for that swing in the RR intervals of §8.3 and says in which 5-minute stretches of a night it is there (`NightPauses`). It gives no number of pauses an hour, and it isn't a sleep study. The steps and their numbers are this app's own:

1. **Beats.** Steps 1 to 4 of the nightly HRV (§8.3), from falling asleep to the last waking up.
2. **A line.** The logarithm of each interval, joined by straight lines and read twice a second. Between beats more than 5 s apart there is no line.
3. **How far it swings.** How far each point stands from the mean of the minute before and the minute after it, in steps of 5 % and 8 of them at most. It is held against the night's own swings: the distance within which 68 % of its points lie, plus one step.
4. **The network.** A small neural network (`PauseNetwork`: 18 layers of weighted sums that move along the night, 44,450 weights of 16 bits, 89 KB) is shown those swings, where there is no line, and how large the swings of the night are. It says how many pauses it expects to end in each ten seconds.
5. **The sign.** A stretch of five minutes, counted from falling asleep, has it when the pauses expected in the time slept there would make 30 or more an hour. A stretch with less than half of its line says nothing. One slept through for less than half of its time isn't read.
6. **The night.** It is told from 6 clear stretches (half an hour) that make a fifth or more of those slept through.

**How it learnt.** From 834 nights of the training set of the PhysioNet/CinC Challenge 2018 (Ghassemi et al. 2018), recorded in a sleep laboratory, where technologists noted every apnea and hypopnea. The beats come from the ECG. Each night was used three times: as recorded, with a random error of 10 ms (SD) and 2 % of the beats lost, and with 20 ms and 5 %, as a sensor on the wrist goes wrong; always in steps of 10 ms. A Band 10 gives steps of 40 (§2.1), which with the error of the light put a beat about 14 ms off, between these two. The programs, and how to do it all again, are in [tools/pauses](../../tools/pauses/README.md).

**How it was tried.** The limits were written down before anybody looked, and each group of people was looked at once.

- **First test:** 140 other people of the same set, kept apart from the start, with the sign from 20 pauses an hour. Of the 14 limits (seven, at each of the two sizes of error) 13 held. One failed by one night: 5 of the 45 people with fewer than 5 pauses an hour had signs in over a quarter of their sleep, and 4 were allowed. By the rule written before the test, that version went to no screen.
- **What changed:** the sign begins at 30 an hour instead of 20. This was chosen on nights of the training only. The network stayed as it was, and so did the limits.
- **Second test:** new people, from two other places: 109 of ISRUC-Sleep, recorded in Coimbra (Khalighi et al. 2016), and 25 healthy adults of DOD-H (Guillot et al. 2020). Nobody noted pauses in the second set, so its people were taken to have none, and count only where people almost without pauses are asked for. A third attempt was ruled out before the look.

| Second test | Limit | Error of 10 ms, 2 % lost | Error of 20 ms, 5 % lost |
|---|---|---|---|
| Nights in which the ten minutes with 3 or more pauses read higher than those with none | 90 % or more | 92.6 % | 91.4 % |
| How surely one tells the two apart, in the middle night (AUC) | 0.85 or more | 0.871 | 0.871 |
| How surely the share of the sleep with signs tells people with 30 or more an hour from those with fewer than 5 (AUC) | 0.85 or more | 0.873 | 0.859 |
| Of two halves of a night 20 or more an hour apart, the right one has more signs | 80 % or more | **75.0 %, fails** | **77.5 %, fails** |
| People with fewer than 5 an hour who have signs in over a quarter of the sleep | 10 % or fewer | 0 of 60 | 0 of 60 |
| The same people of both tests, with the sign from 30 | 10 % or fewer | 1 of 105 | 1 of 105 |
| Stretches without a pause that have the sign | 12 % or fewer | 3.1 % | 3.1 % |
| Stretches with the sign that hold a pause, in people with 15 or more an hour | 75 % or more | 92.4 % | 90.4 % |

**What follows from it**, by the rule written before:

- The strip of the night is shown, sealed as being tested.
- One night, or one half of it, is never held against another: no usual range, no trend, nothing in Discoveries, the Explorer, the habits or the notices. That is the limit that failed.
- No number of pauses an hour is shown. Of one person with 15 or more and one with fewer, it was higher for the first in 79 of 100 pairs of the training nights, each read by a network that had not met it, and in 84 of 100 in Coimbra. A coin has 50.
- Few signs don't mean few pauses. In Coimbra 28 % of the stretches with three to five pauses had the sign, and 46 % of those with more. Of the 93 people of both tests with 15 or more an hour, 6 had no sign at all.
- A sign in somebody with few pauses is often a mistake: in people with fewer than 5 an hour, 3 of 10 stretches with the sign held a pause.
- Legs that move over and over in sleep make the heart swing too, and were most of the disagreement in a study of 862 people that counted these swings in the ECG (Hayano et al. 2011).

All of this was measured on beats of an ECG with the errors of a wrist put in. It has **not been tried on the band's own beats beside noted pauses yet**. A night of a CPAP that tells the hour of each event, beside the band's own file of that night, is the test that is missing.

---

## 9. Open questions about the band

1. Do the `0x01` RR packets depend on advanced sleep monitoring, breathing score or sleep respiratory rate? The files say which were on (§2.1).
2. Which of daily slots 14 and 21–29 and workout fields 25, 26, 27, 29, 110 and 117 does the Band 10 mark valid?
3. What does daily slot 14 mean: remaining recovery hours when written, or the latest workout's recommendation?
4. Does the Band 10 ever produce VO₂ max (field 27), and for which sports?
5. Will a firmware update move the daily summary to v6 (fitness/fatigue slots)?
6. What is workout field 114 (training status enum)?
7. How far off does the light put a beat on a sleeping wrist? The band's own beats beside an ECG of the same night would tell, and so would how good the nightly HRV is (§8.3).

---

## 10. References

- Task Force of the European Society of Cardiology and the North American Society of Pacing and Electrophysiology (1996). Heart rate variability: standards of measurement, physiological interpretation and clinical use. *Circulation* 93(5):1043–1065.
- Plews D. J., Laursen P. B., Stanley J., Kilding A. E., Buchheit M. (2013). Training adaptation and heart rate variability in elite endurance athletes: opening the door to effective monitoring. *Sports Medicine* 43(9):773–781.
- Park S., Zheng D., Lee U. (2025). A PPG signal dataset collected in semi-naturalistic settings using Galaxy Watch. *Scientific Data* 12:892. [doi:10.1038/s41597-025-05152-z](https://doi.org/10.1038/s41597-025-05152-z). The recordings: [doi:10.5281/zenodo.14635823](https://doi.org/10.5281/zenodo.14635823), under the Creative Commons Attribution 4.0 licence.
- Rossi A., Da Pozzo E., Menicagli D., Tremolanti C., Priami C., Sîrbu A., Clifton D. A., Martini C., Morelli D. (2020). A public dataset of 24-h multi-levels psycho-physiological responses in young healthy adults. *Data* 5(4):91. [doi:10.3390/data5040091](https://doi.org/10.3390/data5040091). The recordings: [doi:10.13026/cerq-fc86](https://doi.org/10.13026/cerq-fc86), under the Open Data Commons Open Database License 1.0.
- Cho P., Kim J., Bent B., Dunn J. (2023). BIG IDEAs Lab glycemic variability and wearable device data (version 1.1.2). *PhysioNet*. [doi:10.13026/zthx-5212](https://doi.org/10.13026/zthx-5212), under the Open Data Commons Attribution License 1.0. The study: Bent B., Cho P. J., Henriquez M. et al. (2021). Engineering digital biomarkers of interstitial glucose from noninvasive smartwatches. *npj Digital Medicine* 4:89. [doi:10.1038/s41746-021-00465-w](https://doi.org/10.1038/s41746-021-00465-w)
- Djanian S., Nielsen T. D., Nielsen S. H., Bruun A. (2026). Towards real-time sleep stage classification: a deep learning approach leveraging PPG and ECG. *Physiological Measurement* 47(4). [doi:10.1088/1361-6579/ae5458](https://doi.org/10.1088/1361-6579/ae5458). The recordings: Aalborg University Wearable Sleep Study (AAUWSS), version 1.1, [doi:10.5281/zenodo.16919071](https://doi.org/10.5281/zenodo.16919071), under the Creative Commons Attribution 4.0 licence.
- Schäfer A., Vagedes J. (2013). How accurate is pulse rate variability as an estimate of heart rate variability? *International Journal of Cardiology* 166(1):15–29.
- Natarajan A., Su H.-W., Heneghan C., Blunt L., O'Connor C., Niehaus L. (2021). Measurement of respiratory rate using wearable devices and applications to COVID-19 detection. *npj Digital Medicine* 4:136. [doi:10.1038/s41746-021-00493-6](https://doi.org/10.1038/s41746-021-00493-6)
- Guilleminault C., Connolly S., Winkle R., Melvin K., Tilkian A. (1984). Cyclical variation of the heart rate in sleep apnoea syndrome. Mechanisms, and usefulness of 24 h electrocardiography as a screening technique. *Lancet* 323(8369):126–131. [doi:10.1016/S0140-6736(84)90062-X](https://doi.org/10.1016/S0140-6736%2884%2990062-X)
- Hayano J., Watanabe E., Saito Y., Sasaki F., Fujimoto K., Nomiyama T., Kawai K., Kodama I., Sakakibara H. (2011). Screening for obstructive sleep apnea by cyclic variation of heart rate. *Circulation: Arrhythmia and Electrophysiology* 4(1):64–72. [doi:10.1161/CIRCEP.110.958009](https://doi.org/10.1161/CIRCEP.110.958009)
- Ghassemi M. M., Moody B. E., Lehman L. W., Song C., Li Q., Sun H., Mark R. G., Westover M. B., Clifford G. D. (2018). You snooze, you win: the PhysioNet/Computing in Cardiology Challenge 2018. *Computing in Cardiology* 45:1–4. [doi:10.22489/CinC.2018.049](https://doi.org/10.22489/CinC.2018.049). The nights: [doi:10.13026/6phb-r450](https://doi.org/10.13026/6phb-r450), under the Open Data Commons Attribution License 1.0.
- Pollard T., Moody B. E., Lehman L., Gow B., Fernandes C., Xie C., Johnson A., Mark R. G., Heldt T. (2026). PhysioNet as a global platform for biomedical research. *Nature Health*. [doi:10.1038/s44360-026-00096-z](https://doi.org/10.1038/s44360-026-00096-z)
- Khalighi S., Sousa T., Santos J. M., Nunes U. (2016). ISRUC-Sleep: a comprehensive public dataset for sleep researchers. *Computer Methods and Programs in Biomedicine* 124:180–192. [doi:10.1016/j.cmpb.2015.10.013](https://doi.org/10.1016/j.cmpb.2015.10.013)
- Guillot A., Sauvet F., During E. H., Thorey V. (2020). Dreem Open Datasets: multi-scored sleep datasets to compare human and automated sleep staging. *IEEE Transactions on Neural Systems and Rehabilitation Engineering* 28(9):1955–1965. [doi:10.1109/TNSRE.2020.3011181](https://doi.org/10.1109/TNSRE.2020.3011181)
- Banister E. W., Calvert T. W., Savage M. V., Bach T. (1975). A systems model of training for athletic performance. *Australian Journal of Sports Medicine* 7(3):57–61.
- Morton R. H., Fitz-Clarke J. R., Banister E. W. (1990). Modeling human performance in running. *Journal of Applied Physiology* 69(3):1171–1177.
- American College of Sports Medicine. *ACSM's Guidelines for Exercise Testing and Prescription* (cardiorespiratory fitness norms from the Cooper Institute).
- Jurca R., Jackson A. S., LaMonte M. J., Morrow J. R., Blair S. N., Wareham N. J., Haskell W. L., van Mechelen W., Church T. S., Jakicic J. M., Laukkanen R. (2005). Assessing cardiorespiratory fitness without performing exercise testing. *American Journal of Preventive Medicine* 29(3):185–193. [doi:10.1016/j.amepre.2005.06.004](https://doi.org/10.1016/j.amepre.2005.06.004)
- Peterman J. E., Harber M. P., Imboden M. T., Whaley M. H., Fleenor B. S., Myers J., Arena R., Finch W. H., Kaminsky L. A. (2020). Accuracy of nonexercise prediction equations for assessing longitudinal changes to cardiorespiratory fitness in apparently healthy adults: BALL ST cohort. *Journal of the American Heart Association* 9(11):e015117. [doi:10.1161/JAHA.119.015117](https://doi.org/10.1161/JAHA.119.015117)
- Nes B. M., Gutvik C. R., Lavie C. J., Nauman J., Wisløff U. (2017). Personalized Activity Intelligence (PAI) for prevention of cardiovascular disease and promotion of physical activity. *American Journal of Medicine* 130(3):328–336.
- Cole C. R., Blackstone E. H., Pashkow F. J., Snader C. E., Lauer M. S. (1999). Heart-rate recovery immediately after exercise as a predictor of mortality. *New England Journal of Medicine* 341(18):1351–1357.
