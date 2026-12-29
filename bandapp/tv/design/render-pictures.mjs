// The app's icon (src/common/logo.png) and what its keys and pages show (src/common/keys), each at
// the size it is shown at. Run with: node design/render-pictures.mjs
//
// The band seems to keep a picture it has drawn by its path, even across a reinstall: one that
// changes after a release needs a new name (bandapp/README.md).
import { mkdirSync, writeFileSync } from 'node:fs'
import { all, arc, box, circle, draw, edge, line, polygon, without } from '../../shared/design/draw.mjs'

const WHITE = '#ffffff'
const BLACK = '#000000'
const ACCENT = '#3ee08f'
const RED = '#ff6b6b'
const GREY = '#8c8c8c'

// All on a grid of 48, with the same thickness.
const W = 5
const speaker = polygon([[7, 19], [14, 19], [24, 10], [24, 38], [14, 29], [7, 29]], 1.5)
const power = all(arc(24, 26, 15, -55, 235, W), line([[24, 6], [24, 24]], W))
const tv = all(edge(box(5, 9, 38, 26, 5), 3.5), line([[17, 41], [31, 41]], 3.5))
const phone = all(edge(box(14.75, 6.75, 18.5, 34.5, 3.25), 3.5), box(20, 9.5, 8, 2.5, 1.25), circle(24, 37, 2))

const PICTURES = {
  up: [42, [[line([[11, 30], [24, 17], [37, 30]], W), WHITE]]],
  down: [42, [[line([[11, 18], [24, 31], [37, 18]], W), WHITE]]],
  left: [42, [[line([[30, 11], [17, 24], [30, 37]], W), WHITE]]],
  right: [42, [[line([[18, 11], [31, 24], [18, 37]], W), WHITE]]],
  back: [36, [[all(line([[17, 7], [7, 17], [17, 27]], W), line([[8, 17], [29, 17]], W), arc(29, 27, 10, -90, 90, W), line([[29, 37], [19, 37]], W)), WHITE]]],
  home: [36, [[all(line([[6, 24], [24, 8], [42, 24]], W), without(polygon([[13, 22], [24, 12], [35, 22], [35, 39], [13, 39]], 1.5), box(20.5, 28, 7, 14, 1.5))), WHITE]]],
  quieter: [36, [[all(speaker, line([[31, 24], [42, 24]], W)), WHITE]]],
  louder: [36, [[all(speaker, line([[31, 24], [42, 24]], W), line([[36.5, 18.5], [36.5, 29.5]], W)), WHITE]]],
  mute: [32, [[all(speaker, line([[31.5, 19], [41.5, 29]], W), line([[41.5, 19], [31.5, 29]], W)), WHITE]]],
  play: [36, [[all(polygon([[8, 13], [8, 35], [24, 24]], 2), line([[32, 13], [32, 35]], W), line([[41, 13], [41, 35]], W)), WHITE]]],
  power: [30, [[power, RED]]],
  wake: [64, [[power, BLACK]]],
  other: [20, [[all(line([[8, 16], [40, 16]], W), line([[31, 7], [40, 16]], W), line([[40, 32], [8, 32]], W), line([[17, 41], [8, 32]], W)), ACCENT]]],
  tv: [64, [[tv, GREY]]],
  phone: [64, [[phone, GREY]]],
}

const common = new URL('../src/common/', import.meta.url).pathname
mkdirSync(common + 'keys', { recursive: true })
for (const [name, [size, layers]] of Object.entries(PICTURES)) writeFileSync(`${common}keys/${name}.png`, draw(size, 48, layers))

// A TV with the arrows and the OK of a remote on it.
const arrow = (dx, dy) => polygon([[-9, 0], [0, -9], [9, 0]].map(([x, y]) => [96 + dx * 17 + (dx ? -y * dx : x), 90 + dy * 17 + (dx ? x : -y * dy)]), 2)
writeFileSync(common + 'logo.png', draw(192, 192, [
  [circle(96, 96, 96), BLACK],
  [all(edge(box(34, 46, 124, 88, 14), 10), line([[72, 151], [120, 151]], 10), circle(96, 90, 8), arrow(0, -1), arrow(0, 1), arrow(-1, 0), arrow(1, 0)), ACCENT],
]))
console.log('ok')
