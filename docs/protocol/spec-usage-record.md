# The band's record of its own use (2/80)

The band writes down when its screen came on and why, when it was put on and taken off, its charges and when it was turned off. It does so from the moment it starts, also with no phone near, and gives the notes to the phone as text files.

All of this was read in the band's own program (firmware 3.2.7) and in the official app (Mi Fitness 3.60.0i). **Nothing here has been seen on a Band 10 yet.** Names are ours.

## Asking for it

| Step | Direction | What |
|---|---|---|
| 1 | phone → band | 2/80, System.50 `{1: uint32 kind}`: 2 is this record, and any other number the band's log |
| 2 | band → phone | the first finished file, in segments on the bulk channel (2), then the next, until there are none |

- There is no command answer. A band with no finished file says nothing at all.
- The band **deletes each file as soon as the phone has all of it**. If the link falls halfway, the same file comes again from its first segment the next time it is asked.
- Mi Fitness asks after each sync. It does so only when bit 8 (`0x100`) of the capability word is set, as it is on the Band 10 this project tests with, and it sends nothing back once it has the files.

### One request late

The band collects its notes in 4 KB of memory before it writes them to a file. What a request does with those depends on the file it is writing:

| In memory | A file begun | What the request does first |
|---|---|---|
| nothing | either | nothing: the file goes on |
| some notes | yes | adds them to it and finishes it |
| some notes | no | begins one with them, and **doesn't** finish it |

So right after everything was handed over, the next request only begins a file, and the one after that gets it.

## The files

- Each has up to 128 KB, and the band keeps up to 20 finished ones. The oldest goes only when a new one is begun with 20 there. That is weeks of use, and the first request ever made may bring all of it.
- They are called after the local time at which they were begun: `/data/usage_stats/23034_eventdata_<YYYY-MM-DD_HH-MM-SS>`, with `_tmp` at the end of the one being written.

Each segment is `00 83 | total u16 | number u16 | part`, little-endian, numbered from 1 and in order. The segments together are `path length u8 | path | 5 unknown bytes | text | CRC-32`, as for a screenshot ([spec-screenshots.md](spec-screenshots.md)). The CRC covers everything before it. The `83` is *deduced* from the screenshot's `85`, since the kinds of file are numbered 3 and 5.

The text comes in blocks of 4 KB. Each begins with two lines that aren't notes, `system_version:<text>` and `23034_event_data_<YYYY-MM-DD_HH-MM-SS>`. Every line ends in a line break, and none is cut between two blocks.

## The lines

Times are Unix seconds.

| Type | Line | What |
|---|---|---|
| 1 | `1,<code>,<time>,<seconds>` | the screen, and the wrist |
| 2 | `2,<package>,<start>,<seconds>,<how it was opened>` | an app or page of the band |
| 3 | `3,<code>,<time>,<seconds>,<six numbers>` | something that happened |
| 4 | `4,<type>,<text>` | the program knows how to write it, and never does |
| 5 | as type 3 | the same |

### Type 1

The time is when the light came on, and the line is written when it goes out.

| Code | The screen came on because of |
|---|---|
| 1 · 2, 3, 4 · 29 | a double tap · the button and other keys · a finger that slides up |
| 5 | a raised wrist |
| 6, 23 | a workout |
| 7 | a notification from the phone |
| 8 · 20 | its own health alerts · time to move, and goals reached |
| 9 · 10 · 12 · 27 | an alarm · the calendar · a timer that ended · a to-do |
| 11 | a call |
| 13 · 14 · 16 · 21 · 25 · 26 · 28 | a change of watch face · find band · the system · NFC · brightness · an app that keeps it lit · an update |
| 15 · 19 | the charger, and a full battery · a low battery |
| 24 | not known |

Three codes are no such reason:

- **17** put on and **18** taken off: the moment, with 0 seconds. Only a change is noted.
- **22**: how long the always-on screen was showing.

Lines overlap. A call opens a page over a screen that is already lit, and the charger can be noted twice for the same moment. So the time lit is the union of the lines, not their sum.

### Type 3

69 places of the program write one: pages that are opened, measurements made by hand, NFC, calls, charges, power. The app reads two of the codes.

- **3, a charge:** the time it began and the seconds until it was unplugged or got to 100%. Then the level at the start, 1 if it was unplugged earlier or 2 if it got to 100%, the level at the end, how many charges there were since it was turned on, the hours since the last one ended, and 0. When a full band leaves the charger isn't noted.
- **15, power:** 2 is a restart, `1,1` turned off, `1,2` turned off by an empty battery, 4 paired again with the same account.

## What isn't in it

- Nothing is noted at regular times. A band whose screen stays dark notes nothing, so silence alone doesn't tell a quiet band from lost files.
- Where the band was when it started: it looks at its sensor and writes nothing. That is known only from the next change on.
- No health readings.

## What the app does

- `UsageRecord` (`:protocol`) asks and reads, `BandUsage` (`:app`) decides when, and `BandUse` works out what the lines mean.
- It asks after a sync that brought data, and when the page **Band usage** (Controle) is opened. A second request waits an hour, or 5 minutes if the last one brought something or somebody is looking. It never asks a band without the capability bit, nor while a file is on its way to the band.
- Every line is kept in the health database (`band_usage`), by band, **also one that this version can't read**: the band has no copy any more. They are part of the backup and of the export.
- The screen of a day counts each lit second once, for the first line that has it. The day counts only if it is **whole**: something was noted before it and after it, and no notes are missing inside. 18 hours with nothing noted, on a band that was neither off the wrist nor turned off, count as missing notes.
- Charges go into the battery's rate in **Band condition**, which otherwise knows only of those made with the phone near.
- The page of a night tells when the band that recorded it was off the wrist, with the notes of the 30 days before to know how the night began. A time off the wrist in which that same band recorded more than 10 minutes of sleep is left out: the line that says it was put back on never came.
- The diagnostic report says how many files and lines came, of which types, and how the unread ones look, with every digit as a 9 and every letter as an a.

## Open questions

1. Does a real band answer, and with this layout?
2. How much does it write in a day? A guess from how often a screen comes on: 1,000 to 3,000 lines.
3. Does handing over weeks of files take noticeable battery or time?
4. What is code 24?
