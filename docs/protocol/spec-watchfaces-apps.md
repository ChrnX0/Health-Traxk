# Watch faces (type 4) and quick apps / RPK (type 20)

How the phone lists, switches, installs and removes watch faces and quick apps (`.rpk`) on the band, and how it uploads the files. The file formats themselves are in [spec-face-rpk-formats.md](spec-face-rpk-formats.md).

**Confirmed on a Band 10:**
- the face list (4/0), set current (4/1) and install from a file (4/4, then a type 16 upload);
- prepare status 2 ("already installed");
- the quick-app list (20/0), install (20/1, then a type 64 upload), launch (20/4), the status handshake (20/6, 20/7) and messages both ways (20/8, 20/9).

Everything else is marked **Not yet confirmed on hardware**, or **read in the program of firmware 3.2.7**: that is what the band's own program does with a message, and nobody has seen it on a wrist yet.

Notation is the same as in [spec-notifications-calls-find.md](spec-notifications-calls-find.md):
- `T/S` means `Command.type = T`, `Command.subtype = S`.
- P→B means phone to band, and B→P means band to phone.
- `X.n` is field `n` of message `X`.
- All messages are proto2. Protobuf commands go on channel 1, encrypted. Upload parts go on channel 2, in plaintext (see [transport.md](transport.md)).

Proto types: `u32` = uint32 varint, `u64` = uint64 varint, `i32` = int32 varint (negative values take 10 bytes), `str` = string, `bytes`, `bool`, `msg` = embedded message. Fields marked **req** should always be sent, even when they are zero or empty.

## 0. Command fields used here

| Command field | Message | Type |
|---|---|---|
| 6 | `Watchface` | 4 |
| 22 | `Rpk` | 20 |
| 24 | `DataUpload` | 22 |

Allow **8 s** for the reply to any request in this file, unless a step says otherwise.

---

## 1. Watch faces: type 4, `Command.6` (Watchface)

### 1.1 `Watchface` message

A oneof: exactly one of these fields is set.

| # | Name | Type | Used in |
|---|---|---|---|
| 1 | list | msg `WatchfaceList` | 4/0 reply |
| 2 | faceId | str | 4/1 and 4/2 requests |
| 3 | (string) | str | Unknown use |
| 4 | ok | bool | 4/1 and 4/2 replies. On the wire it is a varint 1 |
| 5 | prepareStatus | i32 | 4/4 reply, short form (see §1.5). The form firmware 3.2.7 uses |
| 6 | installStart | msg `FaceInstallStart` | 4/4 request |
| 7 | installResult | msg `FaceInstallResult` | 4/5 (B→P) |
| 8 | removeList | msg `{1: repeated msg {1: str faceId}}` | 4/6 batch delete. Not yet confirmed on hardware |
| 9 | prepareReply | msg `FacePrepareReply` | 4/4 reply, long form. Not yet confirmed on hardware |
| 11 | dataList | msg `{1: repeated i32}` | 4/10 reply (complication data types) |
| 12 | edit | msg `FaceEdit` | 4/11 request (§1.8) |
| 13 | editResult | msg `FaceEditResult` | 4/11 reply (§1.8) |
| 14 | photoResult | msg `{1: u32 status, 2: str faceId, 3: str photo}` | 4/12, after a photo is uploaded (§1.8) |
| 15 | fontResult | msg `{1: u32 status, 2: str}` | 4/13, after a font is uploaded (§1.8) |

### 1.2 Subtypes

| Sub | Name | Dir | Body |
|---|---|---|---|
| 0 | LIST | P→B empty; B→P reply | reply: `Watchface.1` |
| 1 | SET_CURRENT | P→B; B→P reply | request `Watchface.2 = id`; reply `Watchface.4 = ok` |
| 2 | DELETE | P→B; B→P reply | request `Watchface.2 = id`; reply `Watchface.4 = ok` |
| 4 | PREPARE_INSTALL | P→B; B→P reply | request `Watchface.6`; reply `Watchface.5` or `Watchface.9` |
| 5 | INSTALL_RESULT | B→P, unsolicited, after the upload | `Watchface.7`. Not yet confirmed on hardware |
| 6 | DELETE_MANY | P→B | `Watchface.8`. Not yet confirmed on hardware |
| 10 | DATA_LIST | P→B; B→P reply | reply `Watchface.11` |
| 11 | EDIT | P→B; B→P reply | request `Watchface.12`; reply `Watchface.13` (§1.8) |
| 12 | PHOTO_RESULT | B→P, unsolicited, after a type 48 upload | `Watchface.14` |
| 13 | FONT_RESULT | B→P, unsolicited, after a type 53 upload | `Watchface.15` |

No subtype 3 is known.

### 1.3 `WatchfaceList` (4/0 reply) and `FaceInfo`

`WatchfaceList`: field 1 is a repeated `FaceInfo`. The list leaves out always-on faces and the built-in faces that were deleted (§1.4).

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | Decimal digits as text, often 9 digits |
| 2 | name | str **req** | The one in the face file. When the file has a table of them (§1.7), the one for the band's language |
| 3 | isCurrent | bool **req** | The active face |
| 4 | canRemove | bool | False only for the face the band comes with set. The other built-in faces say true as well, so this field doesn't tell a built-in face from an installed one |
| 5 | versionCode | u64 | The version in the face file (offset 0x04). Often 0. The band compares it with the one in 4/4 (§1.6) |
| 6 | canEdit | bool | The face file allows editing (bit 1 of its flags, [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.2) |
| 7 | backgroundColor | str | A colour string |
| 8 | backgroundImage | str | The photo in use: an MD5 string, not an image (see [face-previews.md](face-previews.md) §2) |
| 9 | style | str | The name of the style in use, letter by letter as in the face file |
| 10 | dataList | repeated i32 | Complication data types the face supports |
| 11 | supportImageFormat | i32 | Photo faces. Firmware 3.2.7 sends 7 for every face |
| 12 | backgroundImageList | repeated str | MD5 strings |
| 13 | slotItems | repeated msg `{1: str slot, 2: str widget, 3: u32 position}` | Complication slots, and what is in each. The position comes only when the face has more than one arrangement |
| 14 | foregroundColor | bytes | |
| 15 | styleColorIndex | u32 | Which of the style's colours is in use, from 0 |
| 16 | supportImageGroup | bool | Photo-album face |
| 17 | imageGroup | msg | Photo list (`{md5, size}` pairs) and max count (default 8) |
| 18 | onTrial | bool | Paid face in trial mode |
| 19 | texts | msg `{1: repeated {1: str id, 2: repeated str, 3: u32}}` | Texts of the person's own on the face |

A client needs only fields 1–4 to list, switch and delete faces. To change a style it also needs 6, 9, 13 and 15 (§1.8). What fields 4, 5, 9, 11, 13, 15 and 19 hold was read in the program of firmware 3.2.7.

### 1.4 Set current and delete

- **Set (4/1).** Send `Watchface{2: id}`. The reply is 4/1 with `Watchface{4: true}` on success. Treat a missing field 4, or `false`, as a failure. Confirmed on a Band 10. Then ask for the list: what it shows counts for more than the reply, which can get lost.
- **Delete (4/2).** Send `Watchface{2: id}`. The reply is 4/2 with `Watchface{4: bool}`. Then ask for the list again.
  - Don't send a delete for a face with `canRemove` false, an unknown one, or the current one. Keep these checks on the phone.
  - What the band does, read in the program of firmware 3.2.7: it never deletes the last face in the list, and when the current one goes it picks another by itself.
- **Deleting a built-in face only hides it.** The file stays on the band, and the face leaves the list. Read in the program of firmware 3.2.7:
  - 4/1 with its ID still puts it on the wrist, but it stays out of the list;
  - it comes back to the list when a face file with **the same ID and the same version** is installed (§1.5). The band answers the 4/4 with 0, whatever the room and the number of faces, takes the upload, puts its own copy on the wrist and answers 4/5 with code 3. Of the file it uses no more than the ID and the version;
  - **that file must be a whole face, never just a header.** The band reads all its records before it looks at whose it is, and doesn't check that each one could be read. Afterwards it leaves the file where the upload put it. Whether something clears it later wasn't read, so always send the same one;
  - with the same ID and **another version** it installs the file in the place of its own, and the 4/5 says 3 as well. Deleting that one takes it out and loads the built-in face again, hidden;
  - a built-in face can also be deleted on the wrist, so the phone isn't always the one that did it.
- **How OpenMemeBand gets one back.** It sends a plain clock of its own under the ID and the version of the face, reads the list again, and takes the clock out again when the band kept that. It offers this only for firmware 3.2.7, whose nine faces are in `FaceStyles`, and only while the list has at least one of them as it came. No real band has done it yet.
- **One hides by itself.** At each start the band hides `120917367690`, unless its product code has `65499/` or `63283/` in it: that face comes on an edition of the band. Which edition wasn't verified. Brought back on any other band, it hides again at the next start.
- **Delete many (4/6).** Sends a list of IDs. Not yet confirmed on hardware, and not needed.

### 1.5 Install flow

| Step | Dir | Command | Payload / rule |
|---|---|---|---|
| 1 | P→B | 4/4 | `Watchface{6: FaceInstallStart}` (below) |
| 2 | B→P | 4/4 | Either `Watchface{5: status}` (short form) or `Watchface{9: FacePrepareReply}` (long form). 0 means go ahead. Other codes are in §1.6. Firmware 3.2.7 uses the short form (read in its program); handle both |
| 3 | P→B | 22/0 | Upload request with type **16**, the md5 of the `.bin` and its size (§3) |
| 4 | B→P | 22/0 | Upload ack: errno, resume offset, chunk size (§3) |
| 5 | P→B | channel 2 | Upload parts (§3) |
| 6 | B→P | 4/5 | `Watchface{7: FaceInstallResult}`, after the last part. It can take up to about **80 s**. A code other than 2 or 3 means failure. It gets lost when the connection drops meanwhile, so don't wait for it alone: ask for the list too, once it is late (§5). Not yet confirmed on hardware |
| 7 | P→B | 4/1 | If the code was 2, set the new face as current. Code 3 means the band has put it on the wrist by itself; then skip the set |
| 8 | P→B | 4/0 | Refresh the list. The new ID being in it **with the version of the file** is the final check: an older version of the face may have been there all along |

**`FaceInstallStart`** (`Watchface.6`, P→B)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str | Face ID, digits. Must match the ID inside the file |
| 2 | size | u32 | Size of the `.bin` in bytes |
| 3 | versionCode | u64 | The version in the file (offset 0x04). Left out counts as 0. The band goes by it when it already has a face with this ID (§1.6) |
| 4 | (u32) | u32 | Unknown. Leave it out |
| 5 | license | msg `{1: str license, 2: str sign, 3: u32 trialSeconds}` | Paid or trial store faces only. A self-built face installs on a Band 10 without it |

**`FacePrepareReply`** (`Watchface.9`, B→P). Not yet confirmed on hardware.

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str | |
| 2 | code | i32 **req** | 0 = go ahead, otherwise §1.6 |
| 3 | (u32) | u32 | Unknown |
| 4 | sliceLength | u32 | Part size for a band that doesn't support the 22/0 handshake. Otherwise the chunk size comes from the 22/0 ack |
| 5 | canReplace | bool | Set with a non-zero code when storage is full but the band can replace the current face. If the user agrees, start the upload anyway; no further message is needed |

**`FaceInstallResult`** (`Watchface.7`, B→P)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | Must match the face being installed |
| 2 | code | i32 **req** | 2 or 3 = installed (see step 7); anything else = failed. Firmware 3.2.7 sends 3 for every success, 1 for a failure, and 0 when there was no 4/4 before the upload (read in its program) |
| 3 | (bool) | bool | Unknown, 0 when seen |
| 4 | (i32) | i32 | Unknown, 0 when seen |
| 5 | (u32) | u32 | Unknown |
| 6 | (bool) | bool | Unknown |

### 1.6 Prepare-install status codes (4/4 reply)

The code is in `Watchface.5`, or in `Watchface.9.2`.

| Code | Meaning | Status |
|---|---|---|
| 0 | Accepted; start the upload | Confirmed on a Band 10 |
| 1 | Band busy; try again later | Read in the program of firmware 3.2.7 |
| 2 | Already installed. The band keeps its copy; sending 4/1 then makes it current. The file is **not** replaced | Confirmed on a Band 10. Firmware 3.2.7 gives it only for the face that is on trial |
| 3 | Not enough storage: firmware 3.2.7 wants more than about 57.7 MB free | Read in the program of firmware 3.2.7 |
| 4 | Battery too low | Not yet confirmed on hardware. Firmware 3.2.7 never gives it |
| 5 | The band has a face with this ID, and its version is the same or newer. The same as 2 for a client: 4/1 makes it current | Read in the program of firmware 3.2.7 |
| 7 | Too many faces: firmware 3.2.7 holds 9 installed ones, besides its own | Read in the program of firmware 3.2.7 |
| other | Failure | |

When `Watchface.9.5` (`canReplace`) is true with a non-zero code, the band is full but can replace the current face.

The same codes can also come back as the 4/5 result code after a failed upload. On that path, 2 and 3 mean success, so in practice only 1 and 4 show up as failures there. A 1 there doesn't mean a busy band: firmware 3.2.7 sends it for any face that it couldn't install (§1.5).

Because of codes 2 and 5, a rebuilt face needs a **new ID**, or by the program of firmware 3.2.7 a higher version (0x04 in the file and field 3 of the 4/4), to replace an older build on the band. See [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.7.

### 1.7 The face file (`.bin` / `.face`)

The full layout is in [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1. In short, Band 10 faces use the `5A A5` family (magic `5A A5 34 12`). Confirmed on a Band 10.

All integers are little-endian.

| Offset | Size | Content |
|---|---|---|
| 0x00 | 2 | Magic `5A A5` (Band 10 files continue with `34 12`) |
| 0x04 | u32 | Version of the face |
| 0x20 | u32 | Offset of the preview image block (0 means none) |
| 0x28 | NUL-terminated ASCII | **Face ID**, all decimal digits |
| 0x68 | NUL-terminated UTF-8 | Face name. If the 4 bytes here are `FF FF FF FF`, the name is localised instead (next two rows) |
| 0x74 | u32 | Localised-name table offset |
| 0x78 | u32 | Localised-name table size (only used if size > 8) |

- **Localised-name table.** Three of the faces built into firmware 3.2.7 use it, with room for all 31 languages and only the zh_CN name filled in. No face made for installing seen so far uses it. The layout:
  - a u64 locale bitmap;
  - then one u32 length for each set bit, lowest bit first;
  - then the UTF-8 strings back to back, in the same order.
- Bit order of the locales:
  - bits 0–9: en_US, zh_CN, zh_TW, ja_JP, es_ES, fr_FR, de_DE, ru_RU, pt_BR, pt_PT;
  - bits 10–19: it_IT, ko_KR, tr_TR, nl_NL, th_TH, sv_SE, da_DK, vi_VN, nb_NO, pl_PL;
  - bits 20–30: fi_FI, in_ID, el_GR, ro_RO, cs_CZ, uk_UA, hu_HU, sk_SK, ar_EG, iw_IL, zh_HK.
- **Names of the built-in faces.** Those of firmware 3.2.7 only have a Chinese name in their files. OpenMemeBand shows one of its own, a translation, in place of what the band says:

  | ID | In the file | English | Portuguese |
  |---|---|---|---|
  | 120917353403 | 镜像数据 (table) | Mirrored data | Dados espelhados |
  | 120917353507 | 瓷影 | Porcelain | Porcelana |
  | 120917353510 | 秩序多功能 (table) | Multifunction | Multifuncional |
  | 120917355454 | 梦幻乐园 (table) | Dream park | Parque dos sonhos |
  | 120917355543 | 铭刻 | Engraved | Entalhe |
  | 120917355544 | 白桦 | Birch | Bétula |
  | 120917355545 | 编绒 | Knit | Tricô |
  | 120917355829 | 皮革 | Leather | Couro |
  | 120917367690 | 璀璨 | Sparkle | Brilho |

- **Preview block** (at the offset from 0x20): u8 pixel format, u8 flags, 2 bytes, u16 width, u16 height, u32 data size, then the data. See [face-previews.md](face-previews.md) §1.

**Another format, "v3"** (magic `00 00 06 07 00 02 00 01`, at least 100 bytes), exists for other devices. It has a u8 name length at offset 20, the UTF-8 name at 21, and a u32 LE preview offset at 89. It has no face ID at a known offset, so OpenMemeBand doesn't install it. No Band 10 face uses it.

**Checks before installing:**
1. The magic is `5A A5`.
2. The face ID is all digits.
3. The name exists.
4. Optionally, the preview's aspect ratio matches the screen, **212 × 520** (about 0.41). This is a weak check: the Band 9's 192 × 490 has nearly the same ratio.

**Size limits:**
- The band refuses through codes 3, 7 or `canReplace`.
- The upload format caps a file at 65 535 parts × (chunk size − 4) bytes, about 128 MiB at a 2048-byte chunk.
- OpenMemeBand caps uploads at 32 MiB. Real Band 10 faces are a few hundred KB to a few MB.

### 1.8 Editing a face (4/11)

What the band offers under **Customise** can be chosen from the phone: the style, its colour, what each slot shows, and the photos of a photo face. Everything here was read in the program of firmware 3.2.7. No edit has been sent to a real band yet.

**`FaceEdit`** (`Watchface.12`, P→B)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | |
| 2 | makeCurrent | bool **req** | True puts the face on the wrist **first**, even when the rest of the edit then fails. The official app always sends true |
| 3, 4, 5, 7, 13 | | str, str, u32, repeated u32, bytes | The band never looks at them. Leave them out |
| 6 | style | str | Name of the style. Without it nothing is done (code 3) |
| 8, 9 | newPhotos, newPhotoSizes | repeated str, repeated u32 | Name and size of the photos about to be uploaded |
| 10 | photos | repeated str | The photos to keep, in order. **The band deletes the ones this list doesn't have.** Left out, it deletes none |
| 11 | | bool | Deletes every photo. Never send it |
| 12 | slots | repeated msg `{1: str slot, 2: str widget, 3: u32 position}` | The slots to change. A slot left out keeps what it shows |
| 14 | colour | u32 | Which of the style's colours, from 0. **Left out counts as 0** |
| 15 | album | msg | Same shape as `FaceInfo.17` |
| 16 | texts | msg | The person's own texts (`FaceInfo.19`) |

**`FaceEditResult`** (`Watchface.13`, B→P): `{1: str id, 2: u32 code, 3: u32 photos accepted, 4: u32}`.

| Code | Meaning |
|---|---|
| 0 | Done |
| 1 | Only some of the photos fit |
| 2 | No space |
| 3 | Nothing changed: unknown ID, no style in the message, or a position the face doesn't have. With `makeCurrent` the face is on the wrist all the same |

**A 0 doesn't prove the change.** For a style name it doesn't know, the band takes the **first** style and still answers 0. Ask for the list again (4/0) and compare `FaceInfo.9` with the name that was sent.

**What an edit undoes by leaving it out:**
- the colour goes back to 0;
- the position goes back to 0. The band takes it from the first slot in the message that carries one.

So read the face right before the edit and send its slots (13) and its colour (15) along. The colours belong to a style: when the new one has fewer, leave the index out.

**Where the names come from.** The list says which style is in use, not which ones there are. They are in the face file ([spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.6): read them when the file passes through the phone. The official app gets them from Xiaomi's server. The faces built into firmware 3.2.7 have 1 to 8 styles each, named `样式1`, `样式2` and so on.

**Photos and fonts.** A photo goes up as type 48 and a font as type 53, one at a time, after the edit that names it. The band answers each with 4/12 or 4/13; status 0 means it was kept. OpenMemeBand doesn't use them.

---

## 2. Quick apps (RPK): type 20, `Command.22` (Rpk)

### 2.1 `Rpk` message

| # | Name | Type | Used in |
|---|---|---|---|
| 1 | list | msg `{1: repeated RpkApp}` | 20/0 reply |
| 2 | installStart | msg `RpkInstallStart` | 20/1 request |
| 3 | installReply | msg `{1: i32 status req, 2: u32}` | 20/1 reply. Field 1 is the status. Field 2 is unknown, probably a part size like `FacePrepareReply.4` |
| 4 | appStatus | msg `{1: i32, then a oneof of 2: str package or 3: RpkApp}` | Probably the "installed" notice or another app-state change. Not yet confirmed on hardware |
| 5 | app | msg `RpkRef` | 20/3 uninstall request; 20/6 status request |
| 6 | launch | msg `{1: RpkRef app, 2: str targetPackage}` | 20/4 |
| 7 | permissions | msg `{1: repeated {1: RpkRef, 2: repeated i32}}` | App permissions. Not covered here |
| 8 | phoneAppStatus | msg `{1: RpkRef, 2: i32 status}` | 20/7. Status 1 = phone side connected, 2 = disconnected, 3 = not installed on the phone |
| 9 | message | msg `{1: RpkRef, 2: bytes payload}` | 20/8 (P→B), 20/9 (B→P) |
| 10 | | msg | 20/10, sent by the band with an empty body. Meaning unknown |
| 11–19 | | | Licences and other features. Not covered here |

**`RpkApp`** (list entry)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | package | str | e.g. `com.example.app` |
| 2 | fingerprint | bytes | Needed to uninstall, launch or message the app |
| 3 | versionCode | u32 | |
| 4 | canRemove | bool | False for apps that ship with the firmware |
| 5 | name | str | Display name |

**`RpkRef`**: `{1: str package, 2: bytes fingerprint}`.

**`RpkInstallStart`**: `{1: str package, 2: u32 versionCode, 3: u32 size}`. Fill field 2 from the manifest's `versionCode`.

### 2.2 Subtypes

| Sub | Name | Dir | Body | Status |
|---|---|---|---|---|
| 0 | LIST | P→B empty; B→P reply | reply `Rpk.1` | Confirmed on a Band 10 |
| 1 | INSTALL_PREPARE | P→B; B→P reply | request `Rpk.2`; reply `Rpk.3` | Confirmed on a Band 10 |
| 2 | INSTALLED | B→P, after the upload | Body not parsed (maybe `Rpk.4`) | Not yet confirmed on hardware |
| 3 | UNINSTALL | P→B; sometimes B→P | `Rpk.5`. The band often sends no reply, so ask for the list straight away | Not yet confirmed on hardware |
| 4 | LAUNCH | P→B | `Rpk.6`. The app's own package name works as the target | Confirmed on a Band 10 |
| 6 | APP_STATUS_REQUEST | B→P | `Rpk.5` = the app that started. It asks whether its phone side is there. Sent whenever the app opens, including when it is opened on the band | Confirmed on a Band 10 |
| 7 | PHONE_APP_STATUS | P→B | `Rpk.8`, the answer to 20/6 (echo its package and fingerprint). Until status 1 arrives, the app's interconnect stays disconnected: `send` fails with 1006 "not connected" | Confirmed on a Band 10 |
| 8 | MESSAGE to band app | P→B | `Rpk.9` | Confirmed on a Band 10 |
| 9 | MESSAGE from band app | B→P | `Rpk.9` | Confirmed on a Band 10 |
| 10 | (unknown) | B→P | Empty `Rpk.10`. Needs no answer | Not yet confirmed on hardware |
| 11 | (licence push) | P→B | `Rpk.11` | Not covered here |

### 2.3 Flows

**List**
1. Send 20/0 with an empty body.
2. The band replies 20/0 with `Rpk{1: {1: [RpkApp…]}}`.

Keep the fingerprint for each package: uninstall, launch and messages need it.

**Install**

| Step | Dir | Command | Payload / rule |
|---|---|---|---|
| 1 | P→B | 20/1 | `Rpk{2: {1: package, 2: versionCode, 3: size}}` |
| 2 | B→P | 20/1 | `Rpk{3: {1: status}}`. 0 = go ahead. Any other value: stop. The failure codes are not yet known; storage full and busy are likely causes |
| 3 | P→B | 22/0 | Upload request with type **64**, the md5 of the `.rpk` and its size (§3) |
| 4 | B→P | 22/0 | Upload ack |
| 5 | P→B | channel 2 | Upload parts |
| 6 | P→B | 20/0 | Every 3 s from the end of the upload, for up to 80 s (the time of a face). The app is in once the list has the package with the new `versionCode` |
| 7 | B→P | 20/2 | "Installed", at any moment of step 6. Nobody has seen one arrive, so don't wait for it alone |

**Uninstall**
1. Send 20/3 with `Rpk{5: {1: package, 2: fingerprint}}`. The fingerprint comes from the list.
2. No reply comes, by the program of firmware 3.2.7.
3. Then send 20/0 and check the package is gone.

Don't offer uninstall when `canRemove` is false.

**Launch and messages.** Confirmed on a Band 10.
1. Optional: send 20/4 with `Rpk{6: {1: {package, fingerprint}, 2: package}}` to open the app.
2. Whenever the app starts (from the phone or by the user), the band sends 20/6 with `Rpk{5: ref}`, asking whether the phone side is there.
3. Answer 20/7 `Rpk{8: {1: ref, 2: 1}}`, echoing the ref. This is what connects the app's `system.interconnect`. The phone may also send it unprompted after each connect.
4. Then 20/8 (phone → app) and 20/9 (app → phone), both `Rpk{9: {1: ref, 2: bytes}}`, with no acks. The payload is opaque bytes; OpenMemeBand's apps use UTF-8 JSON. On the band, `onmessage` gets `{data: "<the text>"}`.
5. Send 20/7 with status 2 when the phone side goes away.

The band drops messages an app sends in its first moments after opening. See [bandapp/README.md](../../bandapp/README.md) for how OpenMemeBand's apps handle this.

### 2.4 The `.rpk` file

An `.rpk` is a zip archive. Its root has `manifest.json` with:
- `package` (required): the app ID used everywhere above;
- `name` (required): the display name;
- `versionName`;
- `versionCode` (int, defaults to 1).

Full details, including the signature, are in [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §2.

- The **fingerprint** is not in the manifest. It probably comes from the app's signing certificate. Read it back from the band's list.
- No phone-side size limit is known. OpenMemeBand's 32 MiB cap applies.

---

## 3. The 22/0 upload for large files

The handshake and the part format are the same as for notification icons ([spec-notifications-calls-find.md](spec-notifications-calls-find.md) §1.4):
- request `DataUpload{1: {1: type, 2: md5, 3: size}}`;
- ack `DataUpload{2: {1: md5, 2: errno, 4: resume offset, 5: chunk size}}`;
- one blob `00 | type | md5[16] | length u32 LE | data | crc32 LE`, cut into parts, each with a header of `partCount u16 LE | partIndex u16 LE (1-based)`.

Only the type differs. The type byte is `kind × 16 + subkind`:

| Kind | Type byte |
|---|---|
| Watch face | 16 (1·16 + 0) |
| Firmware | 32 (2·16 + 0) |
| Notification icon | 50 (3·16 + 2) |
| Quick app | 64 (4·16 + 0) |

Types 16 and 64 are confirmed on a Band 10.

Rules for large files:

| Topic | Rule |
|---|---|
| Ack field 3 (u32) | Present; meaning unknown. Ignore it |
| Chunk size | Ack field 5. When it is missing, use **2048**. Some bands send 4096. The Band 10's value is not yet confirmed: log it |
| Request field 4 (u32) | Optional. Leave it out |
| Bands without the 22/0 handshake | Send the parts at `FacePrepareReply.4`, or 4096. The Band 10 supports the handshake, so treat a "not supported" answer as an error |
| Resume (ack field 4 > 0) | The band still has that many bytes of this file (same MD5) from an upload that was cut, and goes on from there; nothing makes it begin again. Send the same header, `data[resume..]` and the CRC of those two, with the parts numbered from 1. The length in the header can stay the full size: the band goes by the size in the request. **All four bytes of the CRC must be in the last part**: the band only puts a CRC together from two parts in a file that it takes from the first byte. Read in the program of firmware 3.2.7 |
| Part numbering | 1..N across the whole blob. The header goes in the first part and the CRC in the last |
| Flow control | The band acknowledges each part at the transport level. Send with a small window (a few frames in flight). Fail if **40 s** pass between two part ACKs |
| Progress | Parts acknowledged out of the total. Show 100 % only when the type-specific result arrives (4/5 or 20/2) |
| Completion | There is none at the type-22 level: the upload ends when the last part is acknowledged. The type-specific message (4/5 for faces, 20/2 for apps) reports success |
| Ack timeout | 8 s for the 22/0 ack |
| Disconnect | The upload fails. The band keeps what arrived, and an upload of the same file later goes on from there. An upload of another file of the same kind makes it drop those bytes. Read in the program of firmware 3.2.7 |
| Errno (ack field 2) | 0 go on, 1 busy, 2 the same file is being sent already, 3 no space, 4 low battery, 5 anything else. Read in the program of firmware 3.2.7 |

**Upload control, 22/1.** Not yet confirmed on hardware. `DataUpload.3` is `{1: i32 control, 2: u32, 3: bytes}`.
- B→P: control **3** means the band cancelled the transfer. Stop sending at once and report "the band cancelled".
- P→B: control 1 pauses and control 2 cancels. The meaning of field 2 is unknown. A client doesn't need to send these.

Run only one upload at a time. If the band asks for a notification icon (7/15) during a face or app upload, defer or skip it.

---

## 4. Band 10 notes

| Topic | Status |
|---|---|
| Transport | Bluetooth Classic SPP (protocol v2). Upload parts go on channel 2 |
| Screen | 212 × 520, pill-shaped |
| Face file format | `5A A5 34 12` with the face ID at 0x28. Confirmed on a Band 10 |
| Prepare reply | Short form (`Watchface.5`) by the program of firmware 3.2.7. The long form (`Watchface.9`, with a part size and a "can replace" flag) may come from another version. Handle both |
| Install result 4/5 | Not yet confirmed on hardware. Wait for it, but don't depend on it: judge by the list (§5) |
| Licence fields in `FaceInstallStart` | Not needed: self-built faces install without them. Confirmed on a Band 10 |
| Capability bits | The login capability word has bit 0x400000 ("faces come as a zip", which changes only how a store packages faces, not the wire) and 0x20000000 ("trial faces"). Not yet confirmed on hardware |
| Chunk size | Not yet confirmed. Log the ack |
| Quick-app signature | The band installs apps signed with a self-made, self-signed certificate. Confirmed on a Band 10 |
| Free storage, max faces | About 57.7 MB free to take a new face, and 9 installed faces, by the program of firmware 3.2.7. The band reports them through prepare codes 3 and 7 |

---

## 5. Recommended minimal implementation

General rules:
- One upload at a time across the app, shared with notification icons.
- Every request has an **8 s** reply timeout.
- Log every unknown field and code.

**Watch face: list**
1. Send 4/0 with an empty body. Wait 8 s for 4/0.
2. Read `Watchface.1.1[]` and keep `{id, name, isCurrent, canRemove}`, and `{canEdit, style, slotItems, styleColorIndex}` to change a style.

**Watch face: set current**
1. Send 4/1 `{2: id}`. Wait 8 s for 4/1.
2. Then 4/0, also when no answer came. The face is on when the list says so.
3. When the band said yes (`Watchface.4 == true`) and the list doesn't show it, ask for the list once more 2 s later. Nobody has timed how long a real band takes.
4. Without a list, `Watchface.4` decides.

**Watch face: delete**
1. Only if the face is in the list, `canRemove` is true and `isCurrent` is false.
2. Send 4/2 `{2: id}`. Wait 8 s for 4/2 `{4: ok}`.
3. Then 4/0, and judge as for 4/1: the face is gone when it isn't in the list.

**Watch face: change the style**
1. Offer it only when `canEdit` is true and the style in use is one of the names known for this face (§1.8).
2. Send 4/0 and read the face again: the person may have changed it on the wrist.
3. Send 4/11 `{12: {1: id, 2: true, 6: style, 12: its slots, 14: its colour}}`.
4. Send 4/0, and once more 2 s later if the band said 0 and the list has another style. The style is changed only when the list says so.

**Watch face: install**
1. **Parse the file.**
   - Read the magic, ID, name and preview size (§1.7).
   - Refuse a file with no ID (v3), a non-digit ID, or a size of 0 or over 32 MiB.
   - If the ID is all zeros (a placeholder), write a fresh random ID of the same length into the copy you send (see [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.7).
   - Compute the md5.
2. **Prepare.**
   - Send 4/0 and keep the version that the band has of this face, if any.
   - Send 4/4 `{6: {1: id, 2: size, 3: version}}`. Wait 8 s for 4/4.
   - Read the status from `Watchface.5`, or else from `Watchface.9.2`.
   - **0**: go on.
   - **2 or 5**: already installed. Skip to step 6, which makes it current.
   - **Non-zero and `Watchface.9.5 == true`**: ask "Replace the current face?". If yes, go on; if no, stop.
   - **Otherwise**: stop and show the meaning from §1.6.
3. **Handshake.**
   - Send 22/0 `{1: {1: 16, 2: md5, 3: size}}`. Wait 8 s for the 22/0 ack.
   - Stop if errno ≠ 0, or if the ack's md5 is present and different.
   - If resume > 0, send from that byte on (§3), and count what is there already in the progress.
   - Chunk size: the ack's field 5, or 2048 if it's missing.
4. **Send the parts.**
   - Build them as in §3.
   - Send them on channel 2 with a small in-flight window.
   - Show progress as acknowledged parts out of the total.
   - Abort if 40 s pass with no transport ACK, if the link drops, or if a 22/1 with control 3 arrives.
5. **Wait for the result.**
   - Wait up to **80 s** for 4/5 with `{7: {1: id, 2: code}}`.
   - Ask the band for nothing in the first 10 s: it may be writing the face. From then on also send 4/0 every 3 s. The face is in once the list has the ID with the version of the file.
   - Code 2 or 3, with a matching ID, means installed.
   - Any other code means failed: map 4 with §1.6, and use "Couldn't install" for the rest, 1 included.
   - **If neither came in time**, don't fail yet: judge by the list in step 6.
6. **Make it current.**
   - Unless the code was 3 or the list shows it on the wrist, send 4/1 `{2: id}` and wait 8 s.
   - Then send 4/0 and check that the ID is there with the version of the file, once more 2 s later if the band had said that it is. That check is the final success or failure. An older version with the same ID is a failure.
   - A band that lists no versions is taken at its word when it had this ID before. Without its word, that is a failure.

**RPK: list**
1. Send 20/0 with an empty body. Wait 8 s for 20/0.
2. Read `Rpk.1.1[]` and keep `{package, fingerprint, versionCode, canRemove, name}`.

**RPK: install**
1. **Parse the file.**
   - Open the zip and read `manifest.json` → `package`, `name`, `versionName`, `versionCode` (default 1).
   - Refuse if `package` is missing, or the size is 0 or over 32 MiB.
2. **Prepare.**
   - Send 20/1 `{2: {1: package, 2: versionCode, 3: size}}`. Wait 8 s for 20/1.
   - `Rpk.3.1 == 0` means go on. Anything else: stop and log the code.
3. **Handshake.** As for faces, with type **64**.
4. **Send the parts.** As for faces.
5. **Wait for the result.**
   - Send 20/0 every 3 s for up to 80 s, and stop at a 20/2 too.
   - Success means the package is in the list, with the new `versionCode` if it had one. An older version that is still there means nothing yet.
   - At the end send 20/0 once more and judge by the list.

**RPK: uninstall**
1. Only if the package is in the list and `canRemove` is not false.
2. Send 20/3 `{5: {1: package, 2: fingerprint}}`.
3. A Band 10 gives no reply (firmware 3.2.7). The app waits up to 3 s for one of another model, then sends 20/0, and once more 2 s later if the package is still there.
4. Success means the package is gone. With neither a reply nor a list, say that the band didn't answer.

**RPK: launch** (optional)
1. Send 20/4 `{6: {1: {1: package, 2: fingerprint}, 2: package}}`.
2. Success is a 20/6 for that package within 8 s.

**Errors to show the user.** Busy, low battery, no storage, too many faces, already installed, band cancelled, timed out, disconnected, and "this file isn't a Band 10 face/app".

---

## 6. Open questions

1. Does the Band 10 send 4/5 after a face upload, and 20/2 after an RPK upload? With what timing? By the program of firmware 3.2.7 the 4/5 always comes (§1.5).
2. Does a real band give the 4/4 codes of §1.6? They were read in the program of firmware 3.2.7, except 0 and 2.
3. What chunk size does the Band 10 put in the 22/0 ack for large files? Does an upload that was cut go on from its offset as §3 says?
4. What are the RPK prepare failure codes?
5. What exactly is the RPK fingerprint (a digest of the signing certificate)?
6. What do 22/1 control 3, 20/10 and the unknown fields (ack field 3, `FacePrepareReply.3`, `Rpk.3.2`) mean?
7. Does the wrist follow an edit (4/11) as §1.8 says? Does a file with the ID and the version of a deleted built-in face bring it back (§1.4)?
8. What does the band say in 4/0 as the name of the three built-in faces that only have a Chinese one in their table (§1.7)?
