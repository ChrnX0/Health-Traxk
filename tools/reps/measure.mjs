// How often the repetitions that the band counts are right, on recordings brought to one shape by recordings.py. The counter and the
// rule of the number proposed are those that go into the miniapp.
//
//   node --no-warnings measure.mjs FOLDER            the people it was tuned on and, apart from them, those of kept-apart.txt
//   node --no-warnings measure.mjs FOLDER --each     and exercise by exercise
import { readFileSync } from 'node:fs'
import { availableParallelism } from 'node:os'
import { Worker, isMainThread, parentPort, workerData } from 'node:worker_threads'
import { repCounter } from '../../bandapp/traxk/src/common/reps.js'
import { isLikely, missesOf, proposal, withCount } from '../../bandapp/traxk/src/common/logic.js'

const START = 1_790_000_000_000
const NEVER_DONE = 10 // What the page proposes for an exercise that was never done.

if (isMainThread) await main(process.argv[2], process.argv.includes('--each'))
else parentPort.postMessage(work(workerData))

/** The counts of the pieces that fall to one of the workers, each when the plan has the true number and when it has the last one. */
function work({ folder, w, of }) {
  const raw = readFileSync(`${folder}/readings.f64`)
  const all = new Float64Array(raw.buffer, raw.byteOffset, raw.length / 8)
  const told = []
  read(folder).forEach((p, i) => {
    if (i % of !== w) return
    const c = repCounter()
    let over = null
    for (let t = 0; t <= p.n; t++) {
      const k = 3 * (p.first + Math.min(t, p.n - 1))
      c.add(all[k], all[k + 1], all[k + 2], START + 100 * t + 50) // In the middle of its tenth.
      c.work(Infinity)
      const now = c.count(p.reps || NEVER_DONE)
      if (now && !now.going && over === null) over = t / 10
    }
    told.push([i, seconds(c.count(p.reps || NEVER_DONE)), over, seconds(c.count(p.plan))])
  })
  return told
}

function seconds(c) {
  return c && { n: c.n, sure: c.sure, from: (c.from - START) / 1000, to: (c.to - START) / 1000 }
}

/** The pieces, each with the number that the plan has for it: that of the set before, of the same person, arm and exercise. */
function read(folder) {
  const last = new Map()
  return JSON.parse(readFileSync(`${folder}/pieces.json`)).map((p) => {
    const series = [p.who, p.arm, p.what].join()
    const plan = last.get(series)
    if (p.reps) last.set(series, p.reps)
    return { ...p, series, again: plan !== undefined, plan: plan ?? NEVER_DONE }
  })
}

async function main(folder, each) {
  const pieces = read(folder)
  const of = Math.min(availableParallelism(), 8)
  const parts = Array.from({ length: of }, (_, w) => new Promise((done, fail) => new Worker(new URL(import.meta.url), { workerData: { folder, w, of } }).on('message', done).on('error', fail)))
  for (const [i, count, over, planned] of (await Promise.all(parts)).flat()) Object.assign(pieces[i], { count, over, planned })
  for (const apart of [false, true]) {
    const some = pieces.filter((p) => !!p.apart === apart)
    if (some.length) report(some, each, `${apart ? 'kept apart' : 'tuned on'}: ${crowd(some)}`)
  }
}

/** Who did them, as far as the recordings tell: people have a number, workouts a name. */
function crowd(pieces) {
  const who = [...new Set(pieces.map((p) => p.who))]
  return who[0] === null ? 'nobody noted who' : `${who.length} ${typeof who[0] === 'number' ? 'people' : 'workouts'}`
}

function report(pieces, each, title) {
  console.log(`\n${title}`)
  const [sets, quiet] = [pieces.filter((p) => p.reps), pieces.filter((p) => !p.reps)]
  const by = (list) => [...Map.groupBy(list, (p) => p.what)].sort((a, b) => (a[0] < b[0] ? -1 : 1))
  const row = (name, list, ranges) => {
    const near = (most) => share(list, (p) => p.count && Math.abs(p.count.n - p.reps) <= most, ranges)
    console.log(`${name.padEnd(52)}${String(list.length).padStart(6)}  counted ${share(list, (p) => p.count, ranges)}  right ${near(0)}  within 1 ${near(1)}  within 2 ${near(2)}`)
  }
  row('every set', sets, true)
  const arms = Map.groupBy(sets, (p) => p.arm)
  if (arms.size > 1) for (const [arm, list] of arms) row(`  ${arm} arm`, list, true)
  if (each) for (const [what, list] of by(sets)) row(`  ${what}`, list)
  for (const sure of [true, false]) row(sure ? 'those it is sure of' : 'those it is not sure of', sets.filter((p) => p.count?.sure === sure))
  const noted = sets.filter((p) => p.count && p.ends !== null)
  if (noted.length) {
    const near = noted.filter((p) => Math.abs(p.count.n - p.reps) <= 1)
    console.log(`those within 1: the first repetition began ${middle(near.map((p) => p.count.from - p.begins))} s after the start that people noted, and the last ended ${middle(near.map((p) => p.count.to - p.ends))} s after the end`)
    console.log(`the page is told that the set is over ${middle(noted.filter((p) => p.over !== null).map((p) => p.over - p.ends))} s after the end`)
  }
  for (const [what, list] of by(quiet)) console.log(`taken for a set: ${what.padEnd(35)}${String(list.length).padStart(6)}  ${share(list, (p) => p.count)}`)
  taps(sets)
}

/** How far from the true number is the one that the page has when a set ends, and how far that of the last time alone would be. */
function taps(sets) {
  const asCounted = []
  const asLastTime = []
  let misses = []
  for (const p of sets) {
    if (p.again) {
      asCounted.push(Math.abs(proposal(p.plan, p.planned, missesOf(misses, p.series)) - p.reps))
      asLastTime.push(Math.abs(p.plan - p.reps))
    }
    if (p.planned && isLikely(p.planned.n, p.plan)) misses = withCount(misses, p.series, p.planned.n, p.reps)
  }
  const line = (d) => `right ${share(d, (e) => e === 0)}, within 1 ${share(d, (e) => e <= 1)}, ${(d.reduce((a, b) => a + b, 0) / d.length).toFixed(2)} taps to put it right`
  console.log(`the number proposed, ${asCounted.length} sets with one before:  ${line(asCounted)}\n${'as last time, without the count:'.padStart(44)}  ${line(asLastTime)}`)
}

/** The share of [list] that [is]; with [ranges], between what it would be with other people in their place, 95 times of 100. */
function share(list, is, ranges) {
  const part = (hits, n) => (n ? (100 * hits) / n : NaN).toFixed(1).padStart(5)
  const text = part(list.filter(is).length, list.length)
  const people = [...Map.groupBy(list, (p) => p.who).values()].map((l) => [l.filter(is).length, l.length])
  if (!ranges || people.length < 2) return text
  const next = dice(11)
  const drawn = Array.from({ length: 2000 }, () => {
    let [hits, n] = [0, 0]
    for (let i = 0; i < people.length; i++) {
      const [h, m] = people[Math.floor(next() * people.length)]
      hits += h
      n += m
    }
    return hits / n
  }).sort((a, b) => a - b)
  return `${text} (${part(drawn[49], 1).trim()} to ${part(drawn[1949], 1).trim()})`
}

function middle(numbers) {
  const s = numbers.toSorted((a, b) => a - b)
  return (Math.round((s[(s.length - 1) >> 1] + s[s.length >> 1]) * 5) / 10 || 0).toFixed(1) // Without the sign of a zero.
}

/** The same numbers between 0 and 1 each time. */
function dice(seed) {
  return () => {
    seed = (seed + 0x6d2b79f5) | 0
    let t = Math.imul(seed ^ (seed >>> 15), 1 | seed)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}
