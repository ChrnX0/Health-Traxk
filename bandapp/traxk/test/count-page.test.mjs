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
  x: [{ n: 'Supino', s: [[8, 60], [8, 60], [8, 60]] }, { n: 'Barra fixa', s: [[6], [6]] }, { n: 'Rosca', s: [[12, 10]] }, { n: 'Remada', s: [], u: [[10, 20]] }],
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

const all = (nodes) => nodes.flatMap((n) => [n, ...all(n.children)])

/** The colour of the words or the number [text]. */
const colour = (a, text) => all(a.tree()).filter((n) => n.value === text).map((n) => n.css.color)[0]

/** A finger on the page that counts: all of it is one thing to touch. */
function touch(a) {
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
  assert.match(a.text(), /DESCANSO 1:2\d Feita: 11 × 60 kg /) // some of it is gone already: it began when the arm stopped
  assert.deepEqual([band.listening, band.keepOn], [false, true])
  a.advance(1000)
  const [{ k, x, r, w, c, from, to, hz, no }] = notes
  assert.deepEqual([k, x, r, w, c, hz, no], ['set', 'Supino', 11, 60, 11, 50, undefined])
  assert.ok(Math.abs(from - did.from / 1000) <= 1.5 && Math.abs(to - did.to / 1000) <= 1.5, `from ${from - did.from / 1000} s, to ${to - did.to / 1000} s`)
  assert.equal(band.store.wrist, '[]', 'far from the plan, and yet no mistake')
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

test('the rest counts from the last repetition, and not from the tap that closes the set', () => {
  const { band, a, notes } = open('Supino')
  const did = set(band, 11)
  a.advance(did.ms + 300)
  touch(a)
  a.advance(20000) // the tap comes late
  a.tap('Fechar série')
  a.advance(1000)
  const [{ to }] = notes
  const rest = JSON.parse(band.store.iron).rest
  assert.ok(Math.abs(rest.until - rest.total - to * 1000) <= 1000, `${(rest.until - rest.total) / 1000 - to} s after it`)
})

test('a slow set closed at once ends with its last repetition, and not where the count last looked', () => {
  const { band, a, notes } = open('Supino')
  const did = moves(band, (w) => { w.still(3); return w.reps(8, 4.8, { up: 0.2 }) })
  a.advance(did.ms - 1000)
  touch(a)
  a.advance(1100)
  a.tap('Fechar série')
  a.advance(1000)
  const [{ c, to }] = notes
  assert.equal(c, 8)
  assert.ok(Math.abs(to - did.to / 1000) <= 1, `${to - did.to / 1000} s from the end`)
})

test('no set ends after it was closed, in any part of a second', () => {
  for (const ms of [0, 200, 400, 600, 800]) {
    const { band, a, notes } = open('Supino', newBand(Date.UTC(2026, 11, 22, 10, 30) + ms))
    const did = set(band, 8)
    a.advance(did.ms - 1500)
    touch(a)
    a.advance(1550)
    a.tap('Fechar série')
    a.advance(1000)
    const [{ c, to, at }] = notes
    assert.equal(c, 8)
    assert.ok(to <= at && at - to <= 1, `closed at ${at}, over at ${to}`)
  }
})

test('the number turns green once it is what was to be done', () => {
  const { band, a } = open('Supino')
  set(band, 10)
  const seen = {}
  for (let t = 0; t < 28_000; t += 200) {
    a.advance(200)
    const n = counting(a)
    if (n) seen[n] = colour(a, String(n))
  }
  assert.deepEqual([seen[7], seen[8], seen[10]], ['#ffffff', '#3ee08f', '#3ee08f'])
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

test('the load can be set in the middle of a set, and the count waits until the hand is off the buttons', () => {
  const { band, a, notes } = open('Supino')
  const did = set(band, 11)
  a.advance(did.from + 5.2 * 2400 - band.now)
  touch(a)
  a.advance(2000)
  a.tap('+', 1)
  a.advance(3000)
  assert.match(a.text(), /− 7 \+ contadas no pulso − 62,5 \+ /, 'three seconds after the last press')
  a.advance(2900)
  assert.equal(counting(a), 8)
  a.advance(did.to - band.now + 3500)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ r, w, c }) => [r, w, c]), [[11, 62.5, 11]])
})

test('the buttons stay for three seconds and a half after a touch, however quick the repetitions are', () => {
  const { band, a } = open('Rosca')
  const did = moves(band, (w) => { w.still(3); return w.reps(28, 1.1) })
  a.advance(did.from + 6500 - band.now)
  for (let i = 0; i < 4; i++) {
    const from = band.now
    touch(a)
    until(a, () => counting(a) !== null)
    const stayed = band.now - from
    assert.ok(stayed >= 3500 && stayed <= 5000, `they stayed for ${stayed} ms`)
    a.advance(130)
  }
})

test('the count comes back with a repetition, and not for the time that went by', () => {
  const { band, a } = open('Supino')
  const did = moves(band, (w) => { w.still(3); return w.reps(6, 4) })
  a.advance(did.ms + 200)
  assert.equal(counting(a), 6)
  touch(a)
  for (let t = 0; t < 8000; t += 200) {
    a.advance(200)
    assert.equal(counting(a), null, `${t} ms later`)
  }
  assert.match(a.text(), /− 6 \+ contadas no pulso /)
})

test('a set of more than two minutes is counted to its end', () => {
  const { band, a } = open('Rosca')
  const did = moves(band, (w) => { w.still(3); return w.reps(28, 4.5) })
  assert.ok(did.ms > 125_000)
  a.advance(did.ms + 8000)
  assert.match(a.text(), /Rosca SÉRIE 1 DE 1 − 28 \+ contadas no pulso /)
})

test('the count leaves the band half of its time, and never keeps it for long', () => {
  const { band, a, notes } = open('Supino')
  const did = set(band, 18)
  const arm = band.arm
  let [last, stalled, usual, after] = [0, false, 0, 0]
  band.arm = (now) => {
    const took = band.now - last
    if (last && stalled) after = Math.max(after, took)
    else if (last && took < 200) usual = Math.max(usual, took)
    stalled = took >= 200
    last = band.now
    return arm(now)
  }
  // Each look at the clock takes three milliseconds, and once a second the readings stall for a while.
  band.lookMs = 3
  while (band.now < did.to - 1000) {
    band.mute = false
    a.advance(1000)
    band.mute = true
    a.advance(400)
  }
  band.mute = false
  assert.ok(usual <= 20 + 3 * 3, `${usual} ms from one reading to the next`)
  assert.ok(after <= 30 + 3 * 3, `${after} ms for the one after a stall`)
  a.advance(did.to + 300 - band.now)
  touch(a)
  a.advance(500)
  a.tap('Fechar série')
  a.advance(1000)
  assert.equal(notes[0].c, 18, 'with what still waited')
})

test('while nothing is counted the page is left as it is', () => {
  const { band, a } = open('Supino')
  set(band, 9)
  a.advance(30_000)
  assert.match(a.text(), /− 9 \+ contadas no pulso /)
  let writes = 0
  let unit = a.app.unit
  Object.defineProperty(a.app, 'unit', { get: () => unit, set: (v) => { writes++; unit = v } })
  a.advance(10_000)
  assert.equal(writes, 0)
})

test('a warm-up is counted too, and is noted as one', () => {
  const { band, a, notes } = open('Supino')
  a.tap('SÉRIE 1 DE 3')
  const did = set(band, 12)
  a.advance(did.from + 6.5 * 2400 - band.now)
  assert.match(a.text(), /Supino AQUECIMENTO 6 Toque para ajustar$/, 'nobody knows how many it was to have')
  a.advance(did.to - band.now + 3500)
  assert.match(a.text(), /AQUECIMENTO − 12 \+ contadas no pulso /)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO .*Aquecimento: 12 × /)
  a.advance(1000)
  assert.deepEqual(notes.map(({ u, r, c }) => [u, r, c]), [[1, 12, 12]])
})

test('what was set by hand stays, and the count is told beside it', () => {
  const { band, a, notes } = open('Supino')
  set(band, 11)
  a.advance(33_000)
  assert.match(a.text(), /− 11 \+ contadas no pulso /)
  a.tap('−', 0)
  a.tap('−', 0)
  assert.match(a.text(), /− 9 \+ o pulso contou 11 /)
  a.tap('+', 1)
  a.tap('SÉRIE 1 DE 3')
  assert.match(a.text(), /AQUECIMENTO − 9 \+ o pulso contou 11 − 62,5 \+ /)
  a.tap('AQUECIMENTO')
  a.tap('Fechar série')
  // The second tap of two in a row, on a button that the band had yet to take away.
  a.app.closeSet()
  a.advance(1000)
  assert.deepEqual(notes.map(({ r, w, c }) => [r, w, c]), [[9, 62.5, 11]])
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
  a.advance(300)
  a.tap('Fechar série')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 9 \+ contadas no pulso − 60 \+ kg · passo 2,5 Fechar série /)
  a.advance(100)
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

test('a clock put back when the page had just changed leaves the buttons alive', () => {
  const { band, a } = open('Supino')
  set(band, 9)
  until(a, () => counting(a) !== null)
  until(a, () => counting(a) === null)
  band.aheadMs = -3600_000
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

test('a rest made longer when the set had begun already takes nothing from it', () => {
  const { band, a, notes } = open('Supino')
  a.tap('Fechar série')
  a.advance(72_000)
  const did = set(band, 10)
  a.advance(10_000)
  a.tap('+15 s')
  a.advance(did.to - band.now + 4000)
  assert.match(a.text(), /DESCANSO 0:0\d /)
  a.tap('Começar já')
  assert.match(a.text(), /SÉRIE 2 DE 3 − 10 \+ contadas no pulso /)
  assert.equal(band.asked.length, 2)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ r, c }) => [r, c]), [[8, undefined], [10, 10]])
})

test('a set done before the rest is over waits to be confirmed at its end', () => {
  const { band, a } = open('Supino')
  a.tap('Fechar série')
  a.advance(72_000)
  moves(band, (w) => w.reps(5, 1.8))
  a.advance(17_000)
  assert.match(a.text(), /DESCANSO 0:01 /)
  band.buzzes.length = 0
  a.advance(1500)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 5 \+ contadas no pulso /)
  a.advance(1000)
  assert.deepEqual(band.buzzes.map((b) => b.mode), ['long', 'long'], 'only the end of the rest is told')
})

test('a rest that ends while the night is looked at leaves the night there', () => {
  const { band, a } = open('Supino')
  a.tap('Fechar série')
  a.advance(60_000)
  a.back()
  const night = a.text().slice(6)
  band.buzzes.length = 0
  a.advance(25_000)
  assert.deepEqual([band.asked.length, band.listening], [1, false], 'nobody is about to begin')
  a.advance(10_000)
  assert.equal(a.text().slice(6), night)
  assert.deepEqual(band.buzzes.map((b) => b.mode), ['long', 'long'])
  a.tap('Voltar ao treino')
  assert.match(a.text(), /SÉRIE 2 DE 3 /)
})

test('a band that tells nothing during the rest keeps the rest on the screen', () => {
  const { band, a } = open('Supino')
  a.tap('Fechar série')
  band.mute = true
  a.advance(70_000)
  for (let t = 0; t < 19_000; t += 500) {
    a.advance(500)
    assert.equal(band.keepOn, true, `${t} ms`)
  }
  assert.match(a.text(), /DESCANSO /)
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

test('a set taken back is gone for good, and what was set by hand in it stays', () => {
  const { band, a } = open('Supino')
  a.tap('+', 1)
  a.tap('Fechar série')
  a.advance(1000)
  a.tap('Desfazer série')
  a.tap('SÉRIE 1 DE 3')
  assert.match(a.text(), /AQUECIMENTO − 8 \+ repetições − 62,5 \+ /)
  a.advance(1000)
  a.stop()
  const again = runApp(PAGE, band)
  again.advance(2000)
  again.tap('Musculação')
  again.tap('Supino')
  assert.match(again.text(), /Supino SÉRIE 1 DE 3 − 8 \+ repetições − 60 \+ /)
})

test('a set taken back when the next one had begun already has its own count again', () => {
  const { band, a, notes } = open('Supino')
  set(band, 11)
  a.advance(33_000)
  a.tap('Fechar série')
  a.advance(68_000)
  set(band, 6)
  a.advance(16_500)
  assert.match(a.text(), /DESCANSO 0:0\d /)
  a.tap('Desfazer série')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 11 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ k, r, c }) => [k, r, c]), [['set', 11, 11], ['undo', undefined, undefined], ['set', 11, 11]])
})

test('a set taken back after the app was opened again has the count of what comes next', () => {
  const { band, a: before } = open('Supino')
  set(band, 11)
  before.advance(33_000)
  before.tap('Fechar série')
  before.advance(5000)
  before.stop()
  const { a } = start(band)
  a.advance(72_000)
  assert.match(a.text(), /DESCANSO 0:\d\d /)
  assert.equal(band.listening, true)
  a.tap('Desfazer série')
  assert.match(a.text(), /SÉRIE 1 DE 3 − 11 \+ repetições /)
  a.advance(3000)
  set(band, 9)
  a.advance(29_000)
  assert.match(a.text(), /− 11 \+ o pulso contou 9 /)
})

test('the list looked at right after the last repetition, or in the middle of the set, takes nothing from the count', () => {
  for (const [n, left, all] of [[10, 0, 10], [14, 6, 12]]) {
    const { band, a, notes } = open('Supino')
    const did = set(band, n)
    a.advance(did.to - left * 2400 - 900 - band.now)
    touch(a)
    a.advance(1000)
    a.tap('Outro exercício')
    a.advance(4000)
    a.tap('Supino')
    assert.match(a.text(), new RegExp(`− ${n - left} \\+ contadas no pulso `))
    a.advance(did.to - band.now + 5000)
    assert.match(a.text(), new RegExp(`− ${all} \\+ contadas no pulso `), 'nobody saw those done meanwhile')
    a.tap('Fechar série')
    a.advance(1000)
    const [{ c, from, to }] = notes
    assert.equal(c, all)
    assert.ok(Math.abs(from - did.from / 1000) <= 1.5 && Math.abs(to - did.to / 1000) <= 1.5, `from ${from - did.from / 1000} s, to ${to - did.to / 1000} s`)
  }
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
  assert.equal(colour(a, 'repetições'), '#8c8c8c')
  assert.deepEqual(band.buzzes, [])
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(Object.keys(notes[0]).filter((k) => ['from', 'to', 'c'].includes(k)), [])
  assert.equal(band.store.wrist, undefined, 'and is no mistake to learn from')
  // Set by hand to what it can have been, the count is worth telling.
  a.tap('Desfazer série')
  for (let n = 0; n < 5; n++) a.tap('−', 0)
  assert.match(a.text(), /− 7 \+ o pulso contou 4 /)
  assert.equal(colour(a, 'o pulso contou 4'), '#3ee08f')
})

test('of two movements, the one nearest to the plan is told and the other is not shown', () => {
  const { band, a } = open('Barra fixa')
  const did = moves(band, (w) => { w.still(3); w.reps(6, 2.4); w.still(8); return w.reps(10, 2.4, { lean: 60 }) })
  a.advance(did.from - 3000 - band.now)
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 6 \+ contadas no pulso /)
  for (; band.now < did.to + 4000; a.advance(200)) assert.equal(counting(a), null)
  assert.match(a.text(), /− 6 \+ contadas no pulso /)
  a.tap('+', 1)
  assert.match(a.text(), /− 6 \+ contadas no pulso − 2,5 \+ /)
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

test('a set closed and taken back before what was learned is read takes nothing from it', () => {
  const band = { ...newBand(), storageMs: 60_000 }
  band.store.wrist = '[["rosca",2]]'
  const { a, notes } = start(band)
  a.advance(1500)
  a.tap('Musculação')
  a.tap('Supino')
  set(band, 5)
  a.advance(19_000)
  for (let n = 0; n < 5; n++) a.tap('+', 0)
  a.tap('Fechar série')
  a.advance(500)
  a.tap('Desfazer série')
  a.advance(500)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ k, r, c }) => [k, r, c]), [['set', 10, 5], ['undo', undefined, undefined], ['set', 10, 5]])
  a.advance(60_000)
  assert.equal(band.store.wrist, '[["rosca",2]]')
})

test('for an exercise never done before there is nothing to count up to', () => {
  const { band, a } = open('Série livre')
  set(band, 13)
  a.advance(3000 + 12.5 * 2400)
  assert.match(a.text(), /Série livre SÉRIE 1 12 Toque para ajustar$/)
  assert.equal(colour(a, '12'), '#ffffff')
  a.advance(5000)
  assert.match(a.text(), /− 13 \+ contadas no pulso /)
})

test('for an exercise never done before the number set by hand is what to count up to', () => {
  const { band, a } = open('Série livre')
  a.tap('+', 0)
  set(band, 12)
  a.advance(3000 + 11.5 * 2400)
  assert.match(a.text(), /Série livre SÉRIE 1 11 de 11 Toque para ajustar$/)
  assert.equal(colour(a, '11'), '#3ee08f')
})

test('switched off on the phone, or without an accelerometer, the page is as it always was', () => {
  const off = open('Supino', newBand(), { c: false })
  assert.deepEqual([off.band.asked, off.band.keepOn], [[], false])
  const none = open('Supino', { ...newBand(), arm: null })
  assert.equal(none.band.keepOn, false)
  for (const [{ a, notes }, hz] of [[off, undefined], [none, 0]]) {
    assert.match(a.text(), /Supino SÉRIE 1 DE 3 − 8 \+ repetições − 60 \+ /)
    a.tap('Fechar série')
    a.advance(91_000)
    assert.match(a.text(), /SÉRIE 2 DE 3 /)
    assert.deepEqual([notes.length, notes[0].c, notes[0].hz], [1, undefined, hz])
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

test('with the workout over nobody listens, and the next one begins a count of its own', () => {
  const { band, a, notes } = open('Supino')
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(3000)
  set(band, 10)
  a.advance(31_000)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 10 \+ contadas no pulso /)
  a.tap('Encerrar')
  assert.deepEqual([band.listening, band.keepOn], [false, false])
  a.advance(1000)
  assert.equal(notes.length, 1, 'what was not confirmed is not noted')
  a.back()
  a.tap('Musculação')
  a.tap('Supino')
  assert.match(a.text(), /Supino SÉRIE 1 DE 1 − 8 \+ repetições /)
  a.advance(3000)
  set(band, 9)
  a.advance(29_000)
  assert.match(a.text(), /− 9 \+ contadas no pulso /)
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
  const { a, notes } = open('Supino', band)
  set(band, 10)
  a.advance(31_000)
  assert.match(a.text(), /− 10 \+ contadas no pulso /)
  assert.deepEqual(band.asked, ['game', 'ui'])
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map((e) => e.hz), [17])
})

test('a band that refuses the readings is left in peace', () => {
  const band = { ...newBand(), refuses: ['game', 'ui'] }
  const { a, notes } = open('Supino', band)
  a.advance(1000)
  assert.deepEqual([band.asked, band.keepOn], [['game', 'ui'], false])
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(5000)
  assert.deepEqual([band.asked, band.keepOn], [['game', 'ui'], false])
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ hz, no }) => [hz, no]), [[0, 'mute'], [0, undefined]])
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
  const { band, a, notes } = open('Supino')
  set(band, 12)
  a.advance(15_000)
  assert.ok(counting(a) >= 4)
  band.mute = true
  a.advance(1500)
  assert.match(a.text(), /− 8 \+ repetições /)
  band.mute = false
  a.advance(20_000)
  assert.match(a.text(), /− 8 \+ repetições /)
  a.tap('+', 1)
  assert.deepEqual([band.listening, band.keepOn, band.buzzes.length, band.asked.length], [false, false, 0, 1], 'not for this set')
  a.tap('Fechar série')
  a.tap('Começar já')
  set(band, 9)
  a.advance(28_000)
  assert.match(a.text(), /SÉRIE 2 DE 3 − 9 \+ contadas no pulso /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ hz, no }) => [hz, no]), [[50, 'gap'], [50, undefined]], 'the phone is told why')
})

test('a band too slow to count says nothing, and is not asked for more', () => {
  const { band, a, notes } = open('Supino')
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
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ hz, no }) => [hz > 0, no]), [[true, 'slow'], [false, undefined]])
})

test('a page left alone lets the screen and the sensor rest, and a touch wakes them', () => {
  const { band, a, notes } = open('Supino')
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
  a.tap('Começar já')
  a.advance(1000)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ hz, no }) => [hz, no]), [[50, 'alone'], [50, undefined]])
})

test('a band that falls silent before the set begins is asked a few times more, and the phone is told', () => {
  const { band, a, notes } = open('Supino')
  a.advance(3000)
  band.mute = true
  a.advance(10_000)
  assert.deepEqual([band.asked.length, band.listening, band.keepOn], [4, false, false])
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(10_000)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(notes.map(({ hz, no }) => [hz, no]), [[50, 'mute'], [0, 'mute']])
})

test('the app leaves the sensor and the screen as they were', () => {
  const { band, a } = open('Supino')
  a.app.onHide()
  assert.deepEqual([band.listening, band.keepOn], [true, false], 'an arm goes on with the screen off')
  a.app.onShow()
  assert.deepEqual([band.listening, band.keepOn], [true, true])
  set(band, 12)
  a.advance(20_000)
  const n = counting(a)
  a.app.onHide()
  a.advance(4800)
  assert.equal(band.keepOn, false)
  a.app.onShow()
  assert.deepEqual([counting(a), band.keepOn], [n + 2, true])
  touch(a)
  a.advance(500)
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

test('a clock that the phone puts right in the middle of a set takes nothing away', () => {
  for (const ms of [-4000, -90_000, 700]) {
    const { band, a, notes } = open('Supino')
    const did = set(band, 10)
    a.advance(did.from + 5.2 * 2400 - band.now)
    const n = counting(a)
    band.aheadMs = ms
    a.advance(2400)
    assert.equal(counting(a), n + 1, `the clock ${ms} ms away`)
    a.advance(did.to - band.now + 4000)
    assert.match(a.text(), /− 10 \+ contadas no pulso /)
    a.tap('Fechar série')
    a.advance(1000)
    const [{ c, from, to, at, hz }] = notes
    // A jump ahead too short to be told apart from a stall counts as time without readings.
    assert.deepEqual([c, hz], [10, ms === 700 ? 49 : 50])
    // The hours of the note are those of the clock as it is when the set is closed.
    const [f, t] = [did.from, did.to].map((d) => (d + ms) / 1000)
    assert.ok(Math.abs(from - f) <= 1.5 && Math.abs(to - t) <= 1.5 && to <= at, `from ${from - f} s, to ${to - t} s, closed ${at - t} s after`)
  }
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
