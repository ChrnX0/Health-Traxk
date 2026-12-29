# The nights of an AirSense 11, over Bluetooth

How the phone asks a ResMed AirSense 11 for what it keeps in its own memory: with no account, no internet and no memory card. ResMed publishes none of this, and an update of the machine may close the way.

Status: **not yet confirmed on a real machine with this app.** Four projects stand behind this page, all under MIT ([NOTICE](../../NOTICE)):

- **[hms-cpap](https://github.com/hms-homelab/hms-cpap)** and **[hass-resmed-airsense](https://github.com/carefulcomputer/hass-resmed-airsense)** pair with real machines and read them: the link, the pairing, the visit and the questions. The pairing gives the numbers that hms-cpap's own tests expect.
- **[hms-cpapdash-parser](https://github.com/hms-homelab/hms-cpapdash-parser)** reads the pages, and compared them with the memory card of the same machine. The app reads the five real pages that come with it to the same numbers.
- **[airbreak-plus](https://github.com/m-kozlowski/airbreak-plus)** lists what the machine's own program keeps. What only it says is marked "firmware" here: no real page of it was there to check against.

## 1. What a machine gives

It gives nothing of a night while the night goes on. After it, a phone that was paired may ask for:

| Log | What it has | How far back |
|---|---|---|
| `Summary` | One record for each day: use, events an hour by kind, and the median, 95 % and greatest of each measurement | A year |
| `SettingProfilesCollection` | Every change of the therapy's settings | — |
| `TherapyEvents-RespiratoryEvents` | Each pause and each shallow breath, with its end and its length | — |
| `UsageEvents-TherapyStatusEvents` | The mask on and off, to the second (firmware) | — |
| `TherapyOneMinutePeriodic` | Leak, both pressures, breaths and ventilation, once a minute (firmware) | — |
| `Leak0p5Hz`, `InspiratoryPressure0p5Hz` | Each every 2 s | — |
| `RespiratoryFlow6p25Hz`, `MaskPressure6p25Hz` | Each every 160 ms | — |

- The dash: nobody says. The machine drops the oldest of each log when it wants the room.
- **The four signals came with version 14.8.3.0.** Version 11.8.0.1 has the log of each minute and none of them (firmware).
- **Snoring and flow limitation** are only on the memory card and in what the machine shows live.

## 2. Finding it, and the link

- The machine calls out the service `0000fd56-0000-1000-8000-00805f9b34fb`, or the name `ResMed ` with the last 6 numbers of its serial number.
- **One link at a time**, and no calling out while it has one. A phone with ResMed's own app may keep that link with no window open: the machine then never shows up.
- It says nothing for a while after a night.
- No pairing of Bluetooth itself: the machine has its own (§4).
- The phone writes to `a6220002-35f1-4b20-afae-cb089d2044aa`, with an answer to each write, in pieces of the MTU less 3. It listens on `a6220003-…`. The machine doesn't take a longer write in parts, and has room for a question of 7650 bytes.

## 3. A message

Little-endian, a head of 16 bytes and then the body:

| Bytes | What |
|---|---|
| 0–3 | `be ba fe ca` |
| 4–5 | `0x0393` asked, `0x0392` said; `0x0397` and `0x0396` the same, sealed |
| 6–7 | Length of the body |
| 8–11 | CRC-32 of the body |
| 12–15 | CRC-32 of bytes 4–11 |

The body is JSON-RPC. Sealed, it is 16 random bytes and then AES-256-CBC, with those as its beginning, of: the length of the text in 2 bytes, the text, zeros up to a whole block.

## 4. Pairing

On the machine, **More → MyAir App**. It shows a code of 4 numbers, good for one try and for about 45 s.

1. `StartKeyExchange {clientPk}` → `{serverPk, salt}`, and the code is on its screen.
2. `ConfirmKeyExchange {clientConfirmation}` → `{clientId, serverConfirmation, nonce}`.

Both sides come to the same key by SRP-6a (RFC 5054), with the group of 2048 bits, base 2 and SHA-256:

- numbers are hashed at their whole length, 256 bytes;
- `x = H(salt, H(code))`, with no name in it;
- the key of the pairing is `H(S)`;
- the proof of the phone is `H(H(N) xor H(g), salt, A, B, key)`, and that of the machine `H(A, proof, key)`.

`-11005` means that it doesn't know who asks: the wrong code, or one that is too old.

**The machine knows one phone only.** From the moment it takes the code, ResMed's app on the phone that it knew before gets nothing from it by Bluetooth any more. What the machine sends to ResMed by its own mobile network has nothing to do with this.

## 5. A visit

1. `RequestSession {clientId}` → `{challenge, nonce}`.
2. `CheckSessionIntegrity {response}`, the HMAC-SHA-256 of the challenge with the key → `{confirmation: true}`.
3. From here on everything is sealed, with `SHA-256(key, nonce)`.

After a pairing the visit is open already, with the `nonce` that came with it. These four have the number 1; each question after them has the next one.

| Question | Answer |
|---|---|
| `Get ["SerialNumber", "FGState"]` | `FGState` is `Therapy` or `Standby` |
| `Get ["IdentificationProfiles"]` | Product and version of its program |
| `GetDateTime` | Its own clock, in UTC |
| `StartSpool`, `PullSpoolFragments` | A log (§6) |

**What a phone may not ask gets no answer at all**, not even a no. The app waits 10 s, asks something else to know whether the machine is still there, and remembers which log it doesn't give until its program changes.

## 6. Reading a log

1. `StartSpool {maxSpoolSize: 65535, spoolAddress: {<log>: {fromDateTime}}}` → `{spoolId}`. The time is in UTC, as in `2026-10-01T00:00:00.000Z`.
2. `PullSpoolFragments {spoolId, maxFragmentSize: 2808, maxNotifications: 0}` → notifications `SpoolFragment`, each with `seq` from 0 on, `status` and `data` in Base64.

- The last piece has the status `SPOOL_COMPLETE…` and `spoolHash`, the SHA-256 of the whole. `…MORE_DATA_PENDING` means that the log goes on, from `nextSpoolAddress`, which is sent back as it came. It may be in the last piece or in the answer, and the answer may come after the pieces.
- `ERROR_DATA_UNAVAILABLE`: it keeps nothing from that time on.
- What came with a piece missing or another hash is thrown away and asked for once more.

## 7. The pages

Protobuf. The first number is the field that holds a record, straight in the page.

### `Summary` (2)

One record for each day of the machine, which goes from noon to noon. Hundredths, unless said otherwise.

| Field | What |
|---|---|
| 2, 40 | Its first noon, and when the record was written: Unix ms |
| 4 | Minutes ahead of UTC, with a sign. It is the one of now, not that of the day |
| 5 | Minutes of use, whole |
| 6.1 | Each time with the mask on: 1 beginning in ms, 2 minutes |
| 7, 8, 9 | AHI, apneas and hypopneas an hour |
| 10, 11, 12, 13 | Obstructive, central, without a kind and RERA, an hour |
| 16 | Cheyne-Stokes, minutes |
| 14 | Leak, in l/s: 2 median, 3 70 %, 4 95 %, 5 greatest |
| 21, 15, 20 | Pressure of the mask, breathing in and breathing out, cmH₂O: 2 median, 3 95 %, 4 greatest |
| 25, 22, 23 | Breaths a minute, litres a breath, litres a minute: the same three |

A day without the mask has zeros everywhere. They mean nothing, so the app leaves them out.

**When it is written:** the memory card gets the same summary about 50 s after the mask comes off, says hms-cpap. The day may still grow until its last noon.

### `TherapyEvents-RespiratoryEvents` (4)

Two wrappers (1, 1) and then 1 type, 2 **end** in ms, 4 length in ms. Types: 1 none, 2 hypopnea, 3 central, 4 obstructive, 5 apnea without a kind, 6 RERA, 8 and 9 the beginning and the end of Cheyne-Stokes. The type 1 is written on a night without events.

### `UsageEvents-TherapyStatusEvents` (6, firmware)

1 code, 2 time in ms: 1 no use, 2 mask off, 3 mask on, 4 power off, 5 and 6 mask fit, 7 and 8 therapy on and off.

### `TherapyOneMinutePeriodic` (5, firmware)

Each signal has a field, with 2 the beginning in ms and 3 the numbers, packed as below without a head. How many minutes there are is told nowhere, so the signals of one record have to agree on it.

| Field | Signal | A step | Rice number |
|---|---|---|---|
| 1 | Leak | 0.02 l/s | 4 |
| 2, 3 | Pressure in, pressure out | 0.2 cmH₂O | 4, 2 |
| 4 | Breaths a minute | 0.25 | 4 |
| 6 | Ventilation | 0.4 l/min | 8 |

### The signals (18 flow, 19 mask pressure, 20 leak, 21 pressure in)

Inside of 2: 1 interval in ms, 2 beginning, 3 end, 4 the numbers. These have a head: its length, `RC03`, and six numbers in zigzag: a coefficient and a power of ten, which give the step, the least and the greatest, the Rice number and the decimals. A page that says `RC04` isn't read.

**How numbers are packed:** the first two are whole, 2 bytes each. Each of the others is how far it is from the straight line through the two before it, in a Rice code: as many ones as the quotient, a zero, the rest in bits, and the sign in the lowest one. The last byte is filled with ones.

### `SettingProfilesCollection` (3)

1.1 since when, in ms; 2.1 the mode: 1 AutoSet, 2 AutoSet for Her, 3 CPAP; 3 the pressures of each mode; 4 the rest: 2 relief while breathing out, 3 ramp, 5 mask, 6 climate.

## 8. What Health-Traxk does

- **Asks, and never tells.** The machine also takes orders over this same link: to begin and end the therapy, to change its pressure, to set its clock, to erase what it keeps. None of them is in the app, and a test counts its questions. Whoever writes the next one leaves these out: `Set`, `Enter…`, `EraseData`, `SetDateTime`, `GenerateAuthCode`, `DiscardPairKey`, and everything about upgrades.
- **Leaves the machine alone while it treats somebody**, and at night, as long as the band says that its wearer sleeps.
- **Checks each log against the summary of the same day.** Events are shown only when there are as many of them as the machine counted. A signal of the log of each minute counts only when its median and its 95 % are about those of the day; otherwise the finer log of the same signal is asked for, or nothing is shown.
- **Reads the days first**, which is little, and then the logs, with last night before the others.
- **Reads the last two days again** each time.
- **Puts the hours right** by how far the machine's clock is from the phone's, and only for nights that ended up to 48 h before the reading: nobody knows how it was before that. With a clock that is more than 15 h off it stores nothing, as nobody would know of which day anything is.
- **Looks for the machine** when the band says that its wearer woke up, and 6, 16, 32 and 62 min after that until it was read; when the app is opened; and now and then in the background.
- **Asks again soon after a visit that began less than 5 min after the mask came off**, or while the band took its wearer for asleep: the end of the night may not have been written down yet, and until then the page doesn't say that the CPAP wasn't used.
- **Never keeps, shows or logs where the machine is.** The log `CellularActivityEvents` has, beside what it sent (24) and what failed (25), the mobile network, the cell and the place (60, 61, 87, 108). The app doesn't read it.

In `:protocol`, `airsense/` has the messages, the encryption and the pages; in the app, `airsense/` has the link, the search and the times. `PretendAirSense` plays the machine in the tests, with codes, silence, cut links and logs that it doesn't give.

## 9. Open questions

1. Does a machine give the log of each minute, and that of the mask, to a phone? Both are known from its program alone.
2. How long does a night take to come, and how many nights back do the finer logs go?
3. How long after a night does the machine begin to call out again?
4. When does it write the day's summary for Bluetooth: at once, as on the card, or later?
5. Does it still send the nights to ResMed after it was paired with this app? By its own network it should.
6. What do the other codes of Cheyne-Stokes look like in a real night?
