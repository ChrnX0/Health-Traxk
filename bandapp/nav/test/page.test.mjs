// Whole flows on the built page: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const step = (d, i, k, g) => ({ t: 'nav', d, i, e: ['10 min'], p: 10, k, ...(g ? { g } : {}) })
const LEFT = step('300 m', 'Vire à esquerda', 'aa', 'f'.repeat(256))

function start(band) {
  const a = runApp(PAGE, band)
  a.advance(500)
  return a
}

test('a turn without an arrow never keeps the arrow of the turn before', () => {
  const band = newBand()
  const a = start(band)
  a.receive(LEFT)
  assert.ok(a.app.rows.length > 0)
  a.receive(step('200 m', 'Vire à direita', ''))
  assert.match(a.text(), /Vire à direita/)
  assert.equal(a.app.rows.length, 0)

  // The first arrow again: the phone thinks we have it, so ask for it, and buzz for the new turn.
  a.receive(step('100 m', 'Vire à esquerda', 'aa'))
  assert.equal(band.sent.at(-1).t, 'need')
  a.receive(LEFT)
  assert.ok(a.app.rows.length > 0)
  assert.equal(band.buzzes.length, 1)
})

test('directions that ended while the link was down go away when it is back', () => {
  const band = newBand()
  const a = start(band)
  a.receive(LEFT)
  a.link().onclose()
  a.advance(60000)
  band.phone = (msg, reply) => { if (msg.t === 'hello') { reply({ t: 'welcome' }); reply({ t: 'idle' }) } }
  a.link().onopen()
  a.advance(1000)
  assert.equal(a.app.state, 'arrived')
  assert.equal(band.keepOn, false)
})

test('the plate lights up close to the turn, not a thousand feet away', () => {
  const lit = ['50 m', '51 m', '1.000 m', '1,2 km', '150 ft', '1,000 ft', '0.5 mi'].filter((d) => {
    const a = start(newBand())
    a.receive(step(d, 'Vire à esquerda', 'aa', 'f'.repeat(256)))
    return a.app.close
  })
  assert.deepEqual(lit, ['50 m', '150 ft'])
})

test('an end with the link up still ends', () => {
  const band = newBand()
  const a = start(band)
  a.receive(LEFT)
  assert.equal(band.keepOn, true)
  a.receive({ t: 'end' })
  a.receive({ t: 'idle' })
  assert.equal(a.app.state, 'arrived')
  assert.equal(band.keepOn, false)
})

test('it writes in the language of the phone, and remembers it', () => {
  const band = newBand()
  const first = start(band)
  assert.match(first.text(), /Waiting for the phone/)
  first.receive({ t: 'clock', o: -180, h24: true, l: 'pt' })
  assert.match(first.text(), /Esperando o celular… Deixe o Health-Traxk aberto/)
  first.advance(100)
  first.stop()
  assert.match(start(band).text(), /Esperando o celular/)
})
