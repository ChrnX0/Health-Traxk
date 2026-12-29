// Whether each text shows whole on the band's screen, and each key is all on it: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'
import { unread } from '../../shared/testing/screen.mjs'
import { textsFor } from '../src/common/logic.js'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const LANGUAGES = ['pt', 'en']

// A TV has the name its owner or its maker gave it.
const NAMES = ['TV', 'Sala de estar', 'Google TV - Pais', 'Chromecast do quarto das crianças', 'BRAVIA 4K VH2 (Sala)', 'Living room television upstairs', 'QUARTO DE HÓSPEDES DO FUNDO', 'SMARTTV-4K-QUARTO-2']

function open(tv, l) {
  const a = runApp(PAGE, newBand())
  const tells = (tv) => a.receive({ t: 'tv', l, p: 1000, i: 0, ...tv })
  tells(tv)
  a.advance(1000)
  return { a, tells }
}

/** What wouldn't show whole in each of [pages], by its name. */
const assertWhole = (pages) => assert.deepEqual(Object.fromEntries(pages.filter(([, bad]) => bad.length)), {})
const each = (make) => LANGUAGES.flatMap((l) => NAMES.flatMap((name) => make(l, name).map(([what, a]) => [`${l} ${name}: ${what}`, unread(a.tree())])))

/** One TV, or two of them. */
const sets = (name) => [['one', [name]], ['two', [name, NAMES[3]]]]

test('the keys and all that the line says', () => {
  assertWhole(each((l, name) => sets(name).flatMap(([many, a]) => {
    const on = { s: 'on', a, v: 18, q: 0 }
    const state = (tv, act = () => {}) => {
      const page = open(on, l)
      if (tv) page.tells({ ...on, ...tv })
      act(page.a)
      return page.a
    }
    return [
      [`${many} on`, state()],
      [`${many} connecting`, state({ s: 'conn' })],
      [`${many} loud`, state({ v: 100 })],
      [`${many} muted`, state({ q: 1 })],
      [`${many} sending`, state(null, (a) => { a.tap('OK'); a.advance(1000) })],
      [`${many} late`, state(null, (a) => { a.tap('OK'); a.receive({ t: 'did', n: 1, e: 'late' }) })],
      [`${many} silent`, state(null, (a) => { a.tap('OK'); a.advance(5100) })],
    ]
  })))
})

test('a TV that is off, and one that is turning on', () => {
  assertWhole(each((l, name) => sets(name).flatMap(([many, a]) => {
    const off = open({ s: 'off', a }, l).a
    const waking = open({ s: 'off', a }, l).a
    waking.tap(textsFor(l).turnOn)
    assert.ok(waking.text().includes(textsFor(l).turningOn))
    return [[`${many} off`, off], [`${many} waking`, waking]]
  })))
})

test('each trouble, before and while it is tried again', () => {
  assertWhole(each((l, name) => sets(name).flatMap(([many, a]) => Object.keys(textsFor(l).trouble).flatMap((s) => {
    const page = open(s === 'none' ? { s, a: [] } : { s, a }, l).a
    if (s === 'phone') page.link().onclose()
    page.advance(1000)
    const again = open(s === 'none' ? { s, a: [] } : { s, a }, l).a
    again.tap(textsFor(l).again)
    return [[`${many} ${s}`, page], [`${many} ${s} again`, again]]
  }))))
})

test('the list of the TVs', () => {
  assertWhole(LANGUAGES.map((l) => {
    const { a } = open({ s: 'on', a: NAMES }, l)
    a.tap(NAMES[0])
    assert.ok(a.text().includes(NAMES.at(-1)))
    return [l, unread(a.tree())]
  }))
})

// The screen is a pill: its ends are half circles.
const onScreen = (x, y) => (y >= 106 && y <= 414) || Math.hypot(x - 106, y - (y < 106 ? 106 : 414)) <= 106

test('the keys are all on the screen, with a finger\'s room each and none over another', () => {
  const { a } = open({ s: 'on', a: NAMES.slice(0, 2) }, 'pt')
  const flat = (nodes) => nodes.flatMap((n) => [n, ...flat(n.children)])
  const keys = flat(a.tree()).filter((n) => n.click).map(({ css }) => {
    const [x, y, w, h, r] = ['left', 'top', 'width', 'height', 'borderRadius'].map((k) => parseFloat(css[k] || 0))
    return { x, y, w, h, r, text: `${x},${y} ${w}x${h}`, plate: !!css.backgroundColor }
  })
  assert.equal(keys.length, 13)
  for (const k of keys.filter((k) => k.plate)) {
    assert.ok(k.w >= 50 && k.h >= 50, `${k.text} is small`)
    // All around its rounded edge.
    for (let d = 0; d < 360; d++) {
      const [dx, dy] = [Math.cos(d * Math.PI / 180), Math.sin(d * Math.PI / 180)]
      const x = (dx > 0 ? k.x + k.w - k.r : k.x + k.r) + dx * k.r
      const y = (dy > 0 ? k.y + k.h - k.r : k.y + k.r) + dy * k.r
      assert.ok(onScreen(x, y), `${k.text} leaves the screen at ${Math.round(x)},${Math.round(y)}`)
    }
  }
  keys.forEach((k, i) => keys.slice(i + 1).forEach((o) => {
    assert.ok(k.x + k.w <= o.x || o.x + o.w <= k.x || k.y + k.h <= o.y || o.y + o.h <= k.y, `${k.text} is over ${o.text}`)
  }))
})
