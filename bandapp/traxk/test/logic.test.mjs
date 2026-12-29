import assert from 'node:assert/strict'
import test from 'node:test'
import * as L from '../src/common/logic.js'

const pt = L.textsFor('pt')

test('both languages have the same texts', () => {
  const en = L.textsFor('en')
  assert.deepEqual(Object.keys(en), Object.keys(pt))
  assert.equal(en.moods.length, pt.moods.length)
  assert.equal(L.textsFor('de'), en)
})

test('only the night that ended today is called tonight', () => {
  assert.deepEqual(L.nightLabel('2026-12-22', '2026-12-22', pt), { text: 'ESTA NOITE', fresh: true })
  assert.deepEqual(L.nightLabel('2026-12-21', '2026-12-22', pt), { text: 'ONTEM', fresh: false })
  assert.deepEqual(L.nightLabel('2026-12-31', '2027-01-03', pt), { text: 'DE 31 DEZ', fresh: false })
})

test("the phone's offset decides the date, not the band's zone", () => {
  const ms = Date.UTC(2026, 11, 22, 2, 30)
  assert.deepEqual(L.local(ms, -180), { date: '2026-12-21', h: 23, m: 30 })
  assert.equal(L.clock(ms, -180, true), '23:30')
  assert.equal(L.clock(ms, -180, false), '11:30')
  assert.equal(L.clock(Date.UTC(2026, 11, 22, 3, 5), -180, false), '12:05')
})

test('a night is compared only when there is a usual', () => {
  assert.equal(L.against({ m: 400 }, pt), pt.noUsual)
  assert.equal(L.against({ m: 400, u: 412 }, pt), pt.same)
  assert.equal(L.against({ m: 340, u: 420 }, pt), '1h20 a menos que o seu normal')
  assert.equal(L.against({ m: 450, u: 420 }, pt), '30 min a mais que o seu normal')
})

test('bad nights are refused and odd fields dropped', () => {
  assert.equal(L.cleanNight(null), null)
  assert.equal(L.cleanNight({ t: 'night' }), null)
  assert.equal(L.cleanNight({ d: '2026-12-22', m: 0 }), null)
  assert.deepEqual(L.cleanNight({ d: '2026-12-22', m: 431.6, hr: 0, v: 'x', a: '23:10' }), { d: '2026-12-22', m: 432, a: '23:10' })
})

test('the strip joins equal columns, fills the width and leaves gaps empty', () => {
  const b = L.nightBlocks('lldd--ra', 184, 14)
  assert.deepEqual(b.map((x) => [x.l, x.w]), [[0, 46], [46, 46], [138, 23], [161, 23]])
  assert.deepEqual(L.nightBlocks('', 184, 14), [])
  assert.deepEqual(L.nightBlocks(undefined, 184, 14), [])
})

test('no load is body weight, never zero', () => {
  assert.equal(L.stepKg(null, 2.5, true), 2.5)
  assert.equal(L.stepKg(2.5, 2.5, false), null)
  assert.equal(L.stepKg(null, 5, false), null)
  assert.equal(L.stepKg(1000, 10, true), 1000)
  assert.equal(L.kgText(42.5, 'pt'), '42,5')
  assert.equal(L.kgText(60, 'en'), '60')
})

test('volume counts only the sets with a load', () => {
  assert.deepEqual(L.totals({ sets: [{ r: 10, w: 60 }, { r: 8, w: null }] }), { sets: 2, kg: 600 })
  assert.deepEqual(L.totals({ sets: [{ r: 8, w: null }] }), { sets: 1, kg: null })
})

test('a warm-up is in no total', () => {
  assert.deepEqual(L.totals({ sets: [{ r: 10, w: 20, u: 1 }, { r: 8, w: 60 }] }), { sets: 1, kg: 480 })
  assert.deepEqual(L.totals({ sets: [{ r: 10, w: 20, u: 1 }] }), { sets: 0, kg: null })
})

test('a workout is picked up again only while it is recent', () => {
  const s = { st: 1000, sets: [{ x: 'a', r: 1, w: null, at: 1000 }] }
  assert.equal(L.resumable(s, 1000_000 + 3600_000), s)
  assert.equal(L.resumable(s, 1000_000 + 3 * 3600_000), null)
  assert.equal(L.resumable({ st: 1, sets: [] }, 1000), null)
  assert.equal(L.resumable(null, 1000), null)
})

test('a workout is over two hours after its last set, when there was one', () => {
  const s = { st: 100, sets: [{ x: 'a', r: 1, w: null, at: 100 }, { x: 'a', r: 1, w: null, at: 1000 }] }
  assert.deepEqual([7199_999, 7200_000].map((later) => L.isOver(s, 1000_000 + later)), [false, true])
  assert.equal(L.isOver(s, 0), false, 'a clock that was put back')
  for (const none of [null, {}, { st: 1, sets: [] }, { sets: s.sets }]) assert.equal(L.isOver(none, 1e12), false)
})

test('ids do not repeat within the same millisecond', () => {
  assert.equal(new Set(Array.from({ length: 1000 }, () => L.newId(1))).size, 1000)
})

test('an id is never the one of another note of the same millisecond, whatever is drawn', () => {
  const draw = Math.random
  const all = []
  // Drawn 371 is "ab" and 11 is "b": note 1 with the first and note 46, "1a", with the second were both "11ab".
  for (const drawn of [371, 11]) {
    Math.random = () => (drawn + 0.5) / 46656
    for (let i = 0; i < 1296; i++) all.push(L.newId(1))
  }
  Math.random = draw
  assert.equal(new Set(all).size, all.length)
})

// ---- what the wrist counted ----

test('a count far from what was to be done was of something else', () => {
  assert.deepEqual([3, 4, 10, 25, 26].map((n) => L.isLikely(n, 10)), [false, true, true, true, false])
  assert.deepEqual([1, 2, 5].map((n) => L.isLikely(n, 3)), [false, true, true])
})

test('the count is proposed when it is likely and says something else than the last time', () => {
  const propose = (n, sure, misses = 0) => L.proposal(10, n && { n, sure }, misses)
  assert.equal(propose(null), 10, 'nothing counted')
  assert.deepEqual([4, 8, 12, 25].map((n) => propose(n, false)), [4, 8, 12, 25])
  assert.deepEqual([3, 26].map((n) => propose(n, true)), [10, 10], 'too far')
  assert.deepEqual([9, 11].map((n) => propose(n, false)), [10, 10], 'one more or less is as often a mistake of the count')
  assert.deepEqual([9, 11].map((n) => propose(n, true)), [9, 11], 'but not when it closed round')
})

test('no more repetitions are proposed than a set may have', () => {
  // The phone throws away a set of more than 200.
  assert.equal(L.proposal(200, { n: 201, sure: true }, 0), 200)
  assert.equal(L.proposal(100, { n: 240, sure: false }, 0), 200)
})

test('an exercise that the wrist got wrong twice in a row is no longer proposed, until it gets it right', () => {
  let misses = []
  const after = (n, r) => { misses = L.withCount(misses, ' Supino ', n, r); return L.missesOf(misses, 'supino') }
  assert.equal(L.missesOf(misses, 'Supino'), 0)
  assert.equal(after(13, 10), 1)
  assert.equal(L.proposal(10, { n: 13, sure: true }, L.missesOf(misses, 'SUPINO')), 13, 'once is not enough')
  assert.equal(after(13, 10), 2)
  assert.equal(L.proposal(10, { n: 13, sure: true }, L.missesOf(misses, 'SUPINO')), 10)
  assert.equal(after(13, 10), 2)
  assert.equal(after(9, 10), 0, 'within one it was right')
  assert.deepEqual(misses, [])
  assert.equal(after(13, 10), 1)
  assert.equal(after(10, 10), 0)
})

test('one arm counted for two, or two for one, is noticed at once', () => {
  const after = (n, r) => L.missesOf(L.withCount([], 'Rosca', n, r), 'Rosca')
  assert.deepEqual([[10, 20], [9, 20], [11, 20], [20, 10], [22, 10]].map(([n, r]) => after(n, r)), [2, 2, 2, 2, 2])
  assert.deepEqual([[13, 20], [15, 10]].map(([n, r]) => after(n, r)), [1, 1])
})

test('each exercise has its own mistakes, and the band keeps those of the last forty', () => {
  let misses = L.withCount([], 'A', 13, 10)
  for (let n = 0; n < 39; n++) misses = L.withCount(misses, 'x' + n, 13, 10)
  assert.deepEqual([misses.length, L.missesOf(misses, 'a'), L.missesOf(misses, 'x38'), L.missesOf(misses, 'b')], [40, 1, 1, 0])
  assert.equal(L.missesOf(L.withCount(misses, 'B', 13, 10), 'a'), 0)
  misses = L.withCount(misses, 'A', 13, 10)
  misses = L.withCount(misses, 'B', 13, 10)
  assert.deepEqual([misses.length, L.missesOf(misses, 'a'), L.missesOf(misses, 'x0')], [40, 2, 0])
})

test('what is kept of the mistakes is read only when it is that', () => {
  assert.deepEqual(L.cleanMisses([['supino', 1], ['rosca', 2]]), [['supino', 1], ['rosca', 2]])
  assert.deepEqual([null, {}, 'x', 3].map(L.cleanMisses), [[], [], [], []])
  assert.deepEqual(L.cleanMisses([['supino', 1], ['rosca'], null, [3, 1], ['agachamento', 'x']]), [['supino', 1]])
})

// ---- what waits for the phone ----

test('a message takes as many notes as are sure to arrive, the oldest first', () => {
  const small = Array.from({ length: 20 }, (_, i) => ({ i: 'n' + i }))
  assert.deepEqual(L.batchOf(small), small.slice(0, 8))
  const set = (i) => ({ k: 'set', st: 1_790_000_000, at: 1_790_000_100 + i, x: 'Elevação pélvica unilateral', r: 10, w: 102.25, from: 1_790_000_060, to: 1_790_000_090, c: 10, i: 'mjxk2a1100abc' })
  const sets = Array.from({ length: 6 }, (_, i) => set(i))
  const batch = L.batchOf(sets)
  const bytes = (e) => Buffer.byteLength(JSON.stringify({ t: 'notes', e }))
  assert.deepEqual(batch, sets.slice(0, batch.length))
  assert.ok(bytes(batch) <= 540 && bytes(sets.slice(0, batch.length + 1)) > 540, `${batch.length} notes in ${bytes(batch)} bytes`)
  assert.deepEqual(L.batchOf([{ x: 'á'.repeat(600) }, { i: 'b' }]).length, 1, 'one that is too long goes alone')
  assert.deepEqual(L.batchOf([]), [])
})
