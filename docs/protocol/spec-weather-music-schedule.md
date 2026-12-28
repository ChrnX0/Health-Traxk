# Weather, music, schedule and system settings (Band 10)

Wire-format facts for the protobuf services that start talking right after login.

**Confirmed on a Band 10** (fw 3.2.7): the band sends 10/3, 18/0, 17/7 and 2/42 on its own after login; it answers the weather setup commands with status-only acks; it never answers 2/24 (raise to wake) or 17/8 (sleep mode); it answers the 8/x monitoring reads within about half a second. Other items are marked **not yet confirmed** where the band's behaviour has not been seen.

Notation: `T/S` is Command type/subtype. `Command.N` is the Command field that carries the service body (`4` System, `10` Health, `12` Weather, `19` Schedule, `20` Music). Every service body is a proto2 message, and the body fields form a **oneof**: send only one body field per Command. Fields marked *req* are proto2 `required`: always write them, even when the value is 0 or "". Replies from the band may carry `Command.100` status. Common values are 0 = OK and 1 = not supported. Other values are listed per command.

Shared sub-messages:

| Name | Fields |
|---|---|
| HourMinute | 1 hour u32 *req*, 2 minute u32 *req* |
| Time | 1 hour, 2 minute, 3 second (opt), 4 millisecond (opt). It is wire-compatible with HourMinute. |
| Date | 1 year, 2 month (1–12), 3 day |
| UnitValue | 1 unit string *req*, 2 value **sint32** (zig-zag) *req* |
| Range | 1 from sint32 *req*, 2 to sint32 *req* |

---

## 1. Weather (type 10, `Command.12`)

### 1.1 Weather body (`Command.12`)

| # | Field | Used by |
|---|---|---|
| 1 | Current | 10/0 |
| 2 | Forecast | 10/1 (daily), 10/2 (hourly) |
| 3 | float | 10/4: air pressure at sea level, the same that goes in field 9 of Current |
| 4 | LocationList `{1 repeated Location}` | 10/5 reply, 10/6, 10/8 |
| 5 | Location `{1 code string *req*, 2 name string}` | 10/3 (band→phone), 10/7 |
| 6 | Prefs `{1 temperatureScale u32, 2 warnings u32}` | 10/9 reply, 10/10 |

What this section says of "the program" was read in the program of firmware 3.2.7 and hasn't been tried on a band.

No weather message has a field for the data provider or source, so the band cannot show "Weather by X" ([weather-providers.md](weather-providers.md)).

### 1.2 Subtypes

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 0 | P→B | 1 Current | Current conditions for one location |
| 1 | P→B | 2 Forecast | Daily forecast |
| 2 | P→B | 2 Forecast | Hourly forecast |
| 3 | B→P | 5 Location | **"Please send weather for this location."** One frame per location in the band's list. |
| 4 | P→B | 3 | Air pressure at sea level |
| 5 | P→B, reply B→P | none / 4 | Get the location list. Status 1 means single-location firmware. |
| 6 | P→B | 4 | Set the whole location list, in display order (see §1.6) |
| 7 | P→B | 5 | Add one location, at the end. On other firmware, status 3 means it already exists. |
| 8 | P→B | 4 | Remove the listed locations. Matching is by code; send code and name. |
| 9 | P→B, reply | none / 6 | Get prefs |
| 10 | P→B | 6 | Set prefs |

**An "ok" proves nothing.** By the program, 10/6, 10/7, 10/8 and 10/10 are answered with status 0 whether or not anything changed, and 10/0, 10/1, 10/2 and 10/4 aren't answered at all. Only the list, asked for again with 10/5, tells what the band kept.

Prefs: `temperatureScale` 1 = °C, 2 = °F. `warnings` 0 = unsupported, 1 = on, 2 = off. A 10/10 may carry only one of the two. Send temperatures in °C; the band converts for display according to this pref.

### 1.3 What `10/3` means

The band sends `10/3` with `Weather.5 = {code, name}` for each location in its list, right after login and, by the program, every 15 minutes while connected. All of them come in one burst, and with an empty list a single one comes, with an empty code and name. **This is a request, not a command that expects a same-subtype reply.** The phone answers by pushing `10/0`, `10/1` and `10/2` for that location. In those pushes, `metadata.locationKey` must equal the requested `code`. That is how the band files the data under the right location; the band has no other key. No error reply is known. If the phone has no data, it sends nothing and the band keeps whatever it had.

### 1.4 Metadata (used by Current.1 and Forecast.1)

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | publicationTimestamp | string *req* | Local time with a colon offset, `yyyy-MM-ddTHH:mm:ss+hh:mm`, e.g. `2026-11-13T14:00:00+01:00` |
| 2 | cityName | string *req* | The city, or `""` |
| 3 | locationName | string *req* | Display name |
| 4 | locationKey | string | Must match the list `code` |
| 5 | isCurrentLocation | bool | Marks the GPS-derived "current location" entry. There is at most one. |

### 1.5 Payloads

**Current (`Weather.1`, 10/0)**

| # | Field | Type | Units / encoding |
|---|---|---|---|
| 1 | metadata | Metadata | |
| 2 | weatherCondition | u32 *req* | Condition code (§1.7) |
| 3 | temperature | UnitValue | value = integer °C, unit `"℃"` (U+2103) |
| 4 | humidity | UnitValue | value = %, unit `"%"` |
| 5 | wind | UnitValue | value = **Beaufort force** 0–12, unit = **wind direction in degrees as a decimal string** (e.g. `"225"`) |
| 6 | uv | UnitValue | value = UV index rounded to an integer, unit `""` |
| 7 | aqi | UnitValue | value = AQI number, unit = category label string (e.g. `"Moderate"`, or `"Unknown"`). Which AQI scale the band assumes (US EPA or CN) is not known. |
| 8 | warnings | `{1 repeated Warning}` | Alerts (below). May be empty. |
| 9 | pressure | float | **At sea level**, in pascals (hPa × 100). The program keeps that of the first location and works out heights from it for 3 days; without one it takes 101325 or 101500. |

Warning (alert): `1 type` string *req*, `2 level` string *req*, `3 title`, `4 description`, `5 id` (all strings). By the program, the band shows alerts only when Prefs.warnings = 1, only those of its first location, at most 8, and only ones with an `id` it hasn't shown yet. The sentence they are shown in is fixed text in Chinese, so in any other language a weather alert is better sent as a notification.

**Forecast (`Weather.2`, 10/1 and 10/2)**: `1 metadata` *req*, `2 entries {1 repeated Entry}` *req*.

| # | Entry field | Daily (10/1) | Hourly (10/2) |
|---|---|---|---|
| 1 | aqi UnitValue | day AQI + label | `{0, "Unknown"}` |
| 2 | conditionRange Range | from = day condition, to = night condition (may be the same code) | from = 0, **to = condition** |
| 3 | temperatureRange Range | **from = max, to = min**, °C | from = 0, **to = temperature** |
| 4 | temperatureSymbol string | `"℃"` | `"℃"` |
| 5 | sunriseSunset `{1 sunrise, 2 sunset}` strings *req* | Same timestamp format as metadata, `""` if unknown | omit |
| 6 | wind UnitValue | optional | Beaufort + direction, as in Current |

- A forecast with more than 24 entries is thrown away whole (by the program).
- **Daily:** entry 0 is today. Send today plus up to 6 more (7 total). Entries carry no dates; position is the day offset.
- **Hourly:** send up to 23 entries. They carry no timestamps; position is the hour offset. The first entry is presumably the hour containing `publicationTimestamp` (not yet confirmed).

### 1.6 Location list management

- **Get:** 10/5 with no body. The reply carries `Weather.4` with `{code, name}` items in display order. Duplicates are possible; remove them.
- **No "set default" command exists.** The default is the first list position. "Current location" is marked by position 0 plus `metadata.isCurrentLocation = true` in the weather pushes.
- **Codes are opaque strings to the band.** Any stable, unique string should work. OpenMemeBand's begin with `omb:`.

By the program of firmware 3.2.7, the band keeps two things, both across restarts:

| | Room | Filed under | Written down |
|---|---|---|---|
| The list | 10 locations, with a code of 32 bytes and a name of 64 at most | position | at each change |
| The weather | that of 10 locations | code | as a 10/2 comes, so send the hourly forecast last |

- **Set:** 10/6 `Weather.4 {items}` replaces the whole list, in display order. What isn't in it goes. With more than 10 items nothing changes. Duplicates aren't looked for.
- **Add:** 10/7 `Weather.5 {code, name}` puts one at the end. One whose code is there, or an eleventh, is ignored.
- **Remove:** 10/8 `Weather.4 {items}`. **Name only locations that are on the list:** the list becomes as many items shorter as the message has, found or not, so asking for one that isn't there takes the last one off as well. Asked for more than the list has, it does nothing.
- **Weather goes after the list.** Weather for a code the band doesn't know yet takes the first place that is empty or whose code isn't on the list. With all ten taken by listed locations, it is dropped.
- **The name is kept from the first weather sent under a code** (metadata fields 2 and 3), and later ones don't change it. A location that is to be shown under another name needs another code.
- **Watch faces, widgets and alerts only use the first location.** Its weather counts as old 2 h after it was sent.
- **On the wrist,** the weather page opens on the first location. With more than one on the list, a tap on the icon or the name at the top opens "Alterar localização", with a card for each. One whose weather never came has an empty card. With only one there is nothing to choose, and the tap does nothing.

### 1.7 Weather condition codes

The Band 10 icon for each code is not yet confirmed. Never send a code above 33.

| Code | Meaning | Code | Meaning | Code | Meaning |
|---|---|---|---|---|---|
| 0 | Clear/sunny | 12 | Heavy rainstorm | 24 | Rainstorm→downpour |
| 1 | Cloudy (partly) | 13 | Snow showers | 25 | Downpour→heavy rainstorm |
| 2 | Overcast | 14 | Light snow | 26 | Light→moderate snow |
| 3 | Shower | 15 | Moderate snow | 27 | Moderate→heavy snow |
| 4 | Thunderstorm | 16 | Heavy snow | 28 | Heavy snow→blizzard |
| 5 | Hail | 17 | Blizzard | 29 | Dust |
| 6 | Sleet | 18 | Mist/fog/haze | 30 | Windy |
| 7 | Light rain | 19 | Freezing rain | 31 | Strong sandstorm |
| 8 | Moderate rain | 20 | Sandstorm | 32 | Moderate fog |
| 9 | Heavy rain | 21 | Light→moderate rain | 33 | Snow |
| 10 | Rainstorm | 22 | Moderate→heavy rain | | |
| 11 | Downpour | 23 | Heavy rain→rainstorm | | |

OpenMemeBand's mapping from WMO weather codes (what Open-Meteo returns), from `WeatherMusic.conditionFromWmo`:

| WMO code(s) | Band code |
|---|---|
| 0 | 0 |
| 1, 2 | 1 |
| 3 | 2 |
| 45, 48 | 18 |
| 51, 53, 55, 61 | 7 |
| 63 | 8 |
| 65 | 9 |
| 56, 57, 66, 67 | 19 |
| 71, 77 | 14 |
| 73 | 15 |
| 75 | 16 |
| 80, 81 | 3 |
| 82 | 10 |
| 85, 86 | 13 |
| 95 | 4 |
| 96, 99 | 5 |
| anything else | 1 |

### 1.8 Locations left by other apps

A band that was used with another companion app may still hold that app's locations, with codes the app made up (seen on a test band: `accu:3352053`, and a placeholder entry named "Weather"). The band keeps them, and keeps sending 10/3 for them, until they are removed. Nothing else happens to them. OpenMemeBand replaces them with its own: a 10/6 is the whole list.

While a place is on the list, the band shows the last weather it was sent for it, however old. So with the weather switched off OpenMemeBand still asks for the list (10/5) and removes the places whose code begins with `omb:`, and only those. By the program the band accepts having no place at all.

### 1.9 What the app does

`FeatureState.citiesOnBand()` is the list to have: the main city first, then the others in the user's order, at most ten. One of the others that is the main city too, because the phone is there now, isn't on it twice. The code is made from the coordinates and the name, because of the rule about names above.

After login, and whenever that list changes (`BandCities`):

1. Send 10/10 `Prefs{1: scale}`, then 10/5. Status 1 means that the band keeps a single location: send 10/7 with the first one and stop.
2. If the list isn't the wanted one, send 10/6 with the whole of it and ask again (10/5).
3. If it still isn't, take off what is too much (10/8), add what is missing (10/7), send 10/6 and ask again. This is for a band that behaves otherwise than the program that was read.
4. What is still missing is said on the page of the weather, city by city, and isn't tried again before the next connection.

The weather (`WeatherFeed`) goes when the list is on the band, for each location 10/0, 10/1 and 10/2 with `locationKey = code`. It goes again as new weather comes, every 30 minutes, and in answer to a 10/3 for a known code. The weather of all the cities is asked for in one request. A 10/3 for an unknown code is ignored.

---

## 2. Music (type 18, `Command.20`)

Music body: `1 MusicInfo`, `2 MediaKey`. Fields 3–15 belong to on-watch music storage and transfer, for watches that can store music. They are not media control and are not needed.

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 0 | B→P | none | **"Send me the now-playing state"**: the band's music screen opened (`18/0` is also seen right after login) |
| 1 | P→B | 1 MusicInfo | Now-playing state. This is the reply to 18/0 and also the unprompted push. |
| 2 | B→P | 2 MediaKey | Button pressed on the band |

**MusicInfo**

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | state | u32 *req* | 0 = nothing, 1 = playing, 2 = paused. More below. |
| 2 | volume | u32 | Volume **0–100 %** (`round(100·level/max)`) of where it plays: the phone's for media, or that of the television or speaker that Android names for the player (`MediaController.PlaybackInfo`) |
| 3 | string | string | Meaning not known. Album is the obvious candidate; leave it empty. |
| 4 | track | string | Title |
| 5 | artist | string | |
| 6 | position | u16 | **Seconds**, up to 65,535 |
| 7 | duration | u16 | **Seconds**, up to 65,535 |

When nothing is playing, send `{state: 0, volume}` only. Otherwise send every field and use `""` for missing strings.

What the program of firmware 3.2.7 does with them, not tried on a band:

- **A position or a duration over 65,535 s makes it drop the whole message** ([spec-message-formats.md](spec-message-formats.md) §1), and the song before stays on the screen. For something longer than 18 h 12 min the app sends both on a smaller scale (`Music.nowPlaying`).
- **A field left out keeps what the song before had.** A radio has no duration: the app sends 0 for both, or its arc would go on from the last song.
- The band never writes the time. It draws only how much is over, and then moves the arc to the end by itself in the seconds that are left. So a push is needed only when something changes.
- Its second is always a second. So for a podcast at twice the speed the app divides the position and the duration by two while it plays; the band shows no number that would give it away.
- With a duration of 0 the music page clears the arc only if the position is 0 too.
- State 3 is a stop: the small music page beside the watch face then says that it is connecting. State 10 says that the phone's app lacks a permission, in words that name Mi Fitness and a place in it. **The app sends neither.** Any other state says that nothing is playing.
- Title and artist have no limit of length. The band keeps the first 64 bytes of each.

**MediaKey** (18/2): `1 key` *req*, `2 volume`.

| key | Action |
|---|---|
| 0 | Play |
| 1 | Pause |
| 2 | Exists, meaning not known (maybe play/pause toggle) |
| 3 | Previous |
| 4 | Next |
| 5 | Volume. `volume` is the level it should have, 0–100: the one that the band was last told, 10 up or down for each press (read in the program of firmware 3.2.7). It sends nothing at the end of the scale. So the phone sets that level, and tells the one that it really has, for its own steps are others. It tells it at once: a second press before that would ask for the same level again. |

No ack for 18/2 is known. After acting on a key, push 18/1 with the new state.

**When to push 18/1:**

- in reply to every 18/0;
- on any change of play state, track metadata or volume (from the Android `MediaSession` / `AudioManager` callbacks). Android says when its list of players changes, not when one already in it starts to play, so every player has to be watched (`PhonePlayer`), not only the one shown;
- when the switch of the music is turned on or off on the phone. Off, it tells `{state: 0, volume}` once, and again in reply to each 18/0: the band would go on showing the last song, with buttons that do nothing;
- never just because time goes by: the band moves its arc by itself. That comes from its program, and nobody has watched it on a wrist yet.

---

## 3. Schedule (type 17, `Command.19`)

### 3.1 Schedule body

| # | Field | Used by |
|---|---|---|
| 1 | Alarms list | 17/0 reply |
| 2 | AlarmDetails [createAlarm] | 17/1 |
| 3 | AlarmInfo [editAlarm] | 17/2, 17/5 |
| 4 | u32 ackId | Reply to a create or an edit: the new id. In 17/3: the alarm to delete |
| 5 | `{1 repeated u32 id}` [deleteAlarm] | 17/4 |
| 6 | bool | unknown |
| 7 | **HolidayCalendar** | 17/7 (B→P), 17/6 (P→B) |
| 8 | enum u32 (default 1) | unknown |
| 9 | SleepMode | 17/8 reply, 17/9 |
| 10 | Reminders list | 17/14 reply |
| 11 | WorldClocks `{1 repeated string}` | 17/10 reply, 17/11, 17/13 |
| 12 | string | 17/12: the city to delete |
| 13 | u32 worldClockStatus | 0 on create/edit |
| 14 | ReminderDetails [createReminder] | 17/15 |
| 15 | ReminderInfo [editReminder] | 17/17 |
| 16 | AlarmRing `{1 action, 2 {1 id, 2 time s, 3 label}}` | 17/16 (an alarm of the phone's: §3.5) |
| 17 | `{1 repeated u32 id}` [deleteReminder] | 17/18 |
| 18 | message | unknown; reminder-related |

### 3.2 `17/7` asks for the calendar of days off, `17/6` gives it

The alarm repeats 2 ("working days") and 3 ("days off") go by a calendar that the band keeps for each year. It says how that year differs from the plain week, in which Monday to Friday are worked. A year without a calendar is a plain week.

That a band asks for this year and the next was seen on a test Band 10. The rest was read in the program of firmware 3.2.7 and hasn't been tried on a band.

**The band asks** with `17/7 {19{7{1: year}}}`, one message for this year and one for the next. It does so when a phone is connected and 86,400 s have gone by since it last took a calendar. A band whose clock was never set counts from 1970: 0 or 1970 stands for this year, 1971 for the next.

**The phone gives it** with `17/6`. A phone can't send 17/7. The official app sends 17/6 only as the answer to a 17/7, but the band takes one at any time. `Schedule.7`:

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | year | u32 | This year or the next. Any other gets status 3. |
| 2 | days off | repeated string | Weekdays that are free. An empty list gets status 3. |
| 3 | working days | repeated string | Saturdays and Sundays that are worked. An empty list gets status 3. |

- Dates are eight digits, `yyyyMMdd`, all of that year. If one is written otherwise, the band keeps nothing of the message **and still answers 0**.
- The band looks for a weekday only in field 2, and for a weekend only in field 3. So a list that would be empty gets a date that changes nothing: a weekend in field 2, or a weekday in field 3. Sending both like that puts the band back to its plain week.
- A calendar replaces the one for the same year. The one of the year before is deleted. It survives a restart.
- The reply is a 17/6 with `Command.100`: 0 = taken, 3 = turned down.
- No command that reads the calendar back was found. What the phone knows is what the band said yes to.
- The band's own calendar app marks the days off, up to 33 dates of each list. In December it asks once for the phone when it has no calendar for the next year, so always send both years.

The app sends nothing until the person turns it on (`DaysOffFeed`). It remembers, for each band, the calendars that got a yes, and puts the plain week back when it is turned off.

### 3.3 Alarms

**AlarmInfo:** `1 id u32`, `2 AlarmDetails`. The band gives the id: in firmware 3.2.7 it is the first free place of its list, 0 to 9.

**AlarmDetails**:

| # | Field | Type | Values |
|---|---|---|---|
| 2 | time | HourMinute/Time | 24-hour local time. Seconds (Time field 3) are usually 0. |
| 3 | repeatMode | enum u32 (always written) | 0 = once, 1 = daily, 2 = working days, 3 = days off (both by the calendar of §3.2), 5 = custom weekly. **Never send 4** (Mon–Fri): see below. Values 6, 7, 8 and 15 also exist (reminder modes or unknown). |
| 4 | repeatFlags | u32 | Only for mode 5. Bitmask with **bit0 = Mon … bit6 = Sun** (Mon=1, Tue=2, Wed=4, Thu=8, Fri=16, Sat=32, Sun=64; Mon–Fri = 31). |
| 5 | enabled | bool (always written) | |
| 6 | label | string | A Band 10 doesn't take it: its list never sends field 5, which is what offers names. |
| 7 | smart | enum u32 | 1 = smart wake, 2 = normal. 0 = unset. |

**The band keeps days, not a mode.** Read in the program of firmware 3.2.7, not tried on a band: an alarm is stored as the set of days it rings on. 1 becomes all seven days, 2 and 3 become a mark for the holiday calendar, 5 takes the days of field 4, and *anything else, 4 included, becomes no day at all: an alarm that rings once*. The list then reports no day as 0, all seven as 1, and any other set as 5 with its days. The official app never sends 4 to a band either: it offers once, daily and custom, plus 2 and 3 when the list says so.

So Mon–Fri goes out as 5 with 31, and 5 with 31 reads back as Mon–Fri. After every write the app compares the alarm in the re-read list with the one it asked for, and says so when they differ.

**Alarms list** (17/0 reply, `Schedule.1`):

| # | Field | Notes |
|---|---|---|
| 1 | repeated AlarmInfo | |
| 2 | maxAlarms u32 | always 10 on firmware 3.2.7 |
| 3 | bool | offers the repeats 2 and 3 (§3.2) |
| 4 | bool | offers smart wake |
| 5 | bool | offers names. Firmware 3.2.7 doesn't send it |

What fields 3 to 5 mean is how the official app reads them. Firmware 3.2.7 sends 3 and 4 as true.

| Sub | Dir | Body | Notes |
|---|---|---|---|
| 0 | P→B, reply | none / 1 | List alarms |
| 1 | P→B | 2 AlarmDetails | Create. The reply carries `Schedule.4 ackId` with the new id, or 3 when there was no place left (firmware 3.2.7). Re-read with 17/0 afterwards. |
| 2 | P→B | 3 AlarmInfo | Edit by id. Firmware 3.2.7 takes the alarm out and puts it back in the first free place, so **its id can change**. The reply carries the new one in `Schedule.4`. It carries 3 there when the band has no alarm with that id, so go by the list, not by the reply. |
| 4 | P→B | 5 `{ids}` | Delete one or more |
| 5 | P→B | 3 AlarmInfo | **Enable/disable** toggle. Send the full alarm with the new `enabled`. The id stays. By the program of firmware 3.2.7 the reply has an empty `Schedule` when it is done, and an AlarmInfo of zeros when the band has no alarm with that id. |
| 7 | B→P | 7 `{1: year}` | The band asks for the calendar of days off (§3.2). |
| 6 | P→B | 7 | The calendar of a year (§3.2). |
| 3 | P→B | 4 u32 id | Delete one alarm, with the replies of 17/5. Read in the program of firmware 3.2.7 and not tried: the app uses 17/4. |
| 16 | both | 16 | An alarm of the phone's that rings on the band too (§3.5). |

### 3.4 Other schedule subtypes

| Feature | Get | Set/other | Body |
|---|---|---|---|
| Sleep mode | 17/8 | 17/9 | `9 {1 enabled (bool/u32) *req*, 2 schedule {1 start HM, 2 end HM, 3 u32 = 0}}`. A test Band 10 never answers 17/8. |
| World clocks | 17/10 | 17/11 adds, 17/13 deletes | `11 {1 repeated string city code}`. The codes are Xiaomi's own, e.g. `C173` = Europe/Lisbon, `C151` = Australia/Sydney. See [spec-worldclock-reminders.md](spec-worldclock-reminders.md). |
| Reminders | 17/14 (reply `10 {1 repeated ReminderInfo, 2 max u32}`) | 17/15 create (`14`), 17/17 edit (`15`), 17/18 delete (`17 {ids}`) | below |
| To-do sync | — | 17/19 | See [spec-sos-todo-cycle.md](spec-sos-todo-cycle.md) |

**ReminderInfo:** `1 id`, `2 ReminderDetails`. **ReminderDetails:**

| # | Field | Values |
|---|---|---|
| 1 | Date | |
| 2 | Time | |
| 3 | repeatMode | 0 once, 1 daily, 5 weekly, 7 monthly, 8 yearly |
| 4 | repeatFlags | Weekday bitmask for weekly; 64 seen when unset |
| 5 | title | string |

Reminder date and time are UTC wall-clock values, and the weekday bits follow the UTC date. See [spec-worldclock-reminders.md](spec-worldclock-reminders.md).

### 3.5 `17/16`: an alarm of the phone's rings on the band

The phone says that one of its alarms rings, the band shows its alarm page and vibrates, and what is done on the wrist goes back to the phone. All of this was read in the program of firmware 3.2.7 and hasn't been tried on a band. The official app does it only on Xiaomi's own phones.

`Schedule.16` = `{1 action u8 *req*, 2 {1 id u32 *req*, 2 time s u32, 3 label string} *req*}`.

**The phone sends:**

| Action | The band |
|---|---|
| 0 | Shows the alarm page and vibrates, for 60 s at most. The page has the time of day and the two buttons "Adiar" and "Desativado". It shows neither the label nor the time of the alarm. |
| 2 | Says "Adiado por 10 min" for 3 s and closes the page. The ten minutes are fixed text: the band rings no more for this alarm. |
| any other (1 is used) | Closes the page. |

**The band sends** the same message with the same id and time, once:

| Action | What happened |
|---|---|
| 1 | "Desativado" was pressed. |
| 2 | "Adiar" was pressed, the screen went dark, **or nobody touched it for 60 s**. The three look the same. |

- Closing doesn't look at the id. **It also closes an alarm of the band's own** that happens to ring, because they share one page. So send it only while the ring you asked for can still be on.
- The page keeps the screen on for all of the 60 s. So a screen that goes dark before that is somebody's doing, such as a hand laid over it.
- A new ring while the page is up replaces it and starts the 60 s again. After a page that ended by itself, wait 5 s, until its 3 s of "Adiado" are over.
- Nothing comes back when something else takes the page away, such as a workout that begins.
- It is turned down in the power saving mode, during an update and before the band is paired. A band that doesn't know the message answers with status 1.
- The alarm page has the first place among the band's pages, so a notification that arrives waits under it.

**What the app makes of it** (`AlarmOnWrist`): it rings again each minute for as long as the phone does, up to ten times, and takes a "put off" as the person's only when it came before the last second of the 60. When the phone goes on after that, as an alarm with no snooze left does, the wrist rings again too: nothing else would wake whoever put it off. It leaves the band alone when one of the band's own alarms may ring at that time (`Alarms.mayRingNear`). That one of the phone's alarms rings isn't something Android tells. Samsung's clock says it itself (`SamsungClock`); for the others `AlarmSigns` joins the sound, the clock app's notification and the time of the next alarm.

---

## 4. System `2/42` and settings

### 4.1 `2/42`: misc setting changed on the band

`2/42` is band→phone. Its body is `System.35` = **MiscSettingSet**, the same message the phone writes with 2/15. A test Band 10 sent `4{35{3{1:0}}}`: **WearingMode = 0, "band" (worn on the wrist)**. The other modes are 1 = pebble/clip and 2 = necklace (Band 10 accessory modes). The band reports the mode at connect and when it changes. **No reply is expected.**

MiscSettingSet (`System.35`) is written with 2/15 and read with 2/14 `System.34 {1 setting}` (setting 2 = DND sync):

| # | Sub-message | Meaning |
|---|---|---|
| 1 | `{1 wakeScreen, 2 onlyWhenPhoneLocked, 3 onlyWhenWorn}` | Notification behaviour. Each is a u32: 0 = leave unchanged, 1 = on, 2 = off. |
| 2 | `{1 enabled u32 0/1}` | Sync DND with the phone |
| 3 | `{1 mode u32}` | Wearing mode (above) |
| 4–9 | bool / u32 messages | Meanings not known |

### 4.2 Settings-screen reference

System settings use type 2 with the body in `Command.4`. Monitoring settings use type 8 with the body in `Command.10` (Health).

| Setting | Get | Set | Field | Structure / values |
|---|---|---|---|---|
| DND state push (phone→band) | — | 2/23 | System.11 | `{1 status}`: 0 = DND on, 2 = off. Sent when the phone's DND changes. Not yet confirmed on hardware. |
| DND sync toggle | 2/14 (`34 {1:2}`) | 2/15 | System.35.2 | `{1 enabled 0/1}` |
| Band's own DND schedule | — | — | | No command known: a Band 10 has it only in its own menu ([spec-band-menu.md](spec-band-menu.md)). 2/64 `System.45 {1:1}` is related to DND; purpose not known. |
| Raise to wake | 2/24 | 2/25 | System.7 | `{1 mode, 2 start Time, 3 end Time, 4 sensitivity}`. Mode: 0 = all day, 1 = scheduled, 2 = off (3 also exists). Sensitivity is 0–2. A test Band 10 never answers 2/24: it has this only in its own menu ([spec-band-menu.md](spec-band-menu.md)). |
| Language | — | 2/6 | System.20 | `{1 code}`: lowercase locale such as `en_us`, `en_in`, `pt_pt`. Send the phone locale. Firmware 3.2.7 doesn't answer (static reading). |
| 12/24-hour | — | 2/3 (clock set) | System.4 field 4 | `isNot24hour` bool, inside the Clock message ([transport.md](transport.md) §4) |
| Units (metric/imperial) | — | — | | No command known. The temperature unit is weather pref 10/10. |
| Display items (app list) | 2/29 | 2/30 | System.10 | `{1 repeated {1 code, 2 name, 3 disabled, 4 isSettings u32, 5 u32 = 1, 6 inMoreSection}}`. Send all items, enabled ones first in order. See [spec-display-layout.md](spec-display-layout.md). |
| PIN (screen lock) | 2/9 | 2/21 | System.19 | `{1 state, 2 PIN string, 3 locked now}`. State: 1 = off, 2 = on, 3 = on and required. What a Band 10 makes of it: §4.3. |
| Wearing mode | 2/42 (push) | 2/15 | System.35.3 | §4.1 |
| Heart-rate monitoring | 8/10 | 8/11 | Health.8 | `{1 disabled bool, 2 interval u32 (0 = smart, 1/10/30 min), 3 highAlarm bool, 4 highThreshold bpm (100–150 in steps of 10), 5 {1 advanced bool}, 7 u32 = 1, 8 {1 lowAlarm bool, 2 lowThreshold 40/45/50}, 9 breathingScore, 10 irregularRhythm, 11 sleepRespRate}`. Fields 9–11: 0 = unsupported, 1 = on, 2 = off. |
| SpO2 monitoring | 8/8 | 8/9 | Health.7 | `{1 allDayCapable u32, 2 mode (0 = off, 1 = sleep only, 2 = all day), 3 interval min (10/30; 0 on plain-switch models), 4 {1 lowAlarm bool, 2 threshold 90/85/80}}`. What a Band 10 makes of it: [spec-band-settings-extra.md](spec-band-settings-extra.md) §10. |
| Stress | 8/14 | 8/15 | Health.10 | `{1 allDay bool, 2 {1 relaxReminder bool, …}}` |
| Standing reminder | 8/12 | 8/13 | Health.9 | `{1 enabled, 2 start HM, 3 end HM, 4 dnd, 6 dndStart, 7 dndEnd}` |

An answer without a status doesn't mean the band took the value. A Band 10 (fw 3.2.7) answers a high heart-rate limit of 105, 115, 125, 135 or 145 without one and keeps the old one; 100, 110, 120, 130, 140 and 150 are kept. Mi Fitness offers only these six. By the band's program that answer is a no, told in its own way: [spec-band-settings-extra.md](spec-band-settings-extra.md) §10.

### 4.3 The PIN of a Band 10

Read in the program of firmware 3.2.7, **not yet seen on a wrist**.

**There is no switch.** The band locks because it has a PIN, and never without one. It locks as it leaves the wrist, and again each time its screen goes off while it's off the wrist. Back on the wrist it stays locked until the PIN is typed.

**2/9** answers `{1: 1}` when there is no PIN and `{1: 2, 3: 0 or 1}` when there is one. Field 3 says whether the band is locked now. State 3 and the PIN itself are never told.

**2/21** does one of two things, and always answers with `Command.100`:

| Message | What the band does | Status |
|---|---|---|
| State 1 | Deletes the PIN, opens if it was locked and forgets the wrong tries. The same yes when there was no PIN | 0 |
| Any other state, with a text in field 2 | That text is the PIN from now on, whatever its length. The PIN it had isn't asked for | 0 |
| Any other state, with field 2 empty or missing | Nothing | 3 |

- So a message that carries only the state deletes the PIN when it says "off" and is turned down when it says "on".
- **Only ever send six digits.** The keys on the wrist type exactly six, and a PIN of any other kind could never be typed.
- A changed PIN is done with the band's yes: no answer tells which one it has.
- Wrong tries on the wrist: from the fifth on it waits 1 min after each, 5 min at the tenth and 10 min after that.

In the app: `BandPin` (`:protocol`) writes the two messages, and `features/BandPins.kt` sends them and follows how each ended. The PIN goes into the message and nowhere else: no state, history, log, diagnostic report or backup has it. `DeviceSettings.parse` drops field 2 of a reply, for other models may tell it. Those keep a switch, whose message carries only the state (`OffWristLock.withEnabled`).

For every set, read back with the matching get. The band answers a set with the same type and subtype, and each command says yes and no in its own way: a `Command.100` status (0 = ok, 1 = unsupported, 3 = turned down) from only a few, and a body from most ([spec-message-formats.md](spec-message-formats.md) §3). When writing, keep the raw bytes the band sent and change only the fields the user touched, so fields that aren't modelled survive.

---

## Open questions to check on the band

1. Does a band do with its locations what §1.6 read in the program: a 10/6 replaces the list, ten fit, and the name at the top of the weather page opens all of them?
2. Which hour does hourly forecast entry 0 cover?
3. Does the Band 10 show the air pressure, or a height worked out from it?
4. What do Music field 3 and MediaKey key 2 mean?
5. Does an alarm for working days stay quiet on a holiday that a 17/6 gave the band?
6. Where are distance units set? No line of a Band 10's own menu has them ([spec-band-menu.md](spec-band-menu.md) §3).
7. Does a Band 10 open with a PIN that the phone gave it, and does 2/21 with state 1 open one that is locked (§4.3)?
