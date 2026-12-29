// Whether each text shows whole on the band's screen: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'
import { unread } from '../../shared/testing/screen.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const LANGUAGES = ['pt', 'en']
const NIGHT = { t: 'night', d: '2026-12-22', m: 398, u: 431, a: '23:41', b: '06:52', s: 'aallddddllrrllddll--rrlla', hr: 52, hu: 54, v: 41, vu: 38 }

// From a short name to the longest that the phone sends.
const NAMES = [
  'Supino',
  'Agachamento búlgaro com halteres',
  'Levantamento terra romeno unilateral',
  'Supino inclinado com halteres no banco a 45 graus',
  'Elevação pélvica unilateral com barra e faixa elástica',
  'Desenvolvimento de ombros sentado com halteres, um braço de cada vez, descida em quatro segundos e pausa de dois no alto',
]
// The page of a set hasn't room for the last one: it ends in "…" there.
const SET_NAMES = NAMES.slice(0, -1)

/** The app as the phone left it: [near], it confirms each note. */
function start({ l = 'pt', x = [], night = NIGHT, near = true, storage = true, ...others } = {}) {
  const band = { ...newBand(), storageWorks: storage, ...others }
  if (near) band.phone = (msg, reply) => { if (msg.t === 'notes') reply({ t: 'ok', i: msg.e.map((e) => e.i) }) }
  const a = runApp(PAGE, band)
  a.advance(4000)
  a.receive({ t: 'cfg', l, o: -180, h24: true, x })
  if (night) a.receive(night)
  return a
}

/** What wouldn't show whole in each of [pages], by its name. */
const assertWhole = (pages) => assert.deepEqual(Object.fromEntries(pages.filter(([, bad]) => bad.length)), {})

/** The page of the set of [exercise], from the list. */
function openSet(a, exercise) {
  a.app.openIron()
  a.app.pickExercise(a.app.exercises.findIndex((e) => e.n === exercise))
  assert.equal(a.app.state, 'set')
  return a
}

test('the night shows whole, with every wording and the longest numbers', () => {
  const nights = {
    usual: NIGHT,
    less: { ...NIGHT, m: 45, u: 531 },
    more: { ...NIGHT, m: 765, u: 431, hr: 188, hu: 188, v: 188, vu: 188 },
    same: { ...NIGHT, m: 431 },
    first: { ...NIGHT, u: undefined, hu: undefined, vu: undefined },
    bare: { ...NIGHT, u: undefined, hr: undefined, v: undefined, s: undefined, a: undefined, b: undefined },
    yesterday: { ...NIGHT, d: '2026-12-21' },
    old: { ...NIGHT, d: '2026-09-30' },
    none: { t: 'night' },
    unknown: null,
  }
  assertWhole(LANGUAGES.flatMap((l) => Object.entries(nights).map(([name, night]) => [`${l} ${name}`, unread(start({ l, night }).tree())])))
})

test('what still has to reach the phone shows whole', () => {
  assertWhole(LANGUAGES.flatMap((l) => [true, false].flatMap((storage) => {
    const a = start({ l, near: false, storage })
    for (let n = 0; n < 12; n++) {
      a.app.openMood()
      a.app.pickMood(0)
    }
    a.advance(100)
    assert.equal(a.app.state, 'noted')
    const noted = unread(a.tree())
    a.app.goHome()
    assert.match(a.app.pending, storage ? /^12 / : /:/)
    return [[`${l} noted, storage ${storage}`, noted], [`${l} home, storage ${storage}`, unread(a.tree())]]
  })))
})

test('every mood shows whole, asked and noted', () => {
  assertWhole(LANGUAGES.flatMap((l) => {
    const ask = start({ l })
    ask.app.openMood()
    return [[`${l} ask`, unread(ask.tree())], ...[0, 1, 2, 3, 4].map((n) => {
      const a = start({ l })
      a.app.openMood()
      a.app.pickMood(n)
      a.advance(200)
      return [`${l} ${a.app.noted.text}`, unread(a.tree())]
    })]
  }))
})

test('what can be noted shows whole, asked and noted', () => {
  assertWhole(LANGUAGES.flatMap((l) => {
    const ask = start({ l })
    ask.app.openJot()
    return [[`${l} ask`, unread(ask.tree())], ...[0, 1, 2, 3].map((n) => {
      const a = start({ l })
      a.app.openJot()
      a.app.pickJot(n)
      a.advance(200)
      return [`${l} ${a.app.noted.text}`, unread(a.tree())]
    })]
  }))
})

test('the list of exercises shows each name whole, however long', () => {
  assert.equal(Math.max(...NAMES.map((n) => n.length)), 120)
  assertWhole(LANGUAGES.map((l) => {
    const a = start({ l, x: NAMES.map((n) => ({ n, r: 10, w: 20 })) })
    a.app.openIron()
    assert.equal(a.app.state, 'pick')
    return [l, unread(a.tree())]
  }))
})

test('a set shows its name and its load whole', () => {
  const loads = [undefined, 2.5, 20, 102.25, 997.75, 1000]
  assertWhole(LANGUAGES.flatMap((l) => SET_NAMES.flatMap((n) => loads.map((w) => {
    const a = openSet(start({ l, x: [{ n, r: 200, w }] }), n)
    return [`${l} ${n} ${w}`, unread(a.tree())]
  }))))
})

// What the phone tells of a routine with the exercises [x]: all the sets of the first one, and then those of the others.
const routine = (x, v = 'a') => ({ t: 'iron', v, k: 0, p: 90, q: [x.map((e, n) => [n, e.s.length])], x })

/** The app with the plan [m] of the phone. */
function withPlan(l, m, others) {
  const a = start({ l, ...others })
  a.receive({ t: 'cfg', l, o: -180, h24: true, iv: m.v, in: 1 })
  a.receive(m)
  return a
}

test('the list of a routine shows its titles and its buttons whole', () => {
  assertWhole(LANGUAGES.flatMap((l) => {
    const x = [...NAMES, ...Array.from({ length: 10 }, (_, n) => 'Rosca ' + n)].map((n) => ({ n, s: [[10, 20]] }))
    const a = withPlan(l, { ...routine(x), q: [[[0, 2], [1, 1], [2, 1]]] })
    openSet(a, NAMES[1])
    a.app.closeSet()
    a.app.skipRest()
    a.app.openPick()
    assert.deepEqual(a.app.exercises.map((e) => e.kind[0]).join(''), 'eeheheeeeeeeeeme')
    assert.match(a.text(), l === 'pt' ? /A SEGUIR .* FEITOS .* OUTROS .* Mais exercícios Série livre Descanso do celular/ : /UP NEXT .* DONE .* OTHERS .* More exercises Free set Rest set on phone/)
    const all = unread(a.tree())
    a.app.cycleRest()
    return [[l, all], [`${l}, a rest chosen here`, unread(a.tree())]]
  }))
})

test('a set and a warm-up out of so many show whole', () => {
  assertWhole(LANGUAGES.flatMap((l) => SET_NAMES.flatMap((n) => {
    const sets = Array.from({ length: 20 }, () => [200, 997.75])
    const a = openSet(withPlan(l, routine([{ n, s: sets, u: sets.slice(0, 5) }])), n)
    const pages = []
    for (let set = 0; set < 26; set++) {
      if ([0, 4, 5, 24, 25].includes(set)) pages.push([`${l} ${n} ${a.app.setTitle}`, unread(a.tree())])
      a.app.closeSet()
      a.app.skipRest()
    }
    assert.deepEqual(pages.length, 5)
    return pages
  })))
})

test('a set of more than a hundred, counted by the wrist, shows whole', () => {
  // An arm that goes up and down each second.
  const arm = (now) => {
    const turn = 0.6 - 0.6 * Math.cos(2 * Math.PI * now / 1000)
    return { x: 9.8 * Math.sin(turn), y: 0, z: 9.8 * Math.cos(turn) }
  }
  assertWhole(LANGUAGES.flatMap((l) => SET_NAMES.flatMap((n) => {
    const sets = Array.from({ length: 20 }, () => [200, 997.75])
    const a = openSet(withPlan(l, routine([{ n, s: sets, u: sets.slice(0, 5) }]), { arm }), n)
    a.app.turnWarm()
    a.app.turnWarm()
    a.advance(105_000)
    assert.equal(a.app.state, 'live')
    assert.match(a.text(), l === 'pt' ? / AQUECIMENTO 1 DE 5 10\d de 200 Toque para ajustar$/ : / WARM-UP 1 OF 5 10\d of 200 Tap to change$/)
    const pages = [['live', unread(a.tree())]]
    a.app.touchLive()
    assert.match(a.app.unit, /^(contadas no pulso|counted on the wrist)$/)
    pages.push(['counted', unread(a.tree())])
    a.advance(500)
    a.app.moreReps()
    assert.match(a.app.unit, /^(o pulso contou|wrist counted) 10\d$/)
    pages.push(['set by hand', unread(a.tree())])
    a.stop()
    return pages.map(([page, bad]) => [`${l} ${n} ${page}`, bad])
  })))
})

test('the rest tells whole what was done and what comes', () => {
  const kg = [[], [102.25], [997.75], [1000]]
  assertWhole(LANGUAGES.flatMap((l) => SET_NAMES.flatMap((next) => kg.flatMap((w) => [true, false].flatMap((warm) => {
    const set = [200, ...w]
    const other = { n: next, s: [set], ...(warm ? { u: [set, set] } : {}) }
    const a = openSet(withPlan(l, routine([{ n: 'Terra', s: [set, set], u: [set, set] }, other])), 'Terra')
    const pages = []
    // Two warm-ups and two sets of the first one, and then the other to its last set.
    for (let n = 0; n < (warm ? 7 : 5); n++) {
      a.app.closeSet()
      pages.push([`${l} ${next} ${w} ${a.app.lastSet} ${a.app.nextSet} ${a.app.nextLoad}`, unread(a.tree())])
      a.app.skipRest()
    }
    assert.match(pages[3][0], new RegExp(`(Depois|Next): ${next}`))
    assert.match(pages.at(-1)[0], /Rotina completa|Routine complete/)
    return pages
  })))))
})

test('a workout of warm-ups only shows its end whole', () => {
  assertWhole(LANGUAGES.map((l) => {
    const a = openSet(withPlan(l, routine([{ n: 'Supino', s: [[8, 60]], u: [[10, 20]] }])), 'Supino')
    a.app.closeSet()
    a.app.skipRest()
    a.app.finish()
    assert.match(a.text(), /Só aquecimento|Warm-up only/)
    return [l, unread(a.tree())]
  }))
})

test('the rest and the summary show whole, also after many sets', () => {
  const [n] = SET_NAMES
  assertWhole(LANGUAGES.flatMap((l) => [undefined, 102.25, 1000].flatMap((w) => {
    const [resting, ended] = [0, 1].map(() => {
      const a = openSet(start({ l, x: [{ n, r: 200, w }] }), n)
      for (let set = 0; set < 11; set++) {
        a.app.closeSet()
        a.app.skipRest()
      }
      return a
    })
    resting.app.closeSet()
    for (let more = 0; more < 40; more++) resting.app.moreRest()
    ended.app.finish()
    assert.deepEqual([resting.app.state, ended.app.state], ['rest', 'end'])
    return [[`${l} rest ${w}`, unread(resting.tree())], [`${l} end ${w}`, unread(ended.tree())]]
  })))
})
