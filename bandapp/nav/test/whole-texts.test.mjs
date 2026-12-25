// Whether each text shows whole on the band's screen: run tools/build-band-apps.sh first.
import assert from 'node:assert/strict'
import test from 'node:test'
import { newBand, runApp } from '../../shared/testing/run-app.mjs'
import { unread } from '../../shared/testing/screen.mjs'

const PAGE = new URL('../build/pages/index/index.js', import.meta.url).pathname

function start(language = 'pt') {
  const a = runApp(PAGE, newBand())
  a.advance(500)
  a.receive({ t: 'clock', o: -180, h24: true, l: language })
  return a
}

const step = (more) => ({ t: 'nav', d: '350 m', i: 'Vire à direita', e: ['11:55'], p: 40, k: 'aa', g: 'f'.repeat(256), ...more })

/** Everything that wouldn't show whole in each of [pages], by its name. */
const assertWhole = (pages) => assert.deepEqual(Object.fromEntries(Object.entries(pages).map(([name, a]) => [name, unread(a.tree())]).filter(([, bad]) => bad.length)), {})

const INSTRUCTIONS = [
  'Rua Augusta',
  'Constituição',
  'Vire à direita',
  'Vire à direita na Avenida Paulista',
  'Vire à direita na Avenida Presidente Juscelino Kubitschek',
  'Head northwest on Avenida Brigadeiro Luís Antônio toward Rua Santo Amaro',
  'Mantenha-se à esquerda na bifurcação e siga as indicações para BR-116/São Paulo',
  'Pegue a saída 225B para Rodovia Governador Carvalho Pinto em direção a São José dos Campos',
  'Continue na BR-116/Rodovia Presidente Dutra/Rodovia Régis Bittencourt em direção a São Paulo/Curitiba',
]
const DISTANCES = ['350 m', '20 m', '1.250 km', '1,000 ft', '']
const ARRIVALS = [
  ['11:55'],
  ['Arrive 11:55 PM'],
  ['Chegada às 11:55'],
  ['Hora prevista de chegada: 11:55'],
  ['13 min', '4,6 km', '11:55'],
  ['1 h 25 min', '112 km', '11:55 PM ETA'],
  ['12 h 25 min', '1.250 km', '11:55'],
]

test('an instruction shows whole, however long, with the distance to the turn or without one', () => {
  assertWhole(Object.fromEntries(DISTANCES.flatMap((d) => INSTRUCTIONS.map((i) => {
    const a = start()
    a.receive(step({ d, i }))
    return [`${d} ${i}`, a]
  }))))
})

test('the arrival line stays clear of the dots around it', () => {
  assertWhole(Object.fromEntries(ARRIVALS.map((e) => {
    const a = start()
    a.receive(step({ e }))
    return [e.join(' · '), a]
  })))
})

test('with the phone away the last step is still there, whole', () => {
  assertWhole(Object.fromEntries(['pt', 'en'].flatMap((l) => INSTRUCTIONS.flatMap((i) => ARRIVALS.map((e) => {
    const a = start(l)
    a.receive(step({ i, e }))
    a.link().onclose()
    assert.ok(a.text().includes(i))
    return [`${l} ${i} ${e.join(' · ')}`, a]
  })))))
})

test('every other page shows whole in both languages', () => {
  assertWhole(Object.fromEntries(['pt', 'en'].flatMap((l) => {
    const [waiting, idle, arrived] = [start(l), start(l), start(l)]
    idle.receive({ t: 'idle' })
    arrived.receive(step())
    arrived.receive({ t: 'end' })
    return [[`${l} waiting`, waiting], [`${l} idle`, idle], [`${l} arrived`, arrived]]
  })))
})
