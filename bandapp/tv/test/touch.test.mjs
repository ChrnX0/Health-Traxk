// What a key makes of a finger, for each kind of band there may be: only `click` was ever seen to work on a Band 10.
import assert from 'node:assert/strict'
import test from 'node:test'
import { createTouch } from '../src/common/touch.js'

const at = (x, y) => ({ touches: [{ clientX: x, clientY: y }], changedTouches: [{ clientX: x, clientY: y }] })

/** Keys that write down what they were told: 'ok' for a tap, 'ok+' for a finger that is on it, '-' when it left. */
function keys(t, { learned = true } = {}) {
  t.mock.timers.enable({ apis: ['setTimeout', 'Date'], now: 1000 })
  const did = []
  const touch = createTouch({
    tap: (k) => did.push(k),
    hold: (k) => did.push(k + '+'),
    free: () => did.push('-'),
    most: (k) => (k === 'back' ? 0 : k === 'vu' ? 3000 : 8000),
    learned: () => did.push('learned'),
  })
  if (learned) touch.learn()
  // In short steps: a long one would count what a timer sets off from its end.
  const wait = (ms) => { for (let left = ms; left > 0; left -= 10) t.mock.timers.tick(Math.min(10, left)) }
  return { touch, did, wait }
}

test('a click alone is a tap', (t) => {
  const { touch, did, wait } = keys(t)
  touch.click('ok')
  touch.click('ok')
  wait(5000)
  assert.deepEqual(did, ['ok', 'ok'])
})

test('a touch that ends in a click is one tap, whichever is told first', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180)); touch.click('ok')
  wait(2000)
  touch.down('up', at(100, 90)); wait(80); touch.click('up'); touch.up(at(100, 90))
  wait(2000)
  assert.deepEqual(did, ['ok', 'up'])
})

test('a band that tells of touches and not of clicks still gets its taps, in order', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180))
  wait(100)
  touch.down('back', at(50, 350))
  assert.deepEqual(did, ['ok'], 'the next touch waits for nobody')
  wait(60); touch.up(at(50, 350)); wait(300)
  assert.deepEqual(did, ['ok', 'back'])
  touch.down('vu', at(180, 400)); wait(700); touch.up(at(180, 400)); wait(1000)
  assert.deepEqual(did, ['ok', 'back', 'vu+', '-'], 'and a hold is no tap')
})

test('a band that tells of clicks and gives none made something else of the touch', (t) => {
  const { touch, did, wait } = keys(t)
  touch.click('ok')
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180)); wait(1000)
  assert.deepEqual(did, ['ok'])
})

test('a click that comes late is the same touch', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180)); wait(400); touch.click('ok')
  assert.deepEqual(did, ['ok'])
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180)); wait(400); touch.click('ok')
  assert.deepEqual(did, ['ok', 'ok'], 'and from then on it is waited for')
})

test('a finger that stays goes on until it leaves, and its click is no tap', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('vd', at(30, 400))
  wait(440)
  assert.deepEqual(did, [])
  wait(1100)
  assert.deepEqual(did, ['vd+', 'vd+', 'vd+'])
  touch.up(at(30, 400)); touch.click('vd')
  wait(3000)
  assert.deepEqual(did, ['vd+', 'vd+', 'vd+', '-'])
  touch.down('vd', at(30, 400)); wait(50); touch.up(at(30, 400)); touch.click('vd')
  assert.equal(did.at(-1), 'vd', 'the next one is a tap again')
  touch.down('ok', at(100, 180)); wait(500); touch.up(at(100, 180)); touch.click('ok'); touch.click('ok')
  assert.deepEqual(did.slice(-3), ['ok+', '-', 'ok'], 'also one whose beginning the band never told')
})

test('nothing goes on by itself on a band that was never seen to tell when a finger leaves', (t) => {
  const { touch, did, wait } = keys(t, { learned: false })
  touch.down('vu', at(180, 400))
  wait(20000)
  assert.deepEqual(did, [])
  touch.up(at(180, 400)); touch.click('vu')
  assert.deepEqual(did, ['learned', 'vu'])
  touch.down('vu', at(180, 400)); wait(500); touch.up(at(180, 400))
  assert.deepEqual(did, ['learned', 'vu', 'vu+', '-'])
})

test('a finger that never leaves is believed for so long and no more', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('vu', at(180, 400))
  wait(60000)
  assert.equal(did.filter((d) => d === 'vu+').length, 6)
  assert.equal(did.at(-1), '-')
})

test('a finger that slides away lets go', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('right', at(170, 180)); wait(500); touch.move(at(176, 184)); wait(500)
  assert.deepEqual(did, ['right+', 'right+'])
  touch.move(at(130, 180)); wait(5000); touch.up(at(130, 180))
  assert.deepEqual(did, ['right+', 'right+', '-'])
})

test('a swipe over a key is no tap', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('left', at(20, 180)); wait(50); touch.move(at(80, 180)); wait(50); touch.up(at(150, 180)); wait(1000)
  touch.down('left', at(20, 180)); wait(100); touch.up(at(150, 180)); wait(1000)
  touch.down('left', at(20, 180)); wait(100); touch.gone(); wait(1000)
  assert.deepEqual(did, [])
})

test('a slow touch on a key with nothing to go on with is a tap, once', (t) => {
  const { touch, did, wait } = keys(t)
  touch.click('back')
  touch.down('back', at(50, 350)); wait(900); touch.up(at(50, 350)); wait(1000)
  assert.deepEqual(did, ['back', 'back'], 'a band may keep the click of a long touch to itself')
  touch.down('back', at(50, 350)); wait(900); touch.click('back'); touch.up(at(50, 350)); wait(1000)
  touch.down('back', at(50, 350)); wait(900); touch.up(at(50, 350)); touch.click('back'); wait(1000)
  assert.deepEqual(did, ['back', 'back', 'back', 'back'])
})

test('a second finger, or a page that goes away, ends the first', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('up', at(100, 90)); wait(500); touch.down('ok', at(100, 180)); wait(100)
  assert.deepEqual(did, ['up+', '-'])
  touch.stop(); wait(5000)
  assert.deepEqual(did, ['up+', '-'])
  touch.down('ok', at(100, 180)); wait(80); touch.up(at(100, 180)); touch.stop(); wait(5000)
  assert.deepEqual(did, ['up+', '-'], 'nor is a tap sent from a page that is gone')
})

test('a band that tells no places still has its touches', (t) => {
  const { touch, did, wait } = keys(t)
  touch.down('up', undefined); wait(500); touch.move({}); touch.up({ touches: [] })
  assert.deepEqual(did, ['up+', '-'])
})
