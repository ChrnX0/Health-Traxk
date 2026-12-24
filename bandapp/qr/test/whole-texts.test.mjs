// Whether each text shows whole on the band's screen, and each bar as thick as the phone counts on:
// run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'
import { unread } from '../../shared/testing/screen.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname

// The phone's own numbers.
const PHONE = readFileSync(new URL('../../../protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/features/BandCodes.kt', import.meta.url), 'utf8')
const phone = (name) => +PHONE.match(new RegExp(`const val ${name}: Int = (\\d+)`))[1]
const MOST_BARS = Math.floor(phone('BARS_SPACE_PX') / phone('MIN_BARS_PX'))

// Up to NAME_MAX letters; a Wi-Fi network gives its own name, in one word.
const NAMES = ['Academia', 'Passaporte de vacina', 'Cartão do supermercado', 'Carteirinhas do convênio', 'CARTEIRINHAS DO CONVÊNIO', 'VIVOFIBRA-A1B2C3-5G']
// Twenty digits are the most that go in so many bars, or thirteen letters.
const DIGITS = ['7891234567895', '12345678901234567890', 'WWWWWWWWWWWWW']

function start(language = 'pt') {
  const a = runApp(PAGE, newBand())
  a.advance(2000)
  a.receive({ t: 'list', l: language, c: NAMES.map((n, i) => ({ i: String(i), n, r: 1 })) })
  return a
}

/** The code of the name number [i] as the phone sends it, open on the band. */
function open(a, i, code) {
  a.receive({ t: 'code', i: String(i), r: 1, ...code })
  a.receive({ t: 'show', i: String(i) })
  a.advance(500)
}

const bars = (h, x) => ({ k: 'b', w: 1, h, g: Array.from({ length: h }, (_, i) => (i % 2 ? '0' : '8')).join(''), x })
const matrix = (w) => ({ k: 'm', w, h: w, g: 'f'.repeat(Math.ceil(w / 4) * w) })

/** What wouldn't show whole in each of [pages], by its name. */
const assertWhole = (pages) => assert.deepEqual(Object.fromEntries(pages.filter(([, bad]) => bad.length)), {})

test('the names are the longest that the phone lets in', () => {
  assert.equal(Math.max(...NAMES.map((n) => n.length)), phone('NAME_MAX'))
})

test('the list shows each name whole', () => {
  assertWhole(['pt', 'en'].map((l) => [l, unread(start(l).tree())]))
})

test('a page with no code yet, or waiting for one, shows whole', () => {
  assertWhole(['pt', 'en'].flatMap((l) => {
    const empty = runApp(PAGE, newBand())
    empty.advance(2000)
    empty.receive({ t: 'list', l, c: [] })
    return [[`${l} empty`, unread(empty.tree())], ...NAMES.map((name, i) => {
      const a = start(l)
      a.receive({ t: 'show', i: String(i) })
      a.advance(500)
      assert.match(a.text(), l === 'pt' ? /Buscando/ : /Getting/)
      return [`${l} waiting ${name}`, unread(a.tree())]
    })]
  }))
})

test('a square code shows its name whole', () => {
  assertWhole([25, 29, 45].flatMap((w) => NAMES.map((name, i) => {
    const a = start()
    open(a, i, matrix(w))
    return [`${w} ${name}`, unread(a.tree())]
  })))
})

test('a barcode shows its name and its digits whole', () => {
  assertWhole([51, 67, 95, 101, 145, MOST_BARS].flatMap((h) => NAMES.flatMap((name, i) => DIGITS.map((x) => {
    const a = start()
    open(a, i, bars(h, x))
    return [`${h} ${name} ${x}`, unread(a.tree())]
  }))))
})

test('a new name for the code that shows is whole too', () => {
  const a = start()
  open(a, 0, bars(MOST_BARS, DIGITS[1]))
  assertWhole(NAMES.map((n) => {
    a.receive({ t: 'list', l: 'pt', c: [{ i: '0', n, r: 1 }] })
    assert.ok(a.text().includes(n))
    return [n, unread(a.tree())]
  }))
})

// The screen is a pill: its ends are half circles.
const onScreen = (x, y) => (y >= 106 && y <= 414) || Math.hypot(x - 106, y - (y < 106 ? 106 : 414)) <= 106

test('each bar is as thick as the phone counts on, and all of it on the screen', () => {
  const a = start()
  for (let h = 1; h <= MOST_BARS; h++) {
    open(a, 4, bars(h, DIGITS[1]))
    const { panel, rects, backTop } = a.app
    assert.equal(rects[0].h, Math.floor(phone('BARS_SPACE_PX') / h), `${h} bars`)
    rects.forEach((r) => [r.l, r.l + r.w].forEach((x) => [r.t, r.t + r.h].forEach((y) => {
      assert.ok(onScreen(panel.l + x, panel.t + y), `${h} bars: ${panel.l + x},${panel.t + y}`)
    })))
    // The Back button's round ends and its foot.
    ;[[46, 22], [166, 22], [68, 44], [144, 44]].forEach(([x, y]) => assert.ok(onScreen(x, backTop + y), `${h} bars: Back at ${backTop}`))
    a.back()
  }
})
