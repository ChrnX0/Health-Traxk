// What Traxk works out on the band, without touching the screen or the system modules, so it can
// be tested with plain Node (test/logic.test.mjs).

const TEXTS = {
  en: {
    morning: 'LAST NIGHT',
    yesterday: 'YESTERDAY',
    old: 'FROM ',
    noNight: 'No night saved',
    noNightHint: 'Open this near your phone',
    phoneNoNight: 'Your phone has no night yet',
    less: ' less than your usual',
    more: ' more than your usual',
    same: 'About your usual',
    noUsual: 'No usual to compare yet',
    rest: 'RESTING HR',
    hrv: 'HRV',
    usual: 'usual ',
    noUsualShort: 'no usual yet',
    mood: 'Mood',
    iron: 'Strength',
    ironOpen: 'Back to strength',
    toSend: ' to send to phone',
    memoryOnly: 'Not saved: open near phone',
    ask: 'HOW ARE YOU?',
    moods: ['Awful', 'Low', 'Okay', 'Good', 'Great'],
    noted: 'Noted at ',
    onPhone: 'On your phone',
    onBand: 'Kept here until your phone is near',
    change: 'Change',
    back: 'Back',
    pick: 'EXERCISE',
    free: 'Free set',
    restFor: 'Rest ',
    set: 'SET ',
    reps: 'reps',
    body: 'body',
    step: 'kg · step ',
    close: 'Close set',
    other: 'Other exercise',
    finish: 'Finish',
    resting: 'REST',
    next: 'Next: set ',
    plus: '+15 s',
    skip: 'Start now',
    undo: 'Undo set',
    summary: 'DONE',
    setsOne: ' set',
    sets: ' sets',
    volume: ' kg lifted',
    done: 'Close',
    months: ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
  },
  pt: {
    morning: 'ESTA NOITE',
    yesterday: 'ONTEM',
    old: 'DE ',
    noNight: 'Nenhuma noite guardada',
    noNightHint: 'Abra perto do celular',
    phoneNoNight: 'O celular ainda não tem a noite',
    less: ' a menos que o seu normal',
    more: ' a mais que o seu normal',
    same: 'Perto do seu normal',
    noUsual: 'Ainda sem normal para comparar',
    rest: 'REPOUSO',
    hrv: 'VFC',
    usual: 'normal ',
    noUsualShort: 'sem normal',
    mood: 'Humor',
    iron: 'Musculação',
    ironOpen: 'Voltar ao treino',
    toSend: ' para o celular',
    memoryOnly: 'Não guardou: abra perto do celular',
    ask: 'COMO VOCÊ ESTÁ?',
    moods: ['Péssimo', 'Mal', 'Normal', 'Bem', 'Ótimo'],
    noted: 'Anotado às ',
    onPhone: 'Já está no celular',
    onBand: 'Guardado até o celular chegar perto',
    change: 'Trocar',
    back: 'Voltar',
    pick: 'EXERCÍCIO',
    free: 'Série livre',
    restFor: 'Descanso ',
    set: 'SÉRIE ',
    reps: 'repetições',
    body: 'corpo',
    step: 'kg · passo ',
    close: 'Fechar série',
    other: 'Outro exercício',
    finish: 'Encerrar',
    resting: 'DESCANSO',
    next: 'Depois: série ',
    plus: '+15 s',
    skip: 'Começar já',
    undo: 'Desfazer série',
    summary: 'FEITO',
    setsOne: ' série',
    sets: ' séries',
    volume: ' kg no total',
    done: 'Fechar',
    months: ['jan', 'fev', 'mar', 'abr', 'mai', 'jun', 'jul', 'ago', 'set', 'out', 'nov', 'dez']
  }
}

export function textsFor(lang) {
  return lang === 'pt' ? TEXTS.pt : TEXTS.en
}

const two = (n) => (n < 10 ? '0' + n : String(n))
const isNum = (v) => typeof v === 'number' && isFinite(v)

/** 432 -> "7h12"; under an hour, "42 min". */
export function duration(min) {
  if (min < 60) return min + ' min'
  return Math.floor(min / 60) + 'h' + two(min % 60)
}

/** 95 -> "1:35". */
export function countdown(seconds) {
  const s = Math.max(0, seconds)
  return Math.floor(s / 60) + ':' + two(s % 60)
}

/**
 * The local date and time of [ms]. [offsetMin] is the phone's UTC offset; null before the phone
 * has ever told it, and then the band's own zone is used.
 */
export function local(ms, offsetMin) {
  const d = new Date(offsetMin === null ? ms : ms + offsetMin * 60000)
  const utc = offsetMin !== null
  const y = utc ? d.getUTCFullYear() : d.getFullYear()
  const mo = (utc ? d.getUTCMonth() : d.getMonth()) + 1
  const day = utc ? d.getUTCDate() : d.getDate()
  return {
    date: y + '-' + two(mo) + '-' + two(day),
    h: utc ? d.getUTCHours() : d.getHours(),
    m: utc ? d.getUTCMinutes() : d.getMinutes()
  }
}

export function clock(ms, offsetMin, h24) {
  const t = local(ms, offsetMin)
  const h = h24 ? two(t.h) : String(t.h % 12 === 0 ? 12 : t.h % 12)
  return h + ':' + two(t.m)
}

/** Whole days from the date [from] to the date [to], both "2026-12-22". */
export function daysBetween(from, to) {
  const at = (s) => {
    const p = s.split('-')
    return Date.UTC(+p[0], +p[1] - 1, +p[2])
  }
  return Math.round((at(to) - at(from)) / 86400000)
}

/** What to call the saved night: only the one that ended today is "last night". */
export function nightLabel(date, today, t) {
  const age = daysBetween(date, today)
  if (age <= 0) return { text: t.morning, fresh: true }
  if (age === 1) return { text: t.yesterday, fresh: false }
  const p = date.split('-')
  return { text: t.old + (+p[2]) + ' ' + t.months[+p[1] - 1].toUpperCase(), fresh: false }
}

/** A night as the phone sent it, or null when it can't be shown. */
export function cleanNight(m) {
  if (!m || typeof m.d !== 'string' || !/^\d{4}-\d\d-\d\d$/.test(m.d) || !isNum(m.m) || m.m <= 0) return null
  const n = { d: m.d, m: Math.round(m.m) }
  ;['u', 'hr', 'hu', 'v', 'vu'].forEach((k) => { if (isNum(m[k]) && m[k] > 0) n[k] = Math.round(m[k]) })
  ;['a', 'b', 's'].forEach((k) => { if (typeof m[k] === 'string') n[k] = m[k].substr(0, 64) })
  return n
}

/** "22 min less than your usual". Within 15 minutes counts as the usual. */
export function against(night, t) {
  if (!night.u) return t.noUsual
  const diff = night.m - night.u
  if (Math.abs(diff) < 15) return t.same
  return duration(Math.abs(diff)) + (diff < 0 ? t.less : t.more)
}

const STAGES = {
  a: { row: 0, c: '#ffb74d' },
  r: { row: 1, c: '#b48cff' },
  l: { row: 2, c: '#6fa8ff' },
  s: { row: 2, c: '#8c8c8c' },
  d: { row: 3, c: '#4d5bff' }
}

/**
 * The night as blocks: one letter per column (a awake, r REM, l light, d deep, s asleep without a
 * stage, - no reading), equal neighbours joined. A gap stays empty.
 */
export function nightBlocks(s, width, rowHeight) {
  const text = s || ''
  const out = []
  const col = text.length ? width / text.length : 0
  let i = 0
  while (i < text.length) {
    let e = i + 1
    while (e < text.length && text[e] === text[i]) e++
    const stage = STAGES[text[i]]
    if (stage) {
      const l = Math.round(i * col)
      out.push({ l, t: stage.row * rowHeight, w: Math.round(e * col) - l, h: rowHeight - 2, c: stage.c })
    }
    i = e
  }
  return out
}

// ---- strength ----

export const RESTS = [60, 90, 120, 180, 45]
export const STEPS = [2.5, 5, 10, 1]

export function nextOf(list, value) {
  return list[(list.indexOf(value) + 1) % list.length]
}

export function kgText(kg, lang) {
  const s = String(Math.round(kg * 100) / 100)
  return lang === 'pt' ? s.replace('.', ',') : s
}

/** One step up or down; under the first step there's no load, which is null (body weight), not 0. */
export function stepKg(kg, step, up) {
  const next = Math.round(((kg || 0) + (up ? step : -step)) * 100) / 100
  if (next <= 0) return null
  return Math.min(1000, next)
}

export function stepReps(reps, up) {
  return Math.max(1, Math.min(200, reps + (up ? 1 : -1)))
}

/** The exercises the phone knows, with the last set of each: [{n, r, w}]. */
export function cleanExercises(x) {
  if (!Array.isArray(x)) return []
  return x.filter((e) => e && typeof e.n === 'string' && e.n).slice(0, 12).map((e) => ({
    n: e.n,
    r: isNum(e.r) && e.r >= 1 ? Math.min(200, Math.round(e.r)) : 10,
    w: isNum(e.w) && e.w > 0 ? e.w : null
  }))
}

export function setsOf(session, name) {
  return session.sets.filter((s) => s.x === name).length
}

/** How many sets, exercises and kilograms; kg is null when no set had a load. */
export function totals(session) {
  let kg = null
  session.sets.forEach((s) => { if (s.w !== null) kg = (kg || 0) + s.w * s.r })
  return { sets: session.sets.length, kg: kg === null ? null : Math.round(kg) }
}

// A workout left without a new set for this long is over.
const SESSION_MS = 2 * 3600 * 1000

/** A saved workout, when it's recent enough to carry on with; else null. */
export function resumable(session, now) {
  if (!session || !Array.isArray(session.sets) || !session.sets.length || !isNum(session.st)) return null
  const last = session.sets[session.sets.length - 1].at * 1000
  return now - last < SESSION_MS && last - now < 60000 ? session : null
}

/** Whole seconds of rest left at [now], 0 once it's over. */
export function restLeft(until, now) {
  return until > now ? Math.ceil((until - now) / 1000) : 0
}

// ---- what waits for the phone ----

// Every note is kept until the phone says it has it. The phone ignores one it already took, by id.

let counter = 0

export function newId(now) {
  counter = (counter + 1) % 1296
  // The counter always takes three letters, "100" to "1zz": with one or two, "1" and "ab" were the same id as "1a" and "b".
  return now.toString(36) + (1296 + counter).toString(36) + Math.floor(Math.random() * 46656).toString(36)
}

export const BATCH = 8

/** [box] without the notes the phone confirmed. */
export function confirmed(box, ids) {
  const have = {}
  if (Array.isArray(ids)) ids.forEach((i) => { have[i] = true })
  return box.filter((e) => !have[e.i])
}
