// What an accelerometer on a wrist reads, made up: sets, rests, walks. The same numbers every time.

/** Numbers between 0 and 1, the same ones for the same [seed]. */
export function numbers(seed) {
  let a = seed * 2654435761
  return () => {
    a = (a + 0x6d2b79f5) | 0
    let t = Math.imul(a ^ (a >>> 15), 1 | a)
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296
  }
}

const RADIANS = Math.PI / 180
const smooth = (u) => (1 - Math.cos(Math.PI * Math.min(Math.max(u, 0), 1))) / 2

/**
 * A wrist with nothing done yet: still(), reps(), about() and walk() add what it does next, off() a time with no reading, and
 * each tells when it began and ended. A reading comes every [every] ms, up to [jitter] ms late, and one g is [unit]. The band is
 * worn turned by [worn] degrees, and its readings are [noise] g off.
 */
export function wrist({ every = 20, jitter = 0, unit = 1, worn = 0, noise = 0.015, seed = 1, start = 1_790_000_000_000 } = {}) {
  const random = numbers(seed)
  const parts = []
  let end = start
  // Each thing the arm does gives, by its time in seconds, how far the forearm turned, how far it leans and how high it is, in metres.
  const add = (seconds, pose) => {
    const from = end
    end += Math.round(seconds * 1000)
    parts.push({ from, to: end, pose })
    return { from, to: end }
  }
  const still = (seconds) => add(seconds, () => [0, 0, 0])

  /**
   * [n] repetitions of [seconds] each, the forearm turning by [turn] degrees and rising [high] metres, [up] of the time on the way
   * there. The last is [slower] times as long as the first. After each the arm waits [hold] seconds, and all the time it leans by
   * [lean] degrees.
   */
  function reps(n, seconds, { turn = 70, high = 0.3, up = 0.4, slower = 1, uneven = 0.05, hold = 0, lean = 0 } = {}) {
    const ends = []
    let t = 0
    for (let i = 0; i < n; i++) {
      t += seconds * (1 + (slower - 1) * (i / Math.max(n - 1, 1))) * (1 + uneven * (2 * random() - 1)) + hold
      ends.push(t)
    }
    let i = 0
    return add(t, (s) => {
      while (i > 0 && s < ends[i - 1]) i--
      while (i < n - 1 && s >= ends[i]) i++
      const from = i ? ends[i - 1] : 0
      const u = Math.min((s - from) / (ends[i] - from - hold), 1)
      const at = u < up ? smooth(u / up) : 1 - smooth((u - up) / (1 - up))
      return [turn * RADIANS * at, lean * RADIANS, high * at]
    })
  }

  /** The arm goes from one place to another, with nothing that repeats. */
  function about(seconds) {
    const places = [[0, [0, 0, 0]]]
    while (places.at(-1)[0] < seconds) {
      const t = places.at(-1)[0] + 0.6 + 2.4 * random()
      places.push([t, t < seconds - 1 ? [100 * RADIANS * (2 * random() - 1), 80 * RADIANS * (2 * random() - 1), 0.5 * random()] : [0, 0, 0]])
    }
    return add(seconds, (s) => {
      const i = Math.max(1, places.findIndex(([t]) => t > s))
      const [a, from] = places[i - 1]
      const [b, to] = places[i]
      const u = smooth((s - a) / (b - a) * 1.5)
      return from.map((v, k) => v + (to[k] - v) * u)
    })
  }

  /** Arms that swing as in a walk: a swing each [stride] seconds or so, a knock each step. */
  function walk(seconds, stride = 1.05) {
    return add(seconds, (s) => {
      const phase = 2 * Math.PI * (s - 0.06 * Math.cos(s * 0.7)) / stride
      const on = Math.min(1, s, seconds - s)
      return [on * 25 * RADIANS * Math.sin(phase), on * 12 * RADIANS, on * 0.02 * Math.sin(2 * phase)]
    })
  }

  /** The band tells nothing for [seconds]. */
  function off(seconds) {
    const from = end
    end += Math.round(seconds * 1000)
    return { from, to: end }
  }

  /** Everything read so far, in order: {x, y, z, at}. */
  function readings() {
    const next = numbers(seed + 1000)
    const around = () => Math.sqrt(-2 * Math.log(1 - next())) * Math.cos(2 * Math.PI * next())
    const all = []
    const c = Math.cos(worn * RADIANS)
    const s = Math.sin(worn * RADIANS)
    const H = 0.02
    for (const { from, to, pose } of parts) {
      // The height at the reading before and the one before it: their difference is the push that an accelerometer feels.
      for (let at = from; at < to; at += every) {
        const t = (at - from) / 1000
        const [, , h0] = pose(Math.max(0, t - H))
        const [turn, lean, h1] = pose(t)
        const [, , h2] = pose(Math.min((to - from) / 1000, t + H))
        const push = 1 + (h0 - 2 * h1 + h2) / (H * H) / 9.81
        const g = [Math.sin(turn), Math.sin(lean) * Math.cos(turn), Math.cos(lean) * Math.cos(turn)].map((v) => v * push + noise * around())
        all.push({ x: (c * g[0] - s * g[1]) * unit, y: (s * g[0] + c * g[1]) * unit, z: g[2] * unit, at: at + Math.floor(jitter * next()) })
      }
    }
    return all
  }

  return { still, reps, about, walk, off, readings, now: () => end }
}
