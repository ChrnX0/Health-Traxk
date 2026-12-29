// The readings of the wrist's accelerometer, for as long as they are wanted (test/motion.test.mjs).
//
// The band has one place for who listens. Others saw in the Band 10's emulator (BandBox, github.com/lkjhg10576/MiBandBox) that a
// request made while it is taken does nothing and says nothing, and that giving it up takes a moment, in which a new request is
// lost. So a request is only believed once a reading comes: without any it is made again, which does no harm to one that works.

const SILENCE_MS = 2000
const TRIES = 3

/**
 * [sensor] is the page's require('@system.sensor'), or null. onReading(x, y, z, at) gets each reading, in the band's own unit.
 * start() asks for them and tells whether it could; stop() has had enough; tick(at), called now and then, sees that they come.
 * onEnd() is told when they won't: the band refuses them, or stayed silent through a few requests. rate() is how many readings a
 * second came since the last start().
 */
export function createMotion(sensor, { onReading, onEnd, now = Date.now }) {
  let wanted = false
  let refused = !sensor
  let pace = 'game' // Some fifty readings a second. 'ui' has about seventeen, and the count is wrong more often with those.
  let heard = 0 // When the last reading came, or was asked for.
  let tries = 0
  let many = 0 // For rate(): readings, and the time that they took.
  let time = 0

  function hear(d) {
    if (!wanted || !d || !isFinite(d.x + d.y + d.z)) return
    const at = now()
    // Neither the wait for the first one, nor a clock put back or far ahead (a short jump ahead looks like a stall).
    if (!tries && at >= heard && at - heard < SILENCE_MS) {
      many++
      time += at - heard
    }
    heard = at
    tries = 0
    onReading(d.x, d.y, d.z, at)
  }

  function ask() {
    const asked = pace
    const fail = () => {
      if (!wanted || asked !== pace) return
      if (pace === 'game') {
        pace = 'ui'
        ask()
      } else {
        refused = true
        end()
      }
    }
    tries++
    heard = now()
    try { sensor.subscribeAccelerometer({ interval: asked, callback: hear, fail }) } catch (e) { fail() }
  }

  function stop() {
    if (!wanted) return
    wanted = false
    try { sensor.unsubscribeAccelerometer() } catch (e) {}
  }

  function end() {
    stop()
    onEnd()
  }

  return {
    start() {
      if (!wanted && !refused) {
        wanted = true
        tries = many = time = 0
        ask()
      }
      return wanted
    },
    stop,
    tick(at) {
      if (!wanted || Math.abs(at - heard) <= SILENCE_MS) return
      if (tries < TRIES) ask()
      else end()
    },
    rate: () => (time ? Math.round(many * 1000 / time) : 0)
  }
}
