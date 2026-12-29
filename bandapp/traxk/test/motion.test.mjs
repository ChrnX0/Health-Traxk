// Asking the band for its accelerometer: a made-up sensor that behaves as others saw in the Band 10's emulator.
import assert from 'node:assert/strict'
import test from 'node:test'
import { createMotion } from '../src/common/motion.js'

/**
 * A sensor with one place for who listens: a request made while it is taken does nothing, and giving it up takes a moment, which
 * takes a new request with it. It refuses the paces in [refuses]. [pass] lets the time go by, and [clock] moves what it says.
 */
function aSensor({ refuses = [], throws = false } = {}) {
  let now = 1_790_000_000_000
  let listener = null
  let leaving = 0
  const waiting = []
  const s = {
    asked: [],
    left: 0,
    mute: false,
    now: () => now,
    hears: () => listener !== null,
    clock(ms) { now += ms },
    subscribeAccelerometer({ interval, callback, fail }) {
      s.asked.push(interval)
      if (throws) throw new Error('no such thing')
      if (refuses.includes(interval)) waiting.push(() => fail('refused', 200))
      else if (!listener) listener = callback
    },
    unsubscribeAccelerometer() {
      s.left++
      leaving = now + 100
    },
    pass(ms, each = () => {}) {
      for (const end = now + ms; now < end;) {
        now += 20
        waiting.splice(0).forEach((f) => f())
        if (leaving && now >= leaving) { leaving = 0; listener = null }
        if (listener && !s.mute) listener({ x: 1, y: 2, z: 3 })
        if (now % 500 === 0) each(now)
      }
    },
  }
  return s
}

function aMotion(sensor) {
  const got = { readings: [], ended: 0 }
  const motion = createMotion(sensor, { now: sensor ? sensor.now : Date.now, onReading: (...r) => got.readings.push(r), onEnd: () => got.ended++ })
  return { motion, got }
}

test('readings come while they are wanted, each with its time', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  s.pass(200)
  assert.deepEqual([s.asked, got.readings.length], [[], 0])
  assert.equal(motion.start(), true)
  s.pass(1000, motion.tick)
  assert.deepEqual([s.asked, got.readings.length], [['game'], 50])
  assert.deepEqual(got.readings.at(-1), [1, 2, 3, s.now()])
  assert.equal(motion.start(), true)
  assert.deepEqual(s.asked, ['game'], 'wanted already')
  motion.stop()
  s.pass(1000, motion.tick)
  assert.equal(got.readings.length, 50, 'not one more, though the band goes on for a moment')
  assert.deepEqual([s.hears(), s.left, got.ended], [false, 1, 0])
  motion.stop()
  assert.equal(s.left, 1)
})

test('how many readings a second came since the last start is there to be told', () => {
  const s = aSensor()
  const { motion } = aMotion(s)
  let hear = null
  s.subscribeAccelerometer = ({ callback }) => { hear = callback }
  assert.equal(motion.rate(), 0)
  for (const every of [20, 60]) {
    motion.start()
    s.clock(5000)
    hear({ x: 1, y: 2, z: 3 })
    assert.equal(motion.rate(), 0, 'one alone has no pace')
    for (let i = 0; i < 100; i++) {
      s.clock(every)
      hear({ x: 1, y: 2, z: 3 })
    }
    motion.stop()
    s.clock(5000)
    hear({ x: 1, y: 2, z: 3 })
    assert.equal(motion.rate(), Math.round(1000 / every), 'neither the wait for the first nor what came after the end')
  }
  motion.start()
  assert.equal(motion.rate(), 0, 'nothing came this time')
})

test('asked for again when the request was lost with the one before', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  motion.start()
  s.pass(400, motion.tick)
  motion.stop()
  motion.start()
  const before = got.readings.length
  s.pass(5000, motion.tick)
  assert.deepEqual(s.asked, ['game', 'game', 'game'])
  assert.ok(got.readings.length - before >= 100, `${got.readings.length - before} readings in 5 s`)
  assert.equal(got.ended, 0)
})

test('it gives up when nothing comes, and can be asked again later', () => {
  const s = aSensor()
  s.mute = true
  const { motion, got } = aMotion(s)
  motion.start()
  s.pass(20_000, motion.tick)
  assert.deepEqual([s.asked.length, got.ended, s.hears()], [3, 1, false])
  s.mute = false
  assert.equal(motion.start(), true)
  s.pass(1000, motion.tick)
  assert.equal(got.readings.length, 50)
})

test('readings that stop for a while are waited for, and then asked for again', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  motion.start()
  s.pass(1000, motion.tick)
  s.mute = true
  s.pass(1500, motion.tick)
  assert.equal(s.asked.length, 1)
  s.mute = false
  s.pass(1000, motion.tick)
  assert.deepEqual([s.asked.length, got.ended], [1, 0])
  s.mute = true
  s.pass(3000, motion.tick)
  assert.equal(s.asked.length, 2)
})

test('readings that stall now and then are asked for again each time', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  motion.start()
  for (let i = 0; i < 6; i++) {
    s.mute = false
    s.pass(1000, motion.tick)
    s.mute = true
    s.pass(3000, motion.tick)
  }
  assert.deepEqual([s.asked.length, got.ended], [7, 0])
})

test('each time that the readings are wanted, it asks as many times before it gives up', () => {
  const s = aSensor()
  s.mute = true
  const { motion, got } = aMotion(s)
  motion.start()
  s.pass(4000, motion.tick)
  assert.deepEqual([s.asked.length, got.ended], [2, 0])
  motion.stop()
  motion.start()
  s.pass(4000, motion.tick)
  assert.deepEqual([s.asked.length, got.ended], [4, 0])
  s.pass(5000, motion.tick)
  assert.deepEqual([s.asked.length, got.ended], [5, 1])
})

test('with the clock put back, silence is still silence', () => {
  const s = aSensor()
  const { motion } = aMotion(s)
  motion.start()
  s.pass(1000, motion.tick)
  s.mute = true
  s.clock(-3600_000)
  s.pass(500, motion.tick)
  assert.equal(s.asked.length, 2)
})

test('a refusal that comes late changes nothing', () => {
  const s = aSensor()
  const refusals = []
  s.subscribeAccelerometer = ({ interval, fail }) => {
    s.asked.push(interval)
    refusals.push(fail)
  }
  const { motion, got } = aMotion(s)
  motion.start()
  motion.stop()
  refusals.shift()()
  assert.deepEqual([s.asked, got.ended], [['game'], 0], 'nobody listens any more')
  motion.start()
  s.pass(3000, motion.tick)
  assert.deepEqual(s.asked, ['game', 'game', 'game'])
  refusals.splice(0).forEach((fail) => fail())
  assert.deepEqual([s.asked, got.ended], [['game', 'game', 'game', 'ui'], 0], 'the second refusal says no more than the first')
})

test('a band that fails when it is let go takes nothing down', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  s.unsubscribeAccelerometer = () => { throw new Error('no such thing') }
  motion.start()
  s.pass(100)
  motion.stop()
  s.pass(100)
  assert.equal(got.readings.length, 5)
})

test('a band that refuses fifty readings a second is asked for fewer from then on', () => {
  const s = aSensor({ refuses: ['game'] })
  const { motion, got } = aMotion(s)
  motion.start()
  s.pass(1000, motion.tick)
  assert.deepEqual([s.asked, got.ended], [['game', 'ui'], 0])
  assert.ok(got.readings.length > 40)
  motion.stop()
  s.pass(1000)
  motion.start()
  assert.deepEqual(s.asked, ['game', 'ui', 'ui'])
})

test('a band that refuses them all, or has no sensor, is not asked again', () => {
  for (const s of [aSensor({ refuses: ['game', 'ui'] }), aSensor({ throws: true })]) {
    const { motion, got } = aMotion(s)
    motion.start()
    s.pass(1000, motion.tick)
    assert.deepEqual([s.asked, got.ended, got.readings.length], [['game', 'ui'], 1, 0])
    assert.equal(motion.start(), false)
    s.pass(5000, motion.tick)
    assert.deepEqual([s.asked, got.ended], [['game', 'ui'], 1])
  }
  const { motion, got } = aMotion(null)
  assert.equal(motion.start(), false)
  motion.tick(Date.now() + 10_000)
  motion.stop()
  assert.equal(got.ended, 0)
})

test('a reading without its numbers is none', () => {
  const s = aSensor()
  const { motion, got } = aMotion(s)
  let hear = null
  s.subscribeAccelerometer = ({ callback }) => { hear = callback }
  motion.start()
  ;[undefined, null, {}, { x: 1, y: 2 }, { x: NaN, y: 0, z: 1 }].forEach((d) => hear(d))
  assert.equal(got.readings.length, 0)
  hear({ x: 0, y: 0, z: 0 })
  assert.equal(got.readings.length, 1)
})
