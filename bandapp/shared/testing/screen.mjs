// Where the texts of a page (run-app.mjs's tree()) end up on the Band 10's screen, so that a test can
// ask for those that would be cut, covered or out of the round ends. The boxes follow the framework's
// documentation and the letters the band's own font; how the band really breaks a line, and what it
// does with one too many, still needs a look on the wrist.
import { ASCENT, LINE, widthOf } from '../letters.js'

const SCREEN = { x: 0, y: 0, w: 212, h: 520, r: 106 }

const px = (v, or = 0) => (v === undefined ? or : parseFloat(v))
const sides = (css, what) => ['Top', 'Right', 'Bottom', 'Left'].map((s) => px(css[what + s]))
const text = (v) => (v === undefined || v === null ? '' : String(v))

/** The lines of [value]; `torn` when a word is wider than [room] and goes on in the next line. */
function linesIn(value, size, room) {
  const lines = []
  let torn = false
  value.split(' ').forEach((word) => {
    const last = lines.length - 1
    if (lines.length && widthOf(lines[last] + ' ' + word, size) <= room) { lines[last] += ' ' + word; return }
    if (widthOf(word, size) <= room) { lines.push(word); return }
    torn = true
    let part = ''
    for (const letter of word) {
      if (part && widthOf(part + letter, size) > room) { lines.push(part); part = '' }
      part += letter
    }
    lines.push(part)
  })
  return { lines, torn }
}

function sizeOf(node, room) {
  const { css } = node
  const w = px(css.width, null)
  const h = px(css.height, null)
  if (node.tag === 'text') {
    const size = px(css.fontSize, 30)
    const width = w ?? Math.min(room, widthOf(text(node.value), size))
    const { lines } = linesIn(text(node.value), size, width)
    return { w: width, h: h ?? Math.min(lines.length, css.lines > 0 ? css.lines : Infinity) * LINE * size }
  }
  const [top, right, bottom, left] = sides(css, 'padding')
  const kids = inFlow(node).map((n) => outerSize(n, (w ?? room) - left - right))
  const sum = (of) => kids.reduce((all, k) => all + k[of], 0)
  const most = (of) => kids.reduce((all, k) => Math.max(all, k[of]), 0)
  const column = css.flexDirection === 'column'
  return { w: w ?? (column ? most('w') : sum('w')) + left + right, h: h ?? (column ? sum('h') : most('h')) + top + bottom }
}

const inFlow = (node) => node.children.filter((n) => n.css.position !== 'absolute')

function outerSize(node, room) {
  const [top, right, bottom, left] = sides(node.css, 'margin')
  const own = sizeOf(node, room - left - right)
  return { w: own.w + left + right, h: own.h + top + bottom }
}

/** Every node with its place, those inside a scroll marked: they can be moved to the middle. */
function placed(node, x, y, room, inside = [], scrolls = false) {
  const { css } = node
  const { w, h } = sizeOf(node, room)
  const box = { node, x, y, w, h, r: Math.min(px(css.borderRadius), w / 2, h / 2), inside, scrolls }
  const [top, right, bottom, left] = sides(css, 'padding')
  const within = { inside: [...inside, box], scrolls: scrolls || node.tag === 'scroll' }
  const free = { w: w - left - right, h: h - top - bottom }
  const column = css.flexDirection === 'column'
  const flow = inFlow(node)
  const outer = flow.map((n) => outerSize(n, free.w))
  const shift = (how, rest) => (how === 'center' ? rest / 2 : how === 'flex-end' ? rest : 0)
  const long = column ? 'h' : 'w'
  let along = shift(css.justifyContent, free[long] - outer.reduce((all, o) => all + o[long], 0))
  const kids = flow.flatMap((n, i) => {
    const across = shift(css.alignItems, column ? free.w - outer[i].w : free.h - outer[i].h)
    const margin = sides(n.css, 'margin')
    const at = placed(n, x + left + margin[3] + (column ? across : along), y + top + margin[0] + (column ? along : across), free.w - margin[1] - margin[3], within.inside, within.scrolls)
    along += outer[i][long]
    return at
  })
  const loose = node.children.filter((n) => n.css.position === 'absolute')
    .flatMap((n) => placed(n, x + px(n.css.left), y + px(n.css.top), w, within.inside, within.scrolls))
  return [box, ...kids, ...loose]
}

/** The lines of a text as rectangles around their letters. */
function inked({ node, x, y, w }) {
  const { css } = node
  const size = px(css.fontSize, 30)
  const { lines, torn } = linesIn(text(node.value), size, w)
  const shown = css.lines > 0 ? lines.slice(0, css.lines) : lines
  return {
    size,
    torn,
    cut: lines.length - shown.length,
    lines: shown.map((line, i) => {
      const width = widthOf(line, size)
      const left = x + (css.textAlign === 'center' ? (w - width) / 2 : css.textAlign === 'right' ? w - width : 0)
      const foot = y + (ASCENT + i * LINE) * size
      return {
        line,
        x1: left,
        x2: left + width,
        y1: foot - (/[À-Ý]/.test(line) ? 0.94 : 0.76) * size,
        y2: foot + (/[gjpqyçÇQ,;()|/]/.test(line) ? 0.24 : 0.01) * size,
      }
    }),
  }
}

/** Whether the rectangle [k] is in the box [b], round corners included, but for [slack] px. */
function isIn(k, b, slack = 0.5) {
  const out = (px1, py1) => {
    if (px1 < b.x - slack || px1 > b.x + b.w + slack || py1 < b.y - slack || py1 > b.y + b.h + slack) return true
    const dx = Math.max(b.x + b.r - px1, px1 - (b.x + b.w - b.r), 0)
    const dy = Math.max(b.y + b.r - py1, py1 - (b.y + b.h - b.r), 0)
    return dx > 0 && dy > 0 && Math.hypot(dx, dy) > b.r + slack
  }
  return ![[k.x1, k.y1], [k.x2, k.y1], [k.x1, k.y2], [k.x2, k.y2]].some(([a, c]) => out(a, c))
}

const meet = (a, b) => a.x1 < b.x2 && b.x1 < a.x2 && a.y1 < b.y2 && b.y1 < a.y2

/** What the wearer couldn't read on this page, in words; empty when every text is whole. */
export function unread(tree) {
  const boxes = tree.flatMap((n) => placed(n, 0, 0, SCREEN.w))
  const texts = boxes.filter((b) => b.node.tag === 'text' && text(b.node.value).trim() !== '').map((b) => ({ ...b, ...inked(b) }))
  const drawn = boxes.filter((b) => b.node.src || (b.node.css.backgroundColor && b.w > 0 && b.h > 0))
  const found = []
  texts.forEach((t, i) => {
    const say = (what) => found.push(`"${t.node.value}" (${t.size}px) ${what}`)
    if (t.torn) say('has a word wider than its line')
    if (t.cut > 0) say(`needs ${t.cut} more line${t.cut > 1 ? 's' : ''}`)
    // The page itself is as large as the screen.
    const own = t.inside.filter((b) => b.node.css.backgroundColor && b.w < SCREEN.w)
    t.lines.forEach((k) => {
      if (!t.scrolls && !isIn(k, SCREEN)) say(`runs out of the screen with "${k.line}"`)
      own.filter((b) => !isIn(k, b)).forEach(() => say(`runs out of its box with "${k.line}"`))
      if (px(t.node.css.height, null) !== null && k.y2 > t.y + t.h + 1) say(`runs out of its height with "${k.line}"`)
      drawn.filter((b) => !t.inside.includes(b) && meet(k, { x1: b.x, x2: b.x + b.w, y1: b.y, y2: b.y + b.h }))
        .forEach((b) => say(`touches what is at ${Math.round(b.x)},${Math.round(b.y)} with "${k.line}"`))
      texts.slice(i + 1).forEach((o) => o.lines.filter((l) => meet(k, l)).forEach((l) => say(`touches "${l.line}"`)))
    })
  })
  return found
}
