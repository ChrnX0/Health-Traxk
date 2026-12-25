# How a Band 10 reads a message, and how it says yes and no

Every command between the phone and the band is one protobuf `Command`. The band has a fixed format for each kind of message. What doesn't fit its format, it drops **whole and in silence**. This document says what fits, and in which form each answer comes.

All of it was read in the band's own program (firmware 3.2.7). What was also seen on a real band is marked *(seen)*. The formats themselves are in [`band-formats-3.2.7.txt`](../../app/src/test/resources/band-formats-3.2.7.txt), one line for each of the 560 kinds of message. The factory's own (type 13) are left out: they are never sent.

## 1. What makes the band drop a message

The band decodes a command once, from its first byte to its last, before anything looks at its type. If a single field anywhere in it doesn't fit, the band writes one line in its own log and forgets the message. The phone gets no answer and no error, exactly as with a message that was lost on the way.

It drops a message when:

- a field that the format always has is missing. Protobuf writers that leave out a zero do this;
- a whole number is larger than its room: over 255 in one byte, or over 65,535 in two;
- a number that may be negative is out of the range of its one or two bytes;
- a text or some bytes are longer than their room, where they have one. Most have none;
- some bytes of an exact length have another length. None at all is fine;
- a list with a limited room has more items than fit;
- the message ends in the middle of a field.

It doesn't mind:

- a field that it doesn't know. It skips it, and what the field says is lost without a word;
- the order of the fields;
- any number in a yes or no: whatever isn't 0 is a yes.

It never looks at the *kind* of a value: a text where a number should be is read as if it were one. What comes out is noise, so the tests count it as a dropped message.

**One body, or a status.** Fields 3 to 25 (the body of each service) and field 100 (the status) are alternatives. A message has one of them, never two. So no Band 10 answers with a status *and* a body.

## 2. What that did to the app

| Sent | What the band did |
|---|---|
| 18/1 (what is playing) with a position or a length over 65,535 s | kept the old song on its screen: both have two bytes. A book of 18 hours and 12 minutes is that long |
| 18/1 of a radio, with no position or length | kept the ones of the song before: a field left out stays as it was |
| 8/0 (the profile) with a goal of more than 65,535 steps, which the app let through | took nothing of it: no height, no weight and none of the goals |
| 7/12 (quick replies) that it couldn't store | said so with a code of its own (§3), which the app took for a yes |
| 8/15 (stress) or 17/9 (sleep mode) on top of an answer that hadn't told the second part | would drop it: a number that always goes with that part was missing. A Band 10 always tells the part of 8/15 and doesn't have 17/9, so only another model could meet this |

All of it is mended. [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §2 has the rest about music.

## 3. How each answer comes

A yes and a no have the type and subtype of what was asked. `4 {}` is an empty field 4, and `100: 0` a status of 0.

**A status.** Only these have one:

| Command | Yes | No |
|---|---|---|
| 2/18 find the band *(seen)* · 10/6, 10/7, 10/8, 10/10 weather *(seen)* | `100: 0` | never |
| 2/21 lock · 2/84 widgets · 17/6 days off | `100: 0` | `100: 3` |

Any command that the band's program doesn't have at all gets `100: 1` *(seen: 2/10, 2/65)*. A command that it lets in, but whose service does nothing with it, gets no answer. There are 90 of them, 2/24, 2/40, 2/78, 17/8 and 21/0 among them (`BandCommands` in the tests has them all).

**The body, empty.** A yes with nothing in it:

| Command | Yes | No |
|---|---|---|
| 2/15 alerts, how it is worn | `4 {}` | `100: 3`, and only to how it is worn, while an app or a workout is open |
| 2/30 order of the apps | `4 {10: {}}`, an empty list | `4 {3 {1: "", 2: ""}}`, a device with no name |
| 7/7 a notification lights the screen | `9 {}` | never |
| 8/9 oxygen *(seen)* · 8/11 heart rate *(seen, also the no)* | `10 {}` | `10 {3: ""}` to a value that it can't use |
| 8/62 light and movement · 8/69 sleep diary · 8/76 night recording | `10 {}` | `10 {3: ""}` when it can't store it |
| 8/13, 8/15, 8/22, 8/36 other health settings | `10 {}` | never |
| 17/4 delete alarms · 17/5 an alarm on or off | `19 {}` | `19 {3: …}`, an alarm of zeros: it has none with that id |

**A code of its own.**

| Command | Answer | Codes |
|---|---|---|
| 2/47, 2/58, 2/60, 2/61 vibrations | `4 {43 {1: code}}` | 0 done, 1 over 50 of them (2/58), 2 failed |
| 4/1, 4/2 use or delete a face | `6 {4: yes or no}` | |
| 4/4 about to install a face · 4/11 edit one | `6 {5: code}` · `6 {13 {1: id, 2: code}}` | [spec-watchfaces-apps.md](spec-watchfaces-apps.md) |
| 7/12 quick replies *(seen with 0)* | `9 {11: code}` | 0 done, 1 some of them weren't stored, 2 none was |
| 8/26 an order about a workout | `10 {21 {1: code, 3: what goes on now, 5: 2}}` | [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §7 |
| 17/11, 17/13 cities of the world clock | `19 {13: code}` | 0 done, 1 none known, 2 full |
| 17/18 delete tasks | `19 {8: code}` | 0 done, 3 some weren't there |

**The new id.**

| Command | Yes | No |
|---|---|---|
| 17/1 a new alarm · 17/2 an alarm changed | `19 {4: id}` | `19 {4: 3}`, which can't be told from alarm 3 |
| 17/15 a new task | `19 {4: id}` | |
| 17/17 a task changed | `19 {4: id}` | `19 {8: 1}` |

**Nothing.** The band does what it is asked, or doesn't, and never says which:

- 2/6 language, 8/0 profile and goals, 8/43 goals on its screen, 12/1 calendar;
- 2/59 and 2/103 play and stop a vibration *(seen: 2/59)*;
- 8/3, 8/5, 8/73, 8/75 and 2/80, answered by files or by nothing;
- 8/45 and 8/46 live counters, 8/48 a place, 8/49 the numbers of a workout, 8/52 longest workouts;
- 10/0, 10/1, 10/2, 10/4 weather;
- 17/20 a task ticked;
- 20/3 delete an app, 20/7 and 20/8 to an app, 21/3 whose number calls, 23/19 and 23/22 the phone at bedtime.

So the only proof of a change is what the band tells when it is asked again. Where it can't be asked, the app says when it was sent and that the band doesn't confirm it.

## 4. How the tests go by this

- `BandFormats.read` reads a message as the band does. It tells why the band would drop it (`wrong`) and what would be lost of it (`skipped`).
- A `SimulatedBand` that says it is a Band 10 drops what `BandFormats` finds wrong. `unreadable` then has it, and `RealApp.close` fails the test, as it does for a command sent in vain.
- `EverythingTheAppSaysTest` makes every message that the app knows how to make, with the least and the most that it lets through, and reads each one like that. It fails for a new kind of message until the new one is there too.
- `BandSays` has the tables of §3. An answer of the simulated band in any other form lands in `impossible` and fails the test too, for it would hide that the app doesn't understand the real one. A test that needs an answer that no Band 10 gives says that its band is `ANOTHER`.
- `EverythingTheBandSaysTest` gives the app all of `BandSays`, and a yes and a no to every command that has both. The app has to read each one, and never take a no for a yes. The list read again tells how it went where the no can't be told apart: an alarm that is new or changed, and one to delete that was already gone.

## 5. Not known

- Whether a real band behaves so for the messages that nobody has seen fail. Those of §2 come from its program, and from no complaint of a band.
- What other models and firmware do. The formats of a later firmware may have more fields and more room.
