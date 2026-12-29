// What the TV remote says and how it reads the phone, without touching the screen or the system
// modules, so it can be tested with plain Node.
import { firstFit } from '../../../shared/letters.js'

const TEXTS = {
  en: {
    connecting: 'Connecting…',
    sending: 'Sending…',
    late: 'Not sent. Tap again',
    silent: "Your phone didn't answer",
    volume: 'Volume ',
    muted: 'Muted',
    off: 'Off',
    turnOn: 'Turn on',
    turningOn: 'Turning on…',
    again: 'Try again',
    trying: 'Trying…',
    other: 'Other TV',
    which: 'WHICH TV?',
    // Each trouble by the phone's word for it, and `phone` for a phone that says nothing.
    trouble: {
      none: ['No TV paired', 'Pair one under TV remote, in Health-Traxk on your phone'],
      perm: ['A permission is missing', 'Open TV remote in Health-Traxk on your phone'],
      wifi: ["Your phone isn't on Wi-Fi", "Connect it to the TV's network"],
      away: ["The TV doesn't answer", "Check that it's plugged in and on the Wi-Fi"],
      pair: ['The TV refused your phone', 'Try again. If it goes on, pair it again on your phone'],
      phone: ["Your phone doesn't answer", "Check that it's near and that its Bluetooth is on"]
    }
  },
  pt: {
    connecting: 'Conectando…',
    sending: 'Enviando…',
    late: 'Não foi. Toque de novo',
    silent: 'O celular não respondeu',
    volume: 'Volume ',
    muted: 'Sem som',
    off: 'Desligada',
    turnOn: 'Ligar',
    turningOn: 'Ligando…',
    again: 'Tentar de novo',
    trying: 'Tentando…',
    other: 'Outra TV',
    which: 'QUAL TV?',
    trouble: {
      none: ['Nenhuma TV pareada', 'Pareie em TV pelo pulso, no Health-Traxk do celular'],
      perm: ['Falta uma permissão', 'Abra TV pelo pulso no Health-Traxk do celular'],
      wifi: ['O celular está fora do Wi-Fi', 'Conecte-o à mesma rede da TV'],
      away: ['A TV não responde', 'Veja se ela está na tomada e no Wi-Fi'],
      pair: ['A TV recusou o celular', 'Tente de novo. Se continuar, pareie outra vez no celular'],
      phone: ['O celular não responde', 'Veja se ele está perto e com o Bluetooth ligado']
    }
  }
}

export const textsFor = (lang) => (lang === 'pt' ? TEXTS.pt : TEXTS.en)

/** The troubles that are of one TV and not of all of them. */
export const isOfTv = (word) => word === 'away' || word === 'pair'

const isNum = (v) => typeof v === 'number' && isFinite(v)

/**
 * How the TV is, out of the phone's 'tv': s its state (conn, on, off or a trouble), all the names of the paired TVs, i the
 * place of the one in use, and v the volume and q whether it is muted when the TV tells.
 */
export function cleanTv(m) {
  const all = Array.isArray(m.a) ? m.a.filter((n) => typeof n === 'string' && n) : []
  const s = m.s === 'conn' || m.s === 'on' || m.s === 'off' || (m.s !== 'phone' && TEXTS.en.trouble[m.s]) ? m.s : 'away'
  return { s, all, i: isNum(m.i) && all[m.i] ? m.i : 0, v: isNum(m.v) ? m.v : null, q: m.q === 1 }
}

/** What to say of the volume that `now` tells, or '' when it is no news. */
export function volumeNews(before, now, t) {
  if (!before || before.v === null || now.v === null || before.all[before.i] !== now.all[now.i]) return ''
  if (before.v === now.v && before.q === now.q) return ''
  return now.q ? t.muted : t.volume + now.v
}

// The letters a text shows whole in, the largest first; past the last one it ends in "…". The names are those of the page's classes.
const steps = (name, sizes, lines) => sizes.map((size) => ({ name: name + size, size, lines }))
const ROOM = 184
const LINE_ROOM = 200
const MARKED_ROOM = 174 // beside the picture of a name that can be changed; and the width of the smallest letters, on two lines
const ROW_ROOM = 144

export const lineClass = (text, isNews, marked) => firstFit(text, marked ? MARKED_ROOM : LINE_ROOM, steps(isNews ? 'news' : 'line', [16, 14, 12], 1)).name
export const nameClass = (name) => firstFit(name, ROOM, steps('name', [22, 18, 16, 14], 2)).name
export const labelClass = (name) => firstFit(name, ROOM, steps('label', [16, 14, 12], 2)).name
export const rowClass = (name) => firstFit(name, ROW_ROOM, [{ name: 'row20', size: 20, lines: 1 }].concat(steps('row', [16, 14, 12], 2))).name
