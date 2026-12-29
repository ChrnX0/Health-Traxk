// A strength session on the wrist goes on as on the phone: both go through the cases of traxk-strength.json, the phone in TraxkPlanTest.kt.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import * as L from '../src/common/logic.js'

const { cases } = JSON.parse(readFileSync(new URL('../../../app/src/test/resources/traxk-strength.json', import.meta.url)))

/** The set that "Supino 8x60*" tells, as the page keeps it. */
function set(text, at) {
  const [, x, r, w, u] = /^(.+) (\d+)(?:x([\d.]+))?(\*?)$/.exec(text)
  const s = { x, r: +r, w: w ? +w : null, at }
  return u ? { ...s, u: 1 } : s
}

const told = (s) => s.r + (s.w === null ? '' : 'x' + s.w) + (s.u ? '*' : '')

const lower = (names) => names.map((n) => n.toLowerCase())

/** Every exercise in the order it's offered. */
function order(plan, sets) {
  const g = L.exerciseGroups(plan, sets)
  return [...g.left, ...g.done, ...g.others]
}

for (const c of cases) {
  test('set by set as the phone: ' + c.name, () => {
    const plan = L.cleanPlan({ v: 'a', ...c.plan })
    const sets = []
    c.steps.forEach((step, i) => {
      const said = 'step ' + (i + 1)
      if (step.did) {
        const s = set(step.did, 1000 + i * 120)
        sets.push(s)
        if (step.rest) assert.equal(L.restAfter(plan, s.x, !!s.u), step.rest, said)
      }
      if (step.left) assert.deepEqual(order(plan, sets).slice(0, step.left.length), step.left, said)
      const next = L.nextExercise(plan, sets)
      assert.equal(sets.length > 0 && next === null, !!step.over, said)
      const x = next || (sets.length ? sets[sets.length - 1].x : null)
      assert.equal(x !== null, 'next' in step, said)
      if (x === null) return
      const offered = L.nextSet(plan, sets, x)
      assert.equal(x + ' ' + told(offered), step.next, said)
      if (step.otherwise) assert.equal(x + ' ' + told(L.nextSet(plan, sets, x, !offered.u)), step.otherwise, said)
    })
    if (!c.after) return
    const turned = L.turnedPlan(plan, sets)
    assert.equal(turned.v, plan.v, 'the version stays that of the phone')
    assert.deepEqual(turned.q.map((runs) => lower(runs.map(([e, n]) => turned.x[e].n + ' ' + n))), c.after.turns.map(lower))
    for (const [name, all] of Object.entries(c.after.sets)) {
      const e = turned.x.find((e) => e.n.toLowerCase() === name.toLowerCase())
      const tell = (u) => ([r, w]) => told({ r, w: w === undefined ? null : w, u })
      assert.deepEqual([...e.u.map(tell(1)), ...e.s.map(tell(0))], all, name)
    }
  })
}

test('the exercises are told apart by what is left, what was done and the others, each once', () => {
  const plan = L.cleanPlan({ v: 'a', p: 90, q: [[[0, 2], [1, 1]]], x: ['Supino', 'Barra fixa', 'Rosca', 'Remada'].map((n) => ({ n, s: [[8, 60]] })) })
  assert.deepEqual(L.exerciseGroups(plan, []), { left: ['Supino', 'Barra fixa'], done: [], others: ['Rosca', 'Remada'] })
  const sets = [set('supino 8x60', 1), set('Mesa flexora 8x30', 2), set('Rosca 8x10', 3), set('mesa flexora 8x30', 4)]
  assert.deepEqual(L.exerciseGroups(plan, sets), { left: ['Supino', 'Barra fixa'], done: ['Rosca', 'Mesa flexora'], others: ['Remada'] })
  assert.deepEqual(L.exerciseGroups(plan, [...sets, set('Supino 8x60', 5)]), { left: ['Barra fixa'], done: ['Supino', 'Rosca', 'Mesa flexora'], others: ['Remada'] })
})

test('a set is told by its number, and out of how many while the last time tells it', () => {
  const plan = L.cleanPlan({ v: 'a', p: 90, x: [{ n: 'Supino', s: [[8, 60], [7, 60]], u: [[10, 20]] }, { n: 'Terra', s: [[5, 100]], u: [[8, 40], [5, 60]] }, { n: 'Rosca', s: [[9, 10]] }] })
  const names = (words, x, warm, most) => Array.from({ length: most }, (_, n) => L.setName(plan, Array(n).fill({ x, r: 1, w: null, u: warm ? 1 : undefined }), x, warm, words))
  const { title, inside } = L.textsFor('pt').setWords
  assert.deepEqual(names(title, 'Supino', false, 3), ['SÉRIE 1 DE 2', 'SÉRIE 2 DE 2', 'SÉRIE 3'])
  assert.deepEqual(names(title, 'Supino', true, 2), ['AQUECIMENTO', 'AQUECIMENTO 2'])
  // Inside a line the count stays in one piece, or a rest would read "aquecimento 2" and "de 2" under it.
  assert.deepEqual(names(inside, 'Terra', true, 3), ['aquecimento 1\u00a0de\u00a02', 'aquecimento 2\u00a0de\u00a02', 'aquecimento 3'])
  assert.deepEqual(names(inside, 'Rosca', true, 2), ['aquecimento', 'aquecimento 2'])
  assert.deepEqual(names(L.textsFor('en').setWords.inside, 'Mesa flexora', false, 1), ['set 1'])
  assert.deepEqual(names(L.textsFor('en').setWords.inside, 'Terra', false, 1), ['set 1\u00a0of\u00a01'])
})

test('the pieces of a plan make it whole again', () => {
  const x = ['Supino', 'Rosca', 'Remada'].map((n) => ({ n, s: [[8, 60]] }))
  const pieces = [{ t: 'iron', v: 'b', k: 0, p: 90, pu: 45, q: [[[0, 1]]] }, { t: 'iron', v: 'b', k: 1, q: [[[1, 1]]], x: x.slice(0, 1) }, { t: 'iron', v: 'b', k: 2, x: x.slice(1) }]
  assert.deepEqual(L.cleanPlan(L.planOfPieces(pieces)), L.cleanPlan({ v: 'b', p: 90, pu: 45, q: [[[0, 1]], [[1, 1]]], x }))
  assert.equal(L.cleanPlan(L.planOfPieces(pieces.slice(1))), null, 'the rests are in the first one')
  assert.deepEqual(L.cleanPlan(L.planOfPieces([{ t: 'iron', v: 'c', k: 0, p: 60 }])), { v: 'c', p: 60, q: [], x: [] })
})

test('what was only warmed up for keeps the sets of the time before', () => {
  const plan = L.cleanPlan({ v: 'a', p: 90, q: [[[0, 1]]], x: [{ n: 'Supino', s: [[8, 60]] }, { n: 'Rosca', u: [[10, 5]] }] })
  const turned = L.turnedPlan(plan, [set('Supino 10x20*', 1), set('Rosca 12x6*', 2)])
  assert.deepEqual(turned.x.map((e) => [e.s, e.u]), [[[[8, 60]], []], [[], [[12, 6]]]])
  assert.deepEqual(turned.q, plan.q)
})

test('the session done again, and a new kind of one', () => {
  const plan = L.cleanPlan({ v: 'a', p: 90, q: [[[0, 1]], [[1, 1]], [[2, 1]], [[3, 1]]], x: 'ABCD'.split('').map((n) => ({ n, s: [[8, 60]] })) })
  const after = (...names) => L.turnedPlan(plan, names.map((n, i) => set(n + ' 8x60', i))).q.map((runs) => runs.map(([e]) => 'ABCDE'[e]).join(''))
  assert.deepEqual(after('A'), ['B', 'C', 'D', 'A'])
  assert.deepEqual(after('B'), ['C', 'D', 'A', 'B'])
  assert.deepEqual(after('C'), ['D', 'C', 'A', 'B'], 'after D, the latest, came C')
  assert.deepEqual(after('D'), ['D', 'A', 'B', 'C'])
  assert.deepEqual(after('E'), ['A', 'B', 'C', 'D', 'E'])
})

test('turning a plan again and again keeps it within what the band can hold', () => {
  let plan = L.cleanPlan({ v: 'a', p: 90 })
  for (let day = 0; day < 40; day++) {
    plan = L.turnedPlan(plan, Array.from({ length: 30 }, (_, i) => set('Exercício ' + day + ' 8x' + (i + 1) + (i < 8 ? '*' : ''), i)))
  }
  assert.equal(plan.x.length, 30)
  assert.equal(plan.q.length, 7)
  assert.deepEqual(plan.q.map((runs) => plan.x[runs[0][0]].n), [33, 34, 35, 36, 37, 38, 39].map((n) => 'Exercício ' + n))
  assert.deepEqual([plan.x[29].s.length, plan.x[29].u.length], [20, 5])
})

test('a plan that did not come whole is none', () => {
  const x = [{ n: 'Supino', s: [[8, 60]] }]
  assert.equal(L.cleanPlan(null), null)
  assert.equal(L.cleanPlan({ v: 'a', p: 90, q: 'x', x }), null)
  assert.equal(L.cleanPlan({ v: 'a', p: 90, q: [[[1, 1]]], x }), null, 'a set of an exercise that is not there')
  assert.equal(L.cleanPlan({ v: 'a', p: 90, x: [{ s: [[8, 60]] }] }), null, 'an exercise with no name')
  assert.equal(L.cleanPlan({ v: 'a', p: 90, x: [{ n: 'Supino', s: [['8']] }] }), null)
  assert.equal(L.cleanPlan({ v: 'a', q: [], x }), null, 'no rest')
  assert.deepEqual(L.cleanPlan({ v: 'a', p: 90, x }).x, [{ n: 'Supino', s: [[8, 60]], u: [] }])
})

test('the list that an older phone sends is a plan with no routine and only the last set of each', () => {
  const plan = L.planOfList([{ n: 'Supino', r: 8, w: 60 }, { n: 'Barra fixa', r: 6 }, { n: '' }, { n: 'Rosca', r: 'x' }])
  assert.deepEqual(L.exerciseGroups(plan, []), { left: [], done: [], others: ['Supino', 'Barra fixa', 'Rosca'] })
  assert.equal(L.nextExercise(plan, []), null)
  assert.deepEqual(['Supino', 'Barra fixa', 'Rosca'].map((x) => told(L.nextSet(plan, [], x))), ['8x60', '6', '10'])
  assert.deepEqual(['Supino', 'Barra fixa', 'Rosca'].map((x) => !!L.nextSet(plan, [], x).guess), [false, false, true], 'nobody ever told how many of this one')
  const sets = [set('Supino 8x65', 1)]
  assert.equal(L.nextExercise(plan, sets), 'Supino')
  assert.equal(told(L.nextSet(plan, sets, 'Supino')), '8x65')
  assert.equal(L.restAfter(plan, 'Supino', false), 90)
  assert.deepEqual(L.planOfList('x').x, [])
})
