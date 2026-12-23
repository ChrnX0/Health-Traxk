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
| Heart-rate broadcast | No command known; a switch on the band | — |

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

**On the Band 10:** the band refuses 2/10. Night mode is not supported. OpenMemeBand removed the card in 0.0.21-alpha2. `SettingKind.NIGHT_MODE(2, 10, 11, 4, 23)` and its encoder stay.

## 3. Wrist (left or right)

No command is known for the wrist side on these bands.

- The wearing-mode message System.35 has fields 1–9. Fields 1–3 are known: notification options, DND sync and wearing mode ("Worn as"). Fields 4–9 are unknown, and none of them is known to be the wrist side. Don't guess.
- The Band 10's wrist is set on the band, if it has the option at all.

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
- Xiaomi's Band 10 product page and FAQ say the band can broadcast real-time heart rate over BLE to devices that support the standard heart-rate profile, and that it must be turned on manually on the band. Where the switch sits in the band's menus isn't documented there.

## 6. Vitality score alerts (Health.14, 8/35 and 8/36)

`{1 sevenDay bool, 2 dailyProgress bool}`. Field 1 alerts when the 7-day score reaches a milestone, field 2 when the day's points reach their maximum. Code: `VitalitySettings`. The numbers come from Gadgetbridge's protocol description. **Not yet confirmed on hardware.**

## 7. Goals on the band's screen (Health.38, 8/42 and 8/43)

`{1 repeated Goal current, 2 repeated Goal supported}`, with `Goal {1 id}`. Ids: 1 steps, 2 calories, 3 moving time, 4 standing time. The band's own program (firmware 3.2.7, static reading) names the four that way, always lists all of them as supported, and stores whatever set it receives.

The app only swaps 3 and 4, and only when the band shows exactly one of them and lists both as supported. Order, other goals and the supported list go back byte for byte (`GoalsShown.choose`). The Mi Fitness 3.60.0i APK has the same messages, names id 3 "intensity" and always writes 3 in the third place, so writing 4 is known only from Gadgetbridge. The goal **values** are a separate command (8/0). **Not yet confirmed on hardware.**

## 8. Device state (2/78 read, 2/79 change)

- 2/78 reply, System.48: `{1 charging bool, 2 battery %, 3 worn bool, 4 asleep bool, 5 activity}`.
- 2/79 from the band, System.49: `{1 charging, 2 worn, 3 asleep, 4 warning (unknown), 5 activity}`, where 1 is yes and 2 is no. A missing or other value means "no change".

In firmware 3.2.7 (static reading), 2/78 is in the list of commands the band lets in, but no handler for it was found, so the band may never answer.

Read-only. The app asks once after the settings reads and again when the Control tab opens, but only if the band has already answered on this connection (`BandStateFeed`). Changes of worn and asleep are kept on the phone for 90 days, in `wear_log.json` and `sleep_signal_log.json`, to compare with the recorded nights and the charger (`TriggerTrial`). **Not yet confirmed on hardware.**

## 9. Smaller health settings

From a static read of the Mi Fitness 3.60.0i APK. Field numbers and types come from its code; the names marked *deduced* do not. **Not yet confirmed on hardware.**

| Setting | Message | Field | Offered when |
|---|---|---|---|
| Irregular rhythm (*deduced name*) | Health.8 (8/10, 8/11) | 10: 0 not offered, 1 on, 2 off | field 10 isn't 0 |
| SpO₂ frequency, in minutes (*deduced unit*) | Health.7 (8/8, 8/9) | 3: Mi Fitness offers 10 and 30 | field 3 isn't 0 |
| Stand-up pause | Health.9 (8/12, 8/13) | 4 on; 6 start, 7 end `{1 hour, 2 minute}` | the band sent both 6 and 7 |

- The pause ends the same day and lasts at least an hour. Mi Fitness refuses anything else; the app moves the other end (`StandingPause`).
- Health.7 field 1 says whether the band has SpO₂ mode 2. The app doesn't act on it.
- Health.9 field 5 is a "stretch" switch (0 hidden, 1 on, 2 off). What the band does with it isn't known, so the app doesn't offer it.
- Each write patches only its own fields in the bytes the band sent. Code: `IrregularRhythmSettings`, `SpO2Frequency`, `StandingPause`.
