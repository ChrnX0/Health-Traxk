# Screenshots taken on the band (2/108)

From a static read of the Mi Fitness 3.60.0i APK. **Not yet confirmed on hardware.**

**Not on a Band 10.** The program of firmware 3.2.7 knows neither 2/108 nor 2/113 (it answers them with status 1, not supported), and none of the band's own texts speaks of a screenshot. OpenMemeBand doesn't offer it for that model (`BandSupport.SCREENSHOTS`): the login stays what it was and nothing is requested, also with the switch on from before.

| Step | Direction | What |
|---|---|---|
| 1 | phone → band | Capability bit `0x1000000` in the login (1/27, PhoneInfo field 4), and again with 1/31, Account.37 `{1: bits}`, when it changes on an open link |
| 2 | phone → band | 2/108 with no body. No command answer is expected |
| 3 | band → phone | The picture, in segments on the bulk channel (2) |
| any time | band → phone | 2/112, System.45 `{1: permission}`: may the phone save pictures? 2 = media, 1 = Do Not Disturb (*deduced*) |
| | phone → band | 2/113, System.74 `{1 repeated {1: permission, 2: 0 granted / 1 missing}}` |

- 2/108 most likely fetches pictures already taken: Mi Fitness sends it by itself after each sync. It doesn't take a new one.
- Each segment is `00 85 | total u16 | number u16 | part`, little-endian, numbered from 1 and in order.
- The segments together are `name length u8 | name | 5 unknown bytes | PNG | CRC-32`. The CRC covers everything before it.
- Mi Fitness sends no answer in its screenshot code. Whether the band drops a picture once it is delivered isn't known.

## What the app does

- `Screenshots`, `ScreenshotAssembler` (`:protocol`) and `BandScreenshots` (`:app`). The switch is in the Display & lock screen and is **off by default**. While it's off, the login is byte for byte what it was, nothing is requested and bulk data is ignored.
- It asks 20 s after login, after a sync that brought data, and from **Fetch now**.
- It answers 2/112 only while the switch is on, and only for code 2.
- Pictures go to `Pictures/Health-Traxk` through MediaStore, named after their own checksum. The name the band sends is never used, and a picture already in the gallery isn't saved twice.
