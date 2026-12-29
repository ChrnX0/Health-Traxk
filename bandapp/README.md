# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10, written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `nav/` | Navigate (`club.touchtech.openmemeband.nav`) | Google Maps turn-by-turn directions. The phone opens it when directions start; it keeps the screen on and buzzes at each new turn |
| `qr/` | QR codes (`club.touchtech.openmemeband.qr`) | QR codes and barcodes synced from the phone and kept on the band, so they work with the phone away. While one shows, the screen stays on at full brightness |
| `traxk/` | Traxk (`club.touchtech.openmemeband.traxk`) | Last night kept on the band, mood notes in two taps, and strength sessions: the exercises in the order of the routine, each set as the last time, its repetitions counted by the wrist, warm-ups told apart, and the rest chosen for each exercise. Works with the phone away; notes wait on the band until the phone has them |
| `tv/` | TV (`club.touchtech.openmemeband.tv`) | A remote control for a TV with Google TV or Android TV: arrows, OK, Back, Home, volume, mute, play/pause and power. The phone passes each touch on over Wi-Fi and answers whether it went |

## Building

CI builds every app on each run. Nightly, dev and stable builds sign them with our release key (secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM` in the `signing` environment) and attach the `.rpk` files to the release next to the APK; other runs, such as pull requests, use the toolkit's debug key and publish nothing. Keep using the same key: the band may refuse to update an app whose certificate changed.

CI builds the band apps before the APK and copies their `.rpk` into the APK's assets (`bandapps/omb-nav.rpk`, `omb-qr.rpk`, `omb-traxk.rpk` and `omb-tv.rpk`, from the generated folder `app/build/generated/bandapps`, never committed). The app then suggests them under Faces & apps and installs or updates them from there (QR codes, Traxk and TV also from their own screens). A local build has no bundled copy, so it doesn't offer that.

A new app has four places to go in: `tools/build-band-apps.sh`, `publish-apk.yml`, `BundledApps.kt` and `OurApps.kt`, the phone's list of them. `OurAppsTest` fails while one of them lacks it.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

An app with a `test/` folder is tested by `tools/build-band-apps.sh` right after its build, so a failing test stops CI. Traxk's tests run the compiled page in Node with a fake band and a clock they control (`shared/testing/run-app.mjs`): build first, then `node --test test/*.test.mjs` in `bandapp/traxk`. TV's do the same with a pretend finger, which touches, stays and leaves as each kind of band might tell it. They prove the logic and the messages, not how the band draws or buzzes. What the apps share has its own tests (`shared/test/`), which run first.

### Texts that show whole

A page can't ask the band how wide a text is, and a text longer than its place ends in "…" or runs under something else. `shared/letters.js` has the widths of the band's own letters (MiSans, from firmware 3.2.7), and `firstFit` picks the first of a page's sizes in which a name or an instruction shows whole. Sizes are classes: the band was never seen taking a font size from a `style`.

Each app's `test/whole-texts.test.mjs` opens every page with the longest texts it can get and asks `shared/testing/screen.mjs` which of them would be cut, covered or out of the round ends of the screen. Add new pages and texts there. The boxes in it follow Xiaomi's documentation: where the band really breaks a line still needs a look on the wrist.

### Pinned tool dependencies

`aiot-toolkit` 2.0.5 pulls in old packages with known vulnerabilities, so each app's `package.json` replaces them under `overrides`. They only run while building: none of their code ends up in the `.rpk`. When changing an override or the toolkit:

- Keep every app's `overrides` equal and regenerate the lockfiles with npm 11 (`npx npm@11 install --package-lock-only --ignore-scripts`).
- Build before and after, and compare the entries inside each `.rpk`. Only `META-INF/CERT`, `META-INF/build.txt` and the `timeStamp` in `manifest.json` may differ.
- `simple-git` 4 dropped the default export that the toolkit's `NetworkUtil.gitClone` calls. Nothing in toolkit 2.0.5 calls `gitClone`, so builds aren't affected; check this again before upgrading the toolkit.
- `ts-morph` is the one override that takes part in generating code: the toolkit parses the templates' expressions with it. Compare the `.rpk` files with extra care when it changes.
- Drop an override once the toolkit itself asks for a fixed version.

## Talking to the phone

Apps talk to Health-Traxk through `@system.interconnect`. On the wire that's type 20 (docs/protocol/spec-watchfaces-apps.md §2.3):
- 20/4 opens an app.
- Each time an app starts, the band asks whether its phone side is there (20/6), and the phone says yes (20/7, status 1). Until then `send` fails with 1006 "not connected".
- 20/8 carries phone → band messages and 20/9 band → phone messages, with no acks.
- The phone remembers which of our apps the band has, from its list or because the app asked, and says yes to each of them once per connection. So an app left open gets its phone side back, and all of them work, even when the band doesn't answer with its list. A restart of Health-Traxk forgets this until the next list or question.

Payloads are UTF-8 JSON with a `t` field naming the message. On the band, `onmessage` gets `{data: "<the JSON text>"}`.

The band drops what an app sends in its first moments (the probe lost its first two messages; Navigate's `hello` once never arrived). So every app opens its link with `bandapp/shared/link.js`:
- the app sends `hello` right away, every 1.5 s, and whenever a phone message arrives, at most 6 times per connection, until the phone answers `welcome`;
- the phone (`BandAppLink.kt`) answers every `hello` from our apps with `welcome`, then hands the `hello` to the app's handler;
- the page passes in `require('@system.interconnect')`, since the toolkit only maps `@system` modules inside the app's own folder.

`import { createLink } from '../../../../shared/link.js'` from a page; `createLink(interconnect, {hello, onMessage, onOpen, onClose})` returns `{send, stop}`.

Seen on a Band 10 (firmware 3.2.7, Vela 3.6.1, API level 2):
- no `system.fetch`, so the phone is the only way to get data;
- `getReadyState` keeps saying 2 even after `onopen`, so go by `onopen`;
- `diagnosis` isn't there.

### Navigate's messages

| Direction | `t` | Fields |
|---|---|---|
| phone → band | `nav` | `d` distance to the next step, `i` instruction or road, `e` arrival line(s), `p` trip progress 0–100 (−1 if unknown), `k` arrow key (empty when Maps gives no arrow: a pin shows instead), `tc` (0.7.0, when Maps colours its trip bar by traffic) 15 colours, one per progress dot, `""` where traffic is normal; plus `g` when the arrow changes: 32 rows of 8 hex digits, a 1-bit 32 × 32 arrow drawn with blocks |
| phone → band | `end` / `idle` | Directions finished (Navigate closes 8 s later) / none running, which ends a step still showing (0.8.0) |
| phone → band | `clock` | `o` the phone's UTC offset in minutes, `h24` its 12/24-hour setting; sent with each hello, for the clock at the top (0.6.0); `l` the language to write in, `pt` or `en` (0.8.0) |
| band → phone | `hello` | App opened: send the current step (answered with `welcome`, see above) |
| band → phone | `need` | Got a new arrow key without its picture: resend |

The phone opens Navigate once per trip, at the first moment the band is in contact: directions that began out of reach, or before Health-Traxk started, open when they can. Closed on the wrist, it stays closed until the next trip. Turning directions off in the app sends `end` at once.

Navigate 0.1.0 also took a PNG and showed it as a `data:` URI image, which froze the Band 10. Don't load images sent from the phone that way.

Navigate 0.3.0 uses the Halo design: the arrow on a 180 px round plate that turns green within 50 m (150 ft) of the turn, the distance split into a big number and its unit, a 15-dot progress arc in the bottom of the pill (the arrival goes on in a second line where the dots leave no room for the first), and screens for waiting, idle, arrived and phone disconnected. Its status icons are PNGs bundled in the rpk (`src/common/status/`), the first bundled images we ship.

The turn is always Maps' own arrow. Navigate 0.4.0–0.4.2 tried our own bundled turn icons chosen from the instruction text; they were removed in 0.5.0 because reading the text can pick the wrong turn, while Maps' picture can't.

Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black (Navigate 0.4.0 showed black squares behind every icon). `nav/design/render-status-icons.mjs` writes RGBA. The band also seems to keep an image it has drawn by its path, even across a reinstall: after 0.4.1 replaced the palette PNGs, the start icon (seen under 0.4.0) still had its black box while new ones were fine. So when bundled images change, move them to a new path (0.4.2 renamed `icons/` to `status/`).

### QR codes' messages

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1, the protocol version); answered with `welcome`, then `list` |
| phone → band | `list` | `l` the language to write in, `pt` or `en` (0.3.0); `c`: the whole list in order, at most 30 `{i id, n name, r revision}`. The band keeps it as its index, deletes saved codes whose id isn't in it, and asks for the rest with `need`. A rename only changes `n`, so it never makes the band refetch |
| band → phone | `need` | `i`: ids the band has no code for, or an older revision of. Asked again 4 s later for those still missing, at most 3 times per `list`; also when a code that should be saved turns out to be missing as it's opened |
| phone → band | `code` | `i`, `r`; `k` `m` (2D matrix, square modules) or `b` (1D barcode, turned so the bars run across: `w` 1, one row per module); `w` × `h` modules; `g` the bitmap, `h` rows of ceil(`w`/4) hex digits, most significant bit leftmost, 1 = dark, rows run together; `x` (optional) the text under a barcode. For `m` the phone includes the quiet zone; for `b` the band adds it above and below |
| phone → band | `show` | `i`: open that code now. After "Show on band" it goes with the app's `hello`, if that comes within 15 s, and also 2.5 s after the phone opened the app, which may have been open already and not say `hello` again; an app still starting hears nothing. If its `code` hasn't come yet it shows that it's waiting for the phone until it does |

The band saves the index as `idx`, each code as `c.<id>` (the `code` message's fields as JSON) and `have`, `{id: revision}` of the codes it has saved, in `@system.storage`. Without storage it works from what the phone sends while it's open. Names and contents are only shown, never sent back.

Codes are drawn like Navigate's arrow: black blocks on a white panel, one per run of dark modules, a run identical to the one in the row above merged into it. 2D codes get floor(200 / `w`) px modules; barcodes 180 px bars, floor(308 / `h`) px each, which is what the phone counts on (`BandCodes.BARS_SPACE_PX`): until 0.3.0 the panel had room for only 288, so a barcode of 145 to 154 modules came out with 1 px bars. A random-looking QR needs about 100 blocks at version 3 (29 modules with the quiet zone) and about 770 at version 10 (65), so the phone keeps codes small: it refuses a 2D code whose modules would be under 4 px (anything bigger than a version 7 QR code, 45 modules) and a barcode whose bars would be under 2 px (more than 154 modules). It encodes QR codes at the lowest error correction, which gives the biggest modules.

### Traxk's messages

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 2; 1 until 0.1.2, which keeps no plan); answered with `welcome`, `cfg` and `night` |
| phone → band | `cfg` | `l` `pt` or `en`, `o` the phone's UTC offset in minutes, `h24`; `c` false when the phone's switch says not to count repetitions (0.3.0); for a `hello` with `v` 2, `iv` the version of the strength plan and `in` in how many pieces it goes, and for one with `v` 1, `x` the exercises done last, newest first, at most 12 `{n name, r reps, w kg}` (`w` is left out for body weight). Sent again after an `ok` when the notes made another plan |
| band → phone | `iron` | The app hasn't the plan `v` and asks for its piece `k`, the first being 0 (0.2.0). One piece at a time, after the notes, again every 4 s, 3 times at most, then at the next `cfg`. The phone answers with the piece, or with a `cfg` when that isn't its plan any more |
| phone → band | `iron` | A piece of the plan: `v` and `k`, and what the next lines tell of `p`, `pu`, `q` and `x` |
| phone → band | `night` | `d` the day it ended, `m` minutes asleep, `a` / `b` when it began and ended as text, `s` the stages, one letter for each of 46 columns (`NightStrip.kt`), and when known: `u` usual minutes, `hr` / `hu` resting heart rate and its usual, `v` / `vu` HRV and its usual. Only `t` when there's no night. Sent again if a sync ends within 10 min of the last `hello` |
| band → phone | `notes` | `e`: at most 8 of the notes waiting, and 520 bytes of them unless one alone is longer, each with an id `i` and a kind `k`: `mood` (`m` which mood, so a correction replaces it, `at`, `v` 1–5), `set` (`st` when the session began, `at`, `x` exercise, `r` reps, `w` kg, `u` 1 for a warm-up; and, when the wrist counted it, `c` its count and `from` / `to` the seconds in which the first repetition began and the last one ended, and from `to` the rest counts on both sides; and, when the wrist listened to the set, `hz` how many readings a second came and `no` why it counted no further (`gap`, `slow`, `mute` or `alone`), for the phone's log (0.3.0)) or `undo` (`st`, `at` of the set to take back). Sent again every 4 s, 3 times at most, then at the next `hello` |
| phone → band | `ok` | `i`: the ids the band can forget. Also those the phone couldn't read, or they would be sent for ever |

The plan is all that the band needs to go through a session with the phone in a locker. `StrengthPlan.kt` works it out from the sessions that are over, and `TraxkPlan.kt` cuts it in pieces:
- `x`: at most 30 exercises `{n name, s sets, u warm-ups, p, pu}`, those of the routine first. `s` and `u` are those of the last time, `[reps, kg]` each, or `[reps]` for body weight.
- `q`: the sessions in their turn, the one to come first, each a list of `[place of the exercise in x, how many sets in a row]`.
- `p` and `pu`: seconds to rest after a set and after a warm-up. Those of the first piece are for every exercise that doesn't bring its own; `pu` is left out when it's the same as `p`.

A piece holds whole items, at most 520 bytes of them, and the lists of the pieces are joined in order. Messages of up to about 600 bytes were seen to arrive on a Band 10; nobody has seen a longer one. A session under way isn't in the plan, so the plan doesn't change with every set: the band adds what it did itself, and once the session is over it moves its own plan on to the next turn (`turnedPlan`), so two sessions in a row work without the phone. A session is over after 2 hours without a set, on both sides.

The rules for what comes next live twice, in `ExerciseNames.kt`, `StrengthLog.kt` and `RestTimes.kt` for the phone and in `src/common/logic.js` for the band. `app/src/test/resources/traxk-strength.json` has sessions made step by step that both sides are tested with (`TraxkPlanTest.kt` and `test/strength.test.mjs`): change a rule on both, and add its case there.

The band keeps `cfg`, `night`, `plan`, `out` (notes waiting), `iron` (the workout under way) and `wrist` (the exercises whose repetitions it last got wrong) in `@system.storage`. The phone remembers the last 500 ids it filed (`files/traxk_band.json`), so a note deleted on the phone doesn't come back when an `ok` gets lost.

**The repetitions are counted on the band.** While the page of a set is there, and in the last 20 s of a rest, the app listens to the accelerometer and keeps the screen on. `src/common/reps.js` finds the movement that repeats and counts it, `src/common/motion.js` asks the band for the readings, and `proposal` in `logic.js` chooses between the count and the number of the last time. Nothing is noted without a tap, and the movement itself never leaves the band. How it counts, how often it is right and why each number is what it is: [contagem-de-repeticoes.md](../docs/contagem-de-repeticoes.md). [tools/reps](../tools/reps/README.md) measures it again, and has rules for who changes a number.

The app only buzzes `long` or `short`: Xiaomi's docs list no custom patterns for the Band 10. It never reads the heart rate itself: a developer reports `service.health` restarting the Band 10.

### TV's messages

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1). Answered with `welcome` and `tv` |
| band → phone | `look` | The remote is on the screen again, or somebody touched "Try again": connect to the TV and tell how it is |
| phone → band | `tv` | `l` `pt` or `en`; `s` how the TV is: `on`, `off`, `conn` (connecting), or why not: `none` paired, `perm` a permission is missing on the phone, `wifi` the phone is off the Wi-Fi, `away` no answer, `pair` the TV refuses the phone; `a` the names of the paired TVs, at most 6, always with the one in use; `i` its place in `a`; `v`, `m` and `q` its volume, the top of it and 1 when muted, once the TV told them. Sent at each change, at most 5 a second |
| band → phone | `key` | A touch: `k` which key, `n` its number, `a` when it was made. With `pow` also `was`, 1 or 0, when the wrist showed the TV as on or off |
| band → phone | `hold` | `k`, `n`, `a`: a finger stays on the key. Said again every 0.5 s, each with its own `n`; without it for 1.2 s the phone lets go |
| band → phone | `free` | The finger left the key |
| phone → band | `did` | The answer to the `key` or `hold` of number `n`: with `e`, why it did not go (the words of `s`, or `late`) |
| band → phone | `pick` | Use the TV at place `i`, called `n`. When the two don't agree any more, the phone changes nothing and sends the list again |
| band → phone | `bye` | The remote left the screen |

The keys are `up`, `down`, `left`, `right`, `ok`, `back`, `home`, `vu`, `vd`, `mute`, `play` and `pow`.

**No touch is sent twice, and none goes late.** A remote that turns the TV off 20 s after the touch is worse than one that does nothing. So:
- Each message of the phone brings `p`, its own clock. The band keeps the difference to its clock, from the message that took the least, and tells in `a` when the touch was made, by the phone's clock. The phone throws away what is more than 4 s old, wherever it was kept waiting.
- Touches made before the phone was heard wait on the band and go with their age.
- A touch buzzes `short` at once. If it didn't go, nobody answered in 5 s, or the phone went out of reach first, a `long` one follows and the page says why.

**Power is one key for on and off.** With `was` the phone knows what the wearer saw. If the TV isn't so any more, it already is as they wanted: the phone sends nothing, says that it went, and tells how the TV is.

**Which TV.** The name of the one in use stands between the keys. Touching it opens the list, and only the list changes the TV: an accidental touch would send the next keys to a TV in another room.

**Holding needs events never seen on a Band 10.** Only `click` was. `touchstart`, `touchmove`, `touchend` and `touchcancel` are in Xiaomi's documentation and in the program of 3.2.7. `src/common/touch.js` works with `click` alone, and goes on with a key only on a band that was seen to tell that a finger left.

What the phone and the TV say to each other is in [spec-android-tv-remote.md](../docs/protocol/spec-android-tv-remote.md).

### Google Maps' notification

Two layouts, both handled in `MapsNavigation.kt`:
- **Live update** (Android 16+, the layout on our test phone): category `navigation`, `ProgressStyle` template, `android.text` empty. The distance to the next step is `android.shortCriticalText` (the status-bar chip; sometimes empty), the instruction is the title, the arrival line is the sub-text (no "·"), and `android.progress` / `android.progressMax` is how far along the trip is.
- **Older**: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.

Either way the turn is only in the large icon.
