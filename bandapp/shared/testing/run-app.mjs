// Runs a built band app page (dist/*.rpk's pages/index/index.js, unpacked in build/) in plain Node:
// the compiled template and script, a made-up band (storage, vibration, screen, link) and a clock
// the test moves by hand. It shows what the page does, not how the band's own firmware behaves:
// memory, fonts, swipes and what happens with the screen off still need the real band.
import { readFileSync } from 'node:fs'
import vm from 'node:vm'

/** The band's side of things that outlive one run of the app. Reading a key in `unreadable` fails, writing it works. */
export function newBand(now = Date.UTC(2026, 11, 22, 10, 30)) {
  return { now, store: {}, storageWorks: true, storageMs: 20, unreadable: [], buzzes: [], keepOn: false, sent: [], phone: null }
}

/**
 * Starts the page. [band].phone(msg, reply) plays the phone: it gets each message the app sends.
 * Returns the running app: tap(text), text(), advance(ms), receive(msg), back(), stop().
 */
export function runApp(file, band) {
  const source = readFileSync(file, 'utf8').trim().replace(/^export default /, '').replace(/;$/, '')
  const timers = new Map()
  let nextTimer = 1
  const later = (fn, ms, every) => {
    timers.set(nextTimer, { at: band.now + Math.max(0, ms || 0), fn, every })
    return nextTimer++
  }
  let conn = null
  const deliver = (msg) => conn && conn.onmessage && conn.onmessage({ data: JSON.stringify(msg) })
  const modules = {
    interconnect: {
      instance: () => {
        conn = {
          send: ({ data }) => {
            const msg = JSON.parse(JSON.stringify(data))
            band.sent.push(msg)
            if (band.phone) later(() => band.phone(msg, deliver), 50)
          },
        }
        return conn
      },
    },
    brightness: { setKeepScreenOn: (o) => { band.keepOn = o.keepScreenOn } },
    vibrator: { vibrate: (o) => { band.buzzes.push({ at: band.now, mode: o.mode }) } },
    storage: {
      get: ({ key, success, fail }) => later(() => (band.storageWorks && !band.unreadable.includes(key) ? success(key in band.store ? band.store[key] : '') : fail()), band.storageMs),
      set: ({ key, value, success, fail }) => later(() => {
        if (!band.storageWorks) return fail()
        band.store[key] = value
        success()
      }, 20),
      delete: ({ key, success }) => later(() => { delete band.store[key]; success() }, 20),
    },
  }

  const context = vm.createContext({ console })
  context.bandNow = () => band.now
  vm.runInContext(`{
    const Real = Date
    globalThis.Date = class extends Real {
      constructor(...a) { if (a.length) super(...a); else super(bandNow()) }
      static now() { return bandNow() }
    }
  }`, context)
  context.$translateStyle$ = (css) => Object.fromEntries(css.split(';').map((p) => p.split(':').map((s) => s.trim())).filter((p) => p.length === 2)
    .map(([k, v]) => [k.replace(/-(.)/g, (_, c) => c.toUpperCase()), v]))
  const aiot = {
    __ce__: (tag, { __opts__ }, children) => ({ tag, o: __opts__, children }),
    __ci__: ({ __opts__ }, body) => ({ shown: __opts__.shown, body }),
    __cf__: ({ __opts__ }, body) => ({ each: __opts__.exp, body }),
  }
  Object.assign(context, {
    aiot,
    setTimeout: (fn, ms) => later(fn, ms),
    setInterval: (fn, ms) => later(fn, ms, ms),
    clearTimeout: (id) => timers.delete(id),
    clearInterval: (id) => timers.delete(id),
    $app_require$: (name) => {
      const m = modules[name.replace('@app-module/system.', '')]
      if (!m) throw new Error(`the page asks for ${name}`)
      return m
    },
  })
  const page = {}
  const make = vm.runInContext(`(${source})`, context)
  make(context, context, context, page, null)
  if (page.entry) page.entry(page)
  const def = page.default
  const app = {}
  const data = { ...def.private, ...def.data }
  for (const [k, v] of Object.entries(def)) {
    if (typeof v !== 'function' || k === 'template') continue
    if (k in data) throw new Error(`"${k}" is both a value and a method`)
    app[k] = v
  }
  Object.assign(app, JSON.parse(JSON.stringify(data)))
  const styles = Object.fromEntries(def.style.map(([[[, name]], css]) => [name, css].flat()).map(([n, c]) => [n, c]))

  const value = (v) => (typeof v === 'function' ? v() : v)
  const build = (node) => {
    if (Array.isArray(node)) return node.flatMap(build)
    if (node.shown) return value(node.shown) ? build(node.body()) : []
    if (node.each) return value(node.each).flatMap((v, i) => build(node.body(i, v)))
    const css = {}
    for (const c of value(node.o.classList) || []) {
      for (const name of String(value(c)).split(' ')) {
        if (!(name in styles)) throw new Error(`no style for class "${name}"`)
        Object.assign(css, styles[name])
      }
    }
    Object.assign(css, value(node.o.style) || {})
    return [{ tag: node.tag, css, value: value(node.o.value), src: value(node.o.src), click: node.o.events && node.o.events.click, children: node.children.flatMap(build) }]
  }
  const tree = () => build(def.template(app))
  const flat = (nodes) => nodes.flatMap((n) => [n, ...flat(n.children)])
  const said = (n) => flat([n]).map((x) => x.value).filter((v) => v !== undefined && v !== '').join(' ')

  const advance = (ms) => {
    const end = band.now + ms
    for (;;) {
      const due = [...timers.entries()].filter(([, t]) => t.at <= end).sort((a, b) => a[1].at - b[1].at || a[0] - b[0])[0]
      if (!due) break
      const [id, t] = due
      band.now = Math.max(band.now, t.at)
      if (t.every) t.at = band.now + t.every
      else timers.delete(id)
      t.fn()
    }
    band.now = end
  }
  if (app.onInit) app.onInit()
  if (app.onShow) app.onShow()

  return {
    app,
    tree,
    advance,
    receive: deliver,
    /** The band's side of the phone link, to drop it and bring it back: link().onclose(), link().onopen(). */
    link: () => conn,
    /** The band had the app asleep for [ms]: time passes and no timer runs. */
    asleep: (ms) => { band.now += ms },
    text: () => tree().map(said).join(' ').replace(/\u00a0/g, ' '),
    /** Taps the smallest thing that says [label] and answers to a tap; [nth] when several do. */
    tap: (label, nth = 0) => {
      const hits = flat(tree()).filter((n) => n.click && said(n) === label)
      if (!hits[nth]) throw new Error(`nothing to tap says "${label}" in: ${tree().map(said).join(' ')}`)
      hits[nth].click({})
    },
    back: () => app.onBackPress(),
    stop: () => {
      if (app.onHide) app.onHide()
      if (app.onDestroy) app.onDestroy()
      timers.clear()
    },
  }
}
