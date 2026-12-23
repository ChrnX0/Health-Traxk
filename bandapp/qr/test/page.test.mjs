// Whole flows on the built page: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname

test('it writes in the language of the phone, and remembers it', () => {
  const band = newBand()
  const first = runApp(PAGE, band)
  first.advance(2000)
  assert.match(first.text(), /No codes yet Add them in Health-Traxk/)
  first.receive({ t: 'list', l: 'pt', c: [] })
  assert.match(first.text(), /Nenhum código ainda Adicione no Health-Traxk/)
  first.advance(100)
  first.stop()
  const again = runApp(PAGE, band)
  again.advance(2000)
  assert.match(again.text(), /Nenhum código ainda/)
})

test('a list from an older phone app still works', () => {
  const band = newBand()
  const a = runApp(PAGE, band)
  a.advance(2000)
  a.receive({ t: 'list', c: [{ i: 'a', n: 'Gym', r: 1 }, { i: 'b', n: 'Plane', r: 1 }] })
  assert.match(a.text(), /QR CODES Gym Plane/)
  assert.deepEqual(band.sent.at(-1), { t: 'need', i: ['a', 'b'] })
})
