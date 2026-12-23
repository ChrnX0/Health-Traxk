# Widgets beside the watch face (2/83, 2/84, 2/85)

The formats and the behaviour below come from a static reading of the band's own program (firmware 3.2.7) and of the official app (Mi Fitness 3.60.0i). **Nothing here has been seen on a Band 10 yet.** Names are ours.

| Command | Direction | Payload |
|---|---|---|
| 2/83 | read the widgets on the band | empty request; reply in System.53 (list) |
| 2/84 | write them | System.53 (list); answered with a status and nothing else |
| 2/85 | read every widget the band can show | empty request; reply in System.54 (catalogue) |

```
list       {1: repeated widget, 2: uint32 fewest it takes?, 3: uint32 most it takes?}
catalogue  {1: repeated app}
app        {1: uint32 app, 2: string name?, 3: repeated widget}
widget     {1: uint32 id, 2: string name?}
```

- Each widget is a whole screen, reached by swiping from the watch face. Its id is `app << 16 | number`: 0x000C0001 is widget 1 of app 0x0C (sleep).
- The list has the order of the screens. The Band 10 says it takes from 0 to 8, and an empty list is answered like any other.
- Names are in the band's language. In the 2/83 reply they are cut to 31 bytes, so the catalogue's are the ones to show.
- It leaves the factory with 0x00130001 (today's figures), 0x00050001 (heart rate), 0x00210002 (this week's weather) and 0x000C0001 (sleep).

## Writing

The whole list goes each time, in order, and each widget carries only its id (field 1). Fields 2 and 3 are left out. A new widget goes at the end.

**Status 0 doesn't mean it was kept.** The band says 0 to every list it could read:

- one with more than 8 widgets isn't stored, and the old one stays;
- an id it doesn't know is stored as it came;
- an empty list takes every widget away.

So the size is checked before sending, and only the list read back tells what is there.

## The older commands (2/51, 2/52, 2/53)

In their format a screen can hold several small widgets. Firmware 3.2.7 still answers the two reads, and refuses the write (2/52) with status 3 for every widget but the NFC card: it looks for a 16-bit number where its own ids have 32 bits. So this write can't change a Band 10 with that firmware.

| Command | Payload |
|---|---|
| 2/51 | reads the screens: System.28 `{1: repeated screen, 2: bool whole list, 3: {1: min, 2: max, 3: layouts}}` |
| 2/52 | writes System.28 |
| 2/53 | reads System.29 `{1: repeated widget}` |

```
screen  {1: sequence, 2: layout, 3: repeated widget}
widget  {1: size, 2: function, 3: subtype, 4: name?, 5: sport?, 6: app id?, 7: ?, 8: ?}
```

Health-Traxk used them at first and doesn't any more.

## What Health-Traxk does

- The list is a setting like the others, `SettingKind.WIDGETS`: read at login and when the screen opens, written once with **Save**, read back, kept in the history and undone from there. `protocol/features/Widgets.kt` has the format, and refuses a list of the wrong size or with the same widget twice.
- `WidgetsFeed` asks for the catalogue when the screen opens, once per connection. Without it the widgets on the band can still be moved and taken off.
- `BandWidgetsScreen` shows both. A widget the band gives no name to goes by its number.

## Open questions

1. Does a real Band 10 answer 2/83 and 2/85 as read here, and does the screen change at once after 2/84?
2. Does the band show a card for each of the 31 widgets it lists, or does it leave out some of them by region or model?
3. What does it do with an id it doesn't know? Never sent.
