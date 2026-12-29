// The set that the wrist counts, on the built page: run tools/build-band-apps.sh first. The arm is that of wrist.mjs.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'
import { wrist } from './wrist.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const CFG = { t: 'cfg', l: 'pt', o: -180, h24: true, iv: 'a', in: 1 }
const PLAN = {
  t: 'iron', v: 'a', k: 0, p: 90,
  q: [[[0, 3], [1, 2]]],
  x: [{ n: 'Supino', s: [[8, 60], [8, 60], [8, 60]] }, { n: 'Barra fixa', s: [[6], [6]] }, { n: 'Rosca', s: [[12, 10]] }],
}
const COUNTING = /^\d+:\d\d (.+) (SÉRIE \d+(?: DE \d+)?|AQUECIMENTO) (\d+) (?:de (\d+) )?Toque para ajustar$/

/** A phone that keeps the notes, and the app with its plan. [cfg] is what the phone tells besides. */
function start(band = newBand(), cfg = {}) {
  const notes = []
  band.phone = (msg, reply) => {
    if (msg.t === 'hello') { reply({ t: 'welcome' }); reply({ ...CFG, ...cfg }) }
    if (msg.t === 'iron') reply(PLAN)
    if (msg.t === 'notes') {
      msg.e.forEach((e) => { if (!notes.some((n) => n.i === e.i)) notes.push(e) })
      reply({ t: 'ok', i: msg.e.map((e) => e.i) })
    }
  }
  const a = runApp(PAGE, band)
  a.advance(2000)
  return { band, a, notes }
}

/** The page of the first set of [exercise]. */
function open(exercise, ...with_) {
  const s = start(...with_)
  s.a.tap('Musculação')
  s.a.tap(exercise)
  s.band.buzzes.length = 0
  return s
}

/** The arm does [act] from now on and then rests. Returns what it did, and how long that takes. */
function moves(band, act) {
  const from = band.now
  const w = wrist({ start: from, unit: 9.80665 })
  const did = act(w)
  w.still(1)
  const all = w.readings()
  band.arm = (now) => all[Math.min(all.length - 1, Math.max(0, Math.round((now - from) / 20)))]
  return { ...did, ms: w.now() - from - 1000 }
}

/** A set of [n] repetitions of 2.4 s, three seconds from now. */
const set = (band, n, how) => moves(band, (w) => { w.still(3); return w.reps(n, 2.4, how) })

/** The number on the page that counts, or null when another one is on the screen. */
const counting = (a) => { const m = COUNTING.exec(a.text()); return m && +m[3] }

/** Lets the time go by until [done], up to two minutes. */
function until(a, done) {
  for (let t = 0; !done(); t += 20) {
    assert.ok(t < 120_000, `still waiting on: ${a.text()}`)
    a.advance(20)
  }
}

/** A finger on the page that counts: all of it is one thing to touch. */
function touch(a) {
  const all = (nodes) => nodes.flatMap((n) => [n, ...all(n.children)])
  const [page, ...others] = all(a.tree()).filter((n) => n.click)
  assert.deepEqual([others.length, page.css.width, page.css.height], [0, '212px', '520px'])
  page.click({})
}

test('while the set goes on its number is all there is, and at the end it waits to be confirmed', () => {
  const { band, a, notes } = open('Supino')
  assert.match(a.text(), /Supino SÉRIE 1 DE 3 − 8 \+ repetições − 60 \+ /)
  assert.deepEqual([band.asked, band.listening, band.keepOn], [['game'], true, true])
  const did = set(band, 11)
  const seen = []
  for (let t = 0; t < did.ms; t += 200) {
    a.advance(200)
    const n = counting(a)
    if (n !== null && n !== seen.at(-1)) seen.push(n)
  }
  assert.ok(seen[0] <= 4, `it opens at ${seen[0]}`)
  assert.deepEqual(seen, Array.from({ length: 11 - seen[0] + 1 }, (_, i) => seen[0] + i))
  assert.match(a.text(), /Supino SÉRIE 1 DE 3 11 de 8 Toque para ajustar$/)
  assert.deepEqual(band.buzzes, [])
  a.advance(4000)
  assert.match(a.text(), /Supino SÉRIE 1 DE 3 − 11 \+ contadas no pulso − 60 \+ .* Fechar série /)
  assert.deepEqual(band.buzzes.map((b) => b.mode), ['short'])
  assert.deepEqual(notes, [], 'nothing is noted by itself')
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:30 Feita: 11 × 60 kg /)
  assert.deepEqual([band.listening, band.keepOn], [false, true])
  a.advance(1000)
  const [{ k, x, r, w, c, from, to }] = notes
  assert.deepEqual([k, x, r, w, c], ['set', 'Supino', 11, 60, 11])
  assert.ok(Math.abs(from - did.from / 1000) <= 1.5 && Math.abs(to - did.to / 1000) <= 1.5, `from ${from - did.from / 1000} s, to ${to - did.to / 1000} s`)
})

test('a set closed right after its last repetition has it', () => {
  const { band, a, notes } = open('Supino')
  const did = set(band, 11)
  a.advance(did.ms + 300)
  assert.equal(counting(a), 11)
  touch(a)
  a.advance(500)
  a.tap('Fechar série')
  a.advance(1000)
  const [{ r, c, from, to, at }] = notes
  assert.deepEqual([r, c], [11, 11])
  assert.ok(from < to && to <= at && Math.abs(to - did.to / 1000) <= 1.5, `${from} to ${to}, closed at ${at}`)
})

test('the number turns green once it is what was to be done', () => {
  const { band, a } = open('Supino')
  set(band, 10)
  const colour = {}
  for (let t = 0; t < 28_000; t += 200) {
    a.advance(200)
    const n = counting(a)
    const all = (nodes) => nodes.flatMap((e) => [e, ...all(e.children)])
    if (n) colour[n] = all(a.tree()).filter((e) => e.value === String(n)).map((e) => e.css.color)[0]
  }
  assert.deepEqual([colour[7], colour[8], colour[10]], ['#ffffff', '#3ee08f', '#3ee08f'])
})

test('a touch gives the buttons at any moment, with the number so far; the next repetitions bring the count back', () => {
  const { band, a } = open('Supino')
  const did = set(band, 11)
  const at = (turns) => a.advance(did.from + turns * 2400 - band.now)
  at(4.2)
  assert.equal(counting(a), 4)
  touch(a)
  assert.match(a.text(), /− 4 \+ contadas no pulso .* Fechar série /)
  at(5.4)
  assert.equal(counting(a), null, 'time to press something')
  assert.match(a.text(), /− 5 \+ contadas no pulso /, 'what is on the page goes on being the count')
  at(6.75)
  assert.equal(counting(a), 7)
  assert.equal(a.back(), true)
  assert.match(a.text(), /− 8 \+ o pulso contou 7 /, 'the back gesture does the same; so near to the plan, the plan is right more often')
  a.advance(did.to - band.now + 3500)
  assert.match(a.text(), /− 11 \+ contadas no pulso /)
})

test('what was set by hand stays, and the count is told beside it', () => {
  const { band, a, notes } = open('Supino')
  set(band, 11)
  a.advance(33_000)
  assert.match(a.text(), /− 11 \+ contadas no pulso /)
  a.tap('−', 0)
  a.tap('−', 0)
  assert.match(a.text(), /− 9 \+ o pulso contou 11 /)
  a.tap('SÉRIE 1 DE 3')
  assert.match(a.text(), /AQUECIMENTO − 9 \+ o pulso contou 11 /)
  a.tap('AQUECIMENTO')
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ r, c }) => [r, c]), [[9, 11]])
})

test('a tap that the page changed under is not taken', () => {
  const { band, a, notes } = open('Supino')
  set(band, 9)
  until(a, () => counting(a) !== null)
  until(a, () => counting(a) === null)
  a.tap('Fechar série')
  a.tap('+', 0)
  a.tap('Outro exercício')
  a.tap('Voltar')
  a.tap('kg · passo 2,5')
  a.tap('SÉRIE 1 DE 3')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 9 \+ contadas no pulso − 60 \+ kg · passo 2,5 Fechar série /)
  a.advance(400)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO/)
  // The end of the rest puts "Fechar série" where "+15 s" was.
  until(a, () => /SÉRIE 2 DE 3 −/.test(a.text()))
  a.tap('Fechar série')
  assert.match(a.text(), /SÉRIE 2 DE 3 /)
  a.advance(1000)
  assert.equal(notes.length, 1)
})

test('of two touches in a row on the page that counts, the second presses nothing', () => {
  const { band, a } = open('Supino')
  set(band, 9)
  a.advance(15_000)
  touch(a)
  a.tap('Fechar série')
  assert.match(a.text(), /− \d \+ contadas no pulso /)
  a.advance(500)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO/)
})

test('who begins before the rest is over is counted too', () => {
  const { band, a, notes } = open('Supino')
  a.tap('Fechar série')
  a.advance(69_000)
  assert.deepEqual([band.asked.length, band.listening], [1, false], 'nobody listens during a rest')
  a.advance(1500)
  assert.deepEqual([band.asked.length, band.listening], [2, true], 'but in its last twenty seconds')
  a.advance(4500)
  const did = set(band, 10)
  a.advance(14_000)
  assert.match(a.text(), /DESCANSO 0:01 /)
  band.buzzes.length = 0
  a.advance(2500)
  assert.ok(counting(a) >= 4, a.text())
  assert.deepEqual(band.buzzes.map((b) => b.mode), ['long', 'long'])
  a.advance(did.to - band.now + 4000)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 10 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ r, c }) => [r, c]), [[8, undefined], [10, 10]])
  assert.ok(Math.abs(notes[1].from - did.from / 1000) <= 1.5)
})

test('a set taken back and closed again keeps what the wrist counted', () => {
  const { band, a, notes } = open('Supino')
  set(band, 10)
  a.advance(31_000)
  a.tap('Fechar série')
  a.advance(2000)
  a.tap('Desfazer série')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 10 \+ contadas no pulso /)
  assert.equal(band.listening, true)
  a.tap('−', 0)
  assert.match(a.text(), /− 9 \+ o pulso contou 10 /)
  a.tap('Fechar série')
  a.advance(1000)
  const [first, undone, second] = notes
  assert.deepEqual([undone.k, undone.at], ['undo', first.at])
  assert.deepEqual([second.r, second.c, second.from, second.to], [9, 10, first.from, first.to])
})

test('a set taken back when the next one had begun already has its own count again', () => {
  const { band, a, notes } = open('Supino')
  set(band, 11)
  a.advance(33_000)
  a.tap('Fechar série')
  a.advance(72_000)
  set(band, 6)
  a.advance(16_500)
  assert.match(a.text(), /DESCANSO 0:0\d /)
  a.tap('Desfazer série')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 11 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ k, r, c }) => [k, r, c]), [['set', 11, 11], ['undo', undefined, undefined], ['set', 11, 11]])
})

test('another exercise begins its own count, the same one goes on with it', () => {
  const { band, a } = open('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(3000)
  set(band, 10)
  a.advance(31_000)
  a.tap('Outro exercício')
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  a.advance(1000)
  a.tap('Voltar')
  assert.match(a.text(), /Supino SÉRIE 2 DE 3 − 10 \+ contadas no pulso /)
  assert.equal(band.listening, true)
  a.tap('Outro exercício')
  a.tap('Supino')
  assert.match(a.text(), /Supino SÉRIE 2 DE 3 − 10 \+ contadas no pulso /)
  a.tap('Outro exercício')
  a.tap('Barra fixa')
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 6 \+ repetições /)
  a.advance(3000)
  set(band, 8)
  a.advance(26_000)
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 8 \+ contadas no pulso /)
})

test('the night looked at in the middle of a set takes nothing away', () => {
  const { band, a } = open('Supino')
  set(band, 10)
  a.advance(31_000)
  a.back()
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  a.advance(5000)
  a.tap('Musculação')
  a.tap('Supino')
  assert.match(a.text(), /− 10 \+ contadas no pulso /)
  assert.equal(band.listening, true)
})

test('what is far from the plan is not told, and an unlikely count goes in no note', () => {
  const { band, a, notes } = open('Rosca')
  set(band, 4)
  let seen = 0
  for (let t = 0; t < 17_000; t += 200) { a.advance(200); seen = Math.max(seen, counting(a)) }
  assert.equal(seen, 4, 'while it goes on nobody knows how many will come')
  assert.match(a.text(), /Rosca SÉRIE 1 DE 1 − 12 \+ repetições /)
  assert.deepEqual(band.buzzes, [])
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(Object.keys(notes[0]).filter((k) => ['from', 'to', 'c'].includes(k)), [])
  // Set by hand to what it can have been, the count is worth telling.
  a.tap('Desfazer série')
  for (let n = 0; n < 5; n++) a.tap('−', 0)
  assert.match(a.text(), /− 7 \+ o pulso contou 4 /)
})

test('an exercise that the wrist gets wrong keeps the number of the plan, until it gets it right', () => {
  const band = newBand()
  const s = open('Supino', band)
  // It counts one arm only: half of what was done.
  set(band, 5)
  s.a.advance(19_000)
  assert.match(s.a.text(), /− 5 \+ contadas no pulso /)
  for (let n = 0; n < 5; n++) s.a.tap('+', 0)
  s.a.tap('Fechar série')
  s.a.advance(500)
  s.a.stop()
  const { a, notes } = start(band)
  a.tap('Começar já')
  band.buzzes.length = 0
  set(band, 5)
  let seen = 0
  for (let t = 0; t < 19_000; t += 200) { a.advance(200); seen = Math.max(seen, counting(a)) }
  assert.equal(seen, 0, 'a number that is wrong for this one is not shown large')
  assert.match(a.text(), /Supino SÉRIE 2 DE 3 − 8 \+ o pulso contou 5 /)
  assert.deepEqual(band.buzzes, [])
  a.tap('Fechar série')
  // Nor when the rest ends in the middle of the set.
  a.advance(75_000)
  set(band, 8)
  a.advance(17_000)
  assert.match(a.text(), /SÉRIE 3 DE 3 − 8 \+ (contadas no pulso|o pulso contou \d) /)
  a.advance(9000)
  assert.match(a.text(), /− 8 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.tap('Começar já')
  set(band, 8)
  a.advance(18_000)
  assert.ok(counting(a) >= 4, 'right once, it is trusted again')
  assert.deepEqual(notes.map(({ r, c }) => [r, c]), [[8, 5], [8, 8]])
})

test('a set taken back takes back what was learned from it', () => {
  const { band, a } = open('Supino')
  set(band, 5)
  a.advance(19_000)
  for (let n = 0; n < 5; n++) a.tap('+', 0)
  const wrist = () => { a.advance(100); return band.store.wrist }
  a.tap('Fechar série')
  assert.equal(wrist(), '[["supino",2]]')
  a.tap('Desfazer série')
  assert.equal(wrist(), '[]')
  for (let n = 0; n < 5; n++) a.tap('−', 0)
  a.tap('Fechar série')
  assert.equal(wrist(), '[]')
})

test('with a slow storage it counts all the same, and learns once it knows what it had learned', () => {
  const band = { ...newBand(), storageMs: 9000 }
  band.store.wrist = '[["rosca",2]]'
  const { a, notes } = start(band)
  a.advance(1500)
  a.tap('Musculação')
  a.tap('Supino')
  set(band, 5)
  a.advance(19_000)
  assert.match(a.text(), /− 5 \+ contadas no pulso /)
  a.advance(30_000)
  for (let n = 0; n < 5; n++) a.tap('+', 0)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual([notes[0].r, notes[0].c], [10, 5])
  assert.equal(band.store.wrist, '[["rosca",2],["supino",2]]')
})

test('for an exercise never done before there is nothing to count up to', () => {
  const { band, a } = open('Série livre')
  set(band, 13)
  a.advance(3000 + 12.5 * 2400)
  assert.match(a.text(), /Série livre SÉRIE 1 12 Toque para ajustar$/)
  a.advance(5000)
  assert.match(a.text(), /− 13 \+ contadas no pulso /)
})

test('switched off on the phone, or without an accelerometer, the page is as it always was', () => {
  const off = open('Supino', newBand(), { c: false })
  assert.deepEqual([off.band.asked, off.band.keepOn], [[], false])
  const none = open('Supino', { ...newBand(), arm: null })
  assert.equal(none.band.keepOn, false)
  for (const { a, notes } of [off, none]) {
    assert.match(a.text(), /Supino SÉRIE 1 DE 3 − 8 \+ repetições − 60 \+ /)
    a.tap('Fechar série')
    a.advance(91_000)
    assert.match(a.text(), /SÉRIE 2 DE 3 /)
    assert.deepEqual([notes.length, notes[0].c], [1, undefined])
  }
  assert.deepEqual(off.band.asked, [])
  // Kept on the band, for when the phone is away.
  off.a.stop()
  off.band.phone = null
  const later = runApp(PAGE, off.band)
  later.advance(4000)
  assert.match(later.text(), /SÉRIE 2 DE 3 /)
  assert.deepEqual(off.band.asked, [])
})

test('the switch works at once, also in the middle of a set', () => {
  const { band, a } = open('Supino')
  set(band, 10)
  a.advance(15_000)
  assert.ok(counting(a) >= 4)
  a.receive({ ...CFG, c: false })
  assert.match(a.text(), /SÉRIE 1 DE 3 − 8 \+ repetições /)
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  a.advance(1000)
  a.receive(CFG)
  assert.equal(band.listening, true)
  // The same again changes nothing.
  a.receive({ ...CFG, l: 'en' })
  assert.match(a.text(), /SET 1 OF 3 − 8 \+ reps /)
  assert.equal(band.asked.length, 2)
})

test('a band that gives fewer readings counts too', () => {
  const band = { ...newBand(), refuses: ['game'] }
  const { a } = open('Supino', band)
  set(band, 10)
  a.advance(31_000)
  assert.match(a.text(), /− 10 \+ contadas no pulso /)
  assert.deepEqual(band.asked, ['game', 'ui'])
})

test('a band that refuses the readings is left in peace', () => {
  const band = { ...newBand(), refuses: ['game', 'ui'] }
  const { a } = open('Supino', band)
  a.advance(1000)
  assert.deepEqual([band.asked, band.keepOn], [['game', 'ui'], false])
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(5000)
  assert.deepEqual([band.asked, band.keepOn], [['game', 'ui'], false])
})

test('readings that get lost with the ones before are asked for again', () => {
  const { band, a } = open('Supino')
  a.advance(1000)
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(1000)
  assert.deepEqual([band.asked.length, band.listening], [2, false], 'nobody heard the second request')
  a.advance(2000)
  assert.deepEqual([band.asked.length, band.listening], [3, true])
  set(band, 9)
  a.advance(28_000)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 9 \+ contadas no pulso /)
})

test('when the readings stop in the middle of a set, the count of that one is given up and the next is counted', () => {
  const { band, a } = open('Supino')
  set(band, 12)
  a.advance(15_000)
  assert.ok(counting(a) >= 4)
  band.mute = true
  a.advance(1500)
  assert.match(a.text(), /− 8 \+ repetições /)
  band.mute = false
  a.advance(20_000)
  assert.match(a.text(), /− 8 \+ repetições /)
  assert.deepEqual([band.listening, band.keepOn, band.buzzes.length], [false, false, 0])
  a.tap('Fechar série')
  a.tap('Começar já')
  set(band, 9)
  a.advance(28_000)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 9 \+ contadas no pulso /)
})

test('a band too slow to count says nothing, and is not asked for more', () => {
  const { band, a } = open('Supino')
  set(band, 12)
  band.lookMs = 150
  a.advance(60_000)
  band.lookMs = 0
  assert.match(a.text(), /− 8 \+ repetições /)
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  const asked = band.asked.length
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(5000)
  assert.equal(band.asked.length, asked)
})

test('a page left alone lets the screen and the sensor rest, and a touch wakes them', () => {
  const { band, a } = open('Supino')
  a.advance(119_000)
  assert.deepEqual([band.listening, band.keepOn], [true, true])
  a.advance(2000)
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  a.tap('+', 1)
  assert.deepEqual([band.listening, band.keepOn], [true, true])
  set(band, 9)
  a.advance(28_000)
  assert.match(a.text(), /− 9 \+ contadas no pulso − 62,5 \+ /)
  // What was counted waits for as long as it takes.
  a.advance(300_000)
  assert.equal(band.listening, false)
  a.tap('Fechar série')
  assert.match(a.text(), /Feita: 9 × 62,5 kg /)
})

test('the app leaves the sensor and the screen as they were', () => {
  const { band, a } = open('Supino')
  a.app.onHide()
  assert.deepEqual([band.listening, band.keepOn], [true, false], 'an arm goes on with the screen off')
  a.app.onShow()
  assert.deepEqual([band.listening, band.keepOn], [true, true])
  // A rest that ends with the app out of sight doesn't light the screen.
  a.tap('Fechar série')
  a.app.onHide()
  a.advance(95_000)
  assert.match(a.text(), /SÉRIE 2 DE 3 /)
  assert.deepEqual([band.listening, band.keepOn], [true, false])
  a.app.onShow()
  assert.equal(band.keepOn, true)
  a.stop()
  assert.deepEqual([band.listening, band.keepOn], [false, false])
})

test('coming back to the page of a set, it listens again', () => {
  const { band, a } = open('Supino')
  a.app.onHide()
  a.advance(125_000)
  assert.equal(band.listening, false)
  a.app.onShow()
  assert.deepEqual([band.listening, band.keepOn], [true, true])
})

test('what the phone says in the middle of a set changes the words and not the count', () => {
  const { band, a } = open('Supino')
  set(band, 11)
  a.advance(18_000)
  const n = counting(a)
  a.receive({ ...CFG, l: 'en' })
  assert.match(a.text(), new RegExp(`Supino SET 1 OF 3 ${n} of 8 Tap to change$`))
  a.advance(15_000)
  assert.match(a.text(), /SET 1 OF 3 − 11 \+ counted on the wrist /)
  a.tap('+', 0)
  assert.match(a.text(), /− 12 \+ wrist counted 11 /)
})

test('a set goes on being counted when the workout before it is over for good', () => {
  const { band, a, notes } = open('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(2 * 3600_000 - 12_000)
  a.tap('+', 1)
  set(band, 9)
  a.advance(11_500)
  assert.match(a.text(), /Supino SÉRIE 2 DE 3 \d de 8 /)
  a.advance(1500)
  assert.match(a.text(), /Supino SÉRIE 1 DE 1 \d de 8 /, 'that one had a single set')
  a.advance(15_000)
  assert.match(a.text(), /− 9 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ st, c }) => [st === notes[0].st, c]), [[true, undefined], [false, 9]])
})

test('the sets counted far from the phone reach it in messages that the band can send', () => {
  const band = newBand()
  const { a } = open('Supino', band)
  const phone = band.phone
  band.phone = null
  for (let n = 0; n < 8; n++) {
    set(band, 8)
    a.advance(27_000)
    a.tap('Fechar série')
    a.tap('Começar já')
    a.advance(3000)
  }
  band.sent.length = 0
  band.phone = phone
  a.link().onopen()
  a.advance(20_000)
  const sent = band.sent.filter((m) => m.t === 'notes')
  assert.deepEqual(sent.flatMap((m) => m.e.map((e) => e.c)), Array(8).fill(8))
  sent.forEach((m) => assert.ok(JSON.stringify(m).length <= 560, `${JSON.stringify(m).length} letters`))
})

test('a workout closed and opened again counts from then on', () => {
  const { band, a } = open('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(3000)
  a.stop()
  assert.equal(band.listening, false)
  const { a: b } = start(band)
  assert.match(b.text(), /SÉRIE 2 DE 3 /)
  set(band, 9)
  b.advance(28_000)
  assert.match(b.text(), /− 9 \+ contadas no pulso /)
})
