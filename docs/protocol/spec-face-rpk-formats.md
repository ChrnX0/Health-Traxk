# Band 10 face files (`.face` / `.bin`) and quick apps (`.rpk`)

This file covers the file formats only. The install protocol is in [spec-watchfaces-apps.md](spec-watchfaces-apps.md) (§1.7 and §2.4 there summarise these formats).

"Confirmed on a Band 10" means a file built this way installed and drew correctly on a test Band 10. "Read in the program of firmware 3.2.7" means that is how the band's own program reads the file, and that the nine faces inside that firmware fit it. Everything else is marked **Not yet confirmed on hardware**.

---

## 0. Summary

| Question | Answer |
|---|---|
| Which face format does the Band 10 use? | The **`5A A5` family**, starting with **`5A A5 34 12`**. Not zipped. Confirmed on a Band 10 |
| Where is the face ID? | **0x28**, NUL-padded ASCII decimal digits, usually 9 digits. Some files carry a placeholder of all zeros |
| Are face files signed or encrypted? | No. There is no signature, checksum or encryption. Image data is plain or simply RLE-compressed |
| Are `.rpk` files signed? | Yes. Each has a `META-INF/CERT` signature and a signing block made with an RSA certificate. A self-signed certificate of your own works. Confirmed on a Band 10 |
| Can a face be built from scratch? | Yes. Uncompressed BGRA images are the simplest route. OpenMemeBand builds one of the person's own photos. See §1.9 and §1.10 |
| Can an app be built from scratch? | Yes, with Xiaomi's `aiot-toolkit` (npm, ISC, runs on Linux) and your own signing key. See §3 |

---

## 1. Face files

### 1.1 Overview

- A face file is a raw binary: not zipped, not encrypted. `.face` and `.bin` are two names for the same thing.
- It is fully compiled. There is no JSON, XML, zip, PNG, font file or script text inside. XML and JSON face descriptions exist only in authoring tools.
- Fonts are digit sprites: an image list of 10 frames, or 11 with a minus sign, all the same size.
- Every reference inside the file is an absolute offset, so a writer can lay out the parts in any order.

### 1.2 Main header (0x00–0xA7)

All integers are little-endian. The fields at 0x04, 0x10 and 0x18 to 0x1E were read in the program of firmware 3.2.7.

| Offset | Size | Field | Values |
|---|---|---|---|
| 0x00 | 4 | Magic | `5A A5 34 12` |
| 0x04 | u32 | Version of the face | Any number. The band shows it in the list (`FaceInfo.5`) and replaces a face only by a newer one ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.6) |
| 0x10 | u32 | Version of the format | `0x800` in the faces people make, `0x900` and `0x903` in newer ones. It sets the size of a face header (§1.3) |
| 0x16 | u16 | Unknown | 1 in multi-style faces and in the nine inside firmware 3.2.7, 0 in others |
| 0x18 | u8 | Number of colour groups | Usually 0. It is also the size of the colour table when 0x1D is 0 |
| 0x1C | u8 | Face record count | 1 (one face, no AOD), 2 (active + AOD), or 2N for N styles (§1.6) |
| 0x1D | u8 | Size of the colour table | Usually 0. When it or 0x18 is non-zero, a table of that many u32 colours sits right after the main header |
| 0x1E | u16 | Flags | Bit 0: photo album. **Bit 1: can be edited** on the band. Bit 2: has an AOD. Bit 3: has a second kind of AOD. Bits 4 to 6: unknown. Bit 8: has texts of the person's own (probably, from format 0x900 on). So 0 with 1 face, 4 with 2 faces, and **14 in a multi-style face**: with 12 bit 1 is off and the band hides its style picker (§1.6). Eight of the nine faces inside firmware 3.2.7 have 6, and the one that can't be edited has 4 |
| 0x20 | u32 | Preview image offset | Absolute file offset of an image block (§1.4). 134 × 328 in the nine faces inside firmware 3.2.7 |
| 0x24 | u32 | Unknown | 0 |
| 0x28 | ≤ 24 bytes | **Face ID** | ASCII digits, NUL-padded |
| 0x40 | 0x28 bytes | Zero | |
| 0x68 | 0x3C bytes | **Name** | UTF-8, NUL-padded |
| 0xA4 | 4 | Zero | |

- The ID is whatever the face's author chooses. Nothing else in the file refers to it.
- Three of the faces inside firmware 3.2.7 have a table of names by language instead of a name (`FF FF FF FF` at 0x68, see [spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.7). No installed face seen so far does. Without that mark, the bytes at 0x74/0x78 are just part of the name when the name is 13 bytes or longer.

### 1.3 Face header (0x58 bytes each) and the definition tables

A face header has 0x58 bytes in format 0x800, and 0x68 in 0x900 and 0x903. What the extra 16 bytes hold is not known.

- **Single-style faces:** the face headers follow the main header. Face 0 is at 0xA8 and face 1 (AOD) at 0x100.
- **Multi-style faces:** see §1.6.

| Face-header offset | Field |
|---|---|
| +0x00 | u32 flags: 0, or 0x80000000 in a multi-style face. The top four bits equal to 8 mean that a name block follows this header (§1.6) |
| +0x04 | u32 preview offset for this face. On face 0 it equals header 0x20. On an AOD face it is 0 or `FFFFFFFF` (no preview) |
| +0x08 | (count u32, offset u32): **type 0**, base elements (what is drawn, in drawing order) |
| +0x10 | (count, offset): type 1, unused so far |
| +0x18 | (count, offset): **type 2**, single images |
| +0x20 | (count, offset): **type 3**, image lists (digit sprites, weekday strips) |
| +0x28 | (count, offset): type 4, animations |
| +0x30 | (count, offset): type 5, files that something else in the face uses |
| +0x38 | (count, offset): type 6, unknown |
| +0x40 | (count, offset): **type 7**, data: numbers and pictures drawn by the value of a source |
| +0x48 | (count, offset): type 8, slots: places where the person can put something else |
| +0x50 | (count, offset): type 9, widgets: parts drawn together under a name, which a slot can hold |

Unused pairs have count 0, with their offset set to the end of the tables. The band reads at most 1,024 entries of each type.

**Definition entry** (16 bytes; `count` of them at `offset`):

| Offset | Size | Field |
|---|---|---|
| +0 | u16 | Index within its type |
| +2 | 1 | 0 |
| +3 | 1 | Type (0, 2, 3, 7, … as in the table above) |
| +4 | 4 | 0 |
| +8 | u32 | Absolute offset of the record or resource |
| +12 | u32 | Its length |

**Base element record** (16 bytes; the data a type-0 definition points at):

| Offset | Size | Field |
|---|---|---|
| +0 | 3 bytes LE | Index of the thing drawn |
| +3 | 1 | Its type: 2 = image, 3 = image list, 7 = data |
| +4 | i16 | x |
| +6 | i16 | y. Origin is top-left on the 212 × 520 canvas |
| +8 | 8 | 0 in plain elements |

**Data record** (type 7): something drawn by the value of a source. Read in the program of firmware 3.2.7, and checked by drawing the faces inside it with this table: one of them, at the minute that its own pictures show, came out equal to them point by point in five styles.

| Offset | Size | Field |
|---|---|---|
| +0 | u16 | The source (table below). Its low three bits ask for one decimal digit of the value: 0 is the whole value, 1 the units, 2 the tens, and so on |
| +2 | u8 | Low nibble: number of digits. High nibble: digits after the point |
| +3 | u8 | High nibble: the kind (below). Bits 0 and 1: which side of the text stays at x (0 the right one, 1 the left one, 2 its middle). Bit 2: leading zeros. Bit 3: zeros at the end stay after the point |
| +4 | u16 | 0, and 2 for the weather in the faces inside the firmware. Unknown |
| +6 | u16 | 1000 for numbers and 0 for pictures by value, in the faces inside the firmware. Unknown |
| +8 | … | What the kind needs |

- **Kind 1, a number, 20 bytes:**
  - +8: the image list with the digits, as a u32 with the index in the low 24 bits and the type (3) in the top byte. Frames 0 to 9 are the digits, 10 is "-" and 11 is ".";
  - +0xC: extra points after the decimal point (signed);
  - +0xD: points between two digits (signed);
  - +0x10: an image drawn right after the number, such as "%", in the same form (type 2), or 0;
  - a value with more digits than there is room for shows only 8s. An unknown one shows "--" when the list has frame 10, and 0 when it doesn't. So give a list of digits its 11th frame.
- **Kind 2, a picture chosen by the value, 16 bytes and then a table:**
  - +8: the image list;
  - +0xD, bit 0: the table has a place for each frame (dx and dy, i16). Bit 1: it has a threshold for each frame (u32), and frame i shows from threshold i up to the next one. With both bits, the place comes before the threshold. Without thresholds the value is the frame, and one that is too high shows the last. Bit 2: an unknown value shows the last frame, and not the first.
- **Kind 3, a pointer (32 bytes), and kind 4, progress (40 bytes, or 52 for an arc).** Not yet confirmed on hardware.
- 0x15 at +3, a number with leading zeros that starts at x, is confirmed on a Band 10.

**Data sources:**

| Source | Meaning | Notes |
|---|---|---|
| 0811 | hour | Follows the band's 12/24-hour setting: in 12-hour mode it gives 1–12. Confirmed on a Band 10 |
| 0813 | AM/PM | Combine with `hour % 12` when a design needs the 24-hour position. Confirmed on a Band 10 |
| 1011 | minute | |
| 1811 | second | |
| 2811, 3011 | hour from 1 to 12, and from 0 to 23, whatever the band's setting | Read in the program of firmware 3.2.7 |
| 3811 | second of the day | Read in the program of firmware 3.2.7 |
| 0812 | year | |
| 1012 | month | 1 to 12 |
| 1812 | day | |
| 2012 | weekday | 0 is Sunday |
| 0841 | battery % | |
| 0821 | steps | |
| 1021 | step-goal % | |
| 0822 | heart rate | |
| 0828 | sleep | Whole **hours slept** last night (7 after a 7 h 53 min night), not a 0–100 score. Confirmed on a Band 10 |
| 2031 | temperature | |
| 3031 | weather condition | |

A typical file order is:
1. main header;
2. face headers;
3. face 0's definition tables, then face 1's;
4. base-element records;
5. data records;
6. image and image-list data;
7. the preview;
8. AOD data.

### 1.4 Image block (preview, images, image lists)

| Offset | Size | Field |
|---|---|---|
| +0 | 1 | Pixel format ("sign") |
| +1 | 1 | Single image: flags (0 = plain, 4 = compressed). Image list: frame count |
| +2 | u16 | Image list: flags, as above. Single image: 0 |
| +4 | u16 | Width |
| +6 | u16 | Height |
| +8 | u32 | Payload length |
| +12 | … | Payload |

Pixel formats, as the program of firmware 3.2.7 reads them:

| Sign | Payload |
|---|---|
| **0x00** | 32-bit pixels, 4 bytes each, in the order B, G, R, A. A 212 × 520 image has 212 × 520 × 4 = 440 960 bytes. Confirmed on a Band 10 |
| 0x01 | The same without alpha (its byte isn't used) |
| 0x03 | 16-bit colour (RGB565). None of the faces inside the firmware uses it |
| 0x04 | 16-bit colour and a byte of alpha |
| 0x09, 0x0A, 0x0B, 0x0C | Only alpha: 1, 2, 4 or 8 bits for each point |
| 0x0D, 0x0E, 0x0F | A palette of 2, 4 or 16 BGRA colours, then 1, 2 or 4 bits for each point |
| **0x10** | A palette of 256 BGRA colours (1024 bytes), then one byte for each point. Every picture of the faces inside the firmware is one of these. Confirmed on a Band 10 |

- **Compressed** (flags 4): the payload starts `E0 21 A5 5A`, then a u32 = (raw length << 4) \| bytes per unit, then the RLE data. The unit is 4 bytes for sign 0x00 and 1 for 0x10, palette included.
- **Image list:** the frames are stored back to back, all with the same size. Each frame of a palette list starts with a palette of its own. A compressed list starts with the length of each frame (u32), and each frame is compressed apart.
- One frame is read at a time, into at most 1 MB.
- Flags 8 aren't supported by firmware 3.2.7.

The RLE and the three preview variants are decoded in [face-previews.md](face-previews.md) §1. A writer never needs to compress: faces with only uncompressed images install. Palette images also work, including for the preview, and are much smaller. Confirmed on a Band 10.

Preview sizes are usually 212 × 520. Smaller previews with the same 0.41 aspect ratio also occur.

### 1.5 Images on the band's display

Confirmed on a Band 10:
- **Pill shape.** The display is a 212 × 520 pill (corner radius 106). Mask full-screen layers and the preview to that shape. Otherwise the band's face carousel shows them as a square box.
- **16-bit colour.** Smooth gradients show visible colour steps. Dither images to 16-bit colour (RGB565) before reducing them to a palette.

### 1.6 Multi-style faces

One face file can hold several styles (for example colour variants). The user switches between them on the band (long-press the face, then customise). Confirmed on a Band 10.

- The main header has:
  - face record count **2N** at 0x1C (a normal and an AOD record for each of N styles). The faces inside firmware 3.2.7 have them in any order, and some of their styles have no AOD record;
  - **u16 0x1E = 14**. With 12, the band hides its style picker. Confirmed on a Band 10;
  - u16 at 0x16 = 1.
- Each record is a 0x58-byte face header followed by a 0x48-byte style-name block, so records repeat every 0xA0 bytes.
  - The name block starts with the style's UTF-8 name, NUL-padded, in 64 bytes. The band finds a style by it, letter by letter, so give each normal style its own. An AOD record repeats the name of its style.
  - The u16 at +0x44 of the name block has the kind in bits 0 and 1 (0 normal, 1 AOD, 2 the second kind of AOD) and the number of colours in bits 2 to 9. That many u32 colours follow the block, before the next record. Read in the program of firmware 3.2.7.
  - The face header's first u32 is 0x80000000.
  - Each normal style has a picture of its own at +0x04 of its face header.
- Optional colour table: when header 0x1D (or 0x18) is non-zero, that many u32 colours sit at 0xA8, and the face records start after them.
- The phone can change the style too: [spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.8.
- Multi-style faces may also have slots (type 8) and the widgets that go in them (type 9).
- A reader that only needs the ID, name and preview can ignore all of this: 0x00–0xA7 is the same in every face.

### 1.7 Face IDs

- **An ID that is already on the band isn't replaced.** The band answers prepare with status 2 ("already installed"), and 4/1 then only switches to its old copy. Give each rebuild a fresh ID. Confirmed on a Band 10. By the program of firmware 3.2.7 the answer is 5, and a file with a higher version (0x04) is taken in its place. OpenMemeBand relies on that for the face it builds (§1.10); nobody has tried it.
- **Placeholder IDs.** Some files ship with an ID of all zeros. Two such faces would clash. OpenMemeBand writes a fresh random ID of the same length (first digit non-zero) into bytes 0x28 onward of the copy it sends. Nothing else in the file refers to the ID, and there is no checksum: the upload md5 is computed over the bytes actually sent.

### 1.8 How OpenMemeBand reads a face file

1. If the file is at least 0x80 bytes and starts `5A A5`:
   - the ID is the NUL-terminated string at 0x28, if it is all digits;
   - the name is the NUL-terminated string at 0x68, or, if 0x68 holds `FF FF FF FF`, the first entry of the localised-name table.
2. If it starts `00 00 06 07 00 02 00 01` (v3), it reads only the name. A v3 file has no face ID, so it isn't installed.
3. The first 0x80 bytes go to the log as hex. Face headers hold no personal data.

Stricter bounds are safe for Band 10 files: the ID fits in 0x28–0x3F (up to 24 digits) and the name in 0x68–0xA3.

### 1.9 Building a face by hand

A minimal face is a few hundred lines of code. Using **uncompressed images (sign 0, flags 0)** avoids the only hard part, the RLE.

The pieces, in file order:
1. **Main header, 0xA8 bytes.** Magic `5A A5 34 12`; u32 0x800 at 0x10; face count 1 at 0x1C; 0 at 0x1E; the preview offset at 0x20; a 9-digit ID at 0x28; the name at 0x68.
2. **One face header, 0x58 bytes**, at 0xA8. It holds the preview offset, plus (count, offset) pairs for types 0, 2, 3 and 7. The other pairs are zero, with their offset set to the end of the tables.
3. **Definition tables**, 16-byte entries:
   - base elements: 1 background, then the hour and the minute;
   - 1 image (the background);
   - 1 image list (digits 0–9);
   - 2 data records.
4. **Base-element records**: the background (image 0 at (0, 0)), then data records 0 and 1 at their positions.
5. **Data records**, 20 bytes each: kind 1, source 0811 or 1011, 2 digits, 0x15 at +3, pointing at image list 0 (type 3).
6. **Image data**: the background, 212 × 520 × 4 bytes; the digit list, 10 frames of w × h × 4.
7. **Preview**: an image block of 212 × 520, for example the background with the digits drawn on it.

- The size is about 0.9 MB uncompressed.
- An AOD record is optional. Add it as a second face header with face count 2 and 0x1E = 4.
- Big time digits drawn with proportional fonts in a number (kind 1) spread out on the band. Whole pre-rendered strings in an image list look better.
- Not yet confirmed on hardware: the data record bytes after +0x0B, and whether every combination of its flag bits draws as expected.

### 1.10 The face that OpenMemeBand builds

The person's own photos, with the hour and what they choose over them. It follows the structure of the faces inside firmware 3.2.7. **No band has been given one yet.**

- **Header:** format 0x800, 1 at 0x16, a preview of 134 × 328, the same ID every time (`710026122401`) and the seconds since 2026-01-01 as the version. So a new one takes the place of the one before. 0x1E says what the file has: 2 for more than one style and 4 for an always-on picture.
- **Pictures:** all with sign 0x10, compressed when that saves at least an eighth. A photo gets the 255 colours of a 16-bit screen that serve it best, with dither.
- **Photos that take turns** are one image list, drawn by a source (kind 2): the units of the minute, the weekday (the units of the day, with more than seven photos), or the hour from 0 to 23 with thresholds. Photos repeat until each value has one. When the person is the one who changes them, each photo is a style.
- **Over the photo:** the hour, and the date, battery, steps and heart rate that the person wants. Digits, the dash for what the band doesn't know, and the names of days and months are pictures drawn on the phone, and every digit is as wide as the widest. Where the words couldn't be read on the photo, the photo itself is made darker.
- **Always-on:** a second record with the outline of the hour, on black, in the same place.

**What a bad face can do.** Read in the program of firmware 3.2.7:
- after the upload the band checks only the magic. A mistake further in shows when the face is drawn;
- the band counts its own crashes and forgets them 30 seconds after it starts. After a number of them that isn't known it stays in its recovery program, which has a touch screen of its own: restart, restart with a factory reset, go back to the version before, and turn off;
- a face that crashed it at every start could then need the factory reset, which deletes what the band hasn't sent yet and its pairing.

So OpenMemeBand brings over what the band keeps before it sends the first one, says this to the person, and asks afterwards whether the face came out right.

---

## 2. Quick apps (`.rpk`)

### 2.1 Container

- A plain zip (`PK 03 04`):
  - files are deflated and folders stored;
  - no data descriptors (general-purpose flags 0) and no extra fields;
  - the zip comment holds build-info JSON from the toolkit.
- **Entry order** written by the toolkit:
  1. `META-INF/`
  2. `META-INF/CERT`
  3. `manifest-watch.json`
  4. `manifest.json`
  5. `app.js`
  6. `config-watch.json` (optional)
  7. `META-INF/build.txt`
  8. then the page and resource files.
- **Signing block.** Between the last local entry and the central directory sits a signing block that ends with the 16-byte magic `RPK Sig Block 42` (§2.4). It works like Android's APK Signature Scheme v2.
  - `java.util.zip.ZipInputStream` reads every entry and stops cleanly at the block.

File tree:

```
META-INF/CERT            signature (a nested zip + signing block, §2.4)
META-INF/build.txt       toolkit/node/platform info
manifest.json            app manifest (with packageInfo)
manifest-watch.json      same manifest without packageInfo
app.js                   compiled app entry
pages/<page>/<page>.js   one compiled JS file per page (template + style + script)
common/*.png             images (plain PNG)
```

### 2.2 Code format

- **Plain JavaScript, not bytecode.** Each `.js` is one ES-module function that the runtime calls with its globals.
- The toolkit compiles `.ux` templates and styles into JS.
- Release builds are minified. Debug builds are not, and are about 14 % bigger.
- Images are ordinary PNG files.

### 2.3 `manifest.json`

| Key | Example | Notes |
|---|---|---|
| `package` | `com.example.app` | Required. A dotted ID like a Java package name |
| `name` | `Example` | Required. Display name |
| `versionName` | `1.0.0` | String |
| `versionCode` | 1 | Int. Raise it with each release |
| `minPlatformVersion` | 1000 | Optional |
| `minAPILevel` | 1 | Default 1 |
| `deviceTypeList` | `["watch"]` | Only `watch` is supported |
| `icon` | `/common/logo.png` | 192 × 192 is enough |
| `features` | `[{"name": "system.router"}, {"name": "system.interconnect"}]` | Each system module the app uses |
| `permissions` | `[{"origin": "*"}]` | Optional |
| `router` | `entry` + `pages{name: {component, …}}` | |
| `config.designWidth` | 212 | The Band 10's width. 192 means the app was laid out for the Band 9 |
| `display.backgroundColor` | `#000000` | |
| `packageInfo` | | Added by the toolkit. Not in `manifest-watch.json` |

A reader can ignore `manifest-watch.json`.

### 2.4 Signature (`META-INF/CERT`)

**`META-INF/CERT` is itself a small zip** with one entry, `hash.json`:
- `{"algorithm":"SHA-256","digests":{"<path>": "<hex>", …}}`;
- it lists every file in the outer zip except folders and `META-INF/CERT`;
- the digests are SHA-256 of the *uncompressed* contents.

**Signing block.** Inside that small zip, just before its central directory:
- u64 block size;
- then key/value pairs (u64 length, u32 ID, value):
  - **ID `0x01000101`**: the signer. It holds the signed data, the signature (SHA-256 with RSA) and the X.509 certificate;
  - **ID `0x01000201`**: per-file hashes;
- then the u64 size again, then `RPK Sig Block 42`.

**The outer `.rpk`** has a second block of the same shape before its own central directory. It signs the whole package.

- A self-signed RSA certificate of your own works. Confirmed on a Band 10.
- **Keep the same key forever.** The certificate is the app's identity on the band, and the band may refuse to update an app whose certificate changed.
- **The fingerprint** the band reports in the quick-app list ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §2.1) is probably a digest of this certificate. Not yet confirmed on hardware.

---

## 3. Building an app

### 3.1 Toolchain

- Xiaomi publishes the tools on npm, under ISC:
  - `aiot-toolkit` (the `aiot` CLI);
  - `@aiot-toolkit/aiotpack` (the packer);
  - `create-aiot` (scaffolding: `npm create aiot`).
- They run on Linux with Node 20 or newer. Docs: <https://iot.mi.com/vela/quickapp/en/tools/toolkit/start.html>.
- **Commands:**
  - `aiot start`: dev server and emulator;
  - `aiot build`: debug `.rpk`;
  - `aiot release`: minified release `.rpk`, signed with your own key.
- **Project layout:**

  ```
  package.json            devDependency aiot-toolkit; scripts build/release
  sign/                   private.pem + certificate.pem (never in git)
  src/manifest.json       §2.3 fields
  src/app.ux              app-level script/style; keeps the /**manifest**/ marker
  src/pages/<name>/<name>.ux   one page = <template> (single root) + <style> + <script>
  src/common/             images, shared JS
  src/i18n/               optional string tables
  ```

  Output lands in `dist/`, named `<package>.<debug|release>.<version>.rpk`.
- **Signing key:**
  - `aiot build` takes the first of `sign/debug/{private,certificate}.pem`, `sign/{private,certificate}.pem`, then the toolkit's built-in development key;
  - `aiot release` takes `sign/release/…`, then `sign/…`, and stops if neither exists;
  - make an RSA key pair and a self-signed X.509 certificate in PEM, for example with `openssl req -x509 -newkey rsa:4096 …`;
  - in CI, keep the key in a repository secret.
- **Screen:** the Band 10 is a 212 × 520 capsule screen, 326 PPI. Use `designWidth: 212`. The Band 9 is 192 × 490.
- **Installing:** upload type 64, see [spec-watchfaces-apps.md](spec-watchfaces-apps.md) §2.3.

### 3.2 What apps can do on a Band 10

Confirmed on a Band 10 (firmware 3.2.7):
- `system.fetch` is not available. `system.interconnect` (type 20/8 and 20/9 on the wire) is the only way to get data from the phone.
- `@system.brightness` `setValue` and `setKeepScreenOn` work. **`getMode` and `setMode` hang the band until it restarts.** Never call them.
- Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black.
- The band seems to cache an image by its path, even across a reinstall. When a bundled image changes, give it a new path.
- Showing an image from a `data:` URI froze the band.
- Messages an app sends in its first moments after opening are often lost.
- Keep memory use light: lay out on demand, and don't do background work while drawing.

Apps stop in the background unless they declare audio, request or geolocation background features.

More notes on OpenMemeBand's own apps are in [bandapp/README.md](../../bandapp/README.md).

---

## 4. Open questions

1. What exactly is the RPK fingerprint (§2.4)?
2. Does the band accept an app signed only with the toolkit's built-in development key?
3. What do main-header bytes 0x14 and 0x16, bits 4 to 6 of the flags at 0x1E, the u16 at +4 and +6 of a data record, and the u32 at +0x40 of a name block mean?
4. How many crashes in a row take the band to its recovery program (§1.10)?
