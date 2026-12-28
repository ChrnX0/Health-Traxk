package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.Answers
import club.touchtech.openmemeband.data.BandMonitors
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.Fields
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.Message
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandListKeys
import club.touchtech.openmemeband.features.BandSupport
import club.touchtech.openmemeband.features.LifeModeSwitch
import club.touchtech.openmemeband.features.SensorProfileSwitch
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.health.LifeModeStore
import club.touchtech.openmemeband.health.SensorProfileStore
import club.touchtech.openmemeband.health.bandKey
import club.touchtech.openmemeband.lastSeen
import club.touchtech.openmemeband.protocol.activity.LifeMode
import club.touchtech.openmemeband.protocol.activity.LifeModes
import club.touchtech.openmemeband.protocol.features.AlarmRepeat
import club.touchtech.openmemeband.protocol.features.Alarms
import club.touchtech.openmemeband.protocol.features.BandAlarm
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import club.touchtech.openmemeband.protocol.features.SensorProfiles
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.protocol.features.StressSettings
import club.touchtech.openmemeband.ui.band.AlarmsViewModel
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun line(hour: Int, minute: Int, repeat: Int, days: Int, on: Boolean) = "%02d:%02d %d/%d %s".format(hour, minute, repeat, days, if (on) "on" else "off")

/**
 * Alarms, life modes, sensor profiles and settings changed in no order, in the app and on the wrist, while the band comes and goes, is slow,
 * says no or nothing, and Android closes the app. Whatever happens, the band has what its owner means, or the app knows what is still to be
 * put back, and no page says otherwise. A failure tells everything that was done, in order; the same number does it all again.
 */
class RandomSettingsTest : RealUse() {
    private class Act(val name: String, val weight: Int, val can: () -> Boolean, val run: () -> Unit)

    private enum class Trouble { NONE, SLOW, REFUSES, SILENT, LEAVES, CLOSED }

    /** An alarm as its owner means it. While it is [held], a mode is to switch it on again. */
    private class Alarm(val hour: Int, val minute: Int, val repeat: Int, val days: Int, val on: Boolean, val held: Boolean = false) {
        fun told(on: Boolean = this.on) = line(hour, minute, repeat, days, on)

        fun but(on: Boolean = this.on, held: Boolean = this.held) = Alarm(hour, minute, repeat, days, on, held)

        override fun toString() = told() + if (held) " held" else ""
    }

    /** [field] is null for the limit of the heart's alert, which no profile touches. */
    private class Choice(val kind: SettingKind, val field: SensorField?, val to: Int, val edit: (ByteArray) -> ByteArray)

    private lateinit var random: Random
    private lateinit var times: Iterator<Int>
    private val done = mutableListOf<String>()
    private val said = CopyOnWriteArrayList<BandMessage>()
    private lateinit var alarmsPage: AlarmsViewModel

    /** Null is Hoje. */
    private var shown: Route? = null
    private var near = true
    private var own = listOf<Alarm>()

    /** Alarms a mode has off that were changed on the wrist or deleted since: they count until the band is put back. */
    private var gone = 0

    /** What the owner wants once every profile is off. */
    private val mine = mutableMapOf<SensorField, Int>()
    private var limit = false to 120
    private var askedBefore = -1

    private val linked get() = app.bandManager.link.value is LinkState.Connected
    private val asked get() = band.commands.count { it == "7/9" }
    private val ready get() = near && linked
    private val modes get() = app.features.lifeModes
    private val profiles get() = app.features.sensorProfiles
    private val settings get() = app.features.bandSettings
    private val notes get() = app.features.settingMemory.records.value
    private val quiet get() = ready && !profiles.writing.value && modes.status.value != LifeModeSwitch.Status.WORKING
    private val today get() = LocalDate.now().toEpochDay()
    private val mode get() = LifeModeStore.periods(app).let { LifeModes.active(it, today) ?: LifeModes.toPutBack(it, today) }
    private val over get() = mode?.let { it.to < today } == true
    private val kept get() = app.lastSeen.value.value.bandKey?.let { SensorProfileStore.read(app, it) }?.before
    private val book get() = app.features.alarms.book.value?.alarms
    private val monitors get() = mapOf(SettingKind.HEART_RATE to band.heartRate, SettingKind.SPO2 to band.spo2, SettingKind.STRESS to band.stress)

    private fun measures() = SensorProfiles.snapshot(monitors.mapValues { it.value.tell(true) })

    private fun onBand() = band.alarms.toList().map { (_, it) ->
        Message(it).let { a -> line(a.message(2)!!.int(1) ?: 0, a.message(2)!!.int(2) ?: 0, a.int(3) ?: 0, a.int(4) ?: 0, a.int(5) == 1) }
    }.sorted()

    private fun onBandLimit() = Message(band.heartRate.value).let { (it.int(3) == 1) to (it.int(4) ?: 0) }

    private fun LifeModes.Off.means(a: Alarm) = was.any { it.alarm.hour == a.hour && it.alarm.minute == a.minute }

    /** The app's last word on it. */
    private fun counted(a: Alarm) = mode?.alarms.orEmpty().any { !it.settled && it.means(a) }

    private fun there(a: Alarm) = book!!.single { it.hour == a.hour && it.minute == a.minute }

    private fun time() = times.next().let { it / 60 to it % 60 }

    private fun repeats() = listOf(0 to 0, 1 to 0, 5 to Alarms.WEEKDAYS, 5 to random.nextInt(1, 127)).random(random)

    private fun asAsked(id: Int?, a: Alarm) = BandAlarm(
        id, a.hour, a.minute,
        when {
            a.repeat == 0 -> AlarmRepeat.ONCE
            a.repeat == 1 -> AlarmRepeat.DAILY
            a.days == Alarms.WEEKDAYS -> AlarmRepeat.MON_TO_FRI
            else -> AlarmRepeat.CUSTOM
        },
        a.days, a.on, smart = false,
    )

    private fun leaves() {
        near = false
        askedBefore = asked
        band.carryAway(noticedAfterMs = random.nextLong(100, 3_000))
    }

    private fun opensAlarms() {
        alarmsPage = AlarmsViewModel(app).also { page -> page.viewModelScope.launch { page.messages.collect { said += it } } }
    }

    private fun closes(meanwhile: () -> Unit = {}) {
        askedBefore = asked
        alarmsPage.viewModelScope.cancel()
        closedByAndroid(away = random.nextLong(2, 15), meanwhile)
        open()
        shown = null
        opensAlarms()
    }

    private val Trouble.none get() = this == Trouble.NONE || this == Trouble.SLOW

    /** [send] goes out with nothing going wrong, or one thing, and comes to its end. */
    private fun amid(send: () -> Unit, ended: () -> Boolean): Trouble {
        val trouble = if (!near) Trouble.NONE else (List(8) { Trouble.NONE } + Trouble.entries.drop(1)).random(random)
        done += "  $trouble"
        when (trouble) {
            // The band's clock goes three times as slow as the page's: together, two answers take up to 6 s there, and the page waits for 8 s.
            Trouble.SLOW -> band.answerMs = random.nextLong(300, 1_000)
            Trouble.REFUSES -> band.writes = Answers.NO
            Trouble.SILENT -> band.writes = Answers.SILENCE
            else -> Unit
        }
        send()
        if (trouble == Trouble.LEAVES || trouble == Trouble.CLOSED) settle(random.nextLong(60, 3_000))
        if (trouble == Trouble.LEAVES) leaves()
        if (trouble == Trouble.CLOSED) closes() else assertTrue("it never ended", await { ended() })
        band.answerMs = 40
        band.writes = Answers.YES
        return trouble
    }

    /** The app asks the band for [after], and says one of [oks] if it has it by then: nothing at all for a switch. */
    private fun ask(after: List<Alarm>, vararg oks: Int, goneThen: Int = gone, send: () -> Unit) {
        val before = own
        val goneBefore = gone
        val first = said.size
        val last = notes.lastChange(BandListKeys.ALARMS)?.id
        val trouble = amid(send) { said.size > first || oks.isEmpty() && notes.lastChange(BandListKeys.ALARMS)?.id != last }
        settle(if (oks.isEmpty()) 4_000 else 300) // a switch speaks up to 3 s after the band's list
        val now = onBand()
        val took = now == after.map { it.told() }.sorted()
        if (!took) assertEquals("the band has neither", before.map { it.told() }.sorted(), now)
        val message = said.getOrNull(first)
        val fine = if (oks.isEmpty()) message == null else message != null && message.text in oks
        done += "  ${if (took) "taken" else "not taken"}, said ${message?.let { app.resources.getResourceEntryName(it.text) }}"
        when {
            trouble.none -> assertTrue("taken $took, said done $fine", took && fine)
            trouble == Trouble.REFUSES || trouble == Trouble.SILENT -> assertTrue("taken $took, said done $fine", !took && !fine)
            trouble == Trouble.LEAVES -> assertTrue("said done, and it wasn't", took || !fine)
        }
        if (took) {
            own = after
            gone = goneThen
        }
        val press = message?.onAction ?: return
        if (trouble == Trouble.CLOSED || !ready || random.nextInt(3) != 0) return
        done += "  pressed ${app.resources.getResourceEntryName(message.action!!)}"
        if (message.action == R.string.band_undo) {
            ask(before, R.string.band_alarm_saved, R.string.band_alarm_restored, goneThen = goneBefore) { press() }
        } else {
            ask(after, *oks, goneThen = goneThen) { press() }
        }
    }

    /** Which alarms are on is the band's to say, and what is still to be put back the app's, as long as it forgets none that a mode has off. */
    private fun asTheBandHasThem() {
        val now = onBand()
        val listed = mode?.alarms.orEmpty()
        own = own.map { it.but(on = it.told(on = true) in now) }
        own.filter { it.held && !it.on }.forEach { a -> assertTrue("$a stays off: nobody is to switch it on again", listed.any { it.means(a) }) }
        own = own.map { a -> a.but(held = a.held && listed.any { it.means(a) }) }
        gone = listed.count { off -> !off.settled && own.none { off.means(it) } }
    }

    /** What [profile] leaves on a band that had [had], with [before] kept from an earlier one, and what is kept then. */
    private fun assertProfile(profile: SensorProfile, had: Map<SensorField, Int>, before: Map<SensorField, Int>) {
        // A Band 10 measures the oxygen all day or never: "during sleep" becomes all day.
        val want = had.mapValues { (f, v) -> (profile.targets[f] ?: before[f] ?: v).let { if (f == SensorField.SPO2_MODE && it == 1) 2 else it } }
        assertEquals(want, measures())
        assertEquals("what is kept", mine.filter { (f, v) -> want[f] != v }, kept.orEmpty())
    }

    private fun putsBack(start: () -> Deferred<LifeModeSwitch.Status>?) {
        lateinit var job: Deferred<LifeModeSwitch.Status>
        val missing = gone
        val period = mode!!
        val back = ready
        val trouble = amid({ job = start()!! }) { job.isCompleted }
        asTheBandHasThem()
        if (!back || !trouble.none) return
        val wanted = when {
            missing > 0 -> LifeModeSwitch.Status.ALARMS_CHANGED
            period.touched -> LifeModeSwitch.Status.CONFIRMED
            else -> LifeModeSwitch.Status.IDLE
        }
        assertEquals(wanted, runBlocking { job.await() })
        assertNull("still owed", mode)
        if (period.sensors) {
            assertNull(kept)
            assertEquals(mine.toMap(), measures())
        }
    }

    private fun choice(): Choice {
        val now = measures()
        return when (random.nextInt(4)) {
            0 -> (listOf(0, 1, 10, 30) - now.getValue(SensorField.HEART_RATE_INTERVAL)).random(random).let { to ->
                Choice(SettingKind.HEART_RATE, SensorField.HEART_RATE_INTERVAL, to) { HeartRateSettings.read(it).copy(enabled = true, intervalMinutes = to).applyTo(it) }
            }
            1 -> (1 - now.getValue(SensorField.STRESS)).let { to ->
                Choice(SettingKind.STRESS, SensorField.STRESS, to) { StressSettings.read(it).copy(allDay = to == 1).applyTo(it) }
            }
            2 -> (2 - now.getValue(SensorField.SPO2_MODE)).let { to ->
                Choice(SettingKind.SPO2, SensorField.SPO2_MODE, to) { SpO2Settings.read(it).copy(mode = to).applyTo(it) }
            }
            else -> (BandMonitors.HIGH_LIMITS - limit.second).random(random).let { to ->
                Choice(SettingKind.HEART_RATE, null, to) { HeartRateSettings.read(it).copy(highAlert = true, highThreshold = to).applyTo(it) }
            }
        }
    }

    /** Takes [old] off the wrist's list and puts [new] there, under its number or in the first free place. */
    private fun onTheWrist(old: Alarm?, new: Alarm?, sameNumber: Boolean = random.nextBoolean()) {
        val at = band.alarms.indexOfFirst { (_, a) -> old != null && Message(a).message(2)!!.let { (it.int(1) ?: 0) == old.hour && (it.int(2) ?: 0) == old.minute } }
        val id = if (at >= 0) band.alarms.removeAt(at).first else -1
        if (new != null) {
            val place = if (id >= 0 && sameNumber) id else (0 until 10).first { p -> band.alarms.none { it.first == p } }
            val alarm = Fields().message(2, SimulatedBand.time(new.hour, new.minute)).int(3, new.repeat).apply { if (new.days != 0) int(4, new.days) }.bool(5, new.on).int(7, 2)
            band.alarms += place to alarm.encode()
        }
        own = own - listOfNotNull(old).toSet() + listOfNotNull(new)
    }

    private val wrist by lazy {
        listOf(
            Act("an alarm switched on the wrist", 5, { own.isNotEmpty() }) {
                own.random(random).let {
                    done += "  $it"
                    onTheWrist(it, it.but(on = !it.on), sameNumber = true)
                }
            },
            Act("an alarm made on the wrist", 2, { own.size < 10 }) {
                val (h, m) = time()
                val (r, d) = repeats()
                onTheWrist(null, Alarm(h, m, r, d, on = true).also { done += "  $it" })
            },
            Act("an alarm changed on the wrist", 2, { own.isNotEmpty() }) {
                val old = own.random(random)
                val (h, m) = time()
                if (counted(old)) gone++
                onTheWrist(old, Alarm(h, m, old.repeat, old.days, random.nextBoolean()).also { done += "  $old to $it" })
            },
            Act("an alarm deleted on the wrist", 2, { own.isNotEmpty() }) {
                val old = own.random(random)
                done += "  $old"
                if (counted(old)) gone++
                onTheWrist(old, null)
            },
            Act("a setting on the wrist", 4, { true }) {
                val c = choice()
                done += "  ${c.field ?: "limit"} ${c.to}"
                monitors.getValue(c.kind).let { it.value = c.edit(it.value) }
                if (c.field == null) limit = true to c.to else if (c.field !in kept.orEmpty()) mine[c.field] = c.to
            },
        )
    }

    private val acts by lazy {
        wrist + listOf(
            Act("a new alarm in the app", 3, { quiet && own.size < 10 }) {
                val (h, m) = time()
                val (r, d) = repeats()
                val new = Alarm(h, m, r, d, on = true)
                done += "  $new"
                ask(own + new, R.string.band_alarm_saved) { alarmsPage.saveOwn(asAsked(null, new)) }
            },
            Act("an alarm changed in the app", 4, { quiet && own.isNotEmpty() }) {
                val old = own.random(random)
                val (h, m) = time()
                val (r, d) = if (random.nextBoolean()) repeats() else old.repeat to old.days
                val new = Alarm(h, m, r, d, old.on, old.held)
                done += "  $old to $new"
                val id = there(old).id
                ask(own - old + new, R.string.band_alarm_saved) { alarmsPage.saveOwn(asAsked(id, new)) }
            },
            Act("an alarm moved on Hoje", 2, { quiet && own.isNotEmpty() }) {
                val old = own.random(random)
                val (h, m) = time()
                val new = Alarm(h, m, old.repeat, old.days, old.on, old.held)
                done += "  $old to $new"
                val a = there(old)
                ask(own - old + new, R.string.day_alarm_moved) { alarmsPage.move(a, h, m) }
            },
            Act("an alarm deleted in the app", 2, { quiet && own.isNotEmpty() }) {
                val old = own.random(random)
                done += "  $old"
                val a = there(old)
                ask(own - old, R.string.band_alarm_deleted, goneThen = gone + if (counted(old)) 1 else 0) { alarmsPage.delete(a) }
            },
            Act("an alarm switched in the app", 4, { quiet && own.isNotEmpty() }) {
                val old = own.random(random)
                done += "  $old"
                val a = there(old)
                ask(own - old + old.but(on = !old.on)) { alarmsPage.setEnabled(a, !old.on) }
            },
            Act("a mode begins", 6, { quiet && mode == null }) {
                val which = LifeMode.entries.random(random)
                val off = own.any { it.on } && random.nextInt(4) > 0
                // The page offers it only with no profile on.
                val measure = kept == null && random.nextInt(4) > 0
                done += "  $which, alarms $off, measuring $measure"
                val had = measures()
                lateinit var job: Deferred<LifeModeSwitch.Status>
                val trouble = amid({ job = modes.start(which, LocalDate.now().plusDays(2), random.nextBoolean(), off, measure)!! }) { job.isCompleted }
                if (off) own = own.map { it.but(held = it.on) }
                asTheBandHasThem()
                if (trouble.none) {
                    assertTrue("one is still on: $own", !off || own.none { it.on })
                    assertEquals(if (off || measure) LifeModeSwitch.Status.CONFIRMED else LifeModeSwitch.Status.IDLE, runBlocking { job.await() })
                    if (measure) assertProfile(LifeModeSwitch.profile(which), had, emptyMap())
                }
            },
            Act("the mode ends", 4, { mode != null && !over && modes.status.value != LifeModeSwitch.Status.WORKING }) {
                val p = mode!!
                val back = ready
                putsBack { modes.end(p, putBack = back) }
            },
            Act("puts the band back", 6, { quiet && over }) {
                val p = mode!!
                putsBack { modes.putBack(p) }
            },
            Act("leaves the band as it is", 1, { over && modes.status.value != LifeModeSwitch.Status.WORKING }) {
                val job = modes.forget(mode!!)!!
                assertTrue("it never ended", await { job.isCompleted })
                own = own.map { it.but(held = false) }
                gone = 0
            },
            Act("a profile", 4, { quiet && settings.unknown.value.isEmpty() }) {
                val had = measures()
                val before = kept.orEmpty()
                val some = SensorProfile.entries.filter { SensorProfiles.changes(SensorProfiles.wanted(it, before), settings.values.value).isNotEmpty() }
                if (some.isEmpty()) return@Act
                val which = some.random(random)
                done += "  $which"
                lateinit var job: Deferred<SensorProfileSwitch.End>
                val trouble = amid({ job = profiles.apply(which)!! }) { job.isCompleted }
                if (trouble.none) {
                    assertEquals(SensorProfileSwitch.End.DONE, runBlocking { job.await() })
                    assertProfile(which, had, before)
                }
            },
            Act("back to one's own settings", 3, { quiet && kept != null }) {
                lateinit var job: Deferred<SensorProfileSwitch.End>
                val trouble = amid({ job = profiles.restore()!! }) { job.isCompleted }
                if (trouble.none) {
                    assertNull(kept)
                    assertEquals(mine.toMap(), measures())
                }
            },
            Act("a setting in the app", 5, { quiet && SensorProfiles.kinds.none { it in settings.unknown.value } }) {
                val c = choice()
                val had = measures()
                val before = limit
                val name = BandSupport.setting(c.kind)
                val last = notes.lastChange(name)?.id
                done += "  ${c.field ?: "limit"} ${c.to}"
                val trouble = amid({ assertTrue("it can't be changed", settings.change(c.kind, c.edit)) }) {
                    !linked || notes.lastChange(name).let { it?.id != last && it?.outcome != SettingOutcome.WAITING }
                }
                settle(300)
                if (c.field == null) {
                    val now = onBandLimit()
                    assertTrue("$now, neither $before nor ${c.to}", now == (true to c.to) || now == before && !trouble.none)
                    limit = now
                } else {
                    val now = measures().getValue(c.field)
                    assertTrue("$now, neither ${had[c.field]} nor ${c.to}", now == c.to || now == had[c.field] && !trouble.none)
                    if (c.field !in kept.orEmpty()) mine[c.field] = now
                }
            },
            Act("walks away", 3, { near }) { leaves() },
            Act("comes near", 9, { !near }) {
                near = true
                band.turnOn()
            },
            Act("Android closes the app", 2, { true }) {
                closes {
                    if (random.nextBoolean()) {
                        pick(wrist).let {
                            done += "  meanwhile: ${it.name}"
                            it.run()
                        }
                    }
                }
            },
            Act("time goes by", 2, { true }) { settle(random.nextLong(1_000, 12_000)) },
            Act("opens a page", 5, { true }) {
                val to = listOf(Route.Alarms, Route.LifeModes, PROFILES, null).random(random)
                done += "  $to"
                if (to == null) go(Tab.TODAY) else go(to)
                shown = to
            },
        )
    }

    private fun pick(among: List<Act>): Act {
        val can = among.filter { it.can() }
        var at = random.nextInt(can.sumOf { it.weight })
        return can.first { a -> (at < a.weight).also { at -= a.weight } }
    }

    /** Everything that isn't as it should be. */
    private fun problems(): List<String> = buildList {
        runServices()
        if (linked != near) add("the link is ${app.bandManager.link.value}")
        if (near && asked == askedBefore) add(NO_LOGIN)
        if (near && isNotEmpty()) return@buildList
        val now = runCatching { onBand() }.getOrNull()
        val meant = own.map { it.told() }.sorted()
        if (now != meant) add("the band has $now, not $meant")
        val back = kept.orEmpty()
        measures().forEach { (f, v) -> if ((back[f] ?: v) != mine[f]) add("$f is $v, to go back to ${back[f]}, and its owner means ${mine[f]}") }
        if (onBandLimit() != limit) add("the limit is ${onBandLimit()}, not $limit")
        if (!near) return@buildList
        val here = book?.map { line(it.hour, it.minute, it.rawRepeat, if (it.repeat == AlarmRepeat.MON_TO_FRI) Alarms.WEEKDAYS else it.days, it.enabled) }?.sorted()
        if (here != now) add("the app has the alarms $here, not $now")
        monitors.forEach { (kind, s) -> if (settings.values.value[kind]?.contentEquals(s.tell(true)) != true) add("the app has another $kind") }
        val m = mode
        val listed = m?.alarms.orEmpty()
        val off = own.count { it.held && !it.on } + gone
        if (listed.count { !it.settled } != off) add("the app counts ${listed.count { !it.settled }} to switch on again, not $off")
        own.filter { it.held && !it.on }.forEach { a -> if (listed.none { !it.settled && it.means(a) }) add("the app forgot $a") }
        if (m?.sensors == true && kept == null) add("a mode still has the measuring")
        val words = texts().joinToString("\n").replace('\u00a0', ' ')
        when (shown) {
            Route.Alarms -> {
                val page = nodes().filter { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
                    .associate { words(it) to (it.config[SemanticsProperties.ToggleableState] == ToggleableState.On) }.filterKeys { Regex("\\d\\d:\\d\\d").matches(it) }
                val want = own.associate { it.told().take(5) to it.on }
                if (page != want) add("the page of alarms says $page, not $want")
            }
            Route.LifeModes -> {
                val counts = Regex("(\\d+) despertador(?:es)? da pulseira (?:foi desligado|foram desligados)\\.").find(words)?.groupValues?.get(1)?.toInt() ?: 0
                if (counts != off) add("the page of modes says $counts are off, not $off")
                if (("A medição da pulseira foi mudada." in words) != (m?.sensors == true)) add("the page of modes is wrong about the measuring")
            }
            PROFILES -> if (("Seus ajustes" in words) != (kept != null)) add("the page of profiles is wrong about what is kept")
            else -> if (("continua mudada" in words) != (over && m?.owed == true)) add("Hoje is wrong about a mode that is over")
        }
    }

    private fun story() = "\nafter\n${done.joinToString("\n")}\nlog\n${app.bandManager.log.value.takeLast(25).joinToString("\n")}"

    private fun check() {
        var since = DelayClock.now()
        val wrong = linkedSetOf<List<String>>()
        val fine = await {
            problems().also {
                if (it.isNotEmpty()) wrong += it
                // How long the app waits before it calls for a band again is a matter of its own.
                if (NO_LOGIN in it) since = DelayClock.now()
            }.isEmpty()
        }
        val took = Duration.ofNanos(DelayClock.now() - since).toMillis()
        done += "  $took ms, $own, gone $gone"
        assertTrue("${problems()}, before that $wrong${story()}", fine)
        // What changes on the wrist the app learns within its minute.
        assertTrue("only after $took ms: $wrong${story()}", took < 70_000)
        // Once the mode is over, an alarm that is on again is the owner's own.
        if (ready && LifeModes.active(LifeModeStore.periods(app), today) == null) own = own.map { if (it.on) it.but(held = false) else it }
    }

    private fun live(seed: Int, acts: Int) {
        random = Random(seed)
        // Each alarm has a time of its own, and none rings while the test goes on.
        times = ((30..780 step 5) + (930..1410 step 5)).filter { it != 390 && it != 540 }.shuffled(random).iterator()
        atHour(14)
        band.heartRate.value = Fields().bool(1, false).int(2, 10).bool(3, false).int(4, 120)
            .message(5, Fields().bool(1, true)).message(8, Fields().bool(1, false).int(2, 40)).int(11, 1).encode()
        use()
        opensAlarms()
        own = listOf(Alarm(6, 30, 1, 0, on = true), Alarm(9, 0, 1, 0, on = false))
        mine += measures()
        check()
        repeat(acts) {
            val act = pick(this.acts)
            done += "${act.name}, near $near, mode ${mode?.let { "${it.mode} ${if (over) "over" else ""} sensors ${it.sensors}" }}, kept $kept"
            runCatching(act.run).onFailure { throw AssertionError("${it.message}${story()}", it) }
            check()
            settle(1_500)
            check()
        }
        done += "the end"
        if (!near) {
            near = true
            band.turnOn()
            check()
        }
        mode?.let { p ->
            val job = (if (over) modes.putBack(p) else modes.end(p, putBack = true))!!
            assertTrue("the mode never ended${story()}", await { job.isCompleted })
            own = own.map { it.but(on = it.on || it.held, held = false) }
            gone = 0
        }
        if (kept != null) {
            val job = profiles.restore()!!
            assertTrue("the profile never ended${story()}", await { job.isCompleted })
        }
        check()
        assertNull(kept)
        assertNull(mode)
        assertEquals(mine.toMap(), measures())
    }

    @Test
    fun `alarms, modes, profiles and settings in no order`() = live(seed = 9, acts = 25)

    @Test
    fun `alarms, modes, profiles and settings in another order`() = live(seed = 21, acts = 25)

    private companion object {
        const val NO_LOGIN = "the app hasn't logged in again"
        val PROFILES = Route.SettingsSub(SettingsPage.SENSOR_PROFILES)
    }
}
