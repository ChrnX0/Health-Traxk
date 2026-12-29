// How many repetitions the wrist did, from its accelerometer: readings go in, the number so far comes out. Nothing here touches
// the screen or the system modules, so it can be tested with plain Node (test/reps.test.mjs).
//
// Nobody tells the band which exercise it is, so the movement is found first and followed after:
//
// 1. The readings become ten a second, each the mean of a tenth of a second.
// 2. look(): is the arm doing now what it did one round ago? Asked for every length of a round from 0.7 to 6.4 s, along a path,
//    because rounds get longer and shorter. A path that goes on well for long enough begins a run.
// 3. A run is a ring of the places the wrist goes through, taken from the two rounds most alike. Each tenth, advance() goes
//    round it by the cheapest way: stay, go on to the next place, or skip one. A turn of the ring is a repetition.
// 4. learn(): the places again, from the readings that fell on each. Now and then the run is gone over from its beginning with
//    what was learned.
// 5. It is a set once the movement stands out well from what changes between one round and the next (isSet()). It ends when the
//    wrist stops going round.
//
// Going again over a whole run is long work for a wrist. It is cut in small steps, done in work(), and the readings that come
// meanwhile wait in line: the count is the same whatever the speed.
//
// Why each number below is what it is, and how often the count is right: docs/contagem-de-repeticoes.md.

const TENTH = 100 // ms
const KEEP = 1500 // Tenths kept to go over a set again. A longer set is counted all the same, without that.
const LOST = 10 // Tenths without a reading after which nobody knows what the arm did meanwhile.
const LATE = 150 // Tenths waiting in line after which the band is too slow for this.

// The search for something that repeats.
const SHORTEST = 7
const LONGEST = 64
const LAGS = LONGEST - SHORTEST + 1
const SUMS = 2 * LONGEST + 2
const CHANGE = 0.04 // The price of a round one tenth longer or shorter than the one before.
const PRICE = [] // How alike two rounds have to be to be worth something, by their length.
for (let l = 0; l < LAGS; l++) PRICE.push(0.55 + 0.02 * Math.log2((l + SHORTEST) / SHORTEST))
const BEGIN = 8 // What a path has to be worth to begin a run…
const ENOUGH = 10 // … and for the run to be a set.

// Going round the ring.
const STAY = 0.15
const SKIP = 0.5
const ENTER = 2
const WORTH = 3 // What a tenth close to the movement is worth, and
const WORST = 12 // the most that one far from it costs.
const SOFT = 0.12 // How far from the movement a reading may be, beside what the movement itself spans.
const RELEARN = 4 // Turns after which the movement is learned again.
const PART = 0.35 // The part of a turn that shows that the wrist still goes round.
const ALMOST = 0.33 // A turn this short of its end is one more: the last repetition rarely comes back to where the first began.

const zeros = (n) => {
  const a = []
  for (let i = 0; i < n; i++) a.push(0)
  return a
}

/** The value in the middle of [d], which it leaves in another order. */
function middle(d) {
  const k = d.length >> 1
  let lo = 0
  let hi = d.length - 1
  while (lo < hi) {
    const p = d[(lo + hi) >> 1]
    let i = lo
    let j = hi
    while (i <= j) {
      while (d[i] < p) i++
      while (d[j] > p) j--
      if (i <= j) {
        const x = d[i]
        d[i++] = d[j]
        d[j--] = x
      }
    }
    if (k <= j) hi = j
    else if (k >= i) lo = i
    else break
  }
  if (d.length % 2) return d[k]
  // Of an even number of values there are two in the middle. The other is the largest of those before.
  let other = d[0]
  for (let i = 1; i < k; i++) if (d[i] > other) other = d[i]
  return (d[k] + other) / 2
}

/**
 * A count for one set. [now] is the clock that says how long work() has been at it.
 *
 * add(x, y, z, at): a reading, in any unit, at the time [at] in ms. work(until): does what waits until [now] says [until], and
 * tells whether something is left. tick(at): the time, for when no reading comes. stop(): none will come for now, and what goes on
 * is over. count(goal): what it counted, or null. failed(): '' or why it counts no further, 'gap' (the readings stopped in the
 * middle of a count) or 'slow'; what was counted before that stays.
 */
export function repCounter({ now = Date.now } = {}) {
  let why = ''
  // The tenth being filled: its number since 1970, the sums of its readings and how many they are.
  let open = -1
  let latest = 0
  let back = 0 // How far the clock was put back since the first reading, in ms.
  let sx = 0
  let sy = 0
  let sz = 0
  let readings = 0
  let line = [] // Tenths that wait: [x, y, z], or [the first tenth after a time without readings].

  // The last KEEP tenths, each in the place of its number. n went in since [zero].
  let zero = 0
  let n = 0
  const X = []
  const Y = []
  const Z = []

  // For look(): running sums of the tenths and of their squares, the product of the last round by the one before for each
  // length, and the paths: what each is worth, when it began, and its two rounds most alike.
  const CX = zeros(SUMS)
  const CY = zeros(SUMS)
  const CZ = zeros(SUMS)
  const CQ = zeros(SUMS)
  const products = zeros(LAGS)
  let paths = [zeros(LAGS), zeros(LAGS), zeros(LAGS), zeros(LAGS), zeros(LAGS)]
  let spare = [zeros(LAGS), zeros(LAGS), zeros(LAGS), zeros(LAGS), zeros(LAGS)]
  let best = null

  let run = null // The movement that the wrist goes round now.
  let low = 0 // No run begins before this tenth: what came before it is counted.
  let job = null
  const counts = [] // The runs that ended and were sets.

  function forget() {
    n = low = 0
    best = null
    for (let i = 0; i < SUMS; i++) CX[i] = CY[i] = CZ[i] = CQ[i] = 0
    for (let l = 0; l < LAGS; l++) products[l] = paths[0][l] = 0
  }

  function fail(reason) {
    // What was going on is lost, and what it went on from with it: that was one and the same set.
    let last = run && run.set ? going() : null
    while (last && counts.length && goesOn(counts[counts.length - 1], last)) last = counts.pop()
    why = reason
    run = job = null
    line = []
    X.length = Y.length = Z.length = 0
  }

  /** The tenth being filled is over, and the next reading is in [slot]. */
  function close(slot) {
    if (readings) {
      const mean = [sx / readings, sy / readings, sz / readings]
      line.push(mean)
      if (slot - open > LOST) line.push([slot])
      else for (let i = open + 1; i < slot; i++) line.push(mean)
      if (line.length > LATE) fail('slow')
    } else line.push([slot])
    sx = sy = sz = readings = 0
    open = slot
  }

  function add(x, y, z, at) {
    if (why) return
    // The phone sets the band's clock whenever it connects, and that may be in the middle of a set.
    if (at + back < latest) back = latest - at
    latest = at + back
    const slot = Math.floor(latest / TENTH)
    if (slot !== open) close(slot)
    sx += x
    sy += y
    sz += z
    readings++
  }

  function tick(at) {
    const slot = Math.floor((at + back) / TENTH)
    if (why || !readings || slot - open <= LOST) return
    close(slot)
    work(now() + 5)
  }

  function work(until) {
    while (!why && (job || line.length)) {
      if (job) step()
      else take(line.shift())
      if (now() >= until) break
    }
    return !why && (job !== null || line.length > 0)
  }

  function stop() {
    work(Infinity)
    if (run) end(run)
    open = -1
    sx = sy = sz = readings = 0
  }

  function take(tenth) {
    if (tenth.length === 1) {
      if (run) return fail('gap')
      forget()
      zero = tenth[0]
      return
    }
    const [x, y, z] = tenth
    const i = n % KEEP
    X[i] = x
    Y[i] = y
    Z[i] = z
    const a = n % SUMS
    const b = (n + 1) % SUMS
    CX[b] = CX[a] + x
    CY[b] = CY[a] + y
    CZ[b] = CZ[a] + z
    CQ[b] = CQ[a] + x * x + y * y + z * z
    look(n, i, b)
    if (run) advance(run)
    n++
    decide(n - 1)
  }

  /** What each path is worth after the tenth [t], which is in place [i] of the readings and [c] of the sums. */
  function look(t, i, c) {
    const x = X
    const y = Y
    const z = Z
    const cx = CX
    const cy = CY
    const cz = CZ
    const cq = CQ
    const [value, began, alike, when, size] = paths
    const [value2, began2, alike2, when2, size2] = spare
    const xi = x[i]
    const yi = y[i]
    const zi = z[i]
    const ex = cx[c]
    const ey = cy[c]
    const ez = cz[c]
    const eq = cq[c]
    let top = 0
    let at = -1
    for (let l = 0; l < LAGS; l++) {
      const L = l + SHORTEST
      let like = 0
      if (t >= L) {
        let a = i - L
        if (a < 0) a += KEEP
        let p = products[l] + xi * x[a] + yi * y[a] + zi * z[a]
        if (t >= 2 * L) {
          let b = a - L
          if (b < 0) b += KEEP
          p -= x[a] * x[b] + y[a] * y[b] + z[a] * z[b]
        }
        products[l] = p
        if (t >= 2 * L - 1) {
          let f = c - L
          if (f < 0) f += SUMS
          let g = f - L
          if (g < 0) g += SUMS
          const fx = cx[f]
          const fy = cy[f]
          const fz = cz[f]
          const fq = cq[f]
          const ax = ex - fx
          const ay = ey - fy
          const az = ez - fz
          const bx = fx - cx[g]
          const by = fy - cy[g]
          const bz = fz - cz[g]
          // The last member keeps an arm that rests, all noise, from looking like a movement: a thousandth of one g.
          like = (p - (ax * bx + ay * by + az * bz) / L) / Math.max(eq - fq - (ax * ax + ay * ay + az * az) / L, fq - cq[g] - (bx * bx + by * by + bz * bz) / L, (eq - cq[g]) * 5e-7)
        }
      }
      let v = value[l]
      let s = l
      if (l > 0 && value[l - 1] - CHANGE > v) {
        v = value[l - 1] - CHANGE
        s = l - 1
      }
      if (l < LAGS - 1 && value[l + 1] - CHANGE > v) {
        v = value[l + 1] - CHANGE
        s = l + 1
      }
      const fresh = v <= 0
      v = (fresh ? 0 : v) + like - PRICE[l]
      if (v <= 0) {
        value2[l] = 0
        continue
      }
      value2[l] = v
      if (fresh || like > alike[s]) {
        alike2[l] = like
        when2[l] = t
        size2[l] = L
      } else {
        alike2[l] = alike[s]
        when2[l] = when[s]
        size2[l] = size[s]
      }
      began2[l] = fresh ? t : began[s]
      if (v > top) {
        top = v
        at = l
      }
    }
    const old = paths
    paths = spare
    spare = old
    if (at >= 0 && (!best || top > best.v || (!run && began2[at] > best.t))) best = { v: top, t, began: began2[at], when: when2[at], size: size2[at] }
  }

  /** A run from the two rounds most alike of [b], or null when they are no longer kept. */
  function begin(b) {
    const P = b.size
    const oldest = Math.max(0, n - KEEP)
    if (b.began < oldest || b.when - 2 * P + 1 < oldest) return null
    const K = Math.min(Math.max(Math.round(P / 1.2), 6), 24)
    const r = {
      P, K, v: b.v, from: Math.max(oldest, low, b.began - 3 * P), set: false, shown: 0, sure: false, since: 0, first: 0, fitted: 0, far: -1, went: 0,
      X: zeros(K), Y: zeros(K), Z: zeros(K), N: 0, V: 0, square: 0, unit: 1,
    }
    for (let k = 0; k < K; k++) {
      const u = Math.min(Math.max((k + 0.5) / K * P - 0.5, 0), P - 1)
      const a = Math.floor(u)
      const f = u - a
      for (const [ring, all] of [[r.X, X], [r.Y, Y], [r.Z, Z]]) {
        const v1 = at(all, b.when - P + 1 + a) * (1 - f) + (f ? at(all, b.when - P + 2 + a) * f : 0)
        const v0 = at(all, b.when - 2 * P + 1 + a) * (1 - f) + (f ? at(all, b.when - 2 * P + 2 + a) * f : 0)
        ring[k] = (v1 + v0) / 2
        r.N += (v1 - v0) * (v1 - v0) / K / 2
      }
    }
    return r
  }

  const at = (all, t) => all[t % KEEP]

  /** Puts [r] back before its first tenth. */
  function rewind(r) {
    const { K } = r
    let mx = 0
    let my = 0
    let mz = 0
    let q = 0
    for (let k = 0; k < K; k++) {
      mx += r.X[k] / K
      my += r.Y[k] / K
      mz += r.Z[k] / K
      q += (r.X[k] * r.X[k] + r.Y[k] * r.Y[k] + r.Z[k] * r.Z[k]) / K
    }
    r.mean = [mx, my, mz]
    r.square = q
    r.V = q - mx * mx - my * my - mz * mz
    r.unit = SOFT * r.V + r.N
    // How much the second half of a turn differs from the first, as a part of V. In a walk there is a step in each.
    r.halves = 0
    for (let k = 0; k < K; k++) {
      const j = (k + (K >> 1)) % K
      const dx = r.X[k] - r.X[j]
      const dy = r.Y[k] - r.Y[j]
      const dz = r.Z[k] - r.Z[j]
      r.halves += (dx * dx + dy * dy + dz * dz) / K / 4
    }
    r.next = r.from
    // What the cheapest way to each place costs, and how many places it went through. The two before the first are the last two.
    r.costs = zeros(K + 2)
    r.costs2 = zeros(K + 2)
    r.gone = zeros(K + 2)
    r.gone2 = zeros(K + 2)
    for (let k = 0; k < K + 2; k++) r.costs[k] = 1e9
    r.back = []
    // The cheapest end so far: its cost, tenth, place and how many places it went through.
    r.cost = 0
    r.t = -1
    r.k = 0
    r.a = 0
  }

  /** One more tenth of [r]. */
  function advance(r) {
    const i = r.next % KEEP
    const x = X[i]
    const y = Y[i]
    const z = Z[i]
    const rx = r.X
    const ry = r.Y
    const rz = r.Z
    const K = r.K
    const unit = r.unit
    const c1 = r.costs
    const c2 = r.costs2
    const g1 = r.gone
    const g2 = r.gone2
    let low = r.cost
    let place = -1
    // How each place was reached, two bits each: 0 stay, 1 and 2 places on, 3 the way begins here.
    let back = 0
    let bits = 1
    for (let k = 0; k < K; k++) {
      let v = c1[k + 2] + STAY
      let w = 0
      if (c1[k + 1] < v) {
        v = c1[k + 1]
        w = 1
      }
      if (c1[k] + SKIP < v) {
        v = c1[k] + SKIP
        w = 2
      }
      if (ENTER < v) {
        v = ENTER
        w = 3
      }
      const dx = x - rx[k]
      const dy = y - ry[k]
      const dz = z - rz[k]
      const d = (dx * dx + dy * dy + dz * dz) / unit
      v += (d < WORST ? d : WORST) - WORTH
      c2[k + 2] = v
      g2[k + 2] = w === 3 ? 0 : g1[k + 2 - w] + w
      back += w * bits
      bits *= 4
      if (v < low) {
        low = v
        place = k
      }
    }
    c2[0] = c2[K]
    c2[1] = c2[K + 1]
    g2[0] = g2[K]
    g2[1] = g2[K + 1]
    r.costs = c2
    r.costs2 = c1
    r.gone = g2
    r.gone2 = g1
    if (r.back.length < KEEP) r.back.push(back)
    if (place >= 0) {
      r.cost = low
      r.t = r.next
      r.k = place
      r.a = g2[place + 2]
    }
    r.next++
  }

  const turns = (r) => r.a / r.K

  /** Goes back along the way that [r] took, telling [each] the tenth, the place and how it was reached. */
  function retrace(r, each) {
    let k = r.k
    for (let t = r.t; ; t--) {
      let v = r.back[t - r.from]
      let j = k
      if (j >= 12) {
        v = Math.floor(v / 16777216)
        j -= 12
      }
      const w = ((v % 16777216) >> (2 * j)) & 3
      each(t, k, w)
      if (w === 3 || t === r.from) return t
      k = (k - w + r.K) % r.K
    }
  }

  /** Whether all the way of [r] is still kept, with the readings under it. */
  const kept = (r) => r.t >= 0 && r.t - r.from < r.back.length && r.from >= n - KEEP

  /** The movement of [r] again, from the readings that fell on each place. */
  function learn(r) {
    if (!kept(r)) return false
    const { K } = r
    const sum = [zeros(K), zeros(K), zeros(K)]
    const many = zeros(K)
    const far = []
    r.since = retrace(r, (t, k, w) => {
      if (w) r.first = t
      const i = t % KEEP
      const dx = X[i] - r.X[k]
      const dy = Y[i] - r.Y[k]
      const dz = Z[i] - r.Z[k]
      far.push(dx * dx + dy * dy + dz * dz)
      sum[0][k] += X[i]
      sum[1][k] += Y[i]
      sum[2][k] += Z[i]
      many[k]++
    })
    r.N = middle(far)
    for (let k = 0; k < K; k++) {
      if (!many[k]) continue
      r.X[k] = sum[0][k] / many[k]
      r.Y[k] = sum[1][k] / many[k]
      r.Z[k] = sum[2][k] / many[k]
    }
    return true
  }

  /** Goes over [r] up to the last tenth, [passes] times, learning the movement again between them. */
  function goOver(r, passes) {
    rewind(r)
    job = { r, left: passes, to: n - 1 }
  }

  function step() {
    const { r, to } = job
    for (let i = 0; i < 6 && r.next <= to; i++) advance(r)
    if (r.next <= to) return
    if (--job.left && learn(r)) return rewind(r)
    job = null
    r.fitted = turns(r)
    if (run) show(r)
    else run = r
  }

  /** Whether the movement of [r] is that of a set: what looks more like a walk has to stand out more. */
  function isSet(r) {
    const clean = (r.P < 14 ? 9 : r.P < 19 ? 7 : 5.5) * (r.halves < 0.45 * r.V ? 1.5 : 1)
    return r.v >= ENOUGH && turns(r) >= 2 && r.V >= clean * r.N && r.V >= 0.01 * r.square
  }

  function decide(t) {
    if (!run) {
      if (best && best.v >= BEGIN && best.t === t) {
        const r = begin(best)
        if (r) goOver(r, 2)
      }
      return
    }
    const r = run
    if (r.far < 0 || r.a >= r.far + PART * r.K || r.a < r.far - r.K / 2) {
      r.far = r.a
      r.went = r.t
    }
    if (t - r.went >= Math.max(25, 1.2 * r.P)) return end(r)
    if (best && best.began <= r.t) r.v = Math.max(r.v, best.v)
    if (turns(r) - r.fitted >= RELEARN && learn(r)) goOver(r, 1)
    else show(r)
  }

  /** The number of the run that goes on: once it is a set, and never one less than was on show. */
  function show(r) {
    if (!r.set && !isSet(r)) return
    r.set = true
    const c = Math.floor(turns(r) + ALMOST)
    if (c > r.shown || c < r.shown - 1) r.shown = c
    // With little of a turn too much or missing, the count closed round.
    const left = turns(r) - r.shown
    r.sure = left > -0.15 && left < 0.3
  }

  /** The wrist stopped going round [r]. */
  function end(r) {
    run = null
    best = null
    for (let l = 0; l < LAGS; l++) paths[0][l] = 0
    if (!r.set) return
    low = r.t + 1
    // The set is the turns that were counted: neither the arm that takes its place before nor the one that puts the weight down.
    const places = Math.min(r.shown * r.K, r.a)
    let gone = 0
    let from = -1
    let to = r.went
    if (kept(r)) {
      r.since = retrace(r, (t, k, w) => {
        if (gone <= r.a - places) to = t
        if (from < 0 && gone >= places) from = t
        if (w < 3) gone += w
      })
    }
    counts.push(told(r, from < 0 ? r.first : from + 1, to, false))
  }

  /** What there is to say of [r], in tenths since 1970. */
  const told = (r, from, to, going) => ({ n: r.shown, sure: r.sure, going, from: zero + from, to: zero + to + 1, since: zero + r.since, until: zero + r.t + 1, P: r.P, V: r.V, square: r.square, mean: r.mean })

  const going = () => told(run, run.first, run.went, true)

  /** Whether [b] is the movement of [a] going on, after a change in how it is done or after a pause. */
  function goesOn(a, b) {
    if (Math.max(a.P / b.P, b.P / a.P) > 1.6) return false
    const pause = b.since - a.until
    if (pause <= 30) return true
    const d = a.mean.reduce((s, v, k) => s + (v - b.mean[k]) * (v - b.mean[k]), 0)
    return pause <= 300 && d <= 0.1 * a.square && Math.max(a.V / b.V, b.V / a.V) <= 2
  }

  function count(goal) {
    const all = run && run.set ? counts.concat(going()) : counts
    let got = null
    let tail = null
    for (const c of all) {
      if (got && goesOn(tail, c)) got = { ...c, n: got.n + c.n, from: got.from }
      // Of two movements that aren't the same the first stays, unless the other is much nearer to what was to be done, or goes
      // on now and the first can't have been the set.
      else if (!got || Math.abs(c.n - goal) + 3 <= Math.abs(got.n - goal) || (c.going && (got.n < goal / 2 || got.n > goal * 2))) got = c
      else continue
      tail = c
    }
    return got && { n: got.n, going: got.going, sure: got.sure, from: got.from * TENTH - back, to: got.to * TENTH - back }
  }

  return { add, tick, work, stop, count, failed: () => why }
}
