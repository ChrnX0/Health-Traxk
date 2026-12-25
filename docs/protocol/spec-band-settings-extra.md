# Workout heart-rate alert, night mode, wrist, restart/reset/unpair, heart-rate broadcast

OpenMemeBand's code: `protocol/.../features/DeviceSettings.kt` (`SettingKind.NIGHT_MODE`, `NightModeSettings`, `WorkoutHeartRateAlert`, `DeviceSettings.eraseAndUnpair`) and `features/BandSettingsSync.kt`.

## Summary

| Feature | Command | Band 10 (firmware 3.2.7) |
|---|---|---|
| Workout high-HR alert | Health.8 field 6 `{1 on, 2 bpm}`, through the 8/10 read and 8/11 write | Not offered: the band's Health.8 has no field 6 |
| Night mode | 2/10 read, 2/11 write, System.23 `{1 mode, 2 start, 3 end}` | Refused: the band rejects 2/10 |
| Wrist (left/right) | No command known | — |
| Restart | No command known | — |
| Factory reset = unpair | 2/0, System.1 = 1 ("erase all") | Not yet confirmed on hardware |
| Heart-rate broadcast | No command known; a switch on the band (§5) | — |
| Sleep diary question | 8/63 read, 8/69 write, Health.59 `{1 on, 2 repeated {1 hour, 2 minute}}` | Read in its program (§12). Not yet confirmed on hardware |
| Records of the workouts | 8/52 write, Health.44 `{1 repeated {1 sport, 2 seconds, 3 metres}}` | Read in its program (§13): taken without an answer, and never lowered. Not yet confirmed on hardware |

None of these features has a known bit in the login capability word. Read the setting, and hide it when the band refuses the read or stays silent.

**Capability word.** A test Band 10 reports `0xf7efff3f`. Only bits `0x40` (MIUI SOS), `0x80` (course schedule), `0x100000` (unknown) and `0x8000000` (track navigation) are clear. The always-on display bit `0x10000` is set, yet the band refuses 2/65 ([spec-display-layout.md](spec-display-layout.md) §1), so the word over-reports.

## 1. Workout high heart-rate alert (Health.8 field 6)

The heart-rate settings are read with 8/10 and written with 8/11. They are one message, Health.8. Read it, patch only the field that changed, and write the whole message back.

Health.8 (OpenMemeBand's `HeartRateSettings`):

| Field | Type | Meaning |
|---|---|---|
| 1 | enum 0/1 | Disabled |
| 2 | uint32 | Interval |
| 3 | bool | Resting high alert on |
| 4 | uint32 | Resting high threshold |
| 5 | message | Advanced sleep monitoring |
| **6** | **`{1 bool on, 2 uint32 bpm}`** | **Workout high-HR alert** |
| 7 | bool | Unknown |
| 8 | `{1 bool on, 2 uint32 bpm}` | Low alert |
| 9, 10, 11 | enum | Sleep breathing quality, irregular rhythm, sleep respiratory rate |

- A band that has the workout alert sends field 6 in its 8/10 reply. When field 6 is missing, the band doesn't offer it.
- Thresholds: 160–200 bpm. When field 6 has no value, use 160.
- Writes patch only 6.1 and 6.2 and keep any other bytes inside field 6.

**On the Band 10:** the reply has no field 6, so the band doesn't offer this alert. OpenMemeBand removed the switch in 0.0.21-alpha2. The encoder stays.

## 2. Night mode (System.23, 2/10 and 2/11)

2/10 with no body reads System.23. 2/11 with System.23 writes it. Night mode lowers the screen brightness.

System.23:

| Field | Type | Meaning |
|---|---|---|
| 1 | enum {1, 2, 3} | 1 = off, 2 = sunset to sunrise, 3 = scheduled. Only 1–3 are valid |
| 2 | HourMinute `{1 hour, 2 minute}` | Start |
| 3 | HourMinute | End |

- Defaults when the band sends no times: 19:30–06:30 for sunset mode, 22:00–07:00 otherwise.
- How the band learns sunset times is not known. A client that sends no location should offer Off and Scheduled, and show "Sunset" only when the band is already set to it.
- Writes patch fields 1–3 into the band's own bytes.

**On the Band 10:** the band refuses 2/10. Night mode is not supported, and no text of its own menu names one ([spec-band-menu.md](spec-band-menu.md) §3). OpenMemeBand removed the card in 0.0.21-alpha2. `SettingKind.NIGHT_MODE(2, 10, 11, 4, 23)` and its encoder stay.

## 3. Wrist (left or right)

No command is known for the wrist side on these bands.

- The wearing-mode message System.35 has fields 1–9. Fields 1–3 are known: notification options, DND sync and wearing mode ("Worn as"). Fields 4–9 are unknown, and none of them is known to be the wrist side. Don't guess.
- No line of a Band 10's own menu has the wrist side either ([spec-band-menu.md](spec-band-menu.md) §3).

## 4. Restart, factory reset, unpair

**Erase and unpair (2/0, System.1 = 1).**

```
Command { 1: 2, 2: 0, 4: System { 1: 1 } }
```

- System.1 is a bare enum. 1 = "erase all" is the only known value.
- The band sends no answer. Send it, then remove the Android bond.
- Unpairing a band is a factory reset of it.
- Effect: the band erases everything, including its binding. The auth key the phone holds stops working. Re-pairing needs Mi Fitness, and then a new key for OpenMemeBand (see [pairing-and-auth.md](pairing-and-auth.md)). Not yet confirmed on hardware.

Health-Traxk: Control tab → Connection and data → last row "Erase and unpair band". It opens a sheet that spells out what is lost, and the button only works once the user types "ERASE". The app sends 2/0, waits 2 s, switches the background connection off and clears the saved key. It can't remove the Android bond (that is a hidden API), so it asks the user to forget the band in Android's Bluetooth settings.

**Restart: no command known.**
- No other value of System.1 is known. **Don't probe them**: an unknown "reset" value could erase the band.
- Command type 13, subtype 0 with `Command.15 = {1: mode}` switches a debug/factory-test service between modes (Normal / Debug / Factory). "Factory" looks like a manufacturing test mode. **Never send it.**

## 5. Heart-rate broadcast

- No phone command is known for it.
- Xiaomi's Band 10 product page and FAQ say the band can broadcast real-time heart rate over BLE to devices that support the standard heart-rate profile, and that it must be turned on manually on the band. By the program of firmware 3.2.7, the switch is in the band's Settings → Share HR → Turn on, and only that page writes it ([spec-band-menu.md](spec-band-menu.md)).

## 6. Vitality score alerts (Health.14, 8/35 and 8/36)

`{1 sevenDay bool, 2 dailyProgress bool}`. Field 1 alerts when the 7-day score reaches a milestone, field 2 when the day's points reach their maximum. Code: `VitalitySettings`. The numbers come from Gadgetbridge's protocol description. **Not yet confirmed on hardware.**

## 7. Goals on the band's screen (Health.38, 8/42 and 8/43)

`{1 repeated Goal current, 2 repeated Goal supported}`, with `Goal {1 id}`. Ids: 1 steps, 2 calories, 3 moving time, 4 standing time. The band's own program (firmware 3.2.7, static reading) names the four that way, always lists all of them as supported, stores whatever set it receives, and sends no answer to 8/43. So the app asks for the set again right after it wrote one (`BandSettingsSync`).

The app only swaps 3 and 4, and only when the band shows exactly one of them and lists both as supported. Order, other goals and the supported list go back byte for byte (`GoalsShown.choose`). The Mi Fitness 3.60.0i APK has the same messages, names id 3 "intensity" and always writes 3 in the third place, so writing 4 is known only from Gadgetbridge. The goal **values** are a separate command (8/0). **Not yet confirmed on hardware.**

## 8. Device state (2/78 read, 2/79 change)

- 2/78 reply, System.48: `{1 charging bool, 2 battery %, 3 worn bool, 4 asleep bool, 5 activity}`.
- 2/79 from the band, System.49: `{1 charging, 2 worn, 3 asleep, 4 warning (unknown), 5 activity}`, where 1 is yes and 2 is no. A missing or other value means "no change".

In firmware 3.2.7 (static reading), 2/78 is in the list of commands the band lets in, but no handler for it was found, so the band may never answer. And only one place of the program sends 2/79: the charger's, when it is connected or taken away, with field 1 alone. Neither sleep nor the band leaving the wrist is told that way.

- **Asleep, awake:** the app reads it from what the band asks about the phone (23/17 and 23/18, [spec-phone-use.md](spec-phone-use.md)).
- **Off the wrist:** the band tells nobody when it happens, so a rule about it can't act (`BandSupport.OFF_WRIST`). It does two things by itself: with "only when worn" on, it holds back the phone's notifications and calls (2/15, [spec-notifications-calls-find.md](spec-notifications-calls-find.md) §5.2), and after five minutes it takes its wearer for awake. It also writes down when it was put on and taken off, and gives that to the phone later ([spec-usage-record.md](spec-usage-record.md)).

Read-only. The app asks once after the settings reads and again when the Control tab opens, but only if the band has already answered on this connection (`BandStateFeed`). Changes of worn and asleep are kept on the phone for 90 days, in `wear_log.json` and `sleep_signal_log.json`, to compare with the recorded nights and the charger (`TriggerTrial`). When a wearer who slept is awake, by 2/79 or by 23/18, the app syncs 10 s later, so the night arrives with nobody opening the app (`HealthHub.onAsleep`). **Not yet confirmed on hardware.**

## 9. Smaller health settings

From a static read of the Mi Fitness 3.60.0i APK. Field numbers and types come from its code; the names marked *deduced* do not. **Not yet confirmed on hardware.**

| Setting | Message | Field | Offered when |
|---|---|---|---|
| Irregular rhythm | Health.8 (8/10, 8/11) | 10: 0 not offered, 1 on, 2 off | field 10 isn't 0. A Band 10 takes it and never tells it (§10) |
| SpO₂ frequency, in minutes (*deduced unit*) | Health.7 (8/8, 8/9) | 3: Mi Fitness offers 10 and 30 | field 3 isn't 0 |
| Stand-up pause | Health.9 (8/12, 8/13) | 4 on; 6 start, 7 end `{1 hour, 2 minute}` | the band sent both 6 and 7 |

- The pause ends the same day and lasts at least an hour. Mi Fitness refuses anything else; the app moves the other end (`StandingPause`).
- Health.7 field 1 says whether the band has SpO₂ mode 2 (all day). Without a frequency (field 3 = 0) Mi Fitness shows a plain switch, all day or never. The app offers what is left (`SpO2Settings.modes`).
- Health.9 field 5 is a "stretch" switch (0 hidden, 1 on, 2 off). What the band does with it isn't known, so the app doesn't offer it.
- Each write patches only its own fields in the bytes the band sent. Code: `IrregularRhythmSettings`, `SpO2Frequency`, `StandingPause`.

## 10. What a Band 10 does with the health settings

From a static read of the band's own program (firmware 3.2.7). From a real band come only the two answers in the first list and the limits of the high heart-rate alert.

**The answer to a write.** It has no `Command.100` status:

- Yes is an empty body, `10 {}` (`52 00`). No is an empty field 3 in it, `10 {3: ""}` (`52 02 1a 00`). `Incoming.Ack` tells the second as `NOT_TAKEN`.
- 8/9 (oxygen) and 8/11 (heart rate) say no to a value they can't use. 8/62 ([light and movement](spec-light-movement.md)), 8/69 and 8/76 say it only when they can't store what was sent. 8/13, 8/15, 8/22 and 8/36 always say yes.
- 2/30 (order of the apps) says yes with an empty list, `4 {10: {}}`, and no with field 3 in its place, `4 {3 {1: "", 2: ""}}`: another number of apps than it has, or one it doesn't know. Nothing of the new order is kept then.
- How the other commands say yes and no is in [spec-message-formats.md](spec-message-formats.md) §3.
- 8/0 (profile and goals), 2/6 (language) and 8/52 (records, §13) get no answer at all. The app says when each was sent and that the band doesn't confirm it, not that something went wrong (`FeatureHub.UNCONFIRMED`). A 2/6 with the language the band already has changes nothing.

**A no leaves the first half.** 8/9 and 8/11 go through the fields in order and stop at the first value they can't use. What came before it is already in memory: the next read tells it, though it isn't stored and the sensors don't go by it. So after a no the app sends what the band had once more (`BandSettingsSync.putBack`).

**Heart rate (8/11).**

- Field 1: 1 is off, and then the interval isn't looked at. With 0, field 2 has to be 0 (smart), 1, 10 or 30.
- Field 3 on needs a limit in field 4 of 100 to 150, in steps of 10. Field 8 `{1 on, 2 limit}` needs 40, 45 or 50. The limit of an alert that is off is neither checked nor stored.
- Fields 6, 7 and 9 aren't looked at. The answer to 8/10 has fields 1 to 5, 7, 8 and 11, and never 6, 9 or 10.
- **The high and low alerts ring only while the band measures, and with the interval on smart, 1 or 10 minutes.** With 30 minutes, or without measuring, none rings. Mi Fitness hides them in the same cases. The app says so and offers the change (`HeartRateSettings.alertsStopped`).

**Irregular rhythm (8/11, field 10).**

- 1 turns the check on and any other value turns it off. Without the field nothing changes. It comes after the other fields, so a write refused for one of them leaves the check as it was.
- The answer to 8/10 never has it. What the app knows is the last choice made on this phone, which it keeps apart from the bytes of the band and adds only when it writes (`BandSettingsSync.writeRhythm`). The choice goes again at the next connection while no answer came, and after the band was set up anew.
- On `miwear.watch.o66gl`, `o66gln`, `o66glt` and `o66glp`, the models sold outside China, the band doesn't show this setting and tells nothing on the wrist. It notes what it finds all the same ([spec-activity-daily.md](spec-activity-daily.md) §9), and the app tells it after a sync: on the phone, and on the wrist by an ordinary notification (7/0) when the phone's one has a sound (`IrregularRhythmNotice`).
- It checks only while worn and after about two minutes without moving. While it does, the heart rate is measured every minute, whatever interval was chosen.
- Its name comes from the program. **Not yet confirmed on hardware:** the app calls the setting "being tested" until the same band writes such an event after it was turned on (`FeatureHub.proveRhythmCheck`).

**Oxygen (8/9).**

- Field 2: 2 is all day, and any other value is off. "During sleep" (1) is kept as off. Fields 1 and 3 aren't looked at.
- Field 4 `{1 on, 2 limit}` needs both. On needs 80, 85 or 90; the limit of an alert that is off is neither checked nor stored.
- The answer to 8/8 has 1 in field 1, 0 or 2 in field 2, 0 in field 3, and 0 for the limit while the alert is off.
- **The low alert rings only while the person is awake.** It starts with the first value under the limit. Every minute after that needs an average under it, and one at or over it starts again. It rings after 10 minutes with at least 3 of these averages. The high stress alert is quiet during sleep too.

`BandMonitors` in the tests is a band with these rules.

## 11. The commands a Band 10 takes

From the same static read. Only a few of them were seen on a real band.

The program has a list of 278 commands that it lets in. Any other gets its own type and subtype back with `Command.100` status 1: the band has no such command. **What is let in isn't always answered.** 187 have a function that handles them, 88 have none, 2 go to the factory service, which wasn't read, and 1 is refused all the same. A command with no function is dropped without a word: waiting for its answer, or sending it again, changes nothing.

| Type | Handled | Let in and dropped |
|---|---|---|
| 2 | 0 to 6, 9, 14 to 15, 17 to 18, 21, 29 to 31, 39, 41, 44, 46 to 47, 51 to 53, 58 to 63, 67, 80, 83 to 85, 103 | 7 to 8, 16, 19 to 20, 22 to 28, 32 to 38, 40, 42 to 43, 45, 48 to 50, 54 to 57, 64, 78 |
| 4 | 0 to 2, 4, 6, 10 to 11 | 3 |
| 5 | 0 to 22 |  |
| 7 | 0 to 1, 5 to 7, 9 to 12, 14 to 15 | 3 to 4 |
| 8 | 0 to 5, 8 to 15, 20 to 22, 26, 29 to 30, 35 to 36, 38 to 43, 45 to 46, 48 to 49, 51 to 52, 61 to 64, 66 to 69, 71 to 78, 83 | 16 to 19, 27, 37, 44, 65 |
| 9 |  | 1 to 3, 5 to 6, 9 |
| 10 | 0 to 2, 4 to 10 |  |
| 11 | 4 | 0 to 3 |
| 12 | 1 | 0 |
| 13 | 0 to 1, 4, 6 to 7 | 2 to 3, 8, 10 to 11 |
| 14 | 0 |  |
| 16 |  | 2 |
| 17 | 0 to 6, 10 to 20 | 8 to 9 |
| 18 | 1, 3 to 11, 13 | 15 to 22 |
| 19 |  | 0 to 2 |
| 20 | 0 to 1, 3 to 4, 7 to 8 | 5, 11, 13, 15, 17 |
| 21 | 3 | 0 to 1, 4 to 7 |
| 23 | 1, 10, 12, 19, 22 | 3 to 4, 6, 8, 13, 16 |

Types 1 (login) and 22 (uploads) go to other services and aren't in the list. The two factory ones, 13/10 and 13/11, stand here with those dropped.

Of what this app can send, a Band 10 drops 2/7, 2/8, 2/24, 2/25, 2/40, 2/78, 17/8, 17/9, 21/0, 21/1 and 21/7, and refuses 2/10, 2/11, 2/65, 2/66, 2/108 and 2/113. The app keeps back what only another model has (`BandSupport.NEVER`). At each connection it still asks once for the night mode (2/10) and three times for the state (2/78).

`BandCommands` in the tests is this table, and the simulated Band 10 goes by it. A test of the app fails when the app sends that band anything else that it has nothing for (`SimulatedBand.ASKED_ANYWAY`).

## 12. The sleep diary question (Health.59, 8/63 and 8/69)

From the same static read. **Not yet confirmed on hardware.**

The band can ask by itself, every day, whether its wearer wants to fill in the sleep diary. It needs no phone for that. 8/63 reads the setting and 8/69 writes it, both with Health.59:

| Field | Type | Meaning |
|---|---|---|
| 1 | bool, required | Whether it asks |
| 2 | repeated `{1 hour, 2 minute}`, both required | When, by the band's clock |

The answer to 8/63 has both fields, and tells the hours also while the question is off.

**Writing.**

- The answer to 8/69 has no status. An empty body, `10 {}`, is a yes. The same body with an empty field 3, `10 {3: ""}`, says that the band couldn't store it ([spec-message-formats.md](spec-message-formats.md) §3).
- The hours are taken only together with "on". Sent with "off" they are ignored, and the band keeps the ones it had.
- It has room for 12. It notes how many came before it looks at that number, so with more than 12 it would go on to tell hours that it never got. **Never send more.**
- "On" without an hour is no use either: the part that rings can't take a count of 0, and goes on with the hours from before. **Never send it.**

`SleepDiaryReminder.applyTo` keeps to these.

**What it does with them.**

- Every minute it compares the time with the hours, on every day of the week.
- The question has three buttons. Record only opens a page that says to fill it in on the phone. Later asks once more in ten minutes, and an hour that falls in these ten minutes is skipped. Dismiss closes it.
- While the wearer sleeps, it shows without vibrating.
- The phone is told neither that it asked nor what was tapped.

Which hours the official app proposes isn't known, nor what a band has before anyone sets it.

**In the app:** `DiaryReminderPage`, and `FeaturesViewModel.askForDiary` for the switch. Turned on for the first time, on a band with no hour, it asks half an hour after the user mostly gets up, by the nights of the last two weeks (`HealthStore.usualWakingUp`), or at 08:00 with fewer than three of them. The last hour can't be taken away there, for the switch is what stops the question.

`BandSleepQuestion` in the tests is a band with these rules.

## 13. The records of the workouts (Health.44, 8/52)

From the same static read. **Not yet confirmed on hardware.**

In the middle of a workout the band says "New record!" to someone who passes the longest distance or time they had in that sport. It goes by numbers that it keeps itself, and by itself it knows only the workouts that it recorded. 8/52 tells it of the others, with Health.44:

| Field | Type | Meaning |
|---|---|---|
| 1 | repeated message | One for each sport |
| 1.1 | uint, 2 bytes, required | The sport |
| 1.2 | uint32, required | Longest time, in seconds |
| 1.3 | uint32 | Longest distance, in metres |

**What it does with them.**

- Of each number it keeps the larger of what it has and what came. **Nothing that the phone sends makes one smaller**, so a wrong one stays. Whether erasing the band (2/0) takes them away wasn't read.
- It answers nothing, and no command reads them back. It shows them nowhere, either.
- After a workout of its own it raises them the same way.

**When it tells of a new record.**

- Only in an outdoor run (1), an outdoor walk (2), on a treadmill (3) and on an outdoor ride (6). It keeps the numbers of other sports too, and tells nothing of them.
- With more than 100 m, or more than 120 s, above the number that it had as the workout began. Once in a workout for the distance, and once for the time.
- Of a number that is 0, as in a new band, it tells nothing.

Mi Fitness sends the numbers of the sports 1, 2, 3, 6 and 7 at each connection, with 0 for what it doesn't know, to the models that its server lists with `best_spport_data` (spelled so). Whether a Band 10 is one of them isn't known.

**In the app:** `WristRecordsPage`, off until it is turned on. `List<Workout>.wristRecords` says which records go, and `RecordsBandWriter` sends them, all in one message.

- They are the records of the page Recordes ([metricas-novas.md](../metricas-novas.md)) in the four sports, of every workout in the app, without the ones that the user leaves out.
- A record goes a day after its workout ended. That is the time there is to leave out a workout that was measured wrongly. Until then the record before it goes.
- They go at each connection, once the option is turned on, after a sync that brought something, and when a workout is left out or counted again. The same list doesn't go twice over one connection.
- What reads the same on the screen is no new record there, so the number that goes can be less than 100 m or 1 min below the longest. The band adds more than that before it speaks, so what it tells is always true.

`BandFromPhone` in the tests keeps them as the band does.
