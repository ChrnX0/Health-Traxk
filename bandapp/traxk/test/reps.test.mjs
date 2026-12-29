// The count of the repetitions, from what the accelerometer reads: made-up wrists here, the readings of real people in people.test.mjs.
import assert from 'node:assert/strict'
import test from 'node:test'
import { middle, repCounter } from '../src/common/reps.js'
import { numbers, wrist } from './wrist.mjs'

/** Gives the counter every reading of [w], with all the time it wants for its work. Calls [each] after each one. */
function hear(counter, w, goal = 10, each = () => {}) {
  let before = null
  for (const r of w.readings()) {
    counter.add(r.x, r.y, r.z, r.at)
    counter.work(Infinity)
    const c = counter.count(goal)
    if (JSON.stringify(c) !== JSON.stringify(before)) each(c, r.at)
    before = c
  }
  return counter.count(goal)
}

const within = (what, value, want, ms) => assert.ok(Math.abs(value - want) <= ms, `${what}: ${value - want} ms from the truth`)

/** A wrist that rests, does what [act] says and rests again. */
function around(act, opts) {
  const w = wrist(opts)
  w.still(6)
  const did = act(w)
  w.still(8)
  return [w, did]
}

test('ten repetitions are ten, and it says when they began and when they ended', () => {
  const [w, set] = around((w) => w.reps(10, 2.4))
  const c = hear(repCounter(), w)
  assert.equal(c.n, 10)
  assert.equal(c.going, false)
  assert.equal(c.sure, true)
  within('the beginning', c.from, set.from, 700)
  within('the end', c.to, set.to, 700)
})

test('the number goes up one at a time while the set goes on, and is there from the fourth repetition at the latest', () => {
  const [w, set] = around((w) => w.reps(10, 2.4))
  const seen = []
  hear(repCounter(), w, 10, (c, at) => { if (c && c.going) seen.push([c.n, at]) })
  const shown = seen.map(([n]) => n).filter((n, i, all) => i === 0 || n !== all[i - 1])
  assert.ok(shown[0] <= 4, `it begins with ${shown[0]}`)
  assert.deepEqual(shown, Array.from({ length: 10 - shown[0] + 1 }, (_, i) => shown[0] + i))
  for (const [n, at] of seen) assert.ok(at < set.to + 3500 && n * 2.3 <= (at - set.from) / 1000 + 1.2, `${n} at ${at - set.from} ms`)
})

test('while the set goes on, it is known when it began, and before it is closed, when it ended', () => {
  for (const seconds of [1.4, 2.4, 4]) {
    const [w, set] = around((w) => w.reps(8, seconds))
    let last = null
    hear(repCounter(), w, 8, (c) => {
      if (!c || !c.going) return
      within(`${c.n} of ${seconds} s, the beginning`, c.from, set.from, 700)
      last = c
    })
    within(`${seconds} s, the end`, last.to, set.to, 400 * seconds)
  }
})

test('the end is told within four seconds, though the arm rests as it does between two repetitions', () => {
  for (const seconds of [1.4, 2, 2.4, 3]) {
    const [w, set] = around((w) => w.reps(8, seconds))
    let told = null
    hear(repCounter(), w, 8, (c, at) => { if (c && !c.going && told === null) told = at })
    assert.ok(told !== null && told - set.to <= 4000 && told >= set.to, `${seconds} s: told ${told - set.to} ms after the end`)
  }
})

test('sets quick and slow, short and long', () => {
  const kinds = [[5, 6], [5, 5.5], [4, 4], [5, 3.6], [6, 3], [8, 2.6], [12, 2], [15, 1.7], [20, 1.4], [30, 1.1]]
  const got = kinds.map(([n, seconds]) => hear(repCounter(), around((w) => w.reps(n, seconds))[0], n)?.n)
  assert.deepEqual(got, kinds.map(([n]) => n))
})

test('a set with the arm still for three seconds after each repetition is not over before its end', () => {
  const [w, set] = around((w) => w.reps(8, 2.2, { hold: 3 }))
  const c = hear(repCounter(), w, 8, (c, at) => assert.ok(!c || c.going || at > set.to - 3000, `over ${set.to - at} ms before its end`))
  assert.equal(c.n, 8)
})

test('big movements and small ones', () => {
  const kinds = [{ turn: 120, high: 0.4 }, { turn: 40, high: 0.5 }, { turn: 20, high: 0.3 }, { turn: 90, high: 0 }, { turn: 0, high: 0.5 }, { turn: 70, up: 0.25 }, { turn: 70, up: 0.6, uneven: 0.12 }]
  assert.deepEqual(kinds.map((k) => hear(repCounter(), around((w) => w.reps(10, 2.2, k))[0])?.n), kinds.map(() => 10))
})

test('it makes no difference what one g is called, nor how the band is worn', () => {
  const plain = hear(repCounter(), around((w) => w.reps(10, 2.4))[0])
  for (const opts of [{ unit: 9.80665 }, { unit: 1000 }, { worn: 90 }, { worn: 200 }]) assert.deepEqual(hear(repCounter(), around((w) => w.reps(10, 2.4), opts)[0]), plain, JSON.stringify(opts))
})

test('readings that come faster, slower or unevenly', () => {
  for (const opts of [{ every: 10 }, { every: 40 }, { every: 60 }, { every: 20, jitter: 18 }, { every: 33, jitter: 25 }]) {
    assert.equal(hear(repCounter(), around((w) => w.reps(10, 2.4), opts)[0]).n, 10, JSON.stringify(opts))
  }
})

test('nothing is counted in an arm that rests, that goes about, or that did only two', () => {
  const still = wrist()
  still.still(120)
  assert.equal(hear(repCounter(), still), null)
  for (let seed = 1; seed <= 12; seed++) {
    const w = wrist({ seed })
    w.about(60)
    hear(repCounter(), w, 10, (c, at) => assert.equal(c, null, `seed ${seed}, second ${(at - 1_790_000_000_000) / 1000}`))
  }
  assert.equal(hear(repCounter(), around((w) => w.reps(2, 2.4))[0]), null)
})

test('a tremble is no repetition, however even it is', () => {
  for (const least of [{ turn: 5, high: 0.02 }, { turn: 6, high: 0 }]) assert.equal(hear(repCounter(), around((w) => w.reps(12, 2, least))[0]), null, JSON.stringify(least))
})

test('a band that lay still, with all its readings the same, counts afterwards as any other', () => {
  const w = wrist({ noise: 0 })
  w.still(60)
  w.reps(10, 2.4)
  w.still(8)
  assert.equal(hear(repCounter(), w).n, 10)
})

test('a knock in the middle of a set changes nothing', () => {
  for (const seconds of [1, 2, 3]) {
    const [w, set] = around((w) => w.reps(8, seconds))
    const knock = set.from + 4300 * seconds
    const readings = w.readings().map((r) => (r.at >= knock && r.at < knock + 100 ? { ...r, x: 9 * r.x, y: r.y + 6, z: 9 * r.z } : r))
    assert.equal(hear(repCounter(), { readings: () => readings }, 8).n, 8, `${seconds} s`)
  }
})

test('a set that gets slower to the end', () => {
  for (const slower of [1.5, 2]) assert.equal(hear(repCounter(), around((w) => w.reps(10, 2, { slower }))[0]).n, 10, `${slower} times`)
})

test('a set with a pause in it is one set', () => {
  for (const pause of [4, 8, 20]) {
    const [w] = around((w) => { w.reps(6, 2.4); w.still(pause); w.reps(4, 2.4) })
    const c = hear(repCounter(), w)
    assert.equal(c.n, 10, `${pause} s`)
    within('from the first repetition to the last', c.to - c.from, (10 * 2.4 + pause) * 1000, 2000)
  }
})

test('what came before a pause is counted once', () => {
  for (const pause of [2.9, 3.1, 3.3]) assert.equal(hear(repCounter(), around((w) => { w.reps(6, 3.6); w.still(pause); w.reps(4, 3.6) }, { seed: 3 })[0]).n, 10, `${pause} s`)
})

test('a set that goes on in another posture is one set, unless there was a rest between', () => {
  const [on] = around((w) => { w.reps(6, 2.4); w.reps(6, 2.4, { lean: 60 }) })
  assert.equal(hear(repCounter(), on, 12).n, 12)
  for (const rest of [7, 10]) {
    const [rested] = around((w) => { w.reps(10, 2.4); w.still(rest); w.reps(8, 2.4, { lean: 60 }) })
    assert.equal(hear(repCounter(), rested).n, 10, `${rest} s`)
  }
})

test('while the set goes on after a pause, the number goes on from where it was', () => {
  const [w] = around((w) => { w.reps(6, 2.4); w.still(8); w.reps(6, 2.4) })
  const seen = []
  hear(repCounter(), w, 12, (c) => { if (c) seen.push(c.n) })
  assert.deepEqual(seen, [...seen].sort((a, b) => a - b))
  assert.equal(seen.at(-1), 12)
})

test('what the arm did before the set is not in it', () => {
  const [w, set] = around((w) => { w.about(20); return w.reps(10, 2.4) })
  const c = hear(repCounter(), w)
  assert.equal(c.n, 10)
  within('the beginning', c.from, set.from, 1500)
})

test('a walk after the set changes nothing, however long the set waits to be closed', () => {
  const w = wrist()
  w.still(6)
  const set = w.reps(10, 2.6)
  w.still(5)
  w.walk(90)
  const seen = []
  const c = hear(repCounter(), w, 10, (c, at) => { if (at > set.to + 4500) seen.push(c) })
  assert.equal(c.n, 10)
  assert.ok(seen.every((c) => c.n === 10 && !c.going), 'the walk is never on show')
})

test('of a walk and a set, the one nearest to what was to be done', () => {
  const w = wrist()
  w.walk(40)
  w.still(10)
  w.reps(10, 2.6)
  w.still(8)
  assert.equal(hear(repCounter(), w).n, 10)
})

test('of two movements that are nearly as far from what was to be done, the first', () => {
  const [w] = around((w) => { w.reps(8, 3); w.still(10); w.reps(10, 1.5) })
  assert.equal(hear(repCounter(), w).n, 8)
})

test('a few movements before the set, too few to be it: the set is on show from its beginning', () => {
  const w = wrist()
  w.still(5)
  w.reps(4, 1.6, { turn: 40, high: 0.1 })
  w.still(10)
  const set = w.reps(12, 2.6)
  w.still(8)
  const seen = []
  const c = hear(repCounter(), w, 12, (c, at) => { if (c && at > set.from) seen.push([c.n, c.going, at]) })
  assert.equal(c.n, 12)
  within('the beginning', c.from, set.from, 700)
  assert.ok(seen.some(([n, going, at]) => going && n <= 4 && at < set.from + 5 * 2600), JSON.stringify(seen))
})

test('the same movement again a minute later is another set', () => {
  const w = wrist()
  w.still(5)
  const first = w.reps(10, 2.4)
  w.still(60)
  w.reps(10, 2.4)
  w.still(8)
  const c = hear(repCounter(), w)
  assert.equal(c.n, 10)
  within('the end', c.to, first.to, 700)
})

test('readings that stop in the middle of a count make it worthless', () => {
  const w = wrist()
  w.still(5)
  w.reps(6, 2.4)
  w.off(3)
  w.reps(6, 2.4)
  w.still(8)
  const counter = repCounter()
  const seen = []
  hear(counter, w, 12, (c) => seen.push(c && c.n))
  assert.equal(seen.at(-1), null)
  assert.equal(counter.failed(), 'gap')
})

test('what was counted before the readings stopped stays, unless the count went on from it', () => {
  // A set, then a walk in which the band stops telling.
  const w = wrist()
  w.still(6)
  w.reps(10, 2.6)
  w.still(5)
  w.walk(20)
  w.off(3)
  w.walk(20)
  const counter = repCounter()
  assert.equal(hear(counter, w).n, 10)
  assert.equal(counter.failed(), 'gap')
  // Half a set, a pause, and nobody knows how many came in the other half.
  const v = wrist()
  v.still(6)
  v.reps(6, 2.4)
  v.still(6)
  v.reps(5, 2.4)
  v.off(3)
  v.reps(3, 2.4)
  const cut = repCounter()
  const seen = []
  assert.equal(hear(cut, v, 14, (c) => { if (c) seen.push(c.n) }), null)
  assert.ok(Math.max(...seen) > 6, `it was at ${seen.at(-1)}`)
  assert.equal(cut.failed(), 'gap')
})

test('told to stop, it closes the count that goes on and can listen again later', () => {
  const w = wrist()
  w.still(6)
  const set = w.reps(8, 2.4)
  const counter = repCounter()
  assert.equal(hear(counter, w).going, true)
  counter.stop()
  const c = counter.count(10)
  assert.deepEqual([c.n, c.going], [8, false])
  within('the end', c.to, set.to, 1500)
  // Ten minutes later, another movement: no reading came meanwhile, and that is no failure.
  counter.tick(set.to + 600_000)
  assert.equal(counter.failed(), '')
  const v = wrist({ start: set.to + 600_000 })
  v.still(3)
  const other = v.reps(15, 1.7, { turn: 30, high: 0.45 })
  v.still(8)
  const d = hear(counter, v, 15)
  assert.equal(d.n, 15)
  within('the beginning', d.from, other.from, 700)
  within('the end', d.to, other.to, 700)
  assert.equal(counter.count(8).n, 8, 'the first is still there for who was to do eight')
})

test('told to stop at any moment, it can listen again', () => {
  const w = wrist()
  w.still(3)
  w.reps(4, 2.4)
  const readings = w.readings()
  const later = wrist({ start: w.now() + 60_000 })
  later.still(2)
  for (let n = 150; n <= readings.length; n += 3) {
    const counter = repCounter()
    hear(counter, { readings: () => readings.slice(0, n) })
    counter.stop()
    hear(counter, later)
    assert.equal(counter.failed(), '', `after ${n} readings`)
  }
})

test('a set that goes on after it was told to stop for a moment is one set', () => {
  const w = wrist()
  w.still(6)
  const set = w.reps(6, 2.4)
  const counter = repCounter()
  hear(counter, w)
  counter.stop()
  const v = wrist({ start: set.to + 5000 })
  v.reps(4, 2.4)
  v.still(8)
  assert.equal(hear(counter, v).n, 10)
})

test('told to stop with work still waiting, it does it first; before a set there is nothing to keep', () => {
  const [w, set] = around((w) => w.reps(5, 2.4))
  const counter = repCounter()
  for (const r of w.readings()) {
    counter.add(r.x, r.y, r.z, r.at)
    if (r.at < set.to - 4000) counter.work(Infinity)
  }
  assert.notEqual(counter.count(5)?.n, 5)
  counter.stop()
  assert.equal(counter.count(5).n, 5)
  const early = repCounter()
  const v = wrist()
  v.still(5)
  v.reps(1, 2.4)
  hear(early, v)
  early.stop()
  early.stop()
  assert.equal(early.count(5), null)
  assert.equal(early.failed(), '')
})

test('readings that stop before the set or after it take nothing away', () => {
  const w = wrist()
  w.still(5)
  w.off(30)
  w.still(3)
  w.reps(10, 2.4)
  w.still(6)
  w.off(40)
  w.still(5)
  const counter = repCounter()
  assert.equal(hear(counter, w).n, 10)
  assert.equal(counter.failed(), '')
})

test('a clock put back in the middle of a set takes nothing away, and the times are those of the clock as it is now', () => {
  const w = wrist()
  w.still(5)
  const set = w.reps(10, 2.4)
  w.still(8)
  const counter = repCounter()
  w.readings().forEach((r) => {
    counter.add(r.x, r.y, r.z, r.at > set.from + 10_000 ? r.at - 7000 : r.at)
    counter.work(Infinity)
  })
  const c = counter.count(10)
  assert.equal(c.n, 10)
  within('the end', c.to, set.to - 7000, 700)
})

test('a clock put back and then no reading: the count waits no longer for that', () => {
  const w = wrist()
  w.still(5)
  const set = w.reps(6, 2.4)
  const counter = repCounter()
  hear(counter, { readings: () => w.readings().map((r) => (r.at > set.from + 8000 ? { ...r, at: r.at - 7000 } : r)) })
  counter.tick(set.to - 7000 + 900)
  assert.equal(counter.count(10).n, 6)
  counter.tick(set.to - 7000 + 1200)
  assert.equal(counter.failed(), 'gap')
})

test('a clock put forward by less than a second, too', () => {
  const w = wrist()
  w.still(5)
  const set = w.reps(10, 2.4)
  w.still(8)
  const counter = repCounter()
  w.readings().forEach((r) => {
    counter.add(r.x, r.y, r.z, r.at > set.from + 10_000 ? r.at + 700 : r.at)
    counter.work(Infinity)
  })
  assert.equal(counter.count(10).n, 10)
})

test('when no reading comes any more, the count waits no longer than a second', () => {
  const w = wrist()
  w.still(5)
  const set = w.reps(6, 2.4)
  const counter = repCounter()
  assert.equal(hear(counter, w).n, 6)
  counter.tick(set.to + 900)
  assert.equal(counter.count(10).n, 6)
  counter.tick(set.to + 1200)
  assert.equal(counter.count(10), null)
  assert.equal(counter.failed(), 'gap')
})

/** A clock that takes [ms] between two looks at it. */
function slowClock(ms) {
  let t = 0
  return () => (t += ms)
}

test('the work done bit by bit gives the same count, and no bit goes on past its time', () => {
  const [w] = around((w) => { w.about(15); w.reps(14, 2.6); w.still(6); w.reps(3, 2.6) })
  const whole = hear(repCounter(), w, 17)
  const now = slowClock(1)
  const counter = repCounter({ now })
  let late = 0
  for (const r of w.readings()) {
    counter.add(r.x, r.y, r.z, r.at)
    const until = now() + 4
    counter.work(until)
    late = Math.max(late, now() - until)
  }
  counter.work(Infinity)
  assert.deepEqual(counter.count(17), whole)
  assert.ok(late <= 3, `${late} looks at the clock after its time`)
})

test('going over a long set again is cut in steps of six tenths at most', () => {
  let looks = 0
  const counter = repCounter({ now: () => { looks++; return 0 } })
  const [w] = around((w) => w.reps(60, 2.3))
  let most = 0
  for (const r of w.readings()) {
    counter.add(r.x, r.y, r.z, r.at)
    looks = 0
    counter.work(Infinity)
    most = Math.max(most, looks)
  }
  // The last time that it goes over the set there are at least 56 repetitions of it.
  assert.ok(most >= 56 * 23 / 6, `the clock was looked at ${most} times`)
})

test('a band too slow for it gives up instead of counting late', () => {
  const [w] = around((w) => w.reps(12, 2.4))
  const counter = repCounter({ now: slowClock(1000) })
  let seen = 0
  w.readings().forEach((r, i) => {
    counter.add(r.x, r.y, r.z, r.at)
    if (i % 40 === 0) counter.work(0)
    if (counter.failed()) seen++
  })
  assert.equal(counter.failed(), 'slow')
  assert.ok(seen > 0)
  assert.equal(counter.count(12), null)
})

test('a set of four minutes', () => {
  const [w, set] = around((w) => w.reps(100, 2.4))
  const c = hear(repCounter(), w, 100)
  assert.equal(c.n, 100)
  within('the beginning', c.from, set.from, 700)
  within('the end', c.to, set.to, 700)
})

test('after a long time with nothing to count, a set is counted as any other', () => {
  const w = wrist({ every: 50 })
  for (let i = 0; i < 6; i++) { w.about(55); w.still(65) }
  const set = w.reps(10, 2.4)
  w.still(8)
  const c = hear(repCounter(), w)
  assert.equal(c.n, 10)
  within('the beginning', c.from, set.from, 700)
  within('the end', c.to, set.to, 700)
})

test('the value in the middle, of any list', () => {
  const next = numbers(7)
  for (let n = 1; n <= 60; n++) {
    const list = Array.from({ length: n }, () => Math.floor(next() * 12))
    const sorted = [...list].sort((a, b) => a - b)
    assert.equal(middle([...list]), (sorted[(n - 1) >> 1] + sorted[n >> 1]) / 2, `${list}`)
  }
})
