# Camera remote

Status: **not yet confirmed on hardware.** What a Band 10 does was read in its program (firmware 3.2.7), and what the phone does in the source of Android 17. Nobody has seen the button work from a wrist with this app yet.

Notation: `T/S` means `Command.type = T`, `Command.subtype = S`. All messages are proto2. Protobuf commands go on channel 1, encrypted (see [transport.md](transport.md)).

## 1. Summary

The band's Camera app is a **Bluetooth remote**, as a selfie stick is. A touch on it presses a volume key of the phone, and whatever camera app is open there takes the photo. Nothing of it passes over the protobuf link: the band tells neither that its app was opened nor that the button was touched, and no picture goes either way.

- **A Band 10 does it by itself.** No setting guards it. The read and the write of §5 (`2/7`, `2/8`) have no handler in 3.2.7, so they get no answer, and that says nothing about the button.
- **What can be missing is the phone's side.** Android 17 turns an input device away until the phone itself has asked for it once (§3).
- Another band may have the setting of §5.

## 2. What a Band 10 does

**It offers itself one second after it starts**, with a timer that has no condition before it: a HID device over Bluetooth Classic, never over BLE, named "Remote_Camera_HID_Device", of the provider "Xiaomi Technology Limited".

**What it can press** is one byte of the Consumer Control page (report id 1), one bit for each key:

| Bit | Key |
|---|---|
| 0 | Play/pause |
| 1 | Usage `0x183` |
| 2, 3 | Next track, previous track |
| **4** | **Volume down** |
| **5** | **Volume up** |
| 6, 7 | Usages `0x225` and `0x224` (forward, back) |

**The shutter is a volume key.** A touch sends `01 10`, the next one `01 20`, and so on by turns, each followed by `01 00`, which lets the key go. A touch that the link refuses is sent once more. With no camera open on the phone, the touch changes the volume.

**Its page looks at the wrong link.** It shows the button when the app's own session is up, and says that the phone is disconnected when it isn't. Whether the phone has taken the button isn't looked at: the page draws it, sounds and vibrates all the same, and on the phone nothing happens. The first times it asks to open the camera on the phone. The photo can wait 3 or 5 s, chosen on the band.

**The band is the one that calls.** With an Android phone (field 1 of the phone's info in `1/27` is 0) it calls the phone's input service each time the app's session comes up; with an iPhone, when its Camera is opened.

**Its name in the list of apps** (`2/29`, [spec-display-layout.md](spec-display-layout.md) §3) is the code `com.xiaomi.miwear.remote_camera`. The code of each app there is the name of its package.

## 3. What Android 17 does

Read in the tag [`android-17.0.0_r1` of the Bluetooth module](https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/tags/android-17.0.0_r1). Whether One UI does the same isn't known, and what an older Android does with an input device that nobody asked for wasn't read.

- **An input device that calls is taken only if the phone knows it**: it has connected to it as an input device before, or is asking for it at that moment. Any other is turned away after 1 s, or 4 s while pairing (`btif_hh.cc`, `hh_connection_allowed`). So the phone has to ask once, and from then on takes the band's own calls.
- **An app can ask**: `BluetoothDevice.connect()` is public since API 37. It connects all that both sides have and the user hasn't switched off. The app needs `BLUETOOTH_CONNECT` and the band registered as its own with `CompanionDeviceManager`; without that, or while the platform's flag `gatt_conn_settings` is off, the call throws `SecurityException` (`AdapterServiceBinder.java`, `Utils.enforceCdmAssociation`). What it returns only says that the request was taken.
- **It goes by the list of services that Android keeps of the band.** If the list lacks the input service (`0x1124`), the call returns success and does nothing for the button. `fetchUuidsWithSdp()` has the list made again.
- **By hand**, the switch "Input device" ("Dispositivo de entrada" in Android's own Portuguese) on the band's page in the Bluetooth settings has the phone connect when it's turned on. With it off, `connect()` leaves the button alone.
- **The button taken** is one more of the phone's input devices (`InputManager`), under the band's Bluetooth name, to which something may be added. No public call tells the address of an input device.

## 4. What OpenMemeBand does

Controle → O que ela leva → **Botão da câmera** (`ui/settings/CameraButtonPage.kt`, `data/CameraButton.kt`).

- **Says whether Android has the button**, by looking for an input device with the band's name.
- **Asks for it** on Android 17 and later, when the user presses "Ligar o botão": registers the band with `CompanionDeviceManager` if it isn't yet, has the list of services made again if it lacks the button, calls `connect()` and waits 15 s for the input device. It never asks by itself.
- **Leads to the Bluetooth settings** with the steps to do it by hand, when Android turns the request down or nothing comes of it, and always before Android 17.
- **Shows the touches.** While the page is open, a volume key that comes from the band's button is counted there and kept from the phone's volume. The first one takes the "em teste" seal off.
- **Says where the band has its Camera**, or that it's hidden, from the app list.
- **Opens the phone's camera** (`MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA`).

No picture passes through the app, and it needs no camera permission. Mi Fitness has a page for this too, but only for other watches.

**Not built: a camera screen of the app's own.** The camera that the phone already has takes the photo, with its own lenses, modes and gallery.

## 5. The setting of other bands

A band can have the remote behind a setting. On such a band the switch is at the top of the same page (`features/CameraRemoteSwitch.kt`, `ui/settings/CameraButtonPage.kt`).

| Command | Direction | Body | Notes |
|---|---|---|---|
| `2/7` | phone → band | none | Read the state |
| `2/7` | band → phone | `System{15: Camera{1: enabled}}` | Answer |
| `2/8` | phone → band | `System{15: Camera{1: enabled}}` | Write the state. Always write the bool, `false` included |
| `2/8` | band → phone | status (field 100) | Ack. Whether the band also echoes the body is not known; treat both as an ack. |

Example: write "on" = `08 02 10 08 22 04 7a 02 08 01`.

- **Reading.** The app sends `2/7` once per connection, after the login settings reads (and when the page opens, if that hasn't happened yet), with one retry after 5 s.
- **Showing.** The switch appears only once the band has answered `2/7`, in this session or an earlier one (remembered per band, `features/BandSupport.kt`). A Band 10 is never asked.
- **Writing.** The switch sends `2/8`, then reads `2/7` back after the ack, or after 5 s with no ack. The app never writes this setting on its own.

## 6. Open questions

1. Does One UI let the app ask, and does the button come? Paired from the phone, a Band 10 may already have been taken as an input device.
2. Does the on-screen keyboard still open while the button is connected? It should: a remote of media keys isn't a keyboard with letters.
3. What does the second link cost in battery?
