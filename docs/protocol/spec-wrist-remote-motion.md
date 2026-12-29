# The remote control and the raw motion of a workout (8/53, 8/83, 8/84)

Status: **not yet confirmed on our hardware**, and **not used by the app** (§5). What a Band 10 does was read in its program (firmware 3.2.7). What the owners of other Band 10s saw is marked, with its source.

Notation: `T/S` means `Command.type = T`, `Command.subtype = S`; `Health.N` is field N of `Command.10`. Names are ours.

## 1. Summary

Two sports of the band, meant for games on another screen, turn it into something else while their workout goes on:

| Sport | Name in the app | Raw motion (8/53) | Remote control (8/83, 8/84) |
|---|---|---|---|
| 810 | Motion-sensing game | yes | no |
| 812 | Just Dance | yes | yes |

Neither works without the workout. It is begun as any other, on the wrist or by the phone's order 8/26 ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §7.5).

## 2. The remote control

It is the third page of the running workout of sport 812, one swipe away, with four arrows, OK and Back.

| Command | Direction | Body |
|---|---|---|
| 8/84 | band → phone | `Health.67 {1: uint32 key}` |
| 8/83 | phone → band | `Health.66 {1: uint32 role, 2: uint32 buttons, 3: uint32 vibration}`, each one optional |

- **Keys**: 1 up, 2 down, 3 left, 4 right, 5 OK, 6 Back.
- **One message for each touch, when the finger leaves.** Nothing tells that a finger came down, or that it stays.
- **Buttons**: 1 released, 2 locked. They begin released, so nothing has to be sent.
- **Vibration**: 1 to 5. The band vibrates at every touch by itself, whether the phone heard it or not.
- **Without the phone** the page says so, and ends.

The page has no words but its own: it can't say what a key does, nor whether it did it.

## 3. The raw motion

8/53, band → phone, in both sports, from the start or the resume of the workout to its pause or its end:

```
Health.15 {
  5: repeated {1: uint32 time, 2: float x, 3: float y, 4: float z}   accelerometer
  6: repeated {1: uint32 time, 2: float x, 3: float y, 4: float z}   gyroscope
}
```

Ten readings of each go in one message. The program reads both sensors 100 times a second, so about 10 messages and 5 kB a second (worked out, not measured).

## 4. What was seen on other people's Band 10

All of it with sport 810, by the developers of Gadgetbridge and those who tried their changes:

- The accelerometer does come, at about 100 Hz. The band vibrates once at the start, and the workout doesn't enter its history ([PR 6089](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6089)).
- **It adds calories that nobody burned**: 5.07 kcal a minute whatever the pulse ([PR 6921](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6921)), and they enter the total of the day ([issue 6766](https://codeberg.org/Freeyourgadget/Gadgetbridge/issues/6766)).
- The battery falls 2.7 % an hour, against 1.5 % without it ([PR 6621](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6621)).
- The messages may stop with the link still up. A workout that isn't closed with care keeps the band from starting another until it is turned off and on ([PR 6985](https://codeberg.org/Freeyourgadget/Gadgetbridge/pulls/6985)).

## 5. Why Health-Traxk doesn't use them

- **A false workout spoils what the app is for.** To press a key, the wearer would get calories, a heart sensor always on, and a day that says that they exercised.
- **The keys have no names**, and a key that did nothing looks as one that did.
- **It ends with the link**, in the middle of a film.

A quick app of our own has none of these: see [controle-da-tv.md](../controle-da-tv.md) for the TV remote made with one, and [contagem-de-repeticoes.md](../contagem-de-repeticoes.md) for what Traxk does with the motion.

## 6. Motion without a workout

A quick app reads the accelerometer by itself (`system.sensor`, named in its manifest), with no workout and no phone:

- `sensor.subscribeAccelerometer({interval, callback, fail})` gives `{x, y, z}`; `interval` is `game` (about 20 ms), `ui` (60 ms) or `normal` (200 ms). [Xiaomi's documentation](https://iot.mi.com/vela/quickapp/zh/features/system/sensor.html) lists the Band 10 among those that have it, and the function is in the program of 3.2.7.
- It was seen working on a Band 10, with the screen kept on ([MiBand-DevBox](https://github.com/Sucharek233/MiBand-DevBox/blob/master/docs/qjs/sensors.md)).
- **There is one place for who listens**, for all the apps and pages. In the Band 10's emulator, a request made while it is taken does nothing and calls no `fail`; giving it up takes a moment, and takes with it a request made right after; and a page that is covered goes on getting its readings ([MiBandBox](https://github.com/lkjhg10576/MiBandBox)). So whoever asks has to see that the readings come, and ask again when they don't. Nobody has told whether the real band does the same.
- Compass, light and steps have a name in the program too, and no sensor behind it.

## 7. Open questions

1. Does sport 812 add the same calories as 810? Only 810 was measured.
2. What rate does `game` really give, and how much battery does it take?
