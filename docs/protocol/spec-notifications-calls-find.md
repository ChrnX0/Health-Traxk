# Notifications, calls, find band / find phone, silent mode

**Confirmed on a Band 10** (fw 3.2.7): notifications sent with 7/0, including the "Open on phone" button; incoming calls with reject and mute; the call quick-reply flow (7/12, 7/13, and the 7/2 that follows it); the band's status echo for 2/18. Everything else here is **not yet confirmed on hardware** unless a section says otherwise.

Notation:
- `T/S` means `Command.type = T`, `Command.subtype = S`.
- "phone → band" and "band → phone" give the direction.
- All messages are proto2. Send fields whose value is zero or empty explicitly where noted, because the band may check that the field is present.
- Transport, login and channel framing are in [transport.md](transport.md). Protobuf commands go on channel 1, encrypted (opcode 2).

## 0. Command fields used here

| Command field | Type | Used by |
|---|---|---|
| 1 | uint32 type | all |
| 2 | uint32 subtype | all |
| 4 | System | find band, find phone, silent mode, DND (type 2) |
| 9 | Notification | notifications, calls, canned replies, icons (type 7) |
| 24 | DataUpload | icon upload handshake (type 22) |
| 100 | uint32 status | 0 = success in some acks from the band |

## 1. Notifications (type 7)

### 1.1 Subtypes of type 7

| Subtype | Label | Direction | Notification field used |
|---|---|---|---|
| 0 | NOTIFICATION_SEND | phone → band | 3 (`Notification2`) |
| 1 | NOTIFICATION_DISMISS | both | 4 (`NotificationDismiss`) |
| 2 | CALL_REJECT | band → phone | none |
| 5 | CALL_IGNORE (mute) | band → phone | none |
| 6 | SCREEN_ON_ON_NOTIFICATIONS_GET | phone → band (empty); band → phone (answer) | 7 (bool) |
| 7 | SCREEN_ON_ON_NOTIFICATIONS_SET | phone → band | 7 (bool) |
| 8 | OPEN_ON_PHONE | band → phone | 2 (`NotificationId`) |
| 9 | CANNED_MESSAGES_GET | phone → band (request); band → phone (answer) | 8 (request flag), 9 (`ReplyMsg`) |
| 10 | adds quick replies | phone → band | 9 (`ReplyMsg`); the answer has field 11: 0 = done, 1 = one of them couldn't be added, 2 = no `ReplyMsg` in it |
| 11 | deletes quick replies | phone → band | 10 `{1: uint32, not known, 2: repeated uint32 position, from 1}`; the answer has field 11 = 0 |
| 12 | CANNED_MESSAGES_SET | phone → band | 9 (`ReplyMsg`) |
| 13 | CALL_REPLY_SEND (SMS quick reply) | band → phone | 12 (`NotificationReply`) |
| 14 | CALL_REPLY_ACK | phone → band | 13 (uint32 status) |
| 15 | NOTIFICATION_ICON_REQUEST | both (see 1.4) | 14 phone → band, 15 band → phone |
| 16 | NOTIFICATION_ICON_QUERY | band → phone | 16 (`NotificationIconPackage`) |

What 10 and 11 do was read in the program of firmware 3.2.7 and never tried: the app writes the whole list with 12. That firmware lets 3 and 4 in too and has no function for them, so nothing answers.

### 1.2 Message `Notification` (Command field 9)

| # | Name | Type | Notes |
|---|---|---|---|
| 2 | openOnPhone | NotificationId | band → phone, with 7/8 |
| 3 | notification2 | Notification2 | wrapper for a new notification or call, with 7/0 |
| 4 | notificationDismiss | NotificationDismiss | 7/1, both directions |
| 7 | screenOnOnNotifications | bool | 7/6 answer, 7/7 set |
| 8 | cannedRequest (unknown8) | uint32 | phone sets 1 when it sends 7/9 |
| 9 | cannedMessages | ReplyMsg | 7/9 answer, 7/12 set |
| 12 | notificationReply | NotificationReply | 7/13 |
| 13 | notificationReplyStatus | uint32 | 7/14: 0 = success, 1 = failure |
| 14 | iconReply | NotificationIconPackage | phone → band, 7/15 |
| 15 | iconRequest | NotificationIconRequest | band → phone, 7/15 |
| 16 | iconQuery | NotificationIconPackage | band → phone, 7/16 |

`Notification2` has only one field: 1 = `Notification3`. The extra wrapping is required.

### 1.3 Sending a notification: 7/0, `Notification3`

Status: confirmed on a Band 10.

| # | Name | Type | Required? | Value |
|---|---|---|---|---|
| 1 | package | string | yes | Source app package, e.g. `com.whatsapp`. Use the companion app's own package if unknown. The band uses it to look up the icon. |
| 2 | appName | string | **yes** | App label shown on the band. Always send it, with a fallback such as `"UNKNOWN"`, because the band may show nothing without it. |
| 3 | title | string | yes, may be `""` | Sender or conversation name. Prefer the sender and fall back to the title. |
| 4 | unknown4 | string | send `""` | Always sent empty. Meaning unknown (maybe subtitle or category). |
| 5 | body | string | **yes, may be `""`** | Message text. The band may show nothing without a body, so always send it, even if empty. |
| 6 | timestamp | string | yes | Local wall-clock time as `yyyyMMdd'T'HHmmss`, e.g. `20261113T142530`. No zone or offset. Use the notification's post time. |
| 7 | id | uint32 | yes | The phone's handle for this notification. The band returns it on dismiss and open. Values must be unique and stable while the notification is live. |
| 8 | isCall | bool | calls only | `true` for an incoming call (see §2). Leave unset for normal notifications. |
| 11 | repliesAllowed | bool | calls only | Shows quick SMS replies on the call screen. It does nothing for normal notifications (§1.6). |
| 12 | key | string | optional | The Android `StatusBarNotification.getKey()` string, shaped `user|package|id|tag|uid` (e.g. `0|com.foo|123|null|10234`). Needed for "open on phone". |
| 13 | openOnPhone | bool | optional | `true` shows an "Open on phone" button. Only works when `key` is set. |

No known field of 7/0 selects a vibration pattern ([spec-vibration.md](spec-vibration.md) §6).

How to implement:
- Use your own positive, increasing `int` counter for `id`, not Android's notification id, which may be negative or reused. Keep a map `id → (package, key, sbn key)`, bounded at about 128 entries, for dismiss and open.
- Keep a list of about 32 recently sent package names. The band truncates package names when it sends them back (see 1.4 and 1.5).
- Apply your own text rules (strip control characters, transliterate if needed) before filling title and body.
- Whether the band answers 7/0 with a `status` ack is not yet confirmed on hardware. If one arrives, accept and ignore it; don't treat it as unknown.

**Size limits: not yet confirmed on hardware.** Suggested:
- truncate the body to about 512 UTF-8 bytes and the title and app name to about 64 bytes, on code-point boundaries;
- the whole Command must fit one channel-1 message (the negotiated max packet size is about 64 KB, so this is not a real limit);
- the band display is 212×520, so long text is cut by the UI anyway.

**Emojis.** Read in the program and the files of 3.2.7, and in what the official app sends; never seen on a wrist.
- The band's fonts have almost no emoji. A character that they lack is drawn as an empty rectangle. So are U+FE0F and the colours of the skin: "❤️" sent as it is shows two rectangles. U+200D is in the fonts and shows nothing.
- The band has pictures of its own (32×32) for 100 emojis. Each has a code from U+A001 to U+A064, and every font turns to them for a code that it lacks, in letters of 20 to 40 px. The order is the one of `DRAWINGS` in `WristText.kt`: ❤ is U+A001, ☀ U+A050, 🚀 U+A064. The picture of ✔ (U+A015) is dark grey on black.
- The official app puts the code in the place of each of those emojis, and only in the title and the body of a notification. All the others go as they are, so they show as rectangles.
- Which letter sizes the call screen, the music, the calendar and the contacts use isn't known, so nobody knows whether the pictures show there.

What this app does, in every text that it sends to be read on the wrist (`WristText`, `Context.wristText`):
- In the title and the body of a notification an emoji with a picture goes as its code. Anywhere else it goes as a letter that the fonts have and that looks like it, such as ♥ or ★.
- Any other emoji goes as such a letter or, in the text of a notification and in events, by its short name in the language of the app: "Parabéns! 🎂🎈" becomes "Parabéns! [bolo, balão]". In names and titles it is left out, unless there is nothing else to read. The switch **Emojis by name** leaves the names out everywhere.
- Arrows, boxes and mathematical signs that the fonts lack stay as they are: their rectangle tells that there is something there.
- Not converted: quick replies, whose text is what the SMS says, and what can be changed on both sides (alarms, tasks, vibrations) or comes back as a key (exercises of the band app Traxk).

### 1.4 App icons

The band caches one icon per package. When it shows a notification from a package with no cached icon, it starts the flow below. Exactly when the band asks (first notification only, or also after a cache flush or firmware update) is not known. The icon must be stored on the band, because it cannot be put in the notification itself.

| Step | Direction | Command | Payload |
|---|---|---|---|
| 1 | band → phone | 7/16 | `iconQuery` (field 16) = `NotificationIconPackage{1: package}`. **The package may be truncated.** |
| 2 | phone → band | 7/15 | `iconReply` (field 14) = `NotificationIconPackage{1: full package}`, only if the phone has an icon. If it doesn't, send nothing; the band keeps its generic icon. |
| 3 | band → phone | 7/15 | `iconRequest` (field 15) = `NotificationIconRequest`, see below. |
| 4 | phone → band | 22/0 | `DataUpload{1: DataUploadRequest{1: type = 50, 2: md5 (16 bytes) of raw pixels, 3: size in bytes}}` |
| 5 | band → phone | 22/0 | `DataUpload{2: DataUploadAck{1: md5, 2: errno, 4: resumePosition, 5: chunkSize}}`. If `errno != 0`, abort. If `chunkSize` is absent, use 2048. |
| 6 | phone → band | channel 2 frames | The upload blob, see below. |

`NotificationIconRequest` fields:
- 1 = status (uint32). Only 0 means "go ahead"; ignore the request otherwise.
- 2 = pixelFormat (uint32).
- 3 = size (uint32). The icon is a square, `size × size` pixels.

Pixel formats (raw pixels, row-major, top-left first, no header or compression):

| Value | Format | Bytes per pixel | Layout |
|---|---|---|---|
| 0 | RGB565 LE | 2 | `r5 g6 b5` packed into a u16, little-endian |
| 1 | RGB565 BE | 2 | the same u16, big-endian (byte order not yet confirmed on hardware) |
| 2 | XRGB8888 LE | 4 | ARGB int written little-endian (B, G, R, A byte order) |
| 3 | ARGB8888 LE | 4 | the same as 2, with alpha used |
| 7 | ARGB8565 LE | 3 | RGB565 u16 LE followed by one alpha byte |
| 8 | ABGR8565 LE | 3 | the same as 7 with R and B swapped in the u16 |

Which `pixelFormat` and `size` the Band 10 asks for is not yet confirmed. Log the first request and support all six.

**Upload blob (bulk-data channel 2, opcode 1 = plaintext, not encrypted):**
1. Build `inner = 0x00 | type u8 (50) | md5[16] | totalLen u32 LE | pixels[resumePosition..]`.
2. Build `blob = inner | crc32(inner) u32 LE`, using standard CRC-32 (zlib).
3. Split `blob` into parts of `chunkSize − 4` bytes each.
4. Send each part as `partCount u16 LE | partIndex u16 LE (1-based) | part bytes` in its own channel-2 DATA frame. Each frame is acked by the transport as usual.

Treat the upload as done once the last part is sent. Whether the band confirms completion is not yet confirmed.

How to implement:
- Run one upload at a time across the whole app, shared with watchface and firmware uploads.
- Remember the package from step 1 or 2, because step 3 does not repeat it.
- If the queried package is truncated, match it by prefix against the recent-package list (§1.3).
- Render the app icon with `PackageManager.getApplicationIcon` scaled to `size`.
- Default to a transparent background where the format has alpha.

### 1.5 Dismissal sync

**Phone dismissed → band: 7/1.** Send `notificationDismiss` (field 4) = `NotificationDismiss{1: repeated NotificationId}`.

`NotificationId` fields:

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | uint32 | the `id` sent in 7/0 |
| 2 | package | string | the package sent in 7/0 (band → phone copies may be truncated) |
| 4 | key | string | optional; the `key` sent in 7/0 if there was one; the band may send `""` |

If the phone no longer knows the package for an `id`, skip the dismiss; the band will age it out. Several ids may be batched in one message.

**Band dismissed → phone: 7/1, the same message.** It can list several `NotificationId`s, for example when the user taps "clear all". For each one, look up the `id` and cancel the phone notification with `NotificationListenerService.cancelNotification(sbnKey)`. Make this a user setting ("remove on phone when removed on band"). No reply is sent.

**While the band is out of reach** nothing is kept for it: not by the band, not by Android. The app keeps both ways of missing something and settles them right after the login:
- What was dismissed on the phone meanwhile goes first, up to 10 ids in one 7/1.
- Then what came meanwhile and is still on the phone: at most the 5 newest of the last hour, the oldest of them first, each judged again by the user's rules.

The phone takes up to about 90 seconds to notice that the band is gone, and until then every write looks fine. What tells the two apart is the acknowledgement of each DATA frame ([transport.md](transport.md)): what the band never acknowledged when the link ends counts as missed. How a real band shows several notifications that arrive in a row is **not yet confirmed on hardware**.

**While the app is closed** (an update, or Android taking it down) the band goes on showing what it got. The app writes down, outside the backup, the `id`, package and key of what is there, a hash of its text but never the text, what still has to leave it and what was waiting for it. Once Android hands it the notification shade again (`onListenerConnected`), what is gone from the shade leaves the band, and what came meanwhile goes to it under the same limits as above. Repeats asked for by a rule end with the app.

**The app's own daily questions** follow the same path. Asked out of reach, a question goes to the band when it is back, up to 3 hours after its hour. Answered in the app, deleted or turned off, it leaves the band and the phone.

### 1.6 "Open on phone" (band → phone)

7/8 carries `openOnPhone` (field 2) = `NotificationId{1: id, 2: package (maybe truncated), 4: key}`. The band only offers this if 7/0 had `key` and `openOnPhone = true`.

How to implement: look up the `id` and fire the notification's `contentIntent`. No reply is sent.

**The page only opens with a band registered with Android** (`CompanionDeviceManager`). Seen on an Android 17 emulator, with the screen on and off: without an association, `PendingIntent.send` from the app in the background looks fine and opens nothing (`BAL_BLOCK` in logcat); once there is one, the same press opens the other app at once, and wakes the phone. Neither a foreground service, nor the access to the notifications, nor `MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS` is enough. An intent that isn't a page (`PendingIntent.isActivity`, Android 12) works either way. So the app sends `openOnPhone = true` only for what would open.

**Reply actions for normal notifications (e.g. a chat reply): not supported.** Tested on a Band 10 (fw 3.2.7): with `repliesAllowed` (field 11) set on chat notifications, the band showed only dismiss and "Open on phone", and sent nothing new. Field 11 only works for calls. Message replies need a band app of their own.

### 1.7 Canned replies (the quick SMS replies for calls)

`ReplyMsg` fields:
- 1 = minReplies (uint32);
- 2 = reply (repeated string);
- 3 = maxReplies (uint32).

| Action | Command | Payload |
|---|---|---|
| Read from band | phone → band 7/9 with `cannedRequest` (field 8) = 1 | band → phone 7/9 with `cannedMessages` (field 9) = `ReplyMsg` |
| Write to band | phone → band 7/12 | `cannedMessages` = `ReplyMsg{min, replies, max}` |

How to implement:
- Read the list on every connect, to learn `min` and `max`. `max = 0` means the feature is unsupported.
- Write between `min` and `max` replies. Pad up to `min` with a placeholder such as `"-"`, and drop anything beyond `max`. Up to 16 slots is plenty.
- These replies are offered on the call screen only (§1.6).
- The band answers a write with 7/12 and a code in Notification field 11: 0 when it stored them all *(seen)*, 1 when some of them didn't go in, 2 when none did. There is no status. 1 and 2 were read in the program of firmware 3.2.7. With 1 the app goes by the list it reads back, and 2 is a no.

### 1.8 Screen on for notifications (same service)

- 7/6 with an empty Notification field: the band answers 7/6 with field 7 (bool).
- 7/7 with field 7 sets it. The answer is an empty Notification field. By the program of firmware 3.2.7 the band never says no.
- In the app: `SettingKind.SCREEN_ON_NOTIFICATIONS`, a switch in Alerts that shows once the band has answered 7/6. **Not yet confirmed on hardware.**

Related misc settings are in §5.

### 1.9 Live notices (7/0 with `Notification3` field 14)

A notice that changes in place on the phone (a delivery, a download, a score) goes as one card that is renewed quietly. Everything about the band here was read in the program of firmware 3.2.7 and **has not been seen on a wrist**.

Field 14 is a message (version 1, the one used; field 15 is a version 2 that the app does not send):

| Field | Meaning |
|---|---|
| 1 | layout: 1 to 4. 3 and 4 have a line over a bar, the others two lines of text |
| 2, 3 | title and text, each a message with the string in field 1. The band reads both without looking whether they came |
| 4 | the line over the bar: string (1) and colour (2, ARGB with A = FF, or it is black on black) |
| 5 | the bar: kind (1), percent (2), colour (3) |
| 6 | "update": renewed with no pop-up and no vibration |
| 7 | order number. **Never send it**: what comes later with a smaller one is ignored |

- Layouts 3 and 4 without the line, its colour and the bar make the firmware use a null pointer.
- A card takes the place of the one with the same id and package.
- Each renewal closes the card's open page, so the app renews rarely: 5 s in navigation, 30 s for words, 60 s for numbers. At most 5 cards at once.
- A card dismissed on the wrist is the proof that the band shows them: it takes the "being tested" seal off the switch.
- In the app: `Alerts.live`, `LiveReading`, `LiveNotices`, and the switch **Live notifications** (off by default).

## 2. Calls

Status: incoming call, reject and mute are confirmed on a Band 10.

### 2.1 Incoming call: 7/0 with these `Notification3` values

| # | Value |
|---|---|
| 1 package | `"phone"` (literal string, not a real package) |
| 2 appName | `"phone"` |
| 3 title | contact name, or the number, or `"?"`; for a call of another app, who calls there; must not be empty |
| 4 unknown4 | `""` |
| 5 body | phone number, or `"?"`; for a call of another app, the name of the app; must not be empty |
| 6 timestamp | now, in the same format as §1.3 |
| 7 id | `0` (fixed) |
| 8 isCall | `true`, which switches the band to its call screen (reject / mute and the call vibration pattern) |
| 11 repliesAllowed | `true` only if there is something to pick: a text, for a known number and with `SEND_SMS`, or the "Answer call" entry (§2.3) |

No key and no openOnPhone. Outgoing calls are not sent to the band at all.

**A call of another app.** Android tells the app only of the phone's own calls. That WhatsApp or Telegram rings is known from the notice they put up (`features/AppCall.kt`).
- It rings when the notice has the style of a call (`CallStyle`) with the type *incoming* or, without that style, the category `call` and a full-screen intent. WhatsApp's also has the flag of a group's summary ([seen on a Galaxy S24 Ultra](https://github.com/ThoreKoritzius/fitbit-air/pull/79)), so that flag says nothing here.
- Who calls is in the title: in the style of a call Android itself writes the caller's name there (`CallStyle.fixTitleAndTextExtras`, read in Android 14, 15 and 17).
- *Reject* and the "Answer call" entry press the notice's own buttons. Without the style nobody can tell which button is which: *reject* then only mutes, and no answer is offered. One that opens a page of the app is offered only with the band registered with Android (§1.6).
- An app may also hand its call to Android's Telecom. Then the phone's state is RINGING too, without a number, and `endCall()` and `acceptRingingCall()` do nothing for it (seen on the Android 17 emulator). It is the same call, told twice.
- The band has room for one call (id 0), and buzzes with each new screen. `protocol/rules/RingingCalls.kt` says which call it shows: the phone's own first, then the app's that began last. When that one is over, the other comes back if it still rings. A call without a number waits 1 s for its number, or for the app that it belongs to.

How the real band shows an app's name in the place of the number is **not known**.

### 2.2 Call answered, ended or missed (phone → band)

For any state other than "incoming" or "outgoing", send 7/1 with `NotificationDismiss{NotificationId{1: 0, 2: "phone"}}`. This includes answered on the phone, ended, rejected elsewhere, and missed. The band then closes its call screen.

No in-call timer message is known.

How to implement: listen to `TelephonyCallback` (API 31+) or `PhoneStateListener`.
- RINGING: send 2.1.
- OFFHOOK or IDLE after RINGING: send 2.2.
- Make sending 2.2 idempotent.

In the app (`features/CallAlerts.kt`) the states come from the `PHONE_STATE` broadcast. Android sends it twice for every state: once without the number and, to an app that may read the call log, once with it. For a hidden number that is `""`.

**A band out of reach, or the app closed, while the phone rings.** Nobody repeats what was missed, and the band keeps its call screen until 2.2 comes. So:
- after every login, before anything else, the app tells the band what the phone is doing by then: 2.1 for a call that rings, 2.2 for one that is over;
- `shared_prefs/calls.xml`, which stays out of the backup, says which bands have a call screen of ours. 2.2 goes only to them, also after the app was closed;
- when the app starts, it asks Android. Whoever registers a `PhoneStateListener` is told at once the state and, with `READ_CALL_LOG`, the number (`TelephonyCallback` never tells the number). With two SIM cards that is the state of the main one, so the app takes the state from `TelephonyManager.callState`. A call on the other card shows "?".

What a real band does with its call screen when the link falls is **not known**.

### 2.3 What the band sends when the user acts

| Band button | Command | Payload | Expected phone reaction |
|---|---|---|---|
| Reject | 7/2 | field 2, with id 0: it names no call | Turn down the ringing call and no other: see "Turning down only the call that rings" below. Then send 2.2. |
| Mute / ignore | 7/5 | the same as 7/2 | Silence only the ringer and keep the call ringing: see "Muting the ringer" below. |
| Quick reply (SMS) | 7/13 | `notificationReply` (field 12) = `NotificationReply`, see below | Send the SMS, reject the call, then answer with 7/14. |
| Accept | none | The band has no accept command. The Band 10 has no mic or speaker. | See "Answer from the band" below. |

`NotificationReply` fields:
- 1 = unknown1 (uint32, observed 1);
- 2 = message (string, the chosen reply text);
- 3 = unknown3 (uint32, observed 1);
- 4 = number (string, the caller's number).

After a 7/13 reply:
1. Send the SMS to `number` with `SmsManager`.
2. Turn down the ringing call.
3. Send 7/14 with `notificationReplyStatus` (field 13) = 0 on success or 1 on failure.

Ack after the `SmsManager` sent-intent fires. How long the band waits for 7/14, and what it shows on timeout, is not known. If `number` or `message` is missing, ack 1 at once. The band sends back the body of 2.1, so the number of a hidden caller comes as "?", which counts as missing.

**Answer from the band.** OpenMemeBand adds an "Answer call" entry to the canned replies (7/12). A 7/13 with that text answers the call with `TelecomManager.acceptRingingCall()`. Seen on a Band 10: after any quick reply the band itself sends 7/2 (reject) about 60 ms later, so the phone ignores the one 7/2 that comes within 5 s of a quick reply it could act on. Moving the answered call to the speaker from a companion app doesn't work on Android 17 (`setCommunicationDevice` returns true but the call stays on the earpiece, because the dialer owns the route). It would need an `InCallService` bound through `MANAGE_ONGOING_CALLS`, i.e. the companion-device watch profile.

**Turning down only the call that rings.** `TelecomManager.endCall()` (API 28+, needs `ANSWER_PHONE_CALLS`) [rejects a single ringing call, but ends the active call first when there is one](https://developer.android.com/reference/android/telecom/TelecomManager#endCall()). So the app:
- does nothing on a 7/2 when the phone says that nothing is ringing: the band may still show the call screen of a call that was answered on the phone;
- in the middle of another call, presses "Decline" on the phone app's own incoming-call notification (`Notification.EXTRA_DECLINE_INTENT`, needs notification access). Without that button the second call is left ringing. Whether Samsung's phone app has it is **not confirmed**; the log says `The phone app offers no way to decline` when it doesn't.

Rejecting any call by itself also needs the `InCallService` above (`Call.reject`).

**Muting the ringer.** `TelecomManager.silenceRinger()` is for the dialer and for system apps, so the app mutes `STREAM_RING` and gives the sound back once the call is over (`features/Ringer.kt`, the only place that touches the ringer). What Android 17 does was measured on its emulator and is **not confirmed on a phone**:
- `ADJUST_UNMUTE` on a phone on vibrate or on silent puts it on normal: from then on it rings aloud. So the app gives the sound back only on a phone that is on normal. When the phone goes from vibrate or silent back to normal, Android lifts the mute by itself;
- on vibrate or on silent the ring stream is at 0 and a mute changes nothing, so the app mutes only a ringer that has a sound;
- with Do Not Disturb on, `AudioManager.ringerMode` says "silent" to every app, whatever the phone is on. `Settings.Global.MODE_RINGER` still has the real mode;
- the mute outlives the app that asked for it. The app writes it down in `calls.xml` before it mutes, and undoes it at its next start if the call is over by then.

A phone that vibrates for a call goes on vibrating: only `setRingerMode(SILENT)` stops that, and it switches Do Not Disturb on.

## 3. Find band (phone makes the band vibrate): 2/18

| Direction | Command | Payload |
|---|---|---|
| phone → band, start | 2/18 | `System{5: findDevice = 0}` |
| phone → band, stop | 2/18 | `System{5: findDevice = 1}` |
| band → phone | 2/18 | `System{5: findDevice}`. Sent when the user dismisses the alert on the band ("found it"); the value seen is 1. |

The band answers the phone's 2/18 with a status-only echo (confirmed on a Band 10). Treat it as an ack.

How to implement:
- On start, send `findDevice = 0`. Write the 0 explicitly, because it is proto2.
- Show a "Stop" button that sends `findDevice = 1`.
- When the band sends 2/18 itself with a System body, mark the search as finished in the UI. Don't reply.
- How long the band keeps vibrating without a stop command is not known.

Hold back find-band until login is complete. Commands sent before then can break the handshake.

## 4. Find phone (band asks the phone to ring): 2/17

| Direction | Command | Payload | Meaning |
|---|---|---|---|
| band → phone | 2/17 | `System{5: findDevice = 0}` | start ringing |
| band → phone | 2/17 | `System{5: findDevice ≠ 0}` (1 seen) | stop: the user cancelled on the band |
| phone → band | 2/17 | `System{5: findDevice = 1}` | stop: the user found the phone and stopped it on the phone, so the band closes its "finding" screen |

The band may also send 2/17 with no System field. Ignore that.

How to implement:
- On start, play a loud ringtone on the alarm stream at full volume, overriding silent and DND, and vibrate.
- Show a full-screen-intent notification with a "Found it" button. That button stops the ringing and sends the 2/17 stop above.
- On a stop from the band, just stop ringing. Don't echo a stop back.
- The phone sends no ack for a start.
- Add a safety timeout (e.g. 60 s), because the band's own timeout is not known.
- **Android 17 and an app nobody opened.** After the phone restarts, the app's service comes back by itself, and until someone opens the app Android 17 ignores what it does to volume and ringer, with no error: raising the alarm volume here, the ringer (§5.1), a call's ringing (§2.3) and the music's volume. The sound itself does play, because the app holds `BLUETOOTH_CONNECT`. An app that may set exact alarms is let through, so the manifest asks for `USE_EXACT_ALARM`, which Android grants at the installation. Read in Android's own code (`HardeningEnforcer.java` and `Tracks.cpp`, branch `android17-release`) and in [its guide](https://developer.android.com/about/versions/17/changes/bg-audio); **not yet tried on a phone**. Google Play accepts that permission only from alarm and calendar apps.

## 5. Phone silent mode and DND (System, type 2)

### 5.1 Phone silent mode (the "mute phone" toggle on the band)

| Direction | Command | Payload |
|---|---|---|
| band → phone | 2/43 (GET) | `System{36: PhoneSilentModeGet{1: 1}}` asks for the current phone state |
| phone → band | 2/44 (SET_FROM_PHONE) | `System{37: PhoneSilentModeSet{1: PhoneSilentMode{1: silent bool}}}` |
| band → phone | 2/45 (SET_FROM_WATCH) | the same structure as 2/44; the user toggled it on the band |

How to implement:
- Answer every 2/43 with 2/44. This is an unprompted request from the band (see §6).
- On 2/45, set the ringer mode: silent (or vibrate, as a user choice) when `silent = true`, normal when false. Changing silent mode needs notification-policy access (`ACCESS_NOTIFICATION_POLICY`).
- Whether the band accepts an unsolicited 2/44 when the phone's ringer changes on its own is not yet confirmed on hardware. It is likely harmless.

### 5.2 Band DND and DND sync

Status: not yet confirmed on hardware.

| Item | Command | Payload | Notes |
|---|---|---|---|
| DND state | 2/23 (possibly 2/34) | `System{11: DoNotDisturb{1: status}}`, where status 0 = enabled and 2 = disabled | The subtype and direction are not confirmed. Firmware 3.2.7 lets 2/23 in, but no handler for it was found. See also [spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.2. |
| DND sync toggle, read | 2/14 | `System{34: MiscSettingGet{1: setting = 2}}`, where 2 = dndSync | Firmware 3.2.7 answers `{2: {1: 0}}`, always 0 |
| DND sync toggle, write | 2/15 | `System{35: MiscSettingSet{2: DndSync{1: enabled 0/1}}}` | Firmware 3.2.7 says yes and stores 0, whatever was asked |
| Misc notification settings | 2/15 | `MiscSettingSet{1: MiscNotificationSettings{1: wakeScreen, 2: onlyWhenPhoneLocked, 3: onlyWhenWorn, 4: whenWristDown}}`, each 0 = leave unchanged, 1 = enable, 2 = disable (fields 3 and 4 use only 1 and 2) | Fields 2 and 3 were written and read back on a Band 10. Field 4 is from Mi Fitness: when off, the band doesn't show what an alert says while the wrist is down. Firmware 3.2.7 has no field 4 in this message, so the option doesn't exist there. A band that sends 0, or leaves it out, doesn't have the option. |
| Misc change made on the band | 2/42 | `System{35: MiscSettingSet{…}}` | The band reports a change it made (seen: wearing mode). Read it and update local preferences. |

**From the Mi Fitness 3.60.0i APK** (static reading, [PR 18](https://github.com/ChrnX0/Health-Traxk/pull/18), §8 of the study, not tried on a band): 2/14 field 1 is 1 for the notification settings, 2 for DND sync and 4 for the wearing mode.

**From the band's own program, firmware 3.2.7** (static reading, not tried on a band):

- The answer to 2/14 is System.35, the same message as 2/15 and 2/42. It always carries the three groups together, whichever one was asked for: `{1: {1: wakeScreen, 2: onlyWhenPhoneLocked, 3: onlyWhenWorn}, 2: {1: 0}, 3: {1: wearing mode}}`.
- 2/15 changes one group per message. If the message carries group 2, groups 1 and 3 are ignored. If it carries group 3, group 1 is ignored.
- The wearing mode is refused (status 3) while an app or a workout is open on the band.
- `onlyWhenWorn` is **on from the factory**. While it is on and the band is off the wrist, the band neither lights up nor vibrates for the phone's notifications, for a call coming in or for a missed one. A few reminders of its own are exempt.

Field 4 of the notification settings isn't a gesture, as this app first took it for: its three values are the 0, 1 and 2 above.

In the app: `MiscSettings` and `MiscSettingsFeed` read groups 1, 2 and 4 after login. The notification switches and the wearing mode show only once the band has sent a value. A write carries only the changed group. An answer in another shape is logged as an unhandled command.

DND sync is read but not offered: on firmware 3.2.7 it can't be turned on.

Recommendation: don't send any DND command. Accept 2/23 and 2/42 and log them. Do phone-side filtering ("don't forward while the phone is in DND") instead.

## 6. Things the band sends unprompted

Every one of these must be routed to a handler, even if it only logs. Unknown type/subtype pairs must be logged and dropped, never treated as errors that drop the link. The transport layer ACKs every DATA frame anyway, so a missing protobuf reply does not cause a transport retry. Only the replies marked "required" below matter at the application level.

| Command | Meaning | Required reply |
|---|---|---|
| 7/1 | dismissed on the band | none; cancel on the phone if enabled |
| 7/2 | reject call | none; turn down the ringing call (§2.3), then send the 2.2 dismiss |
| 7/5 | mute call | none; silence the ringer |
| 7/8 | open on phone | none |
| 7/13 | SMS quick reply | **required: 7/14** with status 0 or 1 |
| 7/16 | icon query | **required: 7/15** with `iconReply` if the phone has the icon, otherwise nothing |
| 7/15 (field 15) | icon pixel request | **required: start the 22/0 upload** if status is 0 |
| 22/0 (field 2) | upload ack | **required: send the channel-2 parts** if errno is 0 |
| 2/17 | find phone start/stop | none (a stop sent from the phone goes the other way) |
| 2/18 | "found it" pressed on the band | none |
| 2/43 | phone silent mode query | **required: 2/44** |
| 2/45 | phone silent mode set | none; apply it |
| 2/23 | band DND changed (not confirmed) | none known |
| 2/42 | misc setting changed on the band | none |

Answers to the phone's own requests (7/6, 7/9, any `status`-only acks) should just update state.

## 7. Connect-time sequence for these services (after login)

1. What the phone's calls are doing by now (§2.2). A phone rings for about half a minute, so this goes before anything else.
2. 7/6: read screen-on-for-notifications.
3. 7/9 with field 8 = 1: read the canned replies and their min/max.
4. Optional: 7/12 to push the user's canned replies if they differ.
5. Keep the id → package/key maps across short reconnects. Don't clear them on reconnect, so dismisses and opens for notifications sent before a drop still resolve.

## 8. Open questions to settle on hardware

- Text length limits for title, body and app name, and how the band truncates them (§1.3).
- The `pixelFormat` and `size` the Band 10 uses in 7/15, and whether it confirms the upload (§1.4).
- Whether the band acks 7/0, and the band's own timeouts for find band and find phone (§1.3, §3, §4).
- The DND subtype, 2/23 or 2/34, and its direction (§5.2).
- Whether the band keeps its call screen when the link falls, and whether the ringer of a Samsung phone behaves as the emulator's (§2.2, §2.3).
- Navigation notifications use a separate path and are out of scope here.
