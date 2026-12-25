import assert from 'node:assert/strict'
import test from 'node:test'
import { unread } from '../testing/screen.mjs'

const node = (tag, css, children = [], value) => ({ tag, css, children, value })
const said = (value, css) => node('text', { position: 'absolute', left: '14px', top: '200px', width: '184px', fontSize: '20px', textAlign: 'center', ...css }, [], value)
const page = (...children) => [node('div', { width: '212px', height: '520px', backgroundColor: '#000000' }, children)]
const box = (css, ...children) => node('div', { position: 'absolute', backgroundColor: '#2a2a2a', ...css }, children)

test('texts with room are fine', () => {
  assert.deepEqual(unread(page(said('Vire à direita na Avenida Paulista', { lines: 2 }), said('11:55', { top: '430px' }), box({ left: '18px', top: '410px', width: '8px', height: '8px' }))), [])
})

test('a text with more lines than it may show is found', () => {
  assert.deepEqual(unread(page(said('Vire à direita na Avenida Paulista', { lines: 1 }))), ['"Vire à direita na Avenida Paulista" (20px) needs 1 more line'])
})

test('a word wider than its line is found', () => {
  assert.deepEqual(unread(page(said('Constituição', { width: '80px' }))), ['"Constituição" (20px) has a word wider than its line'])
})

test('a text over a dot is found', () => {
  assert.deepEqual(unread(page(said('Chegada às 11:55', { top: '430px' }), box({ left: '26px', top: '446px', width: '8px', height: '8px' }))), ['"Chegada às 11:55" (20px) touches what is at 26,446 with "Chegada às 11:55"'])
})

test('two texts in one place are found', () => {
  assert.deepEqual(unread(page(said('Rua Augusta'), said('11:55', { top: '210px' }))), ['"Rua Augusta" (20px) touches "11:55"'])
})

test('a text in the narrow end of the screen is found, unless it can be scrolled', () => {
  const low = said('Vire à direita', { top: '480px' })
  assert.deepEqual(unread(page(low)), ['"Vire à direita" (20px) runs out of the screen with "Vire à direita"'])
  assert.deepEqual(unread(page(node('scroll', { width: '212px', height: '520px' }, [low]))), [])
})

test('a text that runs out of its button, or of its height, is found', () => {
  const centred = { justifyContent: 'center', alignItems: 'center', left: '41px', top: '300px', height: '44px', borderRadius: '22px' }
  const label = node('text', { fontSize: '16px' }, [], 'Outro exercício')
  assert.deepEqual(unread(page(box({ ...centred, width: '160px' }, label))), [])
  assert.deepEqual(unread(page(box({ ...centred, width: '126px', height: '24px', borderRadius: '12px' }, label))), ['"Outro exercício" (16px) runs out of its box with "Outro exercício"'])
  assert.deepEqual(unread(page(said('Vire à direita na Avenida Paulista', { height: '30px' }))), ['"Vire à direita na Avenida Paulista" (20px) runs out of its height with "Avenida Paulista"'])
})
