# The recording of a night (Band 10)

A Band 10 can record the night to look for apnea: what a green, a red and an infrared light measured of every beat, and how the arm lay and moved. The phone turns it on, fetches one file a night and tells the band to delete its own.

**Nothing here was ever seen on a real band.** It comes from a static read of the band's own program (firmware 3.2.7) and, for the commands, also from the official app. What is only a deduction says so.

This is not a medical test, and the app must not present it as one.

Notation: `8/71` = `Command.type 8`, `subtype 71`. `Health.N` = field N of `Command.10`.

---

## 1. When the band records

All of this has to hold:

| What | How the phone sets it |
|---|---|
| The study of type 8 is on | 8/76 (§3) |
| High-accuracy sleep is on | field 5 of the heart-rate settings, 8/11 ([spec-weather-music-schedule.md](spec-weather-music-schedule.md)); "Monitoramento avançado" in the app |
| Blood oxygen is measured | 8/9; "Oxigênio no sangue" in the app |
| The band is not in its long-battery mode | A deduction from the names in its log |

- It begins when the band thinks the person may be asleep. The three lights come on when it decides that they are, and go off when it decides that they woke up.
- It is closed about 60 minutes after waking. Whoever falls asleep again before that goes on in the same file.
- It is also closed when the study, high-accuracy sleep or oxygen is turned off, and when the band restarts.
- **A sync that somebody asked for (8/1 or 8/71 with mode 0) ends the night's sleep on the band.** The recording goes on, but its lights stay off until the band notices sleep again. With mode 1 nothing happens. That is why the app only sends 8/71 with mode 1.

---

## 2. The file ID, and how a file travels

### 2.1 ID (11 bytes)

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | timestamp | u32 LE, Unix seconds. When the recording began |
| 4 | 1 | timezone | signed i8, in 15-minute blocks, as in the ID of activity files |
| 5 | 1 | version | 1 |
| 6 | 1 | flags | Bits 1–0: 0 record, 1 report, 2 data. The bits above: type, 4 for this one. So `0x11` |
| 7 | 4 | study | u32 LE. The number the phone gave the study in 8/76 |

### 2.2 Travel

Study files come on **channel 9**, not on channel 5 with the activity files. Everything else is the same: encrypted, in chunks of up to 4096 bytes that begin with total and index (u16 LE each, the first is 1), one chunk a frame ([spec-activity-sync.md](spec-activity-sync.md) §4.5).

Put together: the ID (11 bytes), the content (§4), and a CRC-32 (u32 LE) over all that comes before it.

---

## 3. Commands (type 8)

| Cmd | Dir | Body | Answer |
|---|---|---|---|
| 8/71 | P→B | `Health.5 {1 mode}`, required. 1 = nobody asked, 0 = somebody did (§1) | `Health.2`: today's IDs, packed. Up to 10 a message; more come in further 8/71 messages, and nothing marks the last |
| 8/72 | P→B | none | The same, for the earlier files |
| 8/73, 8/74 | P→B | `Health.2` or `Health.3`: the IDs wanted | None on channel 1. The files stream on channel 9 |
| 8/75 | P→B | `Health.3`: the IDs that are stored | None. The band **deletes** them, except the report of a night that isn't closed |
| 8/76 | P→B | `Health.60 {1 study number, 2 type = 8, 3 on, 4 time}`, all four required | `10 {}`, or `10 {3: ""}` when it couldn't be stored. No answer to another type |
| 8/77 | P→B | `Health.61 {repeated, as in 8/76}` | None |
| 8/78 | P→B | none | `Health.62 {1 {1 type, 2 on}}`, always one entry: type 0 and off when nobody ever set it |

- 8/76 replaces the whole of what the band had. 8/78 doesn't give the study number and the time back, so putting the old value back means turning it off.
- That the time in 8/76 is in seconds is a deduction.
- Which of the two lists a night comes in is not known. The app reads both.

### 3.1 The file is made twice

Under the same ID: when the person wakes up (`finished` 0), and when the recording is closed (`finished` 1). The list doesn't say which one the band has. If the study is turned off in between, the file stays at `finished` 0 until the band restarts.

What the app does (`KeptRecording.next`):

| What the phone has | Then |
|---|---|
| Nothing | Fetch it |
| `finished` 1 | Confirm it (8/75), so that the band deletes its own |
| `finished` 0, less than 65 minutes after waking | Wait |
| `finished` 0, later | Fetch it again, each time after twice as long since waking |
| `finished` 0, a day after waking, and the last fetch brought nothing new | Confirm it: there may be no more to come. The band keeps it if it isn't closed, and it is fetched again as above |

The file is written to the phone's disk before it is confirmed. A recording that the user deleted is confirmed without being fetched. One whose sleep they deleted before it came is fetched once, to know so, and confirmed without being stored.

---

## 4. The content

Numbers are little-endian, except where it says otherwise. **The file can be cut anywhere**: when the band fails to put the report together, it leaves what it has written, sometimes only the first 10 bytes. `finished` 1 says that it won't grow, not that it is whole.

| Offset | Size | Field |
|---|---|---|
| 0 | 1 | 0 |
| 1 | 1 | finished |
| 2 | 4 | When the person fell asleep, u32, Unix seconds |
| 6 | 4 | When they last woke up, u32 |
| 10 | 8 + n | Heart rate: interval in seconds (u16, 60), count (u16), start (u32), then a byte for each |
| … | 4 | Seconds asleep, u32; 0 when the band hadn't worked it out |
| … | | Packets (§4.1) up to the end |

About 1.2 MB a night at most.

### 4.1 Packets

A header of 17 bytes, the same as in the all-day sleep file ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.5): `FB FA FC FF 11`, time (i64 LE, Unix **milliseconds**; can be 0), `01`, type (u8), length (u16 **big-endian**). Then the data.

| Type | Data |
|---|---|
| 0x65 | Version. The count of readings begins again here |
| 0 | Ten minutes of measures (§4.2), or nothing at all when no light saw a beat |
| 3 | 11 counters (u16 big-endian) of what went wrong in the block before it. The app doesn't use them |
| 4 | May be asleep |
| 1 | Asleep: the lights go on |
| 2 | Awake: the lights go off |
| 5 | The "may be asleep" came to nothing |

A block (type 0) comes every 15,000 readings, which is ten minutes at 25 a second. What is left at the end of the night, less than ten minutes, is never written. Its time is that of the moment the first group of eight green beats came in, a few seconds after the block began, or 0 if there was none.

### 4.2 A block

Rows of 20 bytes, 600 to 1260 of them. **A row is not a moment.** It holds four lists side by side, each as long as it needs: the nth beat of the green light, the nth of the red, the nth of the infrared, and the nth second of the arm. What is left over is 0. Numbers of 16 bits are big-endian.

| Column | What it is |
|---|---|
| 0 | Green: readings since the beat before |
| 1 | Green: readings from the valley up to the peak |
| 2–3 | Green: height of the filtered peak ÷ 10 |
| 4 | Red: readings since the beat before |
| 5–6 | Red: height of the filtered peak ÷ 10 |
| 7–8 | Red: half the distance from peak to valley ÷ 10, the part that pulses |
| 9–10 | Red: (middle of the raw wave − the sensor's zero) ÷ 400, the part that doesn't |
| 11–17 | Infrared, as the red |
| 18 | Angle of the arm in degrees, 0 to 180, one a second |
| 19 | How much the arm moved, 0 to 255, one a second |

- A list ends at its first interval of 0. The seconds of the arm are always the first 600 rows.
- An interval counts readings of 40 ms and goes on from one block to the next.
- An interval of 255 with 0 in the rest is not a beat but 255 readings without one. The row that ends such a hole has only the readings that were missing from the count.
- The red and the infrared have the two parts that a blood oxygen calculation asks for, but not the band's calibration. So they can show falls and rises, not the percentage that the band shows.

### 4.3 The time of a reading

All lists count the same readings from the version packet on, with the lights on or off. Adding up a light's intervals gives the reading that each beat fell on, and second k of block n goes from reading 15,000n + 25k on. What has the same number happened at the same time. The app takes the hours from the version packet and from each block (its eighth green beat), and shares out what lies between, right to a few seconds (`RecordingClock`).

### 4.4 Whether it is read right

The beats and the band's own heart rate come from different parts of the file, so they check each other. For each minute that has both, `NightRecording.againstHeartRate` gives how many beats a minute the green light makes over what the band wrote down. The app logs the middle of a night of them (`Recording: stored … from the band's own`), which says nothing of the person. Close to 0, the format is read right. Only a night within 10 beats takes the "in testing" seal off: one that has nothing to compare proves nothing.

---

## 5. The exported ZIP

A folder for each night, `yyyyMMdd-HHmmss` by the clock of where the person was, with `-band2` and so on for another band. The app writes the tables; `recording.bin` is the file as it came, ID and CRC included. Times are ISO 8601 with milliseconds and offset. A cell is empty when the band didn't say.

| File | Columns |
|---|---|
| `night.csv` | `name,value`: `finished`, `whole` (false when the file is cut or has parts that couldn't be read), `asleep`, `awake`, `seconds_asleep`, `readings` (how many the recording covers), `readings_a_second` |
| `beats.csv` | `light` (green, red, infrared), `time`, `reading`, `interval_ms`, `height`, `rise_ms` (green only), `swing` and `level` (red and infrared only). `height`, `swing` and `level` are in the file's units (§4.2), and empty for the beat that ends a hole |
| `wrist.csv` | `time`, `reading`, `angle_deg`, `movement` |
| `marks.csv` | `time`, `mark`: `maybe_asleep`, `not_asleep`, `asleep`, `awake` |
| `heart_rate.csv` | `time`, `bpm`: the band's own, once a minute |

---

## 6. Not known

- How much battery it takes.
- Whether the global version of the band records at all.
- Whether some general cleaning on the band deletes files that nobody fetches.
- Which list (8/71 or 8/72) a night comes in, and when.

What to try on a real band is in section 5 of [../handoff-codex.md](../handoff-codex.md).
