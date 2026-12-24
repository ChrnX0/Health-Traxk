# Phone in use at bedtime (23/17–23/22)

Someone reading in bed holds the wrist as still as in sleep. So, before it calls it sleep, the band asks the phone whether it is in use.

The behaviour below was read in the band's own program (firmware 3.2.7), and the messages there and in the official app (Mi Fitness 3.60.0i). **Nothing here has been seen on a Band 10 yet.** Names are ours.

| Command | Direction | Payload | What it says |
|---|---|---|---|
| 23/17 | B→P | Command.25 `{16: state}`, all zeros | tell me how the screen is, now and whenever it changes |
| 23/18 | B→P | Command.25 `{16: state}`, all zeros | no more: the wearer is awake |
| 23/19 | P→B | Command.25 `{16: state}` | how the screen is |
| 23/20 | B→P | Command.25 `{17: trace}`, all zeros | follow how the phone moves |
| 23/21 | B→P | Command.25 `{17: trace}`, all zeros | enough, tell me how it moved |
| 23/22 | P→B | Command.25 `{17: trace}` | how it moved |

```
state  {1: bool held in a hand, 2: uint32 screen, 3: uint32 kind of app on the screen}
trace  {1: uint32 last angle, 2: uint32 how often it changed, 3: uint32 its spread, 4: uint32 its mean, 5: uint32 light}
```

- Screen: 0 off, 1 on with the lock closed, 2 unlocked.
- **Every field is required.** With one left out the band can't read the message, and says nothing about it. So zeros are written too.
- The band never replies to 23/19 or 23/22.
- It keeps trace.2 as a signed 16-bit number: more than 32,767 would count as less than zero.

## When the band asks

- 23/17 comes two minutes after the band stopped seeing its wearer as awake, at any time of the day. It then wants to hear of the screen until it sees them awake again (23/18): that can be the whole night.
- Until it is told otherwise it takes the screen for off. So the state goes out right after 23/17, and not only at the next change.
- 23/20 comes only while the screen is unlocked: at once, and again 60 s after the last one. 23/21 follows 60 s after 23/20, also if the screen went off in between. When the wearer is seen awake in the middle of it, 23/21 comes at once, and then 23/18.
- With the screen unlocked for 20 minutes and the phone never moved, it asks for the movement no more.
- When the link drops, the band forgets all that it was told. Once it is back, it asks again with 23/17, if it still doesn't see its wearer awake.

## What it does with the answers

The phone counts as **in use** when one of these is true:

1. The screen is unlocked and trace.2 is above zero. Once is enough, and the other four numbers of the trace only go to the band's own log.
2. The screen is unlocked and state.1 says that the phone is held in a hand.
3. The screen stays unlocked and state.3 changes, from a value other than zero.
4. The screen is off again, and a trace above zero comes 65 s or less after the unlock: a phone used for less than a minute.

A phone in use makes the band hold its wearer to be awake: if it was about to call it sleep it doesn't, and if it had already done so it ends that stretch of sleep, as it does when someone gets up. It says 23/18, forgets the answers, and begins again: the next 23/17 comes when the wrist has looked asleep for two minutes. When it calls it sleep at last, the start isn't put before the last use of the phone.

So a phone that lies still with its screen on doesn't hold the night back, and one that was put down does so only once more.

A 23/19 that arrives after 23/18 is ignored.

## What the official app does

It answers only on Xiaomi's phones and on some brands from a list on its server. Out of Xiaomi's own system it always says "not in a hand" and app 0. For the trace it counts every change in whole degrees of Android's `OrientationEventListener`, and reads the light sensor.

## What Health-Traxk does

- `PhoneUse` (`:protocol`) has the messages, and `PhoneUseAnswers` (`:app`) answers. The switch **Phone at bedtime** (Controle, and the page about sleep tracking) is **on by default**, with the "on trial" seal until a band sends 23/20: it does so only after it understood that the screen is unlocked.
- The phone's screen is watched only between 23/17 and 23/18, and its movement only between 23/20 and 23/21, or for 5 minutes if 23/21 never comes. Nothing of it is stored. The app says only whether the screen is unlocked and how often the phone moved: held and kind of app go as zero.
- A move is counted from the accelerometer, each time gravity's pull differs by 0.34 m/s² from where it was at the last one. That is a tilt of 2 degrees, the threshold of Android's own idle mode. The official app's way has two weak spots: a phone at rest between two whole degrees seems to move, and one held level above the face has no angle at all.
- Turned off while the band listens, the app says "screen off" first, so that the band asks for no more movement.
- The diagnostic report says how often the band asked: `Phone use at bedtime`.

## Open questions

1. Does a real Band 10 send 23/17 to a phone that isn't Xiaomi's?
2. Does the start of sleep move later on a night with reading in bed? And does a phone used in the middle of the night show up there as time awake?
3. Can a phone on the mattress, unlocked, be moved enough by a sleeper to count as in use?
