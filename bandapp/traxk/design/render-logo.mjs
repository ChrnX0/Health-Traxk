// The app icon (src/common/logo.png): the day's ribbon on a black circle.
// Pure Node (zlib only), no downloads. Run with: node design/render-logo.mjs
//
// The band draws a palette PNG's transparent pixels black, so this writes truecolour + alpha
// (RGBA, colour type 6) like every bundled PNG (bandapp/README.md).
import { deflateSync } from 'node:zlib'
import { writeFileSync } from 'node:fs'

const SIZE = 192 // same as Navigate's logo
const ACCENT = [0x3e, 0xe0, 0x8f]
const BLACK = [0, 0, 0]

// The ribbon: a soft S from top to bottom, coloured like a day (night, morning, effort, evening).
const COLOURS = [[0x4d, 0x5b, 0xff], [0x6f, 0xa8, 0xff], ACCENT, [0xff, 0xb7, 0x4d]]
const TOP = 38
const BOTTOM = 154
const HALF = 15

// The middle of the ribbon, close enough together that the edge comes out smooth.
const PATH = Array.from({ length: 201 }, (_, n) => {
  const p = n / 200
  return [SIZE / 2 + 26 * Math.sin(p * 2 * Math.PI), TOP + p * (BOTTOM - TOP), p]
})

function ribbonAt(x, y) {
  let best = null
  let near = HALF * HALF
  for (const q of PATH) {
    const d = (x - q[0]) ** 2 + (y - q[1]) ** 2
    if (d <= near) { near = d; best = q }
  }
  if (!best) return null
  const at = best[2] * (COLOURS.length - 1)
  const i = Math.min(COLOURS.length - 2, Math.floor(at))
  return COLOURS[i].map((c, k) => Math.round(c + (COLOURS[i + 1][k] - c) * (at - i)))
}

// 4 x 4 supersampling for smooth edges.
const SS = 4
const R = SIZE / 2
const pixels = Buffer.alloc(SIZE * SIZE * 4)
for (let y = 0; y < SIZE; y++) {
  for (let x = 0; x < SIZE; x++) {
    let inside = 0
    const sum = [0, 0, 0]
    for (let sy = 0; sy < SS; sy++) {
      for (let sx = 0; sx < SS; sx++) {
        const px = x + (sx + 0.5) / SS - R
        const py = y + (sy + 0.5) / SS - R
        if (px * px + py * py > R * R) continue
        inside++
        const c = ribbonAt(px + R, py + R) || BLACK
        for (let k = 0; k < 3; k++) sum[k] += c[k]
      }
    }
    const c = inside ? sum.map((v) => Math.round(v / inside)) : BLACK
    const o = (y * SIZE + x) * 4
    pixels[o] = c[0]
    pixels[o + 1] = c[1]
    pixels[o + 2] = c[2]
    pixels[o + 3] = Math.round((255 * inside) / (SS * SS))
  }
}

const CRC_TABLE = new Int32Array(256).map((_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c
})
function crc32(buf) {
  let c = -1
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8)
  return (c ^ -1) >>> 0
}
function chunk(type, data) {
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length)
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body))
  return Buffer.concat([len, body, crc])
}

const ihdr = Buffer.alloc(13)
ihdr.writeUInt32BE(SIZE, 0)
ihdr.writeUInt32BE(SIZE, 4)
ihdr[8] = 8 // bit depth
ihdr[9] = 6 // RGBA
const raw = Buffer.alloc(SIZE * (SIZE * 4 + 1))
for (let y = 0; y < SIZE; y++) {
  raw[y * (SIZE * 4 + 1)] = 0 // filter: none
  pixels.copy(raw, y * (SIZE * 4 + 1) + 1, y * SIZE * 4, (y + 1) * SIZE * 4)
}
const png = Buffer.concat([
  Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
  chunk('IHDR', ihdr),
  chunk('IDAT', deflateSync(raw, { level: 9 })),
  chunk('IEND', Buffer.alloc(0)),
])
const out = new URL('../src/common/logo.png', import.meta.url).pathname
writeFileSync(out, png)
console.log('ok', out, png.length, 'bytes')
