// Whole flows on the built page: run tools/build-band-apps.sh (or npx aiot build) first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const CFG = { t: 'cfg', l: 'pt', o: -180, h24: true, x: [{ n: 'Supino', r: 8, w: 60 }, { n: 'Barra fixa', r: 6 }] }
const NIGHT = { t: 'night', d: '2026-12-22', m: 398, u: 431, a: '23:41', b: '06:52', s: 'aallddddllrrllddll--rrlla', hr: 52, hu: 54, v: 41, vu: 38 }

/** A phone that keeps what it's told, like TraxkBandApp.kt. [deaf] swallows that many confirmations. */
function phone(band, { night = NIGHT, deaf = 0 } = {}) {
  const got = []
  band.phone = (msg, reply) => {
    if (msg.t === 'hello') { reply({ t: 'welcome' }); reply(CFG); reply(night) }
    if (msg.t === 'notes') {
      msg.e.forEach((e) => { if (!got.some((g) => g.i === e.i)) got.push(e) })
      if (deaf > 0) { deaf--; return }
      reply({ t: 'ok', i: msg.e.map((e) => e.i) })
    }
  }
  return got
}

function start(band) {
  const a = runApp(PAGE, band)
  a.advance(1000)
  return a
}

test('the night stays on the band and shows without the phone', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  assert.match(a.text(), /ESTA NOITE 6h38 33 min a menos que o seu normal 23:41 06:52 REPOUSO 52 normal 54 VFC 41 ms normal 38/)
  a.stop()
  band.phone = null
  const b = start(band)
  assert.match(b.text(), /ESTA NOITE 6h38/)
  b.stop()
  band.now += 86400_000
  assert.match(start(band).text(), /ONTEM 6h38/)
})

test('with nothing saved it says so, and a phone without a night clears the old one', () => {
  const band = newBand()
  const a = start(band)
  assert.match(a.text(), /No night saved Open this near your phone/)
  a.receive(CFG)
  a.receive(NIGHT)
  a.receive({ t: 'night' })
  assert.match(a.text(), /O celular ainda não tem a noite/)
  a.advance(100)
  assert.equal(band.store.night, 'null')
})

test('mood takes two taps, and changing it replaces the same note', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  a.tap('Humor')
  a.tap('Bem')
  assert.match(a.text(), /Bem Anotado às 07:30/)
  a.advance(200)
  assert.match(a.text(), /Já está no celular/)
  a.tap('Trocar')
  a.tap('Ótimo')
  a.advance(200)
  assert.deepEqual(got.map((e) => [e.k, e.v]), [['mood', 4], ['mood', 5]])
  assert.equal(got[0].m, got[1].m)
  a.advance(6000)
  assert.match(a.text(), /ESTA NOITE/)
  a.tap('Humor')
  a.tap('Mal')
  a.advance(200)
  assert.notEqual(got[2].m, got[0].m)
})

test('notes made away from the phone wait on the band and arrive once', () => {
  const band = newBand()
  phone(band)
  start(band).stop()
  band.phone = null
  const a = start(band)
  a.tap('Humor')
  a.tap('Normal')
  assert.match(a.text(), /Guardado até o celular chegar perto/)
  a.advance(6000)
  assert.match(a.text(), /1 para o celular/)
  a.stop()
  const got = phone(band, { deaf: 1 })
  const b = start(band)
  b.advance(10_000)
  assert.equal(got.length, 1)
  assert.equal(band.store.out, '[]')
  assert.doesNotMatch(b.text(), /para o celular/)
})

test('more notes than fit one message all arrive, in order', () => {
  const band = newBand()
  const a = start(band)
  a.receive(CFG)
  for (let n = 0; n < 20; n++) {
    a.tap('Humor')
    a.tap('Bem')
    a.tap('Voltar')
    a.advance(1000)
  }
  a.stop()
  const got = phone(band)
  start(band).advance(5000)
  assert.equal(got.length, 20)
  assert.deepEqual(got.map((e) => e.at), got.map((e) => e.at).sort((x, y) => x - y))
})

test('a set is closed with one tap, rest counts down and the end buzzes long', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  assert.match(a.text(), /Supino SÉRIE 1 − 8 \+ repetições − 60 \+ kg · passo 2,5/)
  a.tap('+', 1)
  a.tap('−', 0)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:30 Feita: 7 × 62,5 kg Depois: série 2 7 × 62,5 kg \+15 s/)
  assert.equal(band.keepOn, true)
  a.advance(30_000)
  assert.match(a.text(), /DESCANSO 1:00/)
  a.tap('+15 s')
  assert.match(a.text(), /DESCANSO 1:15/)
  band.buzzes.length = 0
  a.advance(76_500)
  assert.match(a.text(), /Supino SÉRIE 2 − 7/)
  assert.deepEqual(band.buzzes.map((b) => b.mode), ['long', 'long'])
  assert.equal(band.keepOn, true, 'the wrist counts the next set')
  assert.deepEqual(got.map(({ k, x, r, w }) => ({ k, x, r, w })), [{ k: 'set', x: 'Supino', r: 7, w: 62.5 }])
  a.tap('Fechar série')
  a.tap('Começar já')
  a.tap('Encerrar')
  assert.match(a.text(), /FEITO 2 séries 875 kg no total/)
  assert.equal(got[0].st, got[0].at)
  a.advance(200)
  assert.equal(got[1].st, got[0].st)
})

test('undo takes back the last set only', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Barra fixa')
  assert.match(a.text(), /− corpo \+/)
  a.tap('Fechar série')
  a.advance(500)
  a.tap('Desfazer série')
  a.advance(500)
  assert.match(a.text(), /SÉRIE 1/)
  assert.deepEqual(got.map((e) => e.k), ['set', 'undo'])
  assert.equal(got[1].at, got[0].at)
  assert.equal('w' in got[0], false)
  a.tap('Voltar')
  assert.match(a.text(), /ESTA NOITE/)
})

test('a workout survives the app closing, and an old rest ends without a late buzz', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  a.tap('Fechar série')
  a.advance(1000)
  a.stop()
  band.now += 20_000
  const b = start(band)
  assert.match(b.text(), /DESCANSO 1:0/)
  band.buzzes.length = 0
  b.asleep(300_000)
  b.advance(600)
  assert.match(b.text(), /SÉRIE 2/)
  assert.deepEqual(band.buzzes, [])
  b.stop()
  band.now += 3 * 3600_000
  assert.match(start(band).text(), /ESTA NOITE/)
})

test('looking at the night during a rest does not stop it', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  a.tap('Fechar série')
  assert.equal(a.back(), true)
  assert.match(a.text(), /Voltar ao treino/)
  a.advance(20_000)
  a.tap('Voltar ao treino')
  assert.match(a.text(), /DESCANSO 1:10/)
  a.back()
  assert.equal(a.back(), false)
})

test('without storage it works and says nothing was saved', () => {
  const band = newBand()
  band.storageWorks = false
  const a = start(band)
  a.receive(CFG)
  a.tap('Humor')
  a.tap('Bem')
  a.advance(100)
  assert.match(a.text(), /Não guardou: abra perto do celular/)
})

test('a slow storage loses no note, neither the old one nor the new', () => {
  const band = newBand()
  const a = start(band)
  a.tap('Mood')
  a.tap('Good')
  a.advance(100)
  a.stop()
  band.storageMs = 1300
  const b = runApp(PAGE, band)
  b.advance(3100)
  b.tap('Mood')
  b.tap('Low')
  b.advance(100)
  assert.equal(JSON.parse(band.store.out).length, 1)
  b.advance(3000)
  assert.deepEqual(JSON.parse(band.store.out).map((e) => e.v), [4, 2])
  b.stop()
  band.storageMs = 20
  const got = phone(band)
  start(band).advance(5000)
  assert.deepEqual(got.map((e) => e.v), [4, 2])
})

test('each set gets its own second', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.tap('Fechar série')
  a.advance(9000)
  assert.equal(got[1].at, got[0].at + 1)
})

test('notes that could not be read are not written over, and are read again', () => {
  const band = newBand()
  const a = start(band)
  a.tap('Mood')
  a.tap('Good')
  a.advance(100)
  a.stop()
  band.unreadable = ['out']
  const b = start(band)
  b.tap('Mood')
  b.tap('Low')
  b.advance(100)
  assert.deepEqual(JSON.parse(band.store.out).map((e) => e.v), [4])
  assert.match(b.text(), /Not saved/)
  band.unreadable = []
  b.advance(6000)
  assert.deepEqual(JSON.parse(band.store.out).map((e) => e.v), [4, 2])
})

test('what a slow storage brings late still shows', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(100)
  a.stop()
  band.phone = null
  band.storageMs = 3500
  const b = runApp(PAGE, band)
  b.advance(3100)
  assert.match(b.text(), /No night saved/)
  b.advance(15_000)
  assert.match(b.text(), /ESTA NOITE 6h38/)
  assert.match(b.text(), /Voltar ao treino/)
  b.tap('Voltar ao treino')
  assert.match(b.text(), /Supino SÉRIE 2/)
})

test('what the phone just said wins over what a slow storage brings late', () => {
  const band = newBand()
  phone(band)
  start(band).stop()
  band.phone = null
  band.storageMs = 3500
  const a = runApp(PAGE, band)
  a.advance(3100)
  a.receive({ ...CFG, l: 'en' })
  a.receive({ ...NIGHT, m: 300 })
  a.tap('Strength')
  a.tap('Free set')
  a.tap('Close set')
  a.advance(15_000)
  assert.match(a.text(), /REST/)
  a.back()
  assert.match(a.text(), /LAST NIGHT 5h00/)
  assert.equal(JSON.parse(band.store.iron).sets.length, 1)
})

test('a workout left for hours is over even when the app stays open', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  a.tap('Musculação')
  a.tap('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.asleep(3 * 3600_000)
  a.advance(600)
  assert.match(a.text(), /Supino SÉRIE 1/)
  a.tap('Fechar série')
  a.advance(9000)
  assert.equal(got[1].st, got[1].at)
})
