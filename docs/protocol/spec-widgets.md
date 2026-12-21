# Widget screens (2/51, 2/52, 2/53)

Field numbers and types come from a static reading of the official app (Mi Fitness 3.60.0i). **Nothing here has been seen on a Band 10.** Names are ours.

| Command | Direction | Payload |
|---|---|---|
| 2/51 | read the screens | empty request; reply in System.28 (list) |
| 2/52 | write the screens | System.28 (list); answered with a status |
| 2/53 | read every widget the band can show | empty request; reply in System.29 `{1: repeated widget}` |

```
list    {1: repeated screen, 2: bool whole list (left out when false), 3: limits}
limits  {1: min screens, 2: max screens, 3: bit mask of layouts}
screen  {1: sequence, 2: layout, 3: repeated widget}
widget  {1: size, 2: function, 3: subtype, 4: name?, 5: sport?, 6: app id?, 7: ?, 8: ?}
```

The layout fixes how many widgets a screen has and their sizes, in order. Function 16 is a sport; the others are known only by the names in the 2/53 reply.

## Writing

- **Moving or removing screens** sends the whole list, `2: true`, with the limits the band sent. Places count from 1.
- **Changing one screen** sends only that screen, without fields 2 and 3; its widgets carry only fields 1, 2, 3 and 5.

That `true` replaces the whole list and that a lone screen is matched by its sequence are inferences from how the app uses them.

## What Health-Traxk does

`protocol/features/Widgets.kt` and `WidgetsFeed` read 2/51 and then 2/53 when the Widgets screen opens. Before each write they read the list again and stop if it changed on the band; after it they read once more to check. The list first read on a connection is kept, so the user can put it back. Adding a screen is left out: the sequence of a new one isn't known.

## Open questions

1. Does the Band 10 answer 2/51 at all? The official app decides from a product list on Xiaomi's servers, not from a capability bit.
2. Newer devices may use 2/83 (read), 2/84 (write) and 2/85 (catalogue). When 2/51 gives no list the app sends 2/83 once; any answer shows in the connection log, undecoded.
