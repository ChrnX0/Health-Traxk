// Draws the band apps' pictures in plain Node (zlib only, no downloads): shapes given by how far each
// point is from them, so that every edge comes out smooth at the size it is shown at.
//
// The band draws a palette PNG's transparent pixels black, so this writes truecolour + alpha
// (RGBA, colour type 6) like every bundled PNG (bandapp/README.md).
import { deflateSync } from 'node:zlib'

// --- shapes: each a function (x, y) => distance, negative inside ---

export const circle = (cx, cy, r) => (x, y) => Math.hypot(x - cx, y - cy) - r

/** A line from one point to the next, [w] thick with round ends. */
export const line = (points, w) => (x, y) => {
  let near = Infinity
  for (let i = 0; i + 1 < points.length; i++) {
    const [ax, ay] = points[i]
    const [bx, by] = points[i + 1]
    const [dx, dy] = [bx - ax, by - ay]
    const t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy || 1)))
    near = Math.min(near, Math.hypot(x - ax - t * dx, y - ay - t * dy))
  }
  return near - w / 2
}

/** The part of a circle from [from] to [to] degrees, clockwise from the right, [w] thick with round ends. */
export const arc = (cx, cy, r, from, to, w) => {
  const at = (deg) => [cx + r * Math.cos(deg * Math.PI / 180), cy + r * Math.sin(deg * Math.PI / 180)]
  const [a, b] = [at(from), at(to)]
  return (x, y) => {
    const deg = ((Math.atan2(y - cy, x - cx) * 180 / Math.PI - from) % 360 + 360) % 360
    const near = deg <= to - from ? Math.abs(Math.hypot(x - cx, y - cy) - r) : Math.min(Math.hypot(x - a[0], y - a[1]), Math.hypot(x - b[0], y - b[1]))
    return near - w / 2
  }
}

/** Filled, its corners rounded by [r]. */
export const polygon = (points, r = 0) => (x, y) => {
  let near = Infinity
  let inside = false
  for (let i = 0, j = points.length - 1; i < points.length; j = i++) {
    const [ax, ay] = points[j]
    const [bx, by] = points[i]
    const [dx, dy] = [bx - ax, by - ay]
    const t = Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / (dx * dx + dy * dy)))
    near = Math.min(near, Math.hypot(x - ax - t * dx, y - ay - t * dy))
    if ((ay > y) !== (by > y) && x < (bx - ax) * (y - ay) / (by - ay) + ax) inside = !inside
  }
  return (inside ? -near : near) - r
}

export const box = (x0, y0, w, h, r) => (x, y) => {
  const dx = Math.abs(x - x0 - w / 2) - w / 2 + r
  const dy = Math.abs(y - y0 - h / 2) - h / 2 + r
  return Math.hypot(Math.max(dx, 0), Math.max(dy, 0)) + Math.min(Math.max(dx, dy), 0) - r
}

/** Only the edge of [shape], [w] thick. */
export const edge = (shape, w) => (x, y) => Math.abs(shape(x, y)) - w / 2
export const all = (...shapes) => (x, y) => Math.min(...shapes.map((s) => s(x, y)))
export const without = (shape, cut) => (x, y) => Math.max(shape(x, y), -cut(x, y))

// --- the picture ---

/**
 * A PNG of [size] px a side, from shapes on a grid of [grid] a side. [layers] go one over the other: [shape, '#rrggbb'].
 */
export function draw(size, grid, layers) {
  const scale = size / grid
  const pixels = Buffer.alloc(size * size * 4)
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let [r, g, b, a] = [0, 0, 0, 0]
      for (const [shape, colour] of layers) {
        const cover = Math.max(0, Math.min(1, 0.5 - shape((x + 0.5) / scale, (y + 0.5) / scale) * scale))
        if (cover === 0) continue
        const [cr, cg, cb] = [1, 3, 5].map((i) => parseInt(colour.slice(i, i + 2), 16))
        const whole = cover + a * (1 - cover)
        const mix = (over, under) => (over * cover + under * a * (1 - cover)) / whole
        ;[r, g, b, a] = [mix(cr, r), mix(cg, g), mix(cb, b), whole]
      }
      pixels.set([r, g, b, a * 255].map(Math.round), (y * size + x) * 4)
    }
  }
  return png(size, pixels)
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

function png(size, pixels) {
  const head = Buffer.alloc(13)
  head.writeUInt32BE(size, 0)
  head.writeUInt32BE(size, 4)
  head[8] = 8 // bit depth
  head[9] = 6 // RGBA
  const raw = Buffer.alloc(size * (size * 4 + 1)) // each row begins with a 0: no filter
  for (let y = 0; y < size; y++) pixels.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4)
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', head),
    chunk('IDAT', deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}
