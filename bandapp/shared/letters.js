// How wide a text is on the band. An app can't ask the band, so a page that has to choose a size in
// which a name or an instruction shows whole goes by the widths of the band's own letters.
//
// Thousandths of the text's size, rounded up, of MiSans Demibold: the font of firmware 3.2.7 and the
// widest weight an app gets. A letter that isn't here (Chinese, an emoji) counts as a whole size.
const WIDTHS = {
  220: '’‘',
  260: ' \u00a0',
  280: "'",
  300: '!,.:;·',
  320: 'ijlìíîï',
  340: '()-J[]',
  380: '`₂',
  400: 'If{}ÌÍÎÏªº',
  420: '/\\',
  440: 't°',
  460: '_r“”',
  480: '"?',
  500: 'sz–',
  520: 'cç',
  560: '*EFS|ÈÉÊË',
  580: '$+0123456789<=>LTZ^vxy~ýÿ€−×',
  600: 'eèéêë',
  620: 'akoàáâãäåðòóôõöø',
  640: 'CPYbdgpqÇÝÞþ',
  660: '#RVhnuñùúûü',
  680: 'BKX',
  700: 'AÀÁÂÃÄÅ',
  720: 'ß',
  740: 'DGÐ',
  760: '&UÙÚÛÜ',
  780: 'H',
  800: 'OQÒÓÔÕÖØ',
  820: 'NÑ',
  860: 'w…',
  900: '@',
  920: '%æ',
  960: 'MÆ',
  980: 'W',
  1000: 'm—'
}

/** How far under the top of a text its first line stands, and from one line to the next, as parts of its size. */
export const ASCENT = 1.069
export const LINE = 1.362

/** How high [lines] lines at [size] are, in px. */
export const heightOf = (lines, size) => Math.ceil(lines * LINE * size)

const widths = {}
Object.keys(WIDTHS).forEach((w) => { WIDTHS[w].split('').forEach((letter) => { widths[letter] = +w / 1000 }) })

/** The width of [text] in one line at [size], in px. */
export function widthOf(text, size) {
  let sum = 0
  for (let i = 0; i < text.length; i++) sum += widths[text[i]] || 1
  return sum * size
}

/** In how many lines of [room] px [text] goes at [size], broken at its spaces; Infinity when a word is wider than a line. */
export function linesOf(text, size, room) {
  let lines = 1
  let line = ''
  const words = text.split(' ')
  for (let i = 0; i < words.length; i++) {
    if (widthOf(words[i], size) > room) return Infinity
    const longer = line ? line + ' ' + words[i] : words[i]
    if (widthOf(longer, size) <= room) {
      line = longer
    } else {
      lines++
      line = words[i]
    }
  }
  return lines
}

/** The first of [steps] ({size, lines}) in which [text] shows whole in lines of [room] px, or the last one. */
export function firstFit(text, room, steps) {
  for (let i = 0; i < steps.length - 1; i++) {
    if (linesOf(text, steps[i].size, room) <= steps[i].lines) return steps[i]
  }
  return steps[steps.length - 1]
}
