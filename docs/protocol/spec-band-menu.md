# The band's own Settings menu

Status: **read in the program of firmware 3.2.7, not yet compared with a band on a wrist.** The names are the band's own, here in English; `strings_only_on_band.xml` has them in both languages of the app. Another version may have others.

Notation: `T/S` means `Command.type = T`, `Command.subtype = S`.

## 1. Summary

- The menu always has the same 13 lines, in the order of §2.
- **Much of what it holds can't be changed from the phone, nor read.** Of the 278 commands that the band lets in ([spec-band-settings-extra.md](spec-band-settings-extra.md) §11), none changes what §2 marks **Band**. Found setting by setting: everything in the program that writes the value which the band keeps for it was followed, and it's always a page of the band itself.
- So OpenMemeBand tells where such a setting is on the wrist, in place of a switch that would do nothing (§4).

## 2. The 13 lines

"Phone" is the command that changes the same thing from the phone. **Band** marks what only the band changes.

| Line | Inside | Choices | From the phone |
|---|---|---|---|
| Running mode | Pebble mode, Necklace mode | One of the two, or neither | 2/15, System.35 field 3 |
| | Sync workouts | None: it explains how to use the two modes | — |
| Home screen | Band display → Press and hold screen | On or off: holding the screen for 1 s opens the face editor | **Band** |
| | Widgets | Which, and in what order | 2/84 |
| | Control center → Xiaomi Smart Hub | On or off: other Xiaomi devices, from data that the phone sends | **Band** |
| Display | Brightness | Auto, or a fixed level | **Band** |
| | Auto lock | 5, 10, 20 or 30 s, 1 or 5 min | **Band** |
| | Raise to wake | Off, All day, Scheduled with a start and an end | **Band** (2/25 is dropped) |
| | Screen on for | 5, 10, 15 or 20 min each time | **Band** |
| | Always-on display | Off, Smart, Scheduled with a start and an end | **Band** (2/66 is refused) |
| | Cover to sleep | On or off | **Band** |
| Vibration | Vibration intensity | Strong, Standard, Soft | **Band** |
| | Custom vibration | The vibration of each kind of alert | 2/47, 2/58 to 2/61 |
| | System vibration | On or off for each of four: swiping lists, swiping right to go back, the PIN, turning a feature on or off | **Band** |
| DND settings | DND | Off, All day, On for 1 h, On for 4 h, or on chosen days with a start and an end | **Band** |
| | Sleep mode | On or off: DND turns on when the band sees that its wearer fell asleep | **Band** (17/9 is dropped) |
| Notifications | Wake screen, Notify only when phone is locked, Notify only when worn | On or off | 2/15, System.35 field 1 |
| Auto detect | Auto detect | On or off: asks whether to start a workout when it notices walking, running, cycling, jump rope, elliptical or rowing | **Band** |
| | End workout reminders | On or off | **Band** |
| Share HR | Turn on | On or off, then start a workout or stop sharing ([spec-band-settings-extra.md](spec-band-settings-extra.md) §5) | **Band** |
| Preferences | Wake method | Tap screen, Swipe up | **Band** |
| | Lock screen | On or off: after waking, the screen has to be swiped up | **Band** |
| PIN | Set PIN, Turn off PIN, Change PIN | 6 digits | 2/21, System.19: state 1 takes the PIN off, state 2 with a text makes that text the PIN. 2/9 tells whether there is one, never which ([spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.3) |
| Battery | Battery saver | On until the screen is held or the band is charged: only the clock, the steps and NFC go on | **Band** |
| | Optimization | Lists what uses the most, with the hours to be gained by turning it off | **Band** |
| | Learn more | None | — |
| System | Reboot, Power off | — | **Band** |
| | Connect new phone | — | **Band**. 2/63 comes close: the band takes another phone and goes back to its first screen. Never sent |
| | Reset | Erases everything | 2/0 with the value 1 ([spec-band-settings-extra.md](spec-band-settings-extra.md) §4) |
| About | Name, model, version, serial number, address, certification | None | Read with 2/2 |

What the band itself says of them:

- **Always-on display** can halve the battery life, turns Raise to wake off, and goes off while its wearer sleeps or has the band off.
- **Auto detect** uses more battery and stays quiet while DND is on. **Auto lock** and **Screen on for** warn of the battery too.
- **Share HR** doesn't go with water sports.
- **The PIN** can't be turned off while a bank card is on the band. Only its own page looks at the cards: 2/21 doesn't.
- **Connect new phone** disconnects the band from the one that it has.

What it doesn't say: while **Running mode** is on, three lines of Display have values that nobody chose, and get their own back when it's turned off. Pebble mode turns Raise to wake and Always-on display off and sets Auto lock to 5 s. Necklace mode turns Raise to wake off, sets Auto lock to 3 min and changes Always-on display too.

## 3. What the program has and the menu doesn't

By the same reading, so a wrist may still show otherwise:

- **Taps on the side of the band** (two or three, each for an action): the page is there and the choices are kept, but nothing in the program opens it.
- **Quick gestures of the wrist**: the page asks for texts that the band doesn't have, and no line leads to it.
- **The app list as icons or as a list**: kept, and never used ([spec-display-layout.md](spec-display-layout.md) §2).
- **DND together with the phone's**: the texts exist, no line has it, and what the phone writes is kept as off ([spec-notifications-calls-find.md](spec-notifications-calls-find.md) §5.2).
- **A night mode for the screen**: no text of the band names one. The closest are DND at set hours and Sleep mode.
- **Which wrist, left or right**, and **units of distance**: no line of the menu has them.
- **The voice assistant**: what it understood comes from the phone (14/0), and by it the brightness and Raise to wake change, and the page of Reboot and Power off opens. The program registers it only on the models `miwear.watch.o66nfc`, `o66tc`, `o6610` and `o66lj`. On `o66gl`, sold outside China, nothing is there to take a 14/0.

No command restarts the band or turns it off, and none sets how strong all its vibrations are. **Don't look for one by trying values of 2/0**: it's the command that erases the band.

## 4. What OpenMemeBand does

- **`OnlyOnBand`** (`ui/control/OnlyOnBand.kt`) lists the 22 settings marked **Band** above, each with its line of the menu, its name on the band and what it does.
- **Controle → Tela e aparência → Só na pulseira** (`OnlyOnBandScreen`) lays them out as the band does, to be followed with the wrist beside the phone.
- **Controle's search** finds each by its name on the band and by the words that people use for it ("luminosidade", "travou", "reunião"), and says the way there on the wrist. Among equals, what can be changed in the app comes first.
- **What other bands take from the phone** (raise to wake, always-on display, sleep mode, night mode) keeps its own item, and `ControlItem.wrist` gives the way on a Band 10, where that item isn't offered.
- **Tela e bloqueio** and **Vibração por tipo de aviso** lead to the page too.
- All this shows only where the menu is known (`BandSupport.OWN_MENU`, true for a Band 10). With another band the app says that it doesn't know the menu.

A setting that turns out to have a command leaves `OnlyOnBand` and gets an item of its own in `ControlCatalog`.

## 5. To check on a wrist

- Are the 13 lines there, in this order and with these names? Does a line show that isn't in §2?
- Do the taps on the side or the quick gestures show up anywhere?
- How does the band turn on again after **Power off**? No text of its own says it.
