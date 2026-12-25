import assert from 'node:assert/strict'
import test from 'node:test'
import { firstFit, linesOf, widthOf } from '../letters.js'

test('a width is what the font says, or a little more', () => {
  // Measured in the font of firmware 3.2.7, at 18 px.
  const measured = {
    'Chegada às 11:55': 154.0,
    'Vire à direita na Avenida Presidente Juscelino Kubitschek': 512.8,
    'Cartão do supermercado': 222.4,
    12345678901234567890: 205.9,
  }
  for (const [text, real] of Object.entries(measured)) {
    const told = widthOf(text, 18)
    assert.ok(told >= real && told < real * 1.03, `${text}: ${told}, really ${real}`)
  }
  assert.equal(widthOf('', 18), 0)
  // A letter the table doesn't have is never taken for a narrow one.
  assert.equal(widthOf('東京', 20), 40)
})

test('a text goes on in the next line at a space, never inside a word', () => {
  assert.equal(linesOf('Vire à direita', 20, 184), 1)
  assert.equal(linesOf('Vire à direita na Avenida Paulista', 20, 184), 2)
  assert.equal(linesOf('Vire à direita na Avenida Paulista', 20, 100), 4)
  assert.equal(linesOf('Constituição', 26, 150), Infinity)
  assert.equal(linesOf('', 20, 184), 1)
})

test('the first step that shows all of a text is the one, and the last when none does', () => {
  const steps = [{ size: 26, lines: 1 }, { size: 20, lines: 2 }, { size: 16, lines: 2 }]
  assert.equal(firstFit('Rua Augusta', 184, steps), steps[0])
  assert.equal(firstFit('Vire à direita na Avenida Paulista', 184, steps), steps[1])
  assert.equal(firstFit('Vire à direita na Avenida Presidente Juscelino Kubitschek', 184, steps), steps[2])
})
