# Remote control of a TV (Google TV and Android TV)

How the phone commands a TV over Wi-Fi: the protocol of Google's own remote on the phone, known as version 2. The design of the feature is in [controle-da-tv.md](../controle-da-tv.md), and what the band and the phone say to each other in [bandapp/README.md](../../bandapp/README.md).

Status: **pairing and keys not yet confirmed on a real TV with this app.** Three things stand behind this page:

- **[androidtvremote2](https://github.com/tronikos/androidtvremote2)** 0.3.3 (Apache-2.0), which commands real TVs. The field numbers come from it, and it pairs with the pretend TV of our tests (`SimulatedTv`) and sends it keys.
- **A real Chromecast with Google TV** (Android 14, remote service 7.1), looked at without pairing: marked "seen".
- Android's own rules for apps, in §7.

## 1. Ports, encryption, frames

| Port | For |
|---|---|
| 6467 | Pairing |
| 6466 | Keys and state |

- **TLS on both, and both sides show a certificate.** The phone makes its own: RSA 2048, signed by itself. The TV asks for one and takes any on 6467 (seen, with a certificate made by the app, over TLS 1.3).
- **Each message** is a protobuf, with its length before it as a varint.
- The TV listens on both ports with its screen off (seen).

## 2. Pairing (6467)

Every message has 1: protocol version, always 2, and 2: status: 200 fine, 400 error, 401 bad configuration, 402 wrong secret.

| Field | Name | Body | Who |
|---|---|---|---|
| 10 | request | 1 service, `atvremote`; 2 name of the phone, which the TV shows | phone |
| 11 | request taken | 1 name of the TV | TV |
| 20 | options | 1 codes it can show, 2 codes it can take, both `{1 kind, 2 letters}`; 3 role | both, phone first |
| 30 | configuration | 1 `{1 kind, 2 letters}`, 2 role | phone |
| 31 | configuration taken | empty | TV, and the code is on its screen |
| 40 | secret | 1 bytes | phone |
| 41 | secret taken | 1 bytes | TV |

The code has 6 hexadecimal letters: kind 3, letters 6, role 1 (the side where it is typed).

**The secret** is the SHA-256 of these, one after the other:
1. the modulus and the exponent of the phone's key,
2. the modulus and the exponent of the TV's key,
3. the last 4 letters of the code, as 2 bytes.

Numbers are big-endian, without zeros in front. The first byte of the result has to be the first 2 letters of the code. So the phone notices 255 of 256 typing errors by itself, and the TV, which gives one chance only, keeps its code on the screen.

The code depends on the certificates that each side saw. Someone in the middle would show another, and the code wouldn't fit.

**The name.** The TV's certificate has it: `atvremote/<…>/<…>/<name>/<Bluetooth address>` in the common name, or the name at the end of a field of its own (`dnQualifier`) and `atvremote/<Bluetooth address>` in the common name (seen). It is the model, not the name that its owner gave it, which only the network tells (§6).

## 3. Keys and state (6466)

With the certificate that was paired. The TV speaks first.

| Field | Name | Body | Who |
|---|---|---|---|
| 1 | configure | 1 features, 2 `{1 model, 2 maker, 3 = 1, 4 = "1", 5 app, 6 version}` | TV, then phone |
| 2 | set active | 1 features | TV, then phone |
| 3 | error | 1 value, 2 message | TV |
| 8 | ping | 1 value, 2 | TV |
| 9 | pong | 1 the same value | phone |
| 10 | key | 1 number of Android's `KeyEvent`, 2: 1 down, 2 up, 3 down and up | phone |
| 40 | start | 1 whether the TV is on | TV, after the greeting and at each change |
| 50 | volume | 6 top, 7 level, 8 muted | TV, at each change |

- **Features**, one bit each: 1 ping, 2 keys, 4 keyboard, 8 voice, 32 power, 64 volume, 512 links. The phone answers with those that it wants among those that the TV has.
- **The first `start`** ends the greeting: from then on the TV takes keys.
- **Nothing confirms a key.** The phone only knows that the TV is there, by its pings.
- **The ping** comes 5 s after the last word of either side, and the TV hangs up after three with no answer. While keys follow each other there is none.
- **False and zero are not written**, so the `start` of a TV that is off is empty.
- **Power (26) is a toggle.** Android has keys that only wake (224) and only put to sleep (223); whether the TV obeys them from here isn't known.
- With the keyboard feature on, the TV also tells which app is open, and shows a notice at every text field.

## 4. A TV that says no

A phone that the TV doesn't know, on 6466, is cut off **with no TLS alert and before the TV shows its certificate** (seen): "connection reset" without a certificate, "connection closed" with one that was never paired. That looks the same as a TV that went away. The app then asks 6467, where any phone may come in: if the TV is there, it has forgotten the phone. An alert, in so many words, is a no as well.

## 5. What Health-Traxk does

- **Knows the TV by its key**: it keeps the SHA-256 of the public key that the TV showed at the pairing, and hangs up on whoever shows another.
- **Asks for ping, keys, power and volume**, and leaves the keyboard out: what is open on the TV is nobody's business.
- **Tells the TV no model and no maker of the phone.**
- **Connects when the band opens its remote**, or when a key is touched, and hangs up a minute after the last use: 20 s after, when the remote was closed on the wrist.
- **Throws a key away** when it couldn't be sent 4 s after the touch, and never sends one twice.
- **A finger that stays** on an arrow or on the volume sends the key again every 150 ms. On OK and Home it is one long press, 1 and then 2. Either ends when the finger leaves, or when the band hasn't said for 1.2 s that it is still there.
- **Power only as seen**: the band says whether it showed the TV on or off, and a TV that isn't so any more gets no Power.

`protocol/tv` has the messages and the encryption, with a pretend TV for the tests; `app/tv` the rest.

## 6. Finding the TV

mDNS, service `_androidtvremote2._tcp`. The instance is the name that the owner gave the TV, the port 6466, and the only attribute `bt`, the Bluetooth address, the same as in the certificate (seen, on two TVs). By it the app finds a TV again when its address changed.

## 7. What Android asks for

- **[Local network permission](https://developer.android.com/privacy-and-security/local-network-permission)**, from Android 17 on: without it the sockets only time out. It belongs to the group of nearby devices, so whoever gave Bluetooth to the app isn't asked again, but the app has to ask once, from a page.
- **[`NsdManager`](https://developer.android.com/reference/android/net/nsd/NsdManager)** shows a picker of the system's own when an app without that permission searches. The app looks at the permission first, and searches only from its page.

## 8. Open questions

1. Does 6466 show the same certificate as 6467? The app keeps both when they differ.
2. Does a TV that was just paired let the phone in at once?
3. Is a phone that was paired let in while the TV has slept for hours?
4. What does a held arrow do: does the TV repeat by itself?
5. What does a TV do with a code that nobody typed, when the phone hangs up?
