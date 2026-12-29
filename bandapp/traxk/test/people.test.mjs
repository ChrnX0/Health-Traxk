// Sets that people really did, so that a change to the counter that would spoil theirs is noticed: the wrist of wrist.mjs is made
// up, and does only what its maker thought of. In people.json: x, y and z of the accelerometer, ten times a second.
//
// The count got all of these right when it was made, and most were chosen because it takes little to spoil them. They tell whether
// it still works, not how good it is: that was measured with tools/reps on many more, and is in docs/contagem-de-repeticoes.md.
// The sensor was on the forearm.
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { repCounter } from '../src/common/reps.js'

const { sets, others } = JSON.parse(readFileSync(new URL('people.json', import.meta.url), 'utf8'))
const START = 1_790_000_000_000

/** What is counted of [mg], read [rate] times a second, and the numbers that were on show on the way. */
function counted(mg, goal, rate = 10) {
  const c = repCounter()
  const last = mg.length / 3 - 1
  const shown = []
  for (let i = 0; i <= last * (rate / 10); i++) {
    // Between two tenths, what lies between their readings.
    const t = i / (rate / 10)
    const a = Math.floor(t)
    const b = Math.min(a + 1, last)
    const [x, y, z] = [0, 1, 2].map((k) => mg[3 * a + k] * (a + 1 - t) + mg[3 * b + k] * (t - a))
    c.add(x, y, z, START + t * 100)
    c.work(Infinity)
    const now = c.count(goal)
    if (now && now.n !== shown.at(-1)) shown.push(now.n)
  }
  c.stop()
  return { ...c.count(goal), shown }
}

for (const { what, reps, begins, ends, mg } of sets) {
  test(`${what}: ${reps}`, () => {
    for (const rate of [10, 25, 50]) {
      const c = counted(mg, reps, rate)
      assert.equal(c.n, reps, `${rate} readings a second`)
      const [from, to] = [c.from, c.to].map((ms) => (ms - START) / 1000)
      assert.ok(Math.abs(from - begins) <= 2.5 && Math.abs(to - ends) <= 2.5, `from ${from} to ${to} s, and it was from ${begins} to ${ends}`)
      assert.ok(c.shown.length >= reps / 2 && c.shown.every((n, i) => i === 0 || n > c.shown[i - 1]), `on show on the way: ${c.shown}`)
    }
  })
}

for (const { what, mg } of others) {
  test(`${what}: nothing to count`, () => {
    for (const rate of [10, 25, 50]) assert.deepEqual(counted(mg, 10, rate), { shown: [] }, `${rate} readings a second`)
  })
}
