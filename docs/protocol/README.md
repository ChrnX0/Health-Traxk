# Band protocol and file formats

How OpenMemeBand talks to the Xiaomi Smart Band 10, and the file formats it reads and writes. These are notes by the people who build the app, kept so the code can point at them.

**Verification.** Each document says what is **confirmed on a Band 10** (seen on a real band) and what is **not yet confirmed on hardware**. Treat the second kind as a best guess and log what the band actually does.

**Notation used throughout.**
- `T/S` is a protobuf command: `Command.type = T`, `Command.subtype = S` (for example `2/46`).
- `System.N`, `Health.N` and so on are field N of the service body inside `Command`.
- P→B is phone to band, B→P is band to phone.
- Everything is little-endian unless stated otherwise.

## Connection and login

- [transport.md](transport.md): Bluetooth SPP connection, frame layout, session setup, login and encryption, battery, device info and clock.
- [spec-message-formats.md](spec-message-formats.md): what makes a Band 10 drop a whole message without a word, and how it says yes and no to each command. Read in the band's program; what was also seen on hardware is marked.
- [pairing-and-auth.md](pairing-and-auth.md): binding vs per-connection auth, key derivation, the local bind exchange, and where the auth key appears in the Mi Fitness log export.

## Phone features

- [spec-notifications-calls-find.md](spec-notifications-calls-find.md): notifications, app icons, dismissal sync, calls and quick replies, find band, find phone, phone silent mode and DND.
- [spec-weather-music-schedule.md](spec-weather-music-schedule.md): weather, music control, alarms, the holiday calendar request, and the system and monitoring settings.
- [weather-providers.md](weather-providers.md): what the band needs from a weather provider, and which providers OpenMemeBand uses.
- [spec-calendar-contacts.md](spec-calendar-contacts.md): calendar events, whose number calls, and favourite contacts, which a Band 10 has no use for.
- [spec-camera-remote.md](spec-camera-remote.md): the button of the band's Camera app, a Bluetooth HID remote that presses the phone's volume key. A Band 10 has it with no setting, and needs the phone to take it. Read in the band's program and in the source of Android 17, unconfirmed on hardware. Also the setting that another band may have for it (2/7, 2/8).
- [spec-android-tv-remote.md](spec-android-tv-remote.md): how the phone pairs with a TV that has Google TV or Android TV and sends it keys, for the band app TV. From a program that commands real TVs, unconfirmed on a real TV with this app.
- [spec-wrist-remote-motion.md](spec-wrist-remote-motion.md): the remote control and the raw motion inside two of the band's sports (8/53, 8/83, 8/84), why the app leaves them alone, and the accelerometer that a quick app reads without a workout. Read in the band's program, unconfirmed on our hardware.
- [spec-phone-use.md](spec-phone-use.md): whether the phone is in use at bedtime (23/17–23/22), read in the band's program and in the official app, unconfirmed on hardware.
- [spec-widgets.md](spec-widgets.md): the widgets beside the watch face (2/83–2/85), read in the band's program and in the official app, unconfirmed on hardware.
- [spec-screenshots.md](spec-screenshots.md): screenshots taken on the band (2/108), from the official app. The Band 10 has none.
- [spec-vibration.md](spec-vibration.md): vibration patterns (2/46–2/61). The band picks a vibration per event category, not per app or contact.

## Health and activity data

- [spec-activity-sync.md](spec-activity-sync.md): how activity and health files are listed and fetched.
- [spec-activity-daily.md](spec-activity-daily.md): daily activity files: details, summary and manual samples.
- [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md): sleep and workout files, and phone-assisted GPS.
- [spec-night-recording.md](spec-night-recording.md): the recording of a whole night's pulse and movement for apnea (8/71–8/78, channel 9), and the tables the app exports it as. Read in the band's program, unconfirmed on hardware.
- [spec-light-movement.md](spec-light-movement.md): the light and the movement of every minute, which the band measures only while a setting of its own is on (8/61, 8/62). Read in the band's program; on hardware only the zeros of a band that has it off.
- [sleep-score.md](sleep-score.md): sleep score on the Band 10.
- [sport-types-and-hr-zones.md](sport-types-and-hr-zones.md): sport codes and names, GPS sports and heart-rate zones.
- [spec-hrv-vo2-load.md](spec-hrv-vo2-load.md): HRV, breathing during sleep, VO₂ max, training load, recovery time and related metrics.

## Faces, apps and display

- [spec-watchfaces-apps.md](spec-watchfaces-apps.md): watch faces (type 4) and quick apps (type 20).
- [spec-face-rpk-formats.md](spec-face-rpk-formats.md): the Band 10 face file (`.face` / `.bin`) and quick-app (`.rpk`) formats.
- [face-previews.md](face-previews.md): watch face previews without a network.
- [spec-display-layout.md](spec-display-layout.md): always-on display, app layout, app list, workout list (fixed on a Band 10) and the button shortcut.

## Other band settings

- [spec-band-menu.md](spec-band-menu.md): the band's own Settings menu, line by line, and which of its settings no command changes. Read in the band's program, unconfirmed on hardware.
- [spec-band-settings-extra.md](spec-band-settings-extra.md): wrist, workout heart-rate alert, night mode, erase/unpair and heart-rate broadcast; what a Band 10 takes, turns down and tells of the heart-rate and oxygen settings; the question about the sleep diary (8/63, 8/69); the records of the workouts (8/52).
- [spec-usage-record.md](spec-usage-record.md): what the band writes down of its own use (2/80): screen, wrist, charges. Read in the band's program and in the official app, unconfirmed on hardware.
- [spec-sos-todo-cycle.md](spec-sos-todo-cycle.md): emergency SOS contacts, to-dos and cycle tracking.
- [spec-worldclock-reminders.md](spec-worldclock-reminders.md): world clocks, reminders and the 17/21 request.

## Other devices

- [spec-airsense-bluetooth.md](spec-airsense-bluetooth.md): how the phone pairs with a ResMed AirSense 11 and reads the nights that the CPAP keeps in its own memory. From four open projects, one of them with real pages, unconfirmed on a real machine with this app.

## Your own data

- [spec-mi-fitness-export.md](spec-mi-fitness-export.md): the format of the personal-data export you can request for your own Mi Fitness account, for import into OpenMemeBand.
