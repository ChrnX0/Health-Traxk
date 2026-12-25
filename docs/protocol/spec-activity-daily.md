# Daily activity files: details, summary, manual samples, occurrences (Band 10)

The binary layout of the four "daily" activity files the band sends over the activity-file channel:

- **Daily details**: one record per minute with steps, calories, distance, HR, SpO₂, stress, body energy and more.
- **Daily summary**: one record per day with totals, HR, SpO₂ and stress stats, standing hours, training load and Vitality.
- **Manual samples**: on-demand readings (HR, SpO₂, stress, temperature, blood pressure).
- **Occurrences**: what the band noticed by itself, such as a high pulse at rest or an irregular rhythm (§9).

Listing, fetching and acknowledging files is in [spec-activity-sync.md](spec-activity-sync.md). Sleep and workout files are in [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md). This document only goes as deep into the file ID as it takes to recognise these four files.

Notation: all multi-byte integers are **little-endian** and **unsigned** unless marked. Bit numbers count from the LSB (bit 0) of the little-endian integer. Facts are marked **Confirmed on a Band 10** or **Not yet confirmed on hardware** where it matters.

---

## 0. At a glance

| File | ID flags byte | Versions known | Validity header bytes per version | Band 10 (fw 3.2.7) sends |
|---|---|---|---|---|
| Daily details | `0x00` | 1–4 | v1 4, v2 4, v3 5, v4 6 | **v4** (**Confirmed on a Band 10**) |
| Daily summary | `0x01` | 1–6 | v1 2, v2 2, v3 3, v4 3, v5 4, v6 5 | **v5** (**Confirmed on a Band 10**). v6 is possible on newer firmware. |
| Manual samples | `0x18` | 1–2 | v1 1, v2 0 | Not yet confirmed on hardware |
| Occurrences | `0x24` | 1–2 | 0 | v2, read in its program. No such file seen yet |

A parser must key on the version byte and handle every listed version. On an unknown version, keep the raw bytes and log, and don't guess.

---

## 1. Common file envelope

As the phone sees it after the transport layer has reassembled the file:

| Offset | Size | Type | Meaning |
|---|---|---|---|
| 0 | 4 | u32 | File timestamp, Unix seconds (UTC) |
| 4 | 1 | **i8** | Time zone offset in **15-minute units**, signed (`0x04` = +01:00, `0xF4` = −03:00). Offset in seconds = value × 900. |
| 5 | 1 | u8 | File version (per file kind, see §0) |
| 6 | 1 | u8 | Flags: bit 7 = **type** (0 daily/activity, 1 sport); bits 6..2 = **subtype** (5 bits); bits 1..0 = **detail type** (0 details, 1 summary, 2 GPS track, 3 heart-rate recovery) |
| 7 | 1 | u8 | Reserved, always `0x00` |
| 8 | V | bytes | **Validity header**. V depends on file kind and version (§0). |
| 8+V | n | bytes | Body |
| end−4 | 4 | u32 | CRC-32 (standard zlib/IEEE polynomial) over every byte before it, little-endian. The examples in §5 check out. |

The first 7 bytes are the "file ID" that the fetch protocol also uses to list and request files.

Daily subtypes (type bit 7 = 0):

| Subtype | Meaning | Covered here? |
|---|---|---|
| 0 | daily activity | **Yes**: detail type 0 = details, 1 = summary |
| 1 | distribution | No (meaning unknown) |
| 2 | day sleep (nap) | Sleep spec |
| 3 | night sleep | Sleep spec |
| 4 | average | No |
| 5 | user profile | No |
| 6 | manual measurement | **Yes**: detail type 0 |
| 7 / 8 | sleep / all-day sleep | Sleep spec |
| 9 | occurrences ("abnormal record") | **Yes**: §9 |
| 10 | weight record | No |
| 11 | ECG measurement | No (the Band 10 has no ECG) |

Flags byte check: `(type << 7) | (subtype << 2) | detailType`, so details = `0x00`, summary = `0x01`, manual = `0x18`, occurrences = `0x24`.

---

## 2. Daily details (subtype 0, detail type 0)

### 2.1 The validity header is a list of "nibbles"

Each record is cut into **groups**. A group is one 1- or 2-byte little-endian integer that holds up to three bit-packed **sub-fields**, called A, B and C here. Each group gets one 4-bit nibble in the validity header, in group order. Nibble 0 is the **high** nibble of header byte 0, nibble 1 the low nibble of byte 0, nibble 2 the high nibble of byte 1, and so on.

| Nibble bit | Meaning |
|---|---|
| `0x8` | **Group present.** If clear, the group takes **no bytes** in any record. |
| `0x4` | Sub-field A is valid |
| `0x2` | Sub-field B is valid |
| `0x1` | Sub-field C is valid |

The header is the same for **every record in the file**, so the record layout is fixed for the whole file, apart from one optional extra byte (§2.3). A present group always takes its bytes, even when none of its sub-fields is valid. Its contents are then ignored. A group whose minimum version is newer than the file's version is absent, whatever its nibble says. Spare nibbles at the end of the header are 0.

### 2.2 Header length and timing

| Version | Header bytes (nibbles) | Groups that can appear |
|---|---|---|
| 1 | 4 (8) | G0–G7 in the v1 layout (§2.4) |
| 2 | 4 (8) | G0–G6 |
| 3 | 5 (10) | G0–G8 |
| 4 | 6 (12) | G0–G10 (nibble 11 is spare) |

- **Record interval is 1 minute.** It is not stored in the file.
- Record *i* covers the minute that starts at file timestamp + 60·*i*. Round the file timestamp down to a whole minute first.
- A file holds at most 1440 records (one day). OpenMemeBand stops reading there.
- How much of the day one file spans, and whether files start at local midnight, is **Not yet confirmed on hardware**. Don't assume alignment: always take times from the file timestamp.
- **What a Band 10 fills in** (firmware 3.2.7, two days, only counted): steps, distance, active and total calories, heart rate, SpO₂, stress, intensity and sport type. It never filled in body energy, energy state, energy change, light, body momentum, activity type, the abnormal-HR flag or the HR before it. Its validity header was always `ff ff f8 cf ff ff`, a constant in the band's program. So the light and the body momentum are marked as valid also while the band doesn't measure them, and are then 0. It measures them only while a setting of its own is on ([spec-light-movement.md](spec-light-movement.md)).

### 2.3 Record layout, versions 2–4

Groups in byte order. "Min v" is the first file version that contains the group. Bit ranges are inclusive.

| Group (nibble #) | Size | Min v | Sub-field A (`0x4`) | Sub-field B (`0x2`) | Sub-field C (`0x1`) |
|---|---|---|---|---|---|
| G0 (0) | u16 | 2 | bit 15: "include sleep" flag (meaning unknown in v2+) | bit 14: **abnormal-HR flag**. If 1, the record has the extra byte below. | bits 0–13: **steps** (0–16383) |
| G1 (1) | u8 | 2 | bits 6–7: **activity type** (2 bits; values unknown) | bits 0–5: **active calories**, kcal (0–63) | – |
| G2 (2) | u8 | 2 | bits 5–7: **activity intensity level** (3 bits). Only meaningful from v3. | bits 0–4: **sport type**: the low 5 bits of the exact sport code of the workout being recorded (**Confirmed on a Band 10**), so several sports share a value | – |
| G3 (3) | u16 | 2 | **distance**, metres | – | – |
| G4 (4) | u8 | 2 | **heart rate**, bpm | – | – |
| G5 (5) | u8 | 2 | **body energy** level (likely 0–100) | – | – |
| G6 (6) | u16 | 2 | bits 10–15: **total calories**, kcal (0–63) | bits 8–9: **energy state** (§2.5) | bits 0–7: **energy change**, sign-magnitude (§2.5) |
| G7 (7) | u8 | 3 | **SpO₂**, % | – | – |
| G8 (8) | u8 | 3 | **stress**, 0–100 | – | – |
| *(extra, no nibble)* | u8 | 2 | **HR before abnormal**. Present **only** when G0 is present, G0.B is valid **and** G0.B = 1. It sits after G8 (after G6 in v2) and before G9. | – | – |
| G9 (9) | u16 | 4 | **light**, lux ([spec-light-movement.md](spec-light-movement.md)) | – | – |
| G10 (10) | u16 | 4 | **body momentum**: movement, in counts per minute on ActiGraph's scale (the same document) | – | – |

Record length is the sum of the sizes of the present groups, plus 1 when the abnormal-HR byte is there. With every group present, a v4 record is 2+1+1+2+1+1+2+1+1+2+2 = **16 bytes**, or 17 with the extra byte.

### 2.4 Version 1 layout

Version 1 uses a different layout. The Band 10 is not expected to send v1.

| Group (nibble #) | Size | A | B | C |
|---|---|---|---|---|
| G0 (0) | u16 | bit 15 include-sleep | bit 14 abnormal-HR flag | bits 0–13 steps |
| G1 (1) | u8 | bits 4–7 activity type (4 bits) | bits 0–3 active calories (4 bits) | – |
| G2 (2) | u8 | bits 5–7 intensity (ignore before v3) | bits 0–4 sport type | – |
| G3 (3) | u16 | distance | – | – |
| G4 (4) | u8 | HR | – | – |
| G5 (5) | u8 | body energy | – | – |
| G6 (6) | u16 | bits 13–15 sleep mode | bits 11–12 energy state | bits 0–10 energy change |
| G7 (7) | u8 | HR before abnormal. Present only if the nibble has `0x8`+`0x4` **and** the G0.B flag = 1. | – | – |

v1 has no SpO₂, stress, light or body momentum.

### 2.5 Field semantics and "no value"

| Field | Unit / range | No value | Notes |
|---|---|---|---|
| steps | count per minute | sub-field invalid | 0 is a real value |
| active calories (G1.B) | integer kcal per minute | invalid | Coarse: per-minute rounding means the sum will not match the daily summary exactly |
| total calories (G6.A) | integer kcal per minute | invalid | Matches the summary's "active" vs "total" calories pair. **Not** shown to be active plus resting energy: on a Band 10 the total is zero in the minutes asleep, and in a workout the difference follows no resting formula. |
| distance | metres per minute | invalid | Unit not yet confirmed on hardware, but consistent with the daily totals |
| heart rate | bpm | invalid, **0** or 255 | Treat 0 and 255 as "no reading" |
| SpO₂ | % | invalid, **0**, or > 100 | |
| stress | 0–100 | invalid, **255**, or 0 | |
| body energy | 0–100 (likely) | invalid, 0, or > 100 | |
| energy state | 0 none, 1 activity, 2 stress, 3 recovery | invalid | |
| energy change | signed: bit 7 **set = positive**, bits 0–6 = magnitude (v1: bit 10 sign, bits 0–9 magnitude) | invalid | Probably body energy gained or drained this minute (not confirmed) |
| activity intensity | 0 quiet, 1 light, 2 low, **3 moderate, 4 vigorous**, 5 severe | invalid, or **7** | See §2.5.1 |
| abnormal-HR flag | 0/1 | invalid | Also controls the extra byte |
| HR before abnormal | bpm | absent, or 0 | |
| light, body momentum | lux; counts per minute | invalid, or 65535 | **0 also while the band doesn't measure them.** How the two kinds of 0 are told apart: [spec-light-movement.md](spec-light-movement.md) §4 |

#### 2.5.1 Intensity on a Band 10

Measured against the same minutes' heart rate on firmware 3.2.7. The other codes were never seen, so nothing is known about them.

- **3** is moderate and **4** is vigorous: during a workout the code changes at about 64% and about 77% of the maximum heart rate.
- During a workout the code written in one minute's record describes the **minute before**.
- Outside a workout walking counts too: every minute with 100 steps or more had a code, in its own record.
- **7** means the band gave none.

### 2.6 Reading loop and robustness

1. Check and drop the last 4 bytes (CRC). Skip the 8-byte ID + reserved byte. Read V header bytes.
2. Work out which groups are present and which sub-fields are valid **once**, from the header and version.
3. Repeat until the body is used up. For each record, read the present groups in order. Read the extra byte when the abnormal flag is valid and set. Then advance the time by 60 s.
4. If fewer bytes remain than a whole record, stop and keep what was decoded.

Sanity check, worth logging: with no abnormal-HR flags set, the body length must be an exact multiple of the record length. If it is not, the group table for that version is wrong.

---

## 3. Daily summary (subtype 0, detail type 1)

### 3.1 Layout principle

The body is a fixed sequence of **slots**. The validity header is a plain bitmap: **bit *i* covers slot *i***, **MSB-first** within each byte. Slot 0 is `0x80` of byte 0, slot 7 is `0x01` of byte 0, slot 8 is `0x80` of byte 1, and so on. **Unlike daily details, every slot that exists in the version always takes its bytes.** The valid bit only says whether to trust the value. Slots are ordered by the version that added them, so a version-*n* file is simply a prefix of the table below.

| Version | Header bytes | Slots | Body bytes | Total file bytes (8 + header + body + 4 CRC) |
|---|---|---|---|---|
| 1 | 2 | 0–12 | 25 | 39 |
| 2 | 2 | 0–14 | 29 | 43 |
| 3 | 3 | 0–20 | 41 | 56 |
| 4 | 3 | 0–23 | 46 | 61 |
| 5 | 4 | 0–29 | 53 | 69 |
| 6 | 5 | 0–33 | 61 | 78 |

Every v5 summary from a test Band 10 is exactly 69 bytes (**Confirmed on a Band 10**).

The file timestamp identifies the day and is its local midnight (**Confirmed on a Band 10**). Store the file together with its time zone and treat it as "the summary for that day".

### 3.2 Slots

| Slot | Size | Min v | Field | Unit / notes |
|---|---|---|---|---|
| 0 | u32 | 1 | steps | count, whole day |
| 1 | u16 | 1 | calories | kcal, **active** |
| 2 | u8 | 1 | current HR | bpm, latest reading |
| 3 | u8 | 1 | resting HR | bpm |
| 4 | u8 | 1 | max HR | bpm |
| 5 | u32 | 1 | max HR time | Unix seconds. This time and those in 7, 17 and 19 fall inside the day, on the minute with that value (**Confirmed on a Band 10**) |
| 6 | u8 | 1 | min HR | bpm |
| 7 | u32 | 1 | min HR time | Unix seconds |
| 8 | u8 | 1 | avg HR | bpm |
| 9 | u8 | 1 | avg stress | 0–100 |
| 10 | u8 | 1 | max stress | 0–100 |
| 11 | u8 | 1 | min stress | 0–100 |
| 12 | 3 bytes | 1 | standing | 24-bit hour bitmap (§3.3) |
| 13 | u16 | 2 | total calories | kcal, total |
| 14 | u16 | 2 | recovery time | hours (not yet confirmed on hardware) |
| 15 | u8 | 3 | current SpO₂ | % |
| 16 | u8 | 3 | max SpO₂ | % |
| 17 | u32 | 3 | max SpO₂ time | Unix seconds |
| 18 | u8 | 3 | min SpO₂ | % |
| 19 | u32 | 3 | min SpO₂ time | Unix seconds |
| 20 | u8 | 3 | avg SpO₂ | % |
| 21 | u16 | 4 | day training load | load points |
| 22 | u16 | 4 | week training load | load points (7-day) |
| 23 | u8 | 4 | training load level | 0 unknown, 1 low, 2 optimal, 3 high, 4 very high |
| 24 | u8 | 5 | day low-intensity Vitality | Vitality points gained today |
| 25 | u8 | 5 | day medium-intensity Vitality | ″ |
| 26 | u8 | 5 | day high-intensity Vitality | ″ |
| 27 | u16 | 5 | total 7-day Vitality | rolling score (PAI-like) |
| 28 | u8 | 5 | suggested activity type | 0 none, 1 running |
| 29 | u8 | 5 | suggested activity duration | probably minutes (not confirmed) |
| 30 | **i16** | 6 | physical fitness status | **signed**: the only signed field in the file |
| 31 | u16 | 6 | physical fitness level | −1 none, 0 low, 1 normal, 2 good, 3 high (mapping to this slot not confirmed) |
| 32 | u16 | 6 | fatigue level | – |
| 33 | u16 | 6 | physical status stress | – |

Training slots 14 and 21–33 are covered in more depth in [spec-hrv-vo2-load.md](spec-hrv-vo2-load.md).

### 3.3 Semantics

- **Standing (slot 12)**: one bit per hour of the day the band marks as spent on one's feet. It takes steps together with arm movement, so standing still leaves no mark ([Xiaomi](https://www.mi.com/sa-en/support/faq/details/KA-592839/)); how many minutes of them, nobody says. Read the three bytes as one integer: byte0 + byte1·2⁸ + byte2·2¹⁶, with **bit 0 = 00:00–01:00** local. So hour *h* is bit *h* mod 8 of byte ⌊*h*/8⌋, LSB-first. "Standing hours" is the popcount. The bit order is **Confirmed on a Band 10**: read this way, every hour standing is an hour with steps.
- **What a Band 10 fills in** (v5, firmware 3.2.7, two files): everything but recovery time, current SpO₂ and the suggested duration. Current HR came in one of the two.
- **Resting HR** can arrive with its valid bit **clear** in an early copy of the day's summary, before the band has worked out that day's resting HR. Treat a later file for the same day as an **update** (upsert keyed by day timestamp).
- **Vitality** is the band's PAI-like activity score: slots 24–26 are the day's low, medium and high-intensity points, their sum is "today", and slot 27 is the rolling 7-day total.
- **0 values**: even with the valid bit set, 0 can mean "nothing measured" for HR, SpO₂ and stress stats. Treat 0 as missing for those fields.

### 3.4 Reading robustly

Decode slots in order while enough bytes remain before the CRC, and log any leftover or missing bytes. A v5 body is 53 bytes (slots 0–29) on a Band 10 (**Confirmed on a Band 10**).

---

## 4. Manual samples (subtype 6, detail type 0)

On-demand readings (taken from the band's HR, SpO₂, stress or temperature screens) as a list of time-stamped records.

### 4.1 Version 2 (header length 0)

The body follows the reserved byte directly. Records repeat while at least 5 bytes remain before the CRC.

| Offset | Size | Type | Meaning |
|---|---|---|---|
| 0 | 4 | u32 | Measurement time, Unix seconds (UTC) |
| 4 | 1 | u8 | High nibble = **value length** L in bytes. Low nibble = **type** (§4.3). |
| 5 | L | bytes | Value (§4.3) |

If L is larger than the bytes that remain, stop (the record is truncated). For an unknown type, **skip L bytes** and go on.

### 4.2 Version 1 (header length 1)

The validity header is one byte, normally `0xFF`. Each record is a u32 time plus a u8 **type** (plain code, no length nibble) plus a value whose length is implied by the type: 1 byte for types 1–3, 4 bytes for type 4, 6 bytes for type 5.

### 4.3 Type codes and value encodings

| Type | Meaning | Value (v2 length nibble) | Encoding | No value |
|---|---|---|---|---|
| 1 | Heart rate | 1, or 2 | u8 (u16 if L = 2) bpm | 0 |
| 2 | SpO₂ | 1 | u8 % | 0 |
| 3 | Stress | 1 | u8 0–100 | 0 (a failed attempt is logged as 0) |
| 4 | Temperature | 4 | u16 **skin temperature** ×0.01 °C, then u16 **body temperature** ×0.01 °C | Either half = 0 means that half is absent. The body half is usually 0. |
| 5 | Blood pressure | 6 | u16 systolic, u16 diastolic (mmHg), u8 pulse bpm, u8 status (0 normal, 1 posture not standard, 2 body not still, 3 measured after sport) | – |

The full type+length byte for the common cases is therefore `0x11` HR, `0x12` SpO₂, `0x13` stress, `0x44` temperature and `0x65` blood pressure. The Band 10 has no blood-pressure sensor, so type 5 is not expected. Whether the Band 10 sends temperature samples is **Not yet confirmed on hardware**.

---

## 5. Worked examples (unit-test fixtures)

Both files are made up to show the layouts. Their CRCs were checked with zlib CRC-32.

### 5.1 Daily details v4, two records

File time 2026-11-20 08:00:00 UTC (`0x6AFFFE00`), zone +01:00, version 4. 49 bytes in total:

`00 FE FF 6A 04 04 00 00 BE 0C CC FC C8 C0 55 00 43 3E 00 62 47 02 11 61 FF 00 00 0C 00 00 40 00 00 00 8E 46 81 06 00 26 4B 34 12 00 00 19 47 28 05`

| Bytes | Meaning |
|---|---|
| `00 FE FF 6A` | timestamp 1795161600 |
| `04` | zone 4 × 15 min = +01:00 |
| `04` | version 4 |
| `00` | flags: daily, subtype 0, details |
| `00` | reserved |
| `BE 0C CC FC C8 C0` | header nibbles: G0 `B` (present, B+C valid, A not), G1 `E` (present, A+B), G2 `0` (**absent**), G3 `C`, G4 `C`, G5 `C`, G6 `F` (A+B+C), G7 `C`, G8 `C`, G9 `8` (**present but nothing valid**), G10 `C`, spare `0` |

Record length = G0 2 + G1 1 + G3 2 + G4 1 + G5 1 + G6 2 + G7 1 + G8 1 + G9 2 + G10 2 = 15 bytes, plus 1 when the abnormal flag is set.

**Record 0, 08:00** (`55 00 43 3E 00 62 47 02 11 61 FF 00 00 0C 00`, 15 bytes):

| Group | Raw | Decoded |
|---|---|---|
| G0 | `0x0055` | abnormal flag 0, steps **85** |
| G1 | `0x43` | activity type 1, active calories **3 kcal** |
| G3 | `0x003E` | distance **62 m** |
| G4 | `0x62` | HR **98** |
| G5 | `0x47` | body energy **71** |
| G6 | `0x1102` | total calories 4 kcal; energy state 1 (activity); change: bit 7 clear, magnitude 2 → **−2** |
| G7 | `0x61` | SpO₂ **97 %** |
| G8 | `0xFF` | stress 255 → **no value** |
| G9 | `0x0000` | ignored (not valid) |
| G10 | `0x000C` | body momentum **12** |

**Record 1, 08:01** (`00 40 00 00 00 8E 46 81 06 00 26 4B 34 12 00 00`, 16 bytes):

| Group | Raw | Decoded |
|---|---|---|
| G0 | `0x4000` | **abnormal flag 1**, steps 0 |
| G1 | `0x00` | activity type 0, active 0 kcal |
| G3 | `0x0000` | 0 m |
| G4 | `0x8E` | HR **142** |
| G5 | `0x46` | body energy 70 |
| G6 | `0x0681` | total 1 kcal; state 2 (stress); change: bit 7 set, magnitude 1 → **+1** |
| G7 | `0x00` | SpO₂ 0 → **no reading** |
| G8 | `0x26` | stress **38** |
| extra | `0x4B` | HR before abnormal **75** |
| G9 | `0x1234` | ignored (not valid) even though non-zero |
| G10 | `0x0000` | body momentum 0 |

CRC-32 of the first 45 bytes is `0x05284719`, stored as `19 47 28 05`. Good negative tests:

- Flip G2's nibble to `C` without adding bytes. The record length check should then fail.
- Clear G0's `0x2` bit. The extra byte then must not be read, so record 1 misaligns. This proves the flag is honoured only when valid.

### 5.2 Manual samples v2

Same day. Version 2, flags `0x18`. 33 bytes:

`00 FE FF 6A 04 02 18 00 2C FF FF 6A 12 62 58 00 00 6B 13 00 84 01 00 6B 44 5A 0E 00 00 13 2C 0C 97`

| Bytes | Decoded |
|---|---|
| `00 FE FF 6A 04 02 18 00` | ID (version 2, manual) + reserved. No validity header. |
| `2C FF FF 6A 12 62` | 08:05:00, SpO₂ (L=1), **98 %** |
| `58 00 00 6B 13 00` | 08:10:00, stress (L=1), 0 → **failed measurement, drop** |
| `84 01 00 6B 44 5A 0E 00 00` | 08:15:00, temperature (L=4): skin `0x0E5A` = **36.74 °C**, body 0 → absent |
| `13 2C 0C 97` | CRC-32 = 0x970C2C13 |

---

## 6. Suggested normalized model

Keep the **raw file bytes**, keyed by file ID. Parsers will be wrong at first, and re-parsing is cheap. Then derive:

**MinuteSample**: one row per (device, minute start)

| Column | Type | From |
|---|---|---|
| device_id, ts_utc (s), tz_offset_s | – | envelope; record index × 60 |
| steps, distance_m | int? | G0.C, G3 |
| active_kcal, total_kcal | int? | G1.B, G6.A |
| hr_bpm, spo2_pct, stress | int? | G4, G7, G8 after the sentinel rules in §2.5 |
| body_energy, energy_state, energy_delta | int? | G5, G6.B, G6.C (signed) |
| activity_type, intensity, sport_type | int? | G1.A, G2.A, G2.B (raw codes) |
| abnormal_hr (bool), hr_before_abnormal | ? | G0.B, extra byte |
| light, body_momentum | int? | G9, G10 |
| file_version | int | for debugging |

Null means "not valid". Upsert on (device, ts): a file re-sent for an overlapping range replaces earlier rows.

**DailySummary**: one row per (device, day timestamp) with every §3.2 slot as a nullable column. Store standing as the raw 24-bit mask plus a derived count, and timestamps as UTC seconds. Upsert, because later files fill in fields such as resting HR.

**ManualSample**: (device, ts_utc, kind ∈ {HR, SPO2, STRESS, TEMP, BP, UNKNOWN}, raw_type, v1, v2, v3, status, raw_bytes). For TEMP, v1 = skin and v2 = body in hundredths of a degree. For BP, v1/v2/v3 = systolic/diastolic/pulse. Drop rows whose value is 0.

---

## 7. Health Connect mapping

Use the record's own offset (zone byte × 900 s) for the `startZoneOffset`, `endZoneOffset` and `zoneOffset` fields. Set `Metadata` to "auto-recorded" with a fitness-band `Device`. Give every record a **stable `clientRecordId`** (for example device + kind + start ts) and a rising `clientRecordVersion` (for example the sync time), so a re-sync replaces data instead of duplicating it.

**No record runs over the beginning or the end of a workout.** Asked for a stretch of time, HC gives of each record the part that its time inside is worth, as if the amount were spread evenly. A quarter of an hour that is half walk and half run would hand half of the walk to the run. So the steps, the distance and the active calories go in quarters of an hour cut where each workout begins and ends (`SessionStretches`, `HealthConnectHours`), and another app finds for a workout what its page says here. Nothing runs over a whole hour either, so any hours can be sent again by themselves; what the new cuts leave without a place is taken back.

| HC record | Source | How | Caveats |
|---|---|---|---|
| `StepsRecord` | MinuteSample.steps | Cut as above. A workout's own count says how many steps of its first and last minute are its | Do **not** also write the daily summary total: HC would count it twice. Use the summary only to check against. |
| `DistanceRecord` | distance_m; in a workout, its own distance | Cut as above | The day's sum differs from that of the minutes by what a workout measured better, such as a ride, whose minutes count no distance. |
| `ActiveCaloriesBurnedRecord` | active_kcal; in a workout, its own active calories | Cut as above | The band rounds every minute up. The time outside the workouts is scaled down for the day to add up to what the app shows. |
| `TotalCaloriesBurnedRecord` | – | **Not written** | What the band calls total leaves out most of the energy burned at rest (§2.5). HC's own total is active plus basal, worked out from the active calories and the body, but only where no app has written a total: ours would stand in its way. |
| `HeartRateRecord` | hr_bpm (+ manual HR); in a workout, its readings second by second | One series record per hour, and one per hour of a workout. Each minute is one sample: in a workout its average, but for the hour's highest and lowest reading, which go as they were | Skip 0 and 255. HC averages samples however close they are: with one a second, an hour of workout would count for two and a half days of minutes. Manual HR goes in as its own single-sample records. |
| `OxygenSaturationRecord` | spo2_pct (+ manual SpO₂) | One instantaneous record per valid reading | Skip 0. |
| `RestingHeartRateRecord` | summary slot 3 | One record per day at the summary timestamp | Only when valid. It can arrive in a later file for the same day, hence the upsert. |
| `BodyTemperatureRecord` | manual temp, body half | Location = wrist | The body half is usually 0, so this will rarely be written. |
| `SkinTemperatureRecord` | manual temp, skin half | – | This HC type stores deltas against a baseline, not single absolute readings, so it does not fit well. Keep skin temperature in the app database. |
| `BloodPressureRecord` | manual type 5 | – | Not expected on the Band 10. |
| `RespiratoryRateRecord` | the night's breathing, worked out from the beats of the sleep file ([spec-hrv-vo2-load.md](spec-hrv-vo2-load.md) §8.3) | One record per night, the middle of its clear windows, at the end of the sleep | None when too little of the night showed the breathing clearly. Withdrawn when the user hides the night. What earlier versions had sent was no breathing: it is taken back once. |
| – | stress, body energy and energy state, Vitality, standing hours, training load, intensity, light, body momentum, abnormal-HR events | App database only | HC has no matching types. |

---

## 8. Open questions about the band

1. Which manual-sample version the Band 10 sends, and whether it sends temperature samples at all.
2. Whether a v6 daily summary appears on newer firmware.
3. How much of the day a details file spans, and whether a file is re-sent as the day goes on (overlap and upsert behaviour).
4. Units: distance in metres, what the total calories hold besides the active ones (§2: not resting energy as it is usually worked out), recovery time in hours, suggested activity duration in minutes.
5. The meaning of G0.A ("include sleep") and the G1.A activity-type codes.
6. Whether 255 ever shows up as an HR, SpO₂ or body-energy sentinel.

---

## 9. Occurrences the band notices by itself (subtype 9, detail type 0)

What the band writes down when a pulse, the oxygen or the stress stays beyond the limit of its alert, and when its rhythm check finds something. Read in the program of firmware 3.2.7 and, the layout, in the parser of the official app. **Not yet confirmed on hardware**: nobody here has seen such a file.

### 9.1 Layout

No validity header. After the reserved byte come the records, back to back, until the CRC:

| Offset | Size | Type | Meaning |
|---|---|---|---|
| 0 | 4 | u32 | Start, Unix seconds (UTC) |
| 4 | 4 | u32 | End, Unix seconds (UTC) |
| 8 | 1 | u8 | Kind: 1 high heart rate, 2 low heart rate, 3 low SpO₂, 4 high stress, 5 irregular rhythm |
| 9 | 1 | u8 | The limit of the alert at that time: bpm, % or stress score. 0 for kind 5. **Version 1 has no such byte.** |
| 10 | 2 | u16 | Number of readings |
| 12 | 5·n | | The readings: u32 time, u8 value |

In version 1 the count sits at offset 9 and the readings start at 11. Kind 5 has no readings: the band tells only from when to when. The official app shows no record of the other kinds without a reading, and neither does OpenMemeBand.

### 9.2 One file per day and kind, and it grows

The time in the file ID is **midnight of the day in the band's time plus the kind** (midnight + 1 s for a high heart rate), so all records of one kind and day share one ID. A record is written when it has ended, so the same ID can come again with more in it. If the band deletes a file once it is acknowledged, the next one of that day has only the later records. So keep what was read before, and replace a record only by one of the same kind and start.

### 9.3 When the band keeps one

**Only while that alert is on.** With the alert off there is no limit to compare with, and kind 5 needs its own check to be on (`spec-band-settings-extra.md` §10).

| Kind | What it takes |
|---|---|
| High or low heart rate | Only at rest and outside a workout. From the first reading beyond the limit on, the band measures without a break. Ten one-minute averages in a row beyond the limit make a record. Then it pauses for 5 minutes and looks again, so a pulse that stays high for an hour leaves about four records of ten minutes. A movement ends the one in progress without keeping it. |
| Low SpO₂ | Only while awake. At least 10 minutes, with three or more one-minute averages below the limit. It ends when an average is back at the limit or the person falls asleep, so one record can last hours. |
| High stress | Only while awake. Three values at or above the limit within 10 minutes make a record, then it begins again. |
| Irregular rhythm | Only on the wrist and after about 2 minutes without movement. |

The reminder on the wrist is another matter: "don't remind again today" silences it and the record is still kept, and the models sold outside China keep irregular rhythms without telling the wrist, so the app does it.

OpenMemeBand joins records of the same kind and limit that are less than 15 minutes apart (the pause of 5 and the 10 that the next reading can take) and shows them as one occurrence (`AlertEpisodes`).
