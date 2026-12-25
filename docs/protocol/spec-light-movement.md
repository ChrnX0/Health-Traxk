# Light and movement of every minute (Band 10)

A Band 10 can write down, for each minute of the day and the night, how much light reached it and how much it moved. Its minute file has a place for both, which stays at 0 while the measuring is off. The phone turns it on and off.

What was seen and what was only read:

- **Confirmed on a Band 10** (firmware 3.2.7, two days of files, only counted): on a band that this app had never asked for it, both numbers are 0 in every minute, and marked as valid.
- Everything else comes from a static read of the band's own program (firmware 3.2.7) and, where it says so, of the official app. **No minute measured by a band was ever seen.** What is only a deduction says so.

Notation: `8/61` = `Command.type 8`, `subtype 61`. `Health.N` = field N of `Command.10`.

---

## 1. Commands (type 8)

| Cmd | Dir | Body | Answer |
|---|---|---|---|
| 8/61 | P→B | none | `Health.58 {1 on (bool), 2 number (one byte)}` |
| 8/62 | P→B | `Health.58 {1 on, 2 number}`, both required | `10 {}`, or `10 {3: ""}` when it couldn't be stored |

- The band only keeps field 2 and gives it back. What it is for isn't known, so it goes back as it came.
- It takes effect at once and again each time the band starts. The first numbers are those of the next minute, in the same file.
- In the band's log the switch is `cr_sw`, beside `hp_sw` (high-accuracy sleep) and `rr_sw` (breathing rate). That "cr" stands for circadian rhythm is a deduction. In the official app the same message goes to its sleep rhythm monitoring.
- Whether a new band comes with it on wasn't read. The zeros say that it was off in the files counted.

---

## 2. How each number is made

While it is on, the band reads the accelerometer 25 times a second and the light every 20 seconds. No condition of being worn, still or asleep was found: a band on a table measures too.

**What it costs in battery isn't known.** The check for an irregular rhythm asks for the same 25 readings a second. Whether the accelerometer runs all the time anyway, to count steps, wasn't looked at.

### 2.1 Light

- The average of the minute's readings, about three of them, up to 65,530. With a single reading it is that one, with none 0.
- **Unit: lux.** The program hands the light over as NuttX, the system it is built on, defines it: [`sensor_light`, "in SI lux units"](https://raw.githubusercontent.com/apache/nuttx/master/include/nuttx/uorb.h). How close the sensor comes to a light meter was never checked.

### 2.2 Movement ("body momentum")

- The three axes go through the filter that ActiGraph made for its counts: the program has the same coefficients as [ActiGraph's published code](https://raw.githubusercontent.com/actigraph/agcounts/main/agcounts/extract.py) ([the filter](https://raw.githubusercontent.com/actigraph/agcounts/main/agcounts/legacy.py)), and the same gain (17.127404 per g), floor (4) and ceiling (128).
- What comes out is divided by 2.5 and averaged over the minute, times 25 × 60. Then the three axes together: the square root of the sum of their squares.
- **Unit: counts per minute, vector magnitude, on ActiGraph's scale.** They are close to an ActiGraph's and not the same: the filter was made for 30 readings a second and the band runs it straight on its 25 (no resampling was found). The limits that studies give for an ActiGraph are a reference here, not a limit.

---

## 3. In the minute file

Groups G9 (light) and G10 (body momentum) of the daily details, u16 each ([spec-activity-daily.md](spec-activity-daily.md) §2.3).

- The validity header is a constant in the program, `ff ff f8 cf ff ff`, and that is what every file counted had. So both are always marked as valid.
- **A 0 doesn't say which of three things it is:** the option was off, there was no light or no movement, or nobody wore the band and it lay still in the dark.
- 65535 is what the official app takes for "no value" in both. This firmware doesn't write it for the light, which stops at 65,530, and no file counted had it.

---

## 4. What the app does

- **The option** (`LightMovementSettings`, `SettingKind.LIGHT_AND_MOVEMENT`): **Controle → O que ela mede → Luz e movimento**, and a link on the page with the numbers. The app never turns it on by itself. A write changes field 1 in the bytes that the band sent. It is marked as "em teste" until this band sends a minute with light or movement (`LightCalc.PROOF`), because the band's answer to 8/61 only says that it kept the choice.
- **Storage:** `minutes.light` and `minutes.body_momentum`, as sent. 65535 is stored as nothing.
- **Two bands:** a minute keeps the pair of one of them, never the light of one with the movement of the other. It is that of the band that saw somebody, by steps or by a pulse. If both did, or neither, it is that of the one that moved more: the other may lie by a window (`lightAndMovement`).
- **Which zeros count** (`LightMovement.measured`):
  - A minute with light or movement was measured. So were the zeros between two of them, unless they lasted more than 90 minutes awake or 180 with the time asleep, or somebody walked in them. The 90 minutes are those of [Choi et al. 2011](https://doi.org/10.1249/MSS.0b013e3181ed61a3) for a device that isn't worn; the 180 are this app's choice.
  - Of those, only the ones on somebody's wrist: asleep, or with movement or a pulse at least each half an hour.
- **What is calculated from them**, with where each limit comes from: [metricas-novas.md](../metricas-novas.md).

---

## 5. Not known yet

1. The cost in battery of a day with it on.
2. How far the sensor is from a light meter, in the sun, indoors and in the dark, and what a sleeve leaves of the light.
3. What field 2 is for.
4. Whether the numbers of a still band are 0 or a little above it.

The steps for each on a real band are in [handoff-codex.md](../handoff-codex.md), section 5.
