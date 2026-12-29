// The strength session on the built page, with the plan that the phone sends: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const CFG = { t: 'cfg', l: 'pt', o: -180, h24: true }

// Two sessions in their turn, and an exercise of none.
const PLAN = {
  p: 90,
  pu: 45,
  q: [[[0, 2], [1, 2]], [[2, 1]]],
  x: [
    { n: 'Supino', s: [[8, 60], [7, 60]], u: [[10, 20]], p: 120 },
    { n: 'Barra fixa', s: [[6], [5]] },
    { n: 'Agachamento', s: [[5, 100]] },
    { n: 'Rosca', s: [[12, 10]] },
  ],
}

/** [plan] as the phone cuts it: [per] turns or exercises in each message, the rests in the first one. */
function pieces(plan, v, per) {
  const items = [...plan.q.map((t) => ['q', t]), ...plan.x.map((e) => ['x', e])]
  const all = []
  for (let i = 0; i === 0 || i < items.length; i += per) {
    const m = { t: 'iron', v, k: all.length }
    if (!i) Object.assign(m, { p: plan.p }, plan.pu ? { pu: plan.pu } : {})
    items.slice(i, i + per).forEach(([kind, item]) => { (m[kind] = m[kind] || []).push(item) })
    all.push(m)
  }
  return all
}

/**
 * A phone with [plan], as TraxkBandApp.kt is. It loses the first [lose] messages that would go to the band after a question
 * for a piece. Returns what it got: notes, and every question for a piece in asks.
 */
function phone(band, { plan = PLAN, v = 'a', per = 2, lose = 0 } = {}) {
  const got = { notes: [], asks: [], order: [], plan, v }
  band.phone = (msg, reply) => {
    const all = pieces(got.plan, got.v, per)
    const cfg = () => reply({ ...CFG, iv: got.v, in: all.length })
    got.order.push(msg.t)
    if (msg.t === 'hello') { reply({ t: 'welcome' }); cfg() }
    if (msg.t === 'notes') {
      msg.e.forEach((e) => { if (!got.notes.some((n) => n.i === e.i)) got.notes.push(e) })
      reply({ t: 'ok', i: msg.e.map((e) => e.i) })
    }
    if (msg.t === 'iron') {
      got.asks.push(msg.v + msg.k)
      if (lose > 0) { lose--; return }
      if (msg.v !== got.v) cfg()
      else if (all[msg.k]) reply(all[msg.k])
    }
  }
  return got
}

function start(band) {
  const a = runApp(PAGE, band)
  a.advance(2000)
  return a
}

/** The list of exercises as the app shows it, from the home page. */
function list(a) {
  a.tap('Musculação')
  return a.text().replace(/^\d+:\d\d /, '')
}

const FIRST = 'A SEGUIR Supino Barra fixa OUTROS Agachamento Rosca Série livre Descanso do celular Voltar'

/** Closes the set on the screen and goes on without resting. */
function set(a) {
  a.tap('Fechar série')
  a.tap('Começar já')
  a.advance(1000)
}

test('the plan comes in pieces and stays on the band for when the phone is away', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  assert.deepEqual(got.asks, ['a0', 'a1', 'a2'])
  assert.equal(list(a), FIRST)
  a.stop()
  band.phone = null
  assert.equal(list(start(band)), FIRST)
})

test('a plan that the band has is not asked for again', () => {
  const band = newBand()
  phone(band)
  start(band).stop()
  const got = phone(band)
  const a = start(band)
  assert.deepEqual(got.asks, [])
  got.plan = { ...PLAN, q: [PLAN.q[1], PLAN.q[0]] }
  got.v = 'b'
  a.link().onopen()
  a.advance(2000)
  assert.deepEqual(got.asks, ['b0', 'b1', 'b2'])
  assert.match(list(a), /^A SEGUIR Agachamento OUTROS Supino Barra fixa Rosca /)
})

test('a piece that got lost is asked for again', () => {
  const band = newBand()
  const got = phone(band, { lose: 2 })
  const a = start(band)
  assert.deepEqual(got.asks, ['a0'])
  a.advance(9000)
  assert.deepEqual(got.asks, ['a0', 'a0', 'a0', 'a1', 'a2'])
  assert.equal(list(a), FIRST)
})

test('a phone that never answers is asked three times, and the plan of before stays', () => {
  const band = newBand()
  phone(band)
  start(band).stop()
  const got = phone(band, { v: 'b', plan: { p: 60, q: [], x: [] }, lose: 5 })
  const a = start(band)
  a.advance(60_000)
  assert.deepEqual(got.asks, ['b0', 'b0', 'b0'])
  a.link().onopen()
  a.advance(1000)
  assert.deepEqual(got.asks, ['b0', 'b0', 'b0', 'b0'], 'the next time that they meet')
  assert.equal(list(a), FIRST)
  a.stop()
  band.phone = null
  assert.equal(list(start(band)), FIRST)
})

test('a plan that changes while it is on its way is asked for from the start', () => {
  const band = newBand()
  const got = phone(band)
  const answer = band.phone
  band.phone = (msg, reply) => {
    if (msg.t === 'iron' && msg.k === 1 && msg.v === 'a') { got.v = 'b'; got.plan = { ...PLAN, q: [PLAN.q[1]] } }
    answer(msg, reply)
  }
  const a = start(band)
  assert.deepEqual(got.asks, ['a0', 'a1', 'b0', 'b1', 'b2'])
  assert.match(list(a), /^A SEGUIR Agachamento OUTROS Supino /)
})

test('the notes go before the plan, which has them then', () => {
  const band = newBand()
  const away = start(band)
  away.receive(CFG)
  away.tap('Musculação')
  away.tap('Série livre')
  set(away)
  away.stop()
  const got = phone(band)
  start(band).advance(3000)
  assert.equal(got.notes.length, 1)
  assert.deepEqual(got.order.filter((t, i, all) => t !== all[i - 1]), ['hello', 'notes', 'iron'])
})

test('a session goes through the routine by itself, each set as the last time', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  list(a)
  a.tap('Supino')
  assert.match(a.text(), /Supino AQUECIMENTO − 10 \+ repetições − 20 \+ /)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 0:45 Aquecimento: 10 × 20 kg Depois: série 1 de 2 8 × 60 kg \+15 s/)
  a.tap('Começar já')
  assert.match(a.text(), /Supino SÉRIE 1 DE 2 − 8 \+ repetições − 60 \+ /)
  a.advance(1000)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 2:00 Feita: 8 × 60 kg Depois: série 2 de 2 7 × 60 kg \+15 s/)
  a.advance(121_000)
  assert.match(a.text(), /Supino SÉRIE 2 DE 2 − 7 \+/)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 2:00 Feita: 7 × 60 kg Depois: Barra fixa 6 × corpo \+15 s/)
  a.tap('Começar já')
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 6 \+ repetições − corpo \+ /)
  a.advance(1000)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:30 Feita: 6 × corpo Depois: série 2 de 2 5 × corpo \+15 s/)
  a.tap('Começar já')
  a.advance(1000)
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:30 Feita: 5 × corpo Rotina completa \+15 s/)
  a.tap('Começar já')
  assert.match(a.text(), /Barra fixa SÉRIE 3 − 5 \+/)
  a.tap('Encerrar')
  assert.match(a.text(), /FEITO 4 séries 900 kg no total/)
  a.advance(1000)
  assert.deepEqual(got.notes.map(({ x, r, w, u }) => [x, r, w, u]), [
    ['Supino', 10, 20, 1], ['Supino', 8, 60, undefined], ['Supino', 7, 60, undefined], ['Barra fixa', 6, undefined, undefined], ['Barra fixa', 5, undefined, undefined],
  ])
})

test('a session done without the phone makes the next one its turn', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  band.phone = null
  list(a)
  a.tap('Supino')
  set(a)
  a.tap('+', 1)
  for (let n = 0; n < 4; n++) set(a)
  a.tap('Encerrar')
  a.tap('Fechar')
  assert.equal(list(a), 'A SEGUIR Agachamento OUTROS Supino Barra fixa Rosca Série livre Descanso do celular Voltar')
  a.stop()
  band.now += 2 * 86400_000
  const b = start(band)
  list(b)
  b.tap('Agachamento')
  set(b)
  b.tap('Encerrar')
  b.stop()
  band.now += 2 * 86400_000
  const c = start(band)
  assert.equal(list(c), FIRST)
  c.tap('Supino')
  set(c)
  assert.match(c.text(), /Supino SÉRIE 1 DE 2 − 8 \+ repetições − 62,5 \+ /)
})

test('a session left without an end counts as the last time too', () => {
  for (const closed of [true, false]) {
    const band = newBand()
    phone(band)
    const a = start(band)
    band.phone = null
    list(a)
    a.tap('Supino')
    for (let n = 0; n < 5; n++) set(a)
    let b = a
    if (closed) {
      a.stop()
      band.now += 3 * 3600_000
      b = start(band)
    } else {
      a.asleep(3 * 3600_000)
      a.advance(1000)
      a.tap('Voltar')
    }
    assert.match(list(b), /^A SEGUIR Agachamento /, closed ? 'closed' : 'open')
    b.stop()
    band.now += 3 * 3600_000
    assert.match(list(start(band)), /^A SEGUIR Agachamento /, 'once only')
  }
})

test('a plan that the phone told after the session was over has it already', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  list(a)
  a.tap('Supino')
  for (let n = 0; n < 5; n++) set(a)
  a.back()
  a.stop()
  band.now += 3 * 3600_000
  got.v = 'b'
  got.plan = { ...PLAN, q: [PLAN.q[1], PLAN.q[0]] }
  band.storageMs = 1500
  const b = runApp(PAGE, band)
  b.advance(12_000)
  assert.match(list(b), /^A SEGUIR Agachamento /)
})

test('the title over the repetitions turns a set into a warm-up and back', () => {
  const band = newBand()
  const got = phone(band)
  const a = start(band)
  list(a)
  a.tap('Barra fixa')
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 6 \+ repetições − corpo \+ /)
  a.tap('SÉRIE 1 DE 2')
  assert.match(a.text(), /Barra fixa AQUECIMENTO − 10 \+ repetições − corpo \+ /)
  // The name over it does the same.
  a.tap('Barra fixa')
  assert.match(a.text(), /SÉRIE 1 DE 2 − 6 \+/)
  // What was set by hand stays; the rest is that of the last time.
  a.tap('+', 0)
  a.tap('SÉRIE 1 DE 2')
  assert.match(a.text(), /AQUECIMENTO − 7 \+ repetições − corpo \+ /)
  a.tap('Fechar série')
  a.advance(1000)
  assert.deepEqual(got.notes.map(({ r, u }) => [r, u]), [[7, 1]])
  assert.match(a.text(), /Aquecimento: 7 × corpo Depois: série 1 de 2 6 × corpo/)
  // Undone, it comes back as it was.
  a.tap('Desfazer série')
  assert.match(a.text(), /Barra fixa AQUECIMENTO − 7 \+/)
  a.tap('AQUECIMENTO')
  assert.match(a.text(), /Barra fixa SÉRIE 1 DE 2 − 7 \+/)
})

// Seen on the wrist, in the list of the QR codes: a tap on a text goes to the box that holds it. Nobody has seen yet whether
// a tap on a box goes to the one around it.
test('what is tapped while training holds nothing but texts, and no two of it lie one over the other', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  a.tap('Musculação')
  const boxes = () => {
    const all = (nodes) => nodes.flatMap((n) => [n, ...all(n.children)])
    return all(a.tree()).filter((n) => n.click)
  }
  const pages = { pick: boxes() }
  a.tap('Supino')
  pages.set = boxes()
  // The page that counts is one box, as large as the screen.
  a.app.state = 'live'
  pages.live = boxes()
  a.app.state = 'set'
  a.tap('Fechar série')
  pages.rest = boxes()
  for (const [page, found] of Object.entries(pages)) {
    assert.ok(page === 'live' ? found.length === 1 : found.length > 2, page)
    found.forEach((box) => assert.deepEqual(box.children.map((c) => c.tag), box.children.map(() => 'text'), page))
  }
  // The list's follow each other; those of the other pages have a place each.
  for (const page of ['set', 'rest']) {
    const at = pages[page].map(({ css }) => [css.left, css.top, css.width, css.height].map(parseFloat))
    at.forEach(([x, y, w, h], i) => at.slice(i + 1).forEach(([x2, y2, w2, h2]) => {
      assert.ok(x + w <= x2 || x2 + w2 <= x || y + h <= y2 || y2 + h2 <= y, `${page}: ${[x, y, w, h]} and ${[x2, y2, w2, h2]}`)
    }))
  }
})

test('a workout of warm-ups only has no sets to count', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  list(a)
  a.tap('Supino')
  set(a)
  a.tap('Encerrar')
  assert.match(a.text(), /FEITO Só aquecimento/)
  assert.doesNotMatch(a.text(), /kg|séries/)
})

test('each exercise rests as chosen on the phone, and a rest chosen here is for the whole workout', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  list(a)
  a.tap('Agachamento')
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:30 /)
  a.tap('Começar já')
  a.tap('Outro exercício')
  a.tap('Descanso do celular')
  assert.match(a.text(), /Descanso 1:00 Voltar/)
  a.tap('Supino')
  a.tap('AQUECIMENTO')
  a.tap('Fechar série')
  assert.match(a.text(), /DESCANSO 1:00 /)
  a.advance(1000)
  a.stop()
  const b = start(band)
  b.tap('Começar já')
  b.tap('Fechar série')
  assert.match(b.text(), /DESCANSO 1:00 /, 'also after the app was closed')
  b.tap('Começar já')
  b.tap('Encerrar')
  b.tap('Fechar')
  assert.match(list(b), / Descanso do celular Voltar/)
  // All around, it's the phone's again.
  for (const said of ['Descanso do celular', 'Descanso 1:00', 'Descanso 1:30', 'Descanso 2:00', 'Descanso 3:00', 'Descanso 0:45']) b.tap(said)
  assert.match(b.text(), / Descanso do celular Voltar/)
})

test('the list tells what is left of the session from what was done and from the others', () => {
  const band = newBand()
  phone(band)
  const a = start(band)
  list(a)
  a.tap('Barra fixa')
  set(a)
  set(a)
  a.tap('Outro exercício')
  assert.match(a.text(), /A SEGUIR Supino FEITOS Barra fixa OUTROS Agachamento Rosca Série livre /)
  a.tap('Rosca')
  set(a)
  a.tap('Outro exercício')
  assert.match(a.text(), /A SEGUIR Supino FEITOS Barra fixa Rosca OUTROS Agachamento Série livre /)
})

test('a list of many exercises grows with a tap, and a title in it is no button', () => {
  const band = newBand()
  const x = Array.from({ length: 30 }, (_, n) => ({ n: 'Exercício ' + (n + 1), s: [[8, 20]] }))
  phone(band, { plan: { p: 90, q: [[[4, 1]]], x }, per: 8 })
  const a = start(band)
  assert.match(list(a), /^A SEGUIR Exercício 5 OUTROS Exercício 1 .* Exercício 12 Mais exercícios Série livre /)
  a.tap('OUTROS')
  assert.match(a.text(), /A SEGUIR/)
  a.tap('Mais exercícios')
  assert.match(a.text(), / Exercício 24 Mais exercícios Série livre /)
  a.tap('Mais exercícios')
  assert.match(a.text(), / Exercício 30 Série livre /)
  a.tap('Exercício 30')
  assert.match(a.text(), /Exercício 30 SÉRIE 1 DE 1 /)
  a.tap('Voltar')
  assert.match(list(a), / Exercício 12 Mais exercícios /, 'opened again, it is short again')
})

test('the free set is there once, also when the phone has its history', () => {
  const band = newBand()
  phone(band, { plan: { p: 90, q: [[[0, 2]]], x: [{ n: 'Série livre', s: [[15, 5], [12, 5]] }] } })
  const a = start(band)
  assert.equal(list(a), 'A SEGUIR Série livre Descanso do celular Voltar')
  a.tap('Série livre')
  assert.match(a.text(), /Série livre SÉRIE 1 DE 2 − 15 \+ repetições − 5 \+ /)
})

test('what an earlier version of the app kept still serves', () => {
  const band = newBand()
  band.store.cfg = JSON.stringify({ ...CFG, x: [{ n: 'Supino', r: 8, w: 60 }, { n: 'Barra fixa', r: 6, w: null }] })
  band.store.iron = JSON.stringify({ st: Math.floor(band.now / 1000) - 60, sets: [{ x: 'Supino', r: 8, w: 65, at: Math.floor(band.now / 1000) - 60 }], rest: null })
  const a = start(band)
  assert.match(a.text(), /Supino SÉRIE 2 − 8 \+ repetições − 65 \+ /)
  a.tap('Outro exercício')
  assert.match(a.text(), /FEITOS Supino OUTROS Barra fixa Série livre /)
  a.tap('Barra fixa')
  assert.match(a.text(), /Barra fixa SÉRIE 1 − 6 \+ repetições − corpo \+ /)
})

test('without storage the plan serves while the app is open', () => {
  const band = newBand()
  band.storageWorks = false
  phone(band)
  const a = start(band)
  a.advance(3000)
  assert.equal(list(a), FIRST)
  a.tap('Supino')
  for (let n = 0; n < 5; n++) set(a)
  a.tap('Encerrar')
  a.tap('Fechar')
  assert.match(list(a), /^A SEGUIR Agachamento /)
})
