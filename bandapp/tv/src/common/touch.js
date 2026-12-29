// Tells a tap on a key from a finger that stays on it.
//
// Only `click` was ever seen to work on a Band 10, so a key does all it must with that alone. The other
// events (touchstart, touchmove, touchend, touchcancel) are in Xiaomi's documentation and in firmware
// 3.2.7. With them a key goes on while it's held, but only on a band that was seen to tell when a
// finger leaves: without that, the volume would go on rising by itself.

const HOLD_AFTER_MS = 450
const HOLD_EVERY_MS = 500 // the phone lets go by itself after 1.2 s without a word (TvRemote.kt)
const CLICK_WITHIN_MS = 250
const MOVED_PX = 24

/** Where the finger is, or null when the band doesn't say. */
function place(e) {
  const all = e && (e.touches && e.touches.length ? e.touches : e.changedTouches)
  const t = all && all[0]
  return t && typeof t.clientX === 'number' && typeof t.clientY === 'number' ? { x: t.clientX, y: t.clientY } : null
}

const isFar = (a, b) => !!a && !!b && (Math.abs(a.x - b.x) > MOVED_PX || Math.abs(a.y - b.y) > MOVED_PX)

/**
 * on.tap(k): the key k was touched. on.hold(k): a finger is on it, said again every HOLD_EVERY_MS;
 * on.free(): it left. on.most(k): how long a finger is believed to stay on k, in ms, 0 for a key that
 * has nothing to go on with. on.learned(): for the first time, this band told that a finger left.
 */
export function createTouch(on) {
  let learned = false
  let finger = null // {k, from, at, timer, since, clicked}: since when it holds the key
  let used = null // a hold, or a touch that came without its click, already was this key's
  let owed = null // {k, timer}: a touch that ended, and whose click may still come
  let clicks = false // this band tells of clicks

  function leave() {
    const was = finger
    finger = null
    if (was && was.timer) clearTimeout(was.timer)
    if (was && was.since) on.free()
    return was
  }

  function stay() {
    const now = Date.now()
    if (!finger.since) {
      finger.since = now
      used = finger.k
    } else if (now - finger.since >= on.most(finger.k)) {
      leave()
      return
    }
    on.hold(finger.k)
    if (finger) finger.timer = setTimeout(stay, HOLD_EVERY_MS)
  }

  function forget() {
    const was = owed
    owed = null
    if (was) clearTimeout(was.timer)
    return was
  }

  /** No click came for a touch that was one. */
  function settle() {
    used = forget().k
    on.tap(used)
  }

  return {
    /** This band was seen before to tell when a finger leaves. */
    learn() {
      learned = true
    },

    down(k, e) {
      leave()
      if (owed) settle()
      used = null
      finger = { k, from: place(e), at: Date.now(), timer: null, since: 0, clicked: false }
      if (learned && on.most(k) > 0) finger.timer = setTimeout(stay, HOLD_AFTER_MS)
    },

    move(e) {
      if (finger && isFar(finger.from, place(e))) leave()
    },

    up(e) {
      if (!learned) {
        learned = true
        on.learned()
      }
      const was = leave()
      if (!was || was.since || was.clicked || isFar(was.from, place(e))) return
      // Its click comes, unless it was a long touch, which a band may keep to itself.
      if (clicks && Date.now() - was.at < HOLD_AFTER_MS) return
      owed = { k: was.k, timer: setTimeout(settle, CLICK_WITHIN_MS) }
    },

    /** The touch became something else, like the gesture that goes back. */
    gone() {
      leave()
    },

    click(k) {
      clicks = true
      if (finger) finger.clicked = true
      if (owed && owed.k === k) forget()
      if (used === k) {
        used = null
        return
      }
      on.tap(k)
    },

    /** Nobody is to be told of this touch any more, but for a key that is held, which is let go. */
    stop() {
      leave()
      forget()
    }
  }
}
