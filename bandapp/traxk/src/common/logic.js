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
    jot: 'Note',
    what: 'WHAT WAS IT?',
    intakes: ['Coffee', 'Drink', 'Meal', 'Medicine'],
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
    upNext: 'UP NEXT',
    made: 'DONE',
    others: 'OTHERS',
    moreRows: 'More exercises',
    free: 'Free set',
    restFor: 'Rest ',
    phoneRest: 'Rest set on phone',
    // What a set is called over its repetitions, and inside a sentence.
    setWords: { title: { set: 'SET', warm: 'WARM-UP', of: ' OF ' }, inside: { set: 'set', warm: 'warm-up', of: '\u00a0of\u00a0' } },
    reps: 'reps',
    counted: 'counted on the wrist',
    wristSaid: 'wrist counted ',
    outOf: 'of ',
    touch: 'Tap to change',
    body: 'body',
    step: 'kg · step ',
    close: 'Close set',
    other: 'Other exercise',
    finish: 'Finish',
    resting: 'REST',
    lastSet: 'Done: ',
    lastWarm: 'Warm-up: ',
    next: 'Next: ',
    turnDone: 'Routine complete',
    plus: '+15 s',
    skip: 'Start now',
    undo: 'Undo set',
    summary: 'DONE',
    setsOne: ' set',
    sets: ' sets',
    onlyWarm: 'Warm-up only',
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
    jot: 'Anotar',
    what: 'O QUE FOI?',
    intakes: ['Café', 'Bebida', 'Refeição', 'Remédio'],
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
    upNext: 'A SEGUIR',
    made: 'FEITOS',
    others: 'OUTROS',
    moreRows: 'Mais exercícios',
    free: 'Série livre',
    restFor: 'Descanso ',
    phoneRest: 'Descanso do celular',
    setWords: { title: { set: 'SÉRIE', warm: 'AQUECIMENTO', of: ' DE ' }, inside: { set: 'série', warm: 'aquecimento', of: '\u00a0de\u00a0' } },
    reps: 'repetições',
    counted: 'contadas no pulso',
    wristSaid: 'o pulso contou ',
    outOf: 'de ',
    touch: 'Toque para ajustar',
    body: 'corpo',
    step: 'kg · passo ',
    close: 'Fechar série',
    other: 'Outro exercício',
    finish: 'Encerrar',
    resting: 'DESCANSO',
    lastSet: 'Feita: ',
    lastWarm: 'Aquecimento: ',
    next: 'Depois: ',
    turnDone: 'Rotina completa',
    plus: '+15 s',
    skip: 'Começar já',
    undo: 'Desfazer série',
    summary: 'FEITO',
    setsOne: ' série',
    sets: ' séries',
    onlyWarm: 'Só aquecimento',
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

const MAX_REPS = 200 // The most that a set may have: the phone throws away one with more.

export function stepReps(reps, up) {
  return Math.max(1, Math.min(MAX_REPS, reps + (up ? 1 : -1)))
}

// The plan is what the phone told of the next sessions, for the band to go through them alone: {v, p, pu, q, x}.
// v tells one plan from another. x has the exercises, each {n, s, u, p, pu}: its name, the sets of the last time
// it was done, the warm-ups that it began with, and its rests in seconds where they aren't p and pu, those of the
// plan (pu is after a warm-up). q has the sessions in their turn, the next one first, each as pairs of an
// exercise's place in x and its sets in a row. A set is [reps, kg], or [reps] with the body's own weight.
// The rules are those of the phone (ExerciseNames, StrengthLog.next and RestTimes.after): both are tested with
// app/src/test/resources/traxk-strength.json.

const EXERCISES = 30
const SETS = 20
const WARM_UPS = 5
const TURNS = 7

const isSet = (s) => Array.isArray(s) && isNum(s[0]) && s[0] >= 1
const isRest = (v) => isNum(v) && v > 0

/** A plan as the phone sent it, or as it was kept here. Null when something is missing: the old one is better. */
export function cleanPlan(m) {
  if (!m || !isRest(m.p)) return null
  const q = m.q || []
  const x = m.x || []
  if (!Array.isArray(q) || !Array.isArray(x)) return null
  const whole = (e) => e && typeof e.n === 'string' && e.n && [e.s || [], e.u || []].every((l) => Array.isArray(l) && l.every(isSet))
  if (!x.every(whole)) return null
  if (!q.every((turn) => Array.isArray(turn) && turn.every((run) => Array.isArray(run) && x[run[0]] && run[1] >= 1))) return null
  const plan = { v: m.v, p: m.p, q, x: x.map((e) => {
    const c = { n: e.n, s: e.s || [], u: e.u || [] }
    if (isRest(e.p)) c.p = e.p
    if (isRest(e.pu)) c.pu = e.pu
    if (isSet(e.l)) c.l = e.l
    return c
  }) }
  if (isRest(m.pu)) plan.pu = m.pu
  return plan
}

/** The pieces that a plan came in, in their order, as one. The first has the rests. */
export function planOfPieces(pieces) {
  const all = (k) => pieces.reduce((list, m) => list.concat(m[k] || []), [])
  return { v: pieces[0].v, p: pieces[0].p, pu: pieces[0].pu, q: all('q'), x: all('x') }
}

/** What a phone that doesn't know of plans tells, the last set of each exercise, as a plan: l is that set, for how many there were isn't known. */
export function planOfList(list) {
  const x = (Array.isArray(list) ? list : []).filter((e) => e && typeof e.n === 'string' && e.n).slice(0, EXERCISES)
  return { v: '', p: 90, q: [], x: x.map((e) => {
    const c = { n: e.n, s: [], u: [] }
    if (isNum(e.r) && e.r >= 1) c.l = isNum(e.w) && e.w > 0 ? [e.r, e.w] : [e.r]
    return c
  }) }
}

const keyOf = (name) => name.trim().toLowerCase()
/** Whether two names are of one exercise. */
export const isSame = (a, b) => keyOf(a) === keyOf(b)
const once = (list) => list.filter((e, i) => list.indexOf(e) === i)
const common = (a, b) => once(a).filter((e) => b.indexOf(e) >= 0).length

/** The place in [plan] of the exercise [name], -1 when it isn't there. */
function placeOf(plan, name) {
  const key = keyOf(name)
  for (let i = 0; i < plan.x.length; i++) if (keyOf(plan.x[i].n) === key) return i
  return -1
}

/** The place of the exercise of each set of one turn. */
function setsOfTurn(turn) {
  const all = []
  turn.forEach((run) => { for (let i = 0; i < run[1]; i++) all.push(run[0]) })
  return all
}

/**
 * The turn that a session with the exercises [done] goes on like: that with the most of them, among those with the
 * last one. Where that leaves many, or nothing is done yet, it is the one whose turn it is, or else the latest one.
 */
function turnOf(plan, done) {
  const turns = plan.q.map(setsOfTurn)
  const most = turns.reduce((n, turn) => Math.max(n, common(turn, done)), 0)
  if (!most) return turns[0] || []
  const alike = turns.filter((turn) => common(turn, done) === most)
  const latest = alike.filter((turn) => turn.indexOf(done[done.length - 1]) >= 0)
  const some = latest.length ? latest : alike
  return some.indexOf(turns[0]) >= 0 ? turns[0] : some[some.length - 1]
}

/** The places of the exercises still to come after [sets], the next one first, of those done already, and of the last one done. */
function course(plan, sets) {
  const done = sets.map((s) => placeOf(plan, s.x))
  const turn = turnOf(plan, done)
  const times = {}
  sets.forEach((s, i) => { if (!s.u) times[done[i]] = (times[done[i]] || 0) + 1 })
  const seen = {}
  const made = []
  const left = []
  turn.forEach((e, i) => {
    seen[e] = (seen[e] || 0) + 1
    if (seen[e] <= (times[e] || 0)) made.push(i)
    else left.push(i)
  })
  const inTurn = done.filter((e) => turn.indexOf(e) >= 0)
  const last = inTurn[inTurn.length - 1]
  let from = turn.indexOf(last)
  made.forEach((i) => { if (turn[i] === last) from = i })
  const ahead = left.filter((i) => i >= from).concat(left.filter((i) => i < from)).map((i) => turn[i])
  // After a warm-up comes the exercise that it was for.
  const latest = done.length ? done[done.length - 1] : -1
  const warmed = latest >= 0 && sets[sets.length - 1].u ? [latest] : []
  return { left: once(warmed.concat(ahead)), made: once(made.map((i) => turn[i])), done, latest }
}

/** The names of the exercises to offer after [sets], each once: those still to come, those done, and the others of [plan]. */
export function exerciseGroups(plan, sets) {
  const c = course(plan, sets)
  const done = once(c.made.concat(c.done)).filter((e) => e >= 0 && c.left.indexOf(e) < 0)
  const others = plan.x.map((e, i) => i).filter((e) => c.left.indexOf(e) < 0 && done.indexOf(e) < 0)
  const names = (places) => places.map((i) => plan.x[i].n)
  const unknown = sets.map((s) => s.x).filter((name, i, all) => c.done[i] < 0 && !all.slice(0, i).some((e) => isSame(e, name)))
  return { left: names(c.left), done: names(done).concat(unknown), others: names(others) }
}

/** How many of [sets] are of the exercise [name]: those that count, or with [warm] its warm-ups. */
export function countOf(sets, name, warm) {
  const key = keyOf(name)
  return sets.filter((s) => keyOf(s.x) === key && !!s.u === !!warm).length
}

/** How many sets of the exercise [name] counted the last time, or with [warm] how many warm-ups it began with. 0 when that isn't known. */
export function lastCount(plan, name, warm) {
  const e = plan.x[placeOf(plan, name)]
  return e ? (warm ? e.u : e.s).length : 0
}

/**
 * What to call the next set of the exercise [name] after [sets]: its number, and out of how many for as long as the last
 * time tells it. A warm-up that is the only one goes without a number.
 */
export function setName(plan, sets, name, warm, words) {
  const n = countOf(sets, name, warm) + 1
  const of = lastCount(plan, name, warm)
  if (warm && n === 1 && of < 2) return words.warm
  return (warm ? words.warm : words.set) + ' ' + n + (n <= of ? words.of + of : '')
}

/**
 * The exercise of the set that comes after [sets]. One that isn't of the turn goes on for as many sets as the last time,
 * or until another is chosen when that isn't known. Null when nothing is left.
 */
export function nextExercise(plan, sets) {
  const c = course(plan, sets)
  if (sets.length && c.left.indexOf(c.latest) < 0 && c.made.indexOf(c.latest) < 0) {
    const name = sets[sets.length - 1].x
    const before = lastCount(plan, name)
    if (!before || countOf(sets, name) < before) return c.latest < 0 ? name : plan.x[c.latest].n
  }
  return c.left.length ? plan.x[c.left[0]].n : null
}

/**
 * The next set of the exercise [name] after [sets], {r, w, u}: the same one of the last time for as long as the loads are
 * those of then, or else one more like the last. It is a warm-up while the last time began with more of them, unless
 * [warm] says what it is. For one that was never done r is a guess, and it has guess.
 */
export function nextSet(plan, sets, name, warm) {
  const e = plan.x[placeOf(plan, name)] || { s: [], u: [] }
  const key = keyOf(name)
  const done = sets.filter((s) => keyOf(s.x) === key)
  const u = warm === undefined ? done.every((s) => s.u) && done.length < e.u.length : warm
  const here = done.filter((s) => !!s.u === u)
  const then = u ? e.u : e.s
  const load = (set) => (set.length > 1 ? set[1] : null)
  const same = then[here.length]
  if (same && here.every((s, i) => s.w === load(then[i]))) return { r: same[0], w: load(same), u }
  const last = here[here.length - 1] || done[done.length - 1]
  if (last) return { r: last.r, w: last.w, u }
  return e.l ? { r: e.l[0], w: load(e.l), u } : { r: 10, w: null, u, guess: true }
}

/** The seconds to rest after a set of the exercise [name], as chosen on the phone. */
export function restAfter(plan, name, warm) {
  const e = plan.x[placeOf(plan, name)] || {}
  return warm ? e.pu || plan.pu || plan.p : e.p || plan.p
}

/** Whether two sessions are one and the same: more than half of the exercises of either are in both. */
const alike = (a, b) => 2 * common(a, b) > Math.max(once(a).length, once(b).length)

/**
 * [plan] once the session with these [sets] is over: they become those of the last time, and the turns move on. The phone
 * works the same out from its log, but it may be far away until the session after the next.
 */
export function turnedPlan(plan, sets) {
  const x = plan.x.slice()
  const places = sets.map((s) => {
    let i = placeOf({ x }, s.x)
    if (i < 0) i = x.push({ n: s.x, s: [], u: [] }) - 1
    return i
  })
  const told = (s) => (s.w === null ? [s.r] : [s.r, s.w])
  once(places).forEach((i) => {
    const all = sets.filter((s, n) => places[n] === i)
    const work = all.filter((s) => !s.u)
    // One only warmed up for keeps the sets of the time before.
    if (!work.length && x[i].s.length) return
    let warm = 0
    while (warm < all.length && all[warm].u) warm++
    const e = { n: x[i].n, s: work.slice(0, SETS).map(told), u: all.slice(0, Math.min(warm, WARM_UPS)).map(told) }
    if (x[i].p) e.p = x[i].p
    if (x[i].pu) e.pu = x[i].pu
    x[i] = e
  })
  const here = []
  places.forEach((e, n) => {
    if (sets[n].u) return
    const run = here[here.length - 1]
    if (run && run[0] === e) run[1]++
    else here.push([e, 1])
  })
  return within({ v: plan.v, p: plan.p, pu: plan.pu, q: here.length ? turned(plan.q, here) : plan.q, x })
}

/** The turns [q] after the session [here]: what came after it the last time is the next one, and then what came after that. */
function turned(q, here) {
  let at = -1
  q.forEach((turn, i) => { if (alike(setsOfTurn(turn), setsOfTurn(here))) at = i })
  const others = q.filter((turn, i) => i !== at)
  if (at < 0) return others.concat([here])
  if (at === q.length - 1) return [here].concat(others)
  const due = q[at + 1]
  // The latest of the others was followed by this one.
  const next = at + 1 === q.length - 1 ? here : q[at + 2]
  return [due, next].concat(others.concat([here]).filter((turn) => turn !== due && turn !== next))
}

/** [plan] without what is too much for the band: the turns done the longest ago, and then the exercises of none. */
function within(plan) {
  const q = plan.q.slice(-TURNS)
  let x = plan.x.map((e, i) => i)
  const used = q.reduce((all, turn) => all.concat(turn.map((run) => run[0])), [])
  x = x.filter((i) => used.indexOf(i) >= 0).concat(x.filter((i) => used.indexOf(i) < 0).reverse()).slice(0, EXERCISES).sort((a, b) => a - b)
  const kept = q.map((turn) => turn.filter((run) => x.indexOf(run[0]) >= 0).map((run) => [x.indexOf(run[0]), run[1]])).filter((turn) => turn.length)
  const small = { v: plan.v, p: plan.p, q: kept, x: x.map((i) => plan.x[i]) }
  if (plan.pu) small.pu = plan.pu
  return small
}

/** How many sets and kilograms, without the warm-ups; kg is null when no set had a load. */
export function totals(session) {
  const sets = session.sets.filter((s) => !s.u)
  let kg = null
  sets.forEach((s) => { if (s.w !== null) kg = (kg || 0) + s.w * s.r })
  return { sets: sets.length, kg: kg === null ? null : Math.round(kg) }
}

// A workout left without a new set for this long is over.
export const SESSION_MS = 2 * 3600 * 1000

const isWorkout = (s) => !!s && Array.isArray(s.sets) && s.sets.length > 0 && isNum(s.st)

/** When the last set of [session] was, in milliseconds. */
export const lastOf = (session) => session.sets[session.sets.length - 1].at * 1000

/** A saved workout, when it's recent enough to carry on with; else null. */
export function resumable(session, now) {
  if (!isWorkout(session)) return null
  const last = lastOf(session)
  return now - last < SESSION_MS && last - now < 60000 ? session : null
}

/** Whether there was a workout in [session], and it is over for having been left. */
export function isOver(session, now) {
  return isWorkout(session) && now - lastOf(session) >= SESSION_MS
}

/** Whole seconds of rest left at [now], 0 once it's over. */
export function restLeft(until, now) {
  return until > now ? Math.ceil((until - now) / 1000) : 0
}

// ---- what the wrist counted ----

// reps.js counts the repetitions of a set. That is only a proposal: nothing is noted that wasn't confirmed by a tap. When it
// is worth proposing was chosen on real workouts, set by set in their order: docs/contagem-de-repeticoes.md.

/** Mistakes in a row after which the count of an exercise is no longer proposed. */
export const WRONG = 2
const MISSES = 40 // Exercises whose mistakes are kept.

/** Whether [n] can have been counted in the set that was to have [goal]: far from it, something else moved. */
export const isLikely = (n, goal) => n >= 0.4 * goal && n <= 2.5 * goal

/**
 * The repetitions to propose for a set that was to have [goal]: those of [count], {n, sure} or null, unless the wrist got the
 * exercise wrong [misses] times in a row. One more or one less than the goal is as often a mistake of the count, unless it is sure.
 */
export function proposal(goal, count, misses) {
  if (!count || misses >= WRONG || !isLikely(count.n, goal)) return goal
  return Math.abs(count.n - goal) > 1 || count.sure ? Math.min(MAX_REPS, count.n) : goal
}

/** How many times in a row the wrist got the exercise [name] wrong. [misses] has a pair for each exercise with any, [name, times]. */
export function missesOf(misses, name) {
  const pair = misses.filter((m) => m[0] === keyOf(name))[0]
  return pair ? pair[1] : 0
}

/** [misses] after a set of the exercise [name] that had [r] repetitions, when the wrist counted [n]. */
export function withCount(misses, name, n, r) {
  const others = misses.filter((m) => m[0] !== keyOf(name))
  if (Math.abs(r - n) <= 1) return others
  // One arm at a time, or two movements to a repetition: it will be the same in the next set.
  const twice = Math.abs(r - 2 * n) <= 2 || Math.abs(2 * r - n) <= 2
  return others.concat([[keyOf(name), twice ? WRONG : Math.min(missesOf(misses, name) + 1, WRONG)]]).slice(-MISSES)
}

/** The mistakes kept in the storage, without what isn't one. */
export function cleanMisses(kept) {
  return Array.isArray(kept) ? kept.filter((m) => Array.isArray(m) && typeof m[0] === 'string' && isNum(m[1])) : []
}

// ---- what waits for the phone ----

// Every note is kept until the phone says it has it. The phone ignores one it already took, by id.

let counter = 0

export function newId(now) {
  counter = (counter + 1) % 1296
  // The counter always takes three letters, "100" to "1zz": with one or two, "1" and "ab" were the same id as "1a" and "b".
  return now.toString(36) + (1296 + counter).toString(36) + Math.floor(Math.random() * 46656).toString(36)
}

const BATCH = 8
const BATCH_BYTES = 520 // Messages of some 600 were seen to arrive, and nobody has seen a longer one.

function bytesOf(text) {
  let bytes = 0
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i)
    bytes += c < 128 ? 1 : c < 2048 ? 2 : 3
  }
  return bytes
}

/** The oldest notes of [box], as many as go in one message; one alone always does. */
export function batchOf(box) {
  let n = 0
  let bytes = 0
  while (n < box.length && n < BATCH) {
    bytes += bytesOf(JSON.stringify(box[n])) + 1
    if (n && bytes > BATCH_BYTES) break
    n++
  }
  return box.slice(0, n)
}

/** [box] without the notes the phone confirmed. */
export function confirmed(box, ids) {
  const have = {}
  if (Array.isArray(ids)) ids.forEach((i) => { have[i] = true })
  return box.filter((e) => !have[e.i])
}
