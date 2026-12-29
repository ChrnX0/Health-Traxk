// Whole flows on the built page: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname
const KEYS = { up: 'up', down: 'down', left: 'left', right: 'right', OK: 'ok', back: 'back', home: 'home', quieter: 'vd', louder: 'vu', mute: 'mute', play: 'play', power: 'pow' }
const ONE = { s: 'on', a: ['Sala de estar'], i: 0, v: 18, m: 25, q: 0 }
const TWO = { ...ONE, a: ['Sala de estar', 'Quarto'] }

/** The band with a phone that answers as TvBandApp.kt does, by a clock of its own. `why` is what it says of each key, `deaf` makes it hear nothing. */
function world(tv = ONE) {
  const band = newBand()
  const start = band.now
  const phone = { tv, l: 'en', heard: [], why: null, deaf: false, answers: true, clock: () => 5_000_000 + band.now - start }
  phone.told = () => ({ t: 'tv', l: phone.l, p: phone.clock(), ...phone.tv })
  band.phone = (msg, reply) => {
    if (phone.deaf) return
    phone.heard.push(msg)
    if (msg.t === 'hello') reply({ t: 'welcome' })
    if (msg.t === 'hello' || msg.t === 'look') reply(phone.told())
    if ((msg.t === 'key' || msg.t === 'hold') && phone.answers) reply({ t: 'did', n: msg.n, p: phone.clock(), ...(phone.why && { e: phone.why }) })
  }
  /** The keys that reached it, as 'up', or 'up+' for a finger on it and '-' once it left. */
  phone.keys = () => phone.heard.filter((m) => ['key', 'hold', 'free'].includes(m.t)).map((m) => (m.t === 'free' ? '-' : m.t === 'hold' ? m.k + '+' : m.k))
  return { band, phone }
}

/** The app, open and with the TV on its screen. */
function open(tv, band = null) {
  const w = band ?? world(tv)
  const a = runApp(PAGE, w.band)
  a.advance(200)
  return { ...w, a, tells: (tv) => { w.phone.tv = tv; a.receive(w.phone.told()) } }
}

/** A finger on a key for [ms]. */
function press(a, key, ms = 80) {
  const finger = a.finger(key)
  finger.down()
  a.advance(ms)
  finger.up()
}

const flat = (nodes) => nodes.flatMap((n) => [n, ...flat(n.children)])
const plate = (a, picture) => flat(a.tree()).filter((n) => n.click && flat([n]).some((x) => String(x.src).endsWith(`/${picture}.png`))).at(-1).css.backgroundColor
const buzzes = (band) => band.buzzes.map((b) => b.mode)
const shows = (a, picture) => flat(a.tree()).some((n) => String(n.src).endsWith(`/${picture}.png`))

// --- a touch ---

test('the keys are there at once, and the name of the TV as soon as the phone tells it', () => {
  const { band } = world()
  const a = runApp(PAGE, band)
  assert.match(a.text(), /Connecting…/)
  assert.ok(a.finger('up') && a.finger('power'))
  a.advance(200)
  assert.match(a.text(), /Sala de estar/)
  assert.doesNotMatch(a.text(), /Connecting/)
  assert.deepEqual(band.sent[0], { t: 'hello', v: 1 })
})

test('a phone that never answers is told, with nothing touched', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(8900)
  assert.match(a.text(), /Connecting…/)
  a.advance(200)
  assert.match(a.text(), /Your phone doesn't answer/)
})

test('each key is sent once, and felt', () => {
  const { a, band, phone } = open()
  for (const key of Object.keys(KEYS)) {
    press(a, key)
    a.advance(1000)
  }
  assert.deepEqual(phone.keys(), Object.values(KEYS))
  assert.deepEqual(buzzes(band), Object.values(KEYS).map(() => 'short'))
})

test('a key lights up under the finger for a moment', () => {
  const { a } = open()
  const dark = plate(a, 'up')
  press(a, 'up')
  assert.notEqual(plate(a, 'up'), dark)
  assert.equal(plate(a, 'down'), dark)
  a.advance(200)
  assert.equal(plate(a, 'up'), dark)
})

test('it works on a band that tells of clicks only, and on one that tells of touches only', () => {
  for (const tells of [['click'], ['touch']]) {
    const w = world()
    w.band.tells = tells
    const { a, phone } = open(null, w)
    for (const key of ['up', 'OK', 'OK', 'back']) {
      press(a, key)
      a.advance(400)
    }
    assert.deepEqual(phone.keys(), ['up', 'ok', 'ok', 'back'], String(tells))
  }
})

test('each touch says when it was made, by the clock of the phone', () => {
  const { a, phone } = open()
  a.advance(10_000)
  const now = phone.clock()
  a.finger('up').down()
  a.finger('OK')
  a.tap('OK')
  a.advance(100)
  assert.equal(phone.heard.at(-1).a, now)
})

test('the clock of the phone is read off the message that came quickest', () => {
  const w = world()
  const late = (ms) => ({ t: 'tv', l: 'en', ...ONE, p: w.phone.clock() - ms })
  w.phone.told = () => late(900)
  const { a, phone } = open(null, w)
  a.receive(late(0))
  a.receive(late(700))
  const now = phone.clock()
  a.tap('OK')
  a.advance(100)
  assert.equal(phone.heard.at(-1).a, now)
})

test('a phone that was turned off and on has another clock', () => {
  const { a, phone } = open()
  a.link().onclose()
  const before = phone.clock
  phone.clock = () => before() - 4_000_000
  a.link().onopen()
  a.advance(1000)
  const now = phone.clock()
  a.tap('OK')
  a.advance(100)
  assert.equal(phone.heard.at(-1).a, now)
})

test('touches made before the phone is heard go once it is, in order and with their age', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(300)
  const first = w.phone.clock()
  a.tap('OK')
  a.advance(700)
  press(a, 'down')
  w.phone.deaf = false
  a.advance(1000)
  assert.deepEqual(w.phone.keys(), ['ok', 'down'])
  assert.equal(w.phone.heard.find((m) => m.k === 'ok').a, first)
  assert.equal(w.band.buzzes.filter((b) => b.mode === 'long').length, 0)
})

test('a touch that no phone hears in time is thrown away, and the wrist says so', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(300)
  press(a, 'power')
  a.advance(4800)
  assert.deepEqual(buzzes(w.band), ['short'])
  a.advance(300)
  assert.deepEqual(buzzes(w.band), ['short', 'long'])
  a.advance(5000)
  assert.match(a.text(), /Your phone doesn't answer/)
  w.phone.deaf = false
  a.tap('Try again')
  a.advance(1000)
  assert.match(a.text(), /Sala de estar/)
  assert.deepEqual(w.phone.keys(), [], 'nobody wants the TV off so much later')
})

test('a touch said to be lost is not sent after all', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(300)
  press(a, 'up')
  a.advance(4500)
  press(a, 'down')
  a.advance(600)
  assert.deepEqual(buzzes(w.band), ['short', 'short', 'long'])
  w.phone.deaf = false
  a.link().onopen()
  a.advance(1000)
  assert.deepEqual(w.phone.keys(), [])
})

test('nor is one that waited for a phone that was given up', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(8500)
  press(a, 'up')
  a.advance(500)
  assert.deepEqual(buzzes(w.band), ['short', 'long'])
  w.phone.deaf = false
  a.link().onopen()
  a.advance(1000)
  assert.match(a.text(), /Sala de estar/)
  assert.deepEqual(w.phone.keys(), [])
})

test('a touch on its way when the phone goes out of reach is told as lost, once', () => {
  const { a, band, phone } = open()
  phone.deaf = true
  press(a, 'up')
  a.advance(1000)
  a.link().onclose()
  assert.deepEqual(buzzes(band), ['short', 'long'])
  assert.match(a.text(), /Your phone doesn't answer/)
  a.advance(8000)
  assert.deepEqual(buzzes(band), ['short', 'long'])
})

test('only the touch that is answered is done with', () => {
  const { a, band, phone } = open()
  phone.answers = false
  press(a, 'up', 10)
  press(a, 'down', 10)
  a.advance(200)
  const [first, second] = phone.heard.slice(-2).map((m) => m.n)
  a.receive({ t: 'did', n: first, p: phone.clock() })
  a.advance(5000)
  assert.deepEqual(buzzes(band), ['short', 'short', 'long'], 'the other one got lost')
  press(a, 'OK', 10)
  a.receive({ t: 'did', n: second, p: phone.clock(), e: 'late' })
  assert.deepEqual(buzzes(band), ['short', 'short', 'long', 'short'], 'that is told once, and is no word on the next one')
})

test('after a silence, touches wait until the phone is heard again', () => {
  const { a, phone } = open()
  phone.deaf = true
  press(a, 'up')
  a.advance(5100)
  press(a, 'down')
  a.advance(1000)
  phone.deaf = false
  a.link().onopen()
  a.advance(200)
  assert.deepEqual(phone.keys(), ['down'])
})

test('a slow answer shows, and is waited for', () => {
  const { a, band, phone } = open()
  phone.answers = false
  press(a, 'up')
  a.advance(500)
  assert.match(a.text(), /Sala de estar/)
  a.advance(300)
  assert.match(a.text(), /Sending…/)
  a.advance(2000)
  a.receive({ t: 'did', n: phone.heard.at(-1).n, p: phone.clock() })
  assert.match(a.text(), /Sala de estar/)
  a.advance(8000)
  assert.deepEqual(buzzes(band), ['short'])
})

test('a phone that stops answering is noticed at the first touch', () => {
  const { a, band, phone } = open()
  phone.deaf = true
  press(a, 'up')
  press(a, 'up')
  a.advance(5100)
  assert.deepEqual(buzzes(band), ['short', 'short', 'long'], 'once for all that got lost')
  assert.match(a.text(), /Your phone didn't answer/)
  a.advance(4500)
  assert.match(a.text(), /Your phone doesn't answer .*Try again/)
})

test('a key that came too late to the TV is told, and not sent again', () => {
  const { a, band, phone } = open()
  phone.why = 'late'
  press(a, 'up')
  a.advance(200)
  assert.deepEqual(buzzes(band), ['short', 'long'])
  assert.match(a.text(), /Not sent\. Tap again/)
  a.advance(5000)
  assert.match(a.text(), /Sala de estar/)
  assert.deepEqual(phone.keys(), ['up'])
})

test('a key that goes nowhere brings the page that says why, and of which TV', () => {
  const { a, band, phone } = open(TWO)
  phone.why = 'away'
  press(a, 'up', 10)
  press(a, 'up', 10)
  a.advance(200)
  assert.deepEqual(buzzes(band), ['short', 'short', 'long'])
  assert.match(a.text(), /Sala de estar The TV doesn't answer .*Other TV/)
})

test('a band that slept over an answer looks again and complains of nothing', () => {
  const { a, band, phone } = open()
  phone.answers = false
  press(a, 'up')
  a.advance(200)
  a.asleep(60_000)
  a.advance(500)
  assert.deepEqual(buzzes(band), ['short'])
  assert.equal(phone.heard.at(-1).t, 'look')
  assert.match(a.text(), /Sala de estar/)
})

// --- a finger that stays ---

test('a finger that stays goes on until it leaves', () => {
  const { a, band, phone } = open()
  press(a, 'OK')
  const finger = a.finger('louder')
  finger.down()
  a.advance(1200)
  assert.notEqual(plate(a, 'louder'), plate(a, 'quieter'), 'lit for as long')
  finger.up()
  a.advance(1000)
  assert.deepEqual(phone.keys(), ['ok', 'vu+', 'vu+', '-'])
  assert.deepEqual(buzzes(band), ['short', 'short'], 'felt once')
  assert.equal(plate(a, 'louder'), plate(a, 'quieter'))
  a.finger('louder').down()
  a.advance(700)
  assert.deepEqual(buzzes(band), ['short', 'short', 'short'], 'and again the next time')
  assert.notEqual(plate(a, 'louder'), plate(a, 'quieter'))
})

test('a finger that stays before the phone is heard is one touch', () => {
  const w = world()
  w.band.store.ends = '1'
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(300)
  press(a, 'down', 2000)
  w.phone.deaf = false
  a.advance(1500)
  assert.deepEqual(w.phone.keys(), ['down'])
})

test('a finger that stays lets go when the phone stops answering', () => {
  const { a, phone } = open()
  press(a, 'up')
  a.advance(100)
  phone.answers = false
  press(a, 'OK')
  a.advance(250)
  a.finger('down').down()
  a.advance(4900)
  const keys = phone.keys()
  assert.equal(keys.at(-1), '-')
  a.advance(4000)
  assert.deepEqual(phone.keys(), keys)
})

test('the volume goes up for three seconds at most, an arrow for longer', () => {
  const { a, phone } = open()
  press(a, 'OK')
  a.finger('louder').down()
  a.advance(60_000)
  assert.equal(phone.keys().filter((k) => k === 'vu+').length, 6)
  assert.equal(phone.keys().at(-1), '-')
  a.finger('down').down()
  a.advance(60_000)
  assert.equal(phone.keys().filter((k) => k === 'down+').length, 16)
  assert.equal(phone.keys().at(-1), '-')
})

test('nothing goes on by itself until the band was seen to tell when a finger leaves, which it remembers', () => {
  const w = world()
  const first = open(null, w)
  first.a.finger('louder').down()
  first.a.advance(20_000)
  assert.deepEqual(w.phone.keys(), [])
  press(first.a, 'up')
  first.a.advance(100)
  first.a.stop()
  const again = open(null, w)
  again.a.finger('louder').down()
  again.a.advance(700)
  assert.equal(w.phone.keys().at(-1), 'vu+')
})

test('a hold that fails lets go at once', () => {
  const { a, band, phone } = open()
  press(a, 'OK')
  a.advance(100)
  phone.why = 'late'
  a.finger('down').down()
  a.advance(5000)
  assert.deepEqual(phone.keys(), ['ok', 'down+', '-'])
  assert.deepEqual(buzzes(band), ['short', 'short', 'long'])
})

test('a page that changes under the finger lets go', () => {
  const { a, phone, tells } = open()
  press(a, 'OK')
  a.finger('down').down()
  a.advance(700)
  tells({ ...ONE, s: 'off' })
  a.advance(5000)
  assert.deepEqual(phone.keys(), ['ok', 'down+', '-'])
})

// --- a TV that is off ---

test('a TV that is off has one button, and it turns on once', () => {
  const { a, phone, tells } = open({ ...ONE, s: 'off' })
  assert.match(a.text(), /Sala de estar Off Turn on/)
  assert.throws(() => a.finger('up').down(), /nothing to touch/)
  a.advance(500)
  press(a, 'wake')
  a.advance(300)
  press(a, 'wake')
  a.advance(300)
  assert.match(a.text(), /Turning on…/)
  tells({ ...ONE, s: 'off', v: 17 })
  a.advance(4000)
  assert.match(a.text(), /Turning on…/, 'it is told to be off until it is on')
  press(a, 'wake')
  a.advance(300)
  assert.deepEqual(phone.heard.filter((m) => m.t === 'key').map((m) => [m.k, m.was]), [['pow', 0]], 'a second one would turn it off')
  tells(ONE)
  a.advance(600)
  press(a, 'OK')
  a.advance(10_000)
  assert.equal(phone.keys().at(-1), 'ok')
  assert.ok(!phone.heard.some((m) => m.t === 'look'), 'it came on: there is nothing more to ask')
})

test('a TV that stays off can be asked again', () => {
  const { a, phone } = open({ ...ONE, s: 'off' })
  a.advance(500)
  press(a, 'wake')
  a.advance(7000)
  assert.match(a.text(), /Turning on…/)
  a.advance(1500)
  assert.match(a.text(), /Turn on/)
  assert.equal(phone.heard.at(-1).t, 'look')
  press(a, 'wake')
  a.advance(100)
  assert.deepEqual(phone.keys(), ['pow', 'pow'])
})

test('a TV turned off by mistake is turned on again at once', () => {
  const { a, phone, tells } = open()
  press(a, 'power')
  a.advance(500)
  tells({ ...ONE, s: 'off' })
  a.advance(600)
  press(a, 'wake')
  a.advance(100)
  assert.deepEqual(phone.heard.filter((m) => m.t === 'key').map((m) => [m.k, m.was]), [['pow', 1], ['pow', 0]])
})

test('Power says how the TV was for whoever pressed it, if that was known, and twice in a hurry is once', () => {
  const { a, phone, tells } = open()
  press(a, 'power')
  a.advance(900)
  press(a, 'power')
  a.advance(100)
  assert.deepEqual(phone.heard.filter((m) => m.t === 'key').map((m) => m.was), [1])
  a.advance(2500)
  press(a, 'power')
  a.advance(100)
  assert.equal(phone.keys().length, 2, 'it did nothing, it seems')
  const { a: b, phone: other } = open({ s: 'conn', a: ['Sala de estar'], i: 0 })
  press(b, 'power')
  b.advance(100)
  assert.equal(other.heard.at(-1).k, 'pow')
  assert.ok(!('was' in other.heard.at(-1)))
})

test('a touch meant for the page that just left is nobody\'s', () => {
  const { a, phone, tells } = open()
  tells({ ...ONE, s: 'off' })
  a.advance(200)
  press(a, 'wake')
  a.advance(1000)
  assert.deepEqual(phone.keys(), [])
  tells(ONE)
  a.advance(200)
  press(a, 'OK')
  a.advance(1000)
  assert.deepEqual(phone.keys(), [])
  press(a, 'OK')
  a.advance(100)
  assert.deepEqual(phone.keys(), ['ok'])
})

// --- the line of text ---

test('the volume shows when the TV says that it changed', () => {
  const { a, tells } = open()
  assert.doesNotMatch(a.text(), /Volume/)
  tells({ ...ONE, v: 19 })
  assert.match(a.text(), /Volume 19/)
  a.advance(1500)
  tells({ ...ONE, v: 19, q: 1 })
  assert.match(a.text(), /Muted/)
  a.advance(1500)
  assert.match(a.text(), /Muted/)
  a.advance(700)
  assert.match(a.text(), /Sala de estar/)
  tells({ ...ONE, v: 19, q: 1 })
  assert.match(a.text(), /Sala de estar/, 'told again, but not changed')
})

test('only beside the name of the TV is the picture that says it can be changed', () => {
  const { a, tells } = open(TWO)
  assert.ok(shows(a, 'other'))
  tells({ ...TWO, v: 19 })
  assert.match(a.text(), /Volume 19/)
  assert.ok(!shows(a, 'other'))
  tells({ ...TWO, s: 'conn' })
  a.advance(2100)
  assert.match(a.text(), /Connecting…/)
  assert.ok(!shows(a, 'other'))
})

test('a connection being made again shows, and the keys stay', () => {
  const { a, tells } = open()
  tells({ s: 'conn', a: ['Sala de estar'], i: 0 })
  assert.match(a.text(), /Connecting…/)
  assert.ok(plate(a, 'up'))
  tells(ONE)
  assert.match(a.text(), /Sala de estar/)
  assert.doesNotMatch(a.text(), /Volume/, 'the volume it had before is no news')
})

// --- trouble ---

test('each trouble has its words, and a way to try again', () => {
  const words = {
    none: /No TV paired .*TV remote/,
    perm: /permission .*TV remote/,
    wifi: /Wi-Fi/,
    away: /The TV doesn't answer/,
    pair: /refused your phone .*pair it again/,
  }
  for (const [s, said] of Object.entries(words)) {
    const { a, phone, tells } = open(s === 'none' ? { s, a: [], i: 0 } : { ...ONE, s })
    assert.match(a.text(), said)
    assert.equal(shows(a, 'phone'), s === 'perm' || s === 'wifi', 'a picture of what has to be seen to')
    assert.equal(shows(a, 'tv'), !shows(a, 'phone'))
    a.advance(600)
    phone.heard.length = 0
    phone.tv = { s: 'conn', a: ['Sala de estar'], i: 0 }
    a.tap('Try again')
    a.advance(200)
    assert.deepEqual(phone.heard.map((m) => m.t), ['look'])
    assert.match(a.text(), /Trying…/, 'and the page stays until the answer')
    tells(ONE)
    assert.match(a.text(), /^\D*Sala de estar/)
    assert.ok(plate(a, 'up'))
  }
})

test('a try that finds the same trouble can be made again at once', () => {
  const { a, phone } = open({ ...ONE, s: 'away' })
  a.advance(600)
  a.tap('Try again')
  a.advance(200)
  a.tap('Try again')
  a.advance(100)
  assert.equal(phone.heard.filter((m) => m.t === 'look').length, 2)
})

test('a try that comes to nothing can be made again', () => {
  const { a, phone } = open({ ...ONE, s: 'away' })
  a.advance(600)
  phone.tv = { s: 'conn', a: ['Sala de estar'], i: 0 }
  a.tap('Try again')
  a.advance(1000)
  a.tap('Trying…')
  a.advance(18_000)
  assert.match(a.text(), /Trying…/)
  assert.equal(phone.heard.filter((m) => m.t === 'look').length, 1)
  a.advance(2000)
  a.tap('Try again')
  a.advance(100)
  assert.equal(phone.heard.filter((m) => m.t === 'look').length, 2)
})

test('a trouble that this app doesn\'t know yet is a TV that doesn\'t answer', () => {
  assert.match(open({ ...ONE, s: 'soon' }).a.text(), /The TV doesn't answer/)
})

test('what keeps the phone from every TV names none of them', () => {
  for (const s of ['perm', 'wifi']) assert.doesNotMatch(open({ ...TWO, s }).a.text(), /Sala de estar|Other TV/, s)
})

test('a list of TVs that makes no sense still shows the first one', () => {
  assert.match(open({ s: 'on', a: ['', 7, 'Sala de estar'], i: 5, v: 'x', q: 'y' }).a.text(), /Sala de estar/)
})

test('a phone out of reach is told, and is back by itself', () => {
  const { a, band, phone } = open()
  a.link().onclose()
  assert.match(a.text(), /Your phone doesn't answer/)
  assert.ok(shows(a, 'phone'))
  assert.deepEqual(buzzes(band), [], 'nobody touched anything')
  a.advance(5000)
  a.link().onopen()
  a.advance(200)
  assert.match(a.text(), /Sala de estar/)
  a.advance(600)
  press(a, 'up')
  a.advance(100)
  assert.deepEqual(phone.keys(), ['up'])
})

// --- more than one TV ---

test('another TV is chosen from a list, and its name shows', () => {
  const { a, phone, tells } = open(TWO)
  a.tap('Sala de estar')
  assert.match(a.text(), /WHICH TV\? Sala de estar Quarto/)
  const [used, other] = flat(a.tree()).filter((n) => n.click).map((row) => row.children[0].css.backgroundColor)
  assert.notEqual(used, other, 'the one in use is marked')
  a.advance(100)
  a.tap('Quarto')
  assert.match(a.text(), /WHICH TV\?/, 'a hurried second tap was still meant for the name')
  a.advance(600)
  a.tap('Quarto')
  a.advance(100)
  const { t, i, n } = phone.heard.at(-1)
  assert.deepEqual([t, i, n], ['pick', 1, 'Quarto'])
  assert.match(a.text(), /Quarto/)
  assert.doesNotMatch(a.text(), /Sala/)
  a.advance(2500)
  assert.match(a.text(), /Connecting…/, 'the TV before it is not in hand any more')
  tells({ s: 'conn', a: TWO.a, i: 1 })
  a.advance(3000)
  assert.match(a.text(), /Connecting…/)
  tells({ ...TWO, i: 1, v: 3 })
  assert.match(a.text(), /Quarto/)
  assert.doesNotMatch(a.text(), /Volume/, 'the volume of another TV is no news')
})

test('another TV chosen on the phone shows its name, and its volume is no news', () => {
  const { a, tells } = open(TWO)
  tells({ ...TWO, i: 1, v: 3 })
  assert.match(a.text(), /Quarto/)
  assert.doesNotMatch(a.text(), /Volume/)
})

test('a phone that says nothing of the TV chosen is out of reach', () => {
  const { a } = open(TWO)
  a.tap('Sala de estar')
  a.advance(600)
  a.tap('Quarto')
  a.advance(8900)
  assert.match(a.text(), /Connecting…/)
  a.advance(200)
  assert.match(a.text(), /Your phone doesn't answer/)
})

test('the list is left without choosing by going back, or by the TV in use', () => {
  const { a, phone } = open(TWO)
  a.tap('Sala de estar')
  assert.equal(a.back(), true)
  assert.ok(plate(a, 'up'))
  a.advance(600)
  a.tap('Sala de estar')
  a.advance(600)
  a.tap('Sala de estar')
  a.advance(100)
  assert.ok(plate(a, 'up'))
  assert.ok(!phone.heard.some((m) => m.t === 'pick'))
  assert.equal(a.back(), false, 'and from the keys it leaves the app')
})

test('another TV can be chosen where the one in use is off or doesn\'t answer', () => {
  for (const s of ['off', 'away', 'pair']) {
    const { a } = open({ ...TWO, s })
    assert.match(a.text(), /Sala de estar/, s)
    a.advance(600)
    a.tap('Other TV')
    assert.match(a.text(), /WHICH TV\?/)
    assert.equal(a.back(), true)
    assert.match(a.text(), /Other TV/)
  }
})

test('a list that comes down to one TV closes for good', () => {
  const { a, tells } = open(TWO)
  a.tap('Sala de estar')
  tells(ONE)
  assert.ok(plate(a, 'up'))
  tells(TWO)
  assert.ok(plate(a, 'up'))
})

test('with one TV there is nothing to choose', () => {
  const { a, band } = open()
  a.tap('Sala de estar')
  assert.ok(plate(a, 'up'))
  assert.deepEqual(buzzes(band), [])
  for (const s of ['off', 'away']) assert.doesNotMatch(open({ ...ONE, s }).a.text(), /Other TV/)
})

// --- coming and going ---

test('the screen stays on for half a minute after the last touch', () => {
  const { a, band } = open()
  assert.equal(band.keepOn, true)
  a.advance(25_000)
  press(a, 'up')
  a.advance(25_000)
  assert.equal(band.keepOn, true)
  assert.equal(band.screenCalls, 1, 'the band is asked once')
  a.advance(6000)
  assert.equal(band.keepOn, false)
  press(a, 'up')
  assert.equal(band.keepOn, true)
})

test('whatever is touched keeps the screen on', () => {
  const nothing = () => {}
  const uses = {
    'a finger that stays': [ONE, nothing, (a) => press(a, 'down', 700)],
    'Turn on': [{ ...ONE, s: 'off' }, nothing, (a) => press(a, 'wake')],
    'Try again': [{ ...ONE, s: 'away' }, nothing, (a) => a.tap('Try again')],
    'the name of the TV': [TWO, nothing, (a) => a.tap('Sala de estar')],
    'a TV of the list': [TWO, (a) => a.tap('Sala de estar'), (a) => a.tap('Quarto')],
  }
  for (const [what, [tv, before, use]] of Object.entries(uses)) {
    const w = world(tv)
    w.band.store.ends = '1'
    const { a, band } = open(null, w)
    before(a)
    a.advance(25_000)
    use(a)
    a.advance(25_000)
    assert.equal(band.keepOn, true, what)
    a.advance(6000)
    assert.equal(band.keepOn, false, what)
  }
})

test('leaving lets go of the key and of the TV, once', () => {
  const { a, band, phone } = open()
  press(a, 'OK')
  a.finger('down').down()
  a.advance(700)
  band.sent.length = 0
  a.app.onHide()
  assert.deepEqual(band.sent.map((m) => m.t), ['free', 'bye'])
  assert.equal(band.keepOn, false)
  a.advance(20_000)
  assert.deepEqual(band.sent.map((m) => m.t), ['free', 'bye'])
  a.stop()
  assert.deepEqual(band.sent.map((m) => m.t), ['free', 'bye'])
  assert.deepEqual(phone.keys().slice(-2), ['down+', '-'])
})

test('nothing goes on behind a hidden page', () => {
  const { a, band, phone } = open()
  phone.deaf = true
  press(a, 'up')
  a.app.onHide()
  const text = a.text()
  band.sent.length = 0
  a.advance(60_000)
  a.receive({ ...phone.told(), s: 'off' })
  assert.deepEqual(buzzes(band), ['short'])
  assert.deepEqual(band.sent, [])
  assert.equal(a.text(), text)
})

test('a page that is gone says goodbye, and calls the phone no more', () => {
  const w = world()
  w.phone.deaf = true
  const a = runApp(PAGE, w.band)
  a.advance(100)
  a.app.onDestroy()
  a.advance(20_000)
  assert.deepEqual(w.band.sent.map((m) => m.t), ['hello', 'bye'])
})

test('coming back looks at the TV again', () => {
  const { a, band, phone } = open()
  a.app.onHide()
  a.advance(60_000)
  phone.tv = { ...ONE, s: 'off' }
  a.app.onShow()
  a.advance(200)
  assert.match(a.text(), /Off Turn on/)
  assert.equal(band.keepOn, true)
})

test('it writes in the language of the phone, and remembers it', () => {
  const w = world()
  w.phone.l = 'pt'
  const first = open(null, w)
  first.tells({ ...ONE, s: 'off' })
  assert.match(first.a.text(), /Sala de estar Desligada Ligar/)
  first.a.advance(100)
  first.a.stop()
  w.phone.deaf = true
  const again = runApp(PAGE, w.band)
  again.advance(100)
  assert.match(again.text(), /Conectando…/)
})

test('the language is written down when it changes, and not at each word of the phone', () => {
  const w = world()
  const written = []
  Object.defineProperty(w.band.store, 'lang', { get: () => 'pt', set: (l) => written.push(l) })
  const { a, tells } = open(null, w)
  tells({ ...ONE, v: 19 })
  tells({ ...ONE, v: 20 })
  a.advance(100)
  assert.deepEqual(written, ['en'])
})

test('the language that the phone tells stands over the one remembered, however late that one comes', () => {
  const w = world({ ...ONE, s: 'off' })
  // What was asked for before the phone spoke is answered after it.
  Object.defineProperty(w.band.store, 'lang', { get: () => 'pt', set: () => {} })
  w.band.storageMs = 1000
  const { a } = open(null, w)
  assert.match(a.text(), /Turn on/)
  a.advance(2000)
  assert.match(a.text(), /Turn on/)
})

test('a band without storage works all the same', () => {
  const w = world()
  w.band.storageWorks = false
  const { a, phone } = open(null, w)
  press(a, 'up')
  a.advance(100)
  assert.deepEqual(phone.keys(), ['up'])
})
