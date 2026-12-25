package club.touchtech.openmemeband.ui

import android.Manifest
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandTraining
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.KeptRecord
import club.touchtech.openmemeband.health.PhoneWorkout.News
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** A workout begun on the phone, from its first second to its place in the list, while the link comes and goes. */
class PhoneWorkoutInUseTest : RealUse() {
    private val phone get() = app.features.health.phone
    private val going get() = band.exercise?.takeIf { it.byPhone }

    /** What the wrist shows of [field]. */
    private fun wrist(field: Int) = going?.shown?.get(field)

    private fun begin(sport: Int = STRENGTH, bpm: Int = 112) {
        band.counters = Counters(4_000, 210, bpm, 5)
        phone.begin(sport)
        assertTrue("the band never began it: ${phone.state.value}", await { going != null })
        assertTrue("the app never heard of it", await { phone.state.value.live != null })
    }

    private fun synced() = assertTrue("no sync came", await { app.features.health.syncer.status.value.lastSyncMillis != null })

    private fun walkAway() {
        band.carryAway()
        await { app.bandManager.link.value !is LinkState.Connected }
    }

    private fun walkBack() {
        band.turnOn()
        connected()
    }

    /** The workout's notification; the connection's own isn't there at the same time. */
    private fun shown(name: String = "Treino de força"): String = shade().single { name in it }

    /** The time on the card, in seconds. */
    private fun seconds() = texts().first { Regex("\\d+:\\d\\d tempo").matches(it) }.substringBefore(" ").split(":").fold(0) { sum, part -> sum * 60 + part.toInt() }

    private fun stored(): List<HealthStore.Workout> = app.features.health.store.workoutsIn(0, Long.MAX_VALUE)

    /** It has run for long enough to be kept. */
    private fun aMinuteLater() = ShadowSystemClock.advanceBy(Duration.ofSeconds(61))

    @Test
    fun `the wrist the card and the notification say the same all along`() {
        use()
        begin()
        tap("Treinos")
        assertSees("AO VIVO")
        fun allSay(bpm: Int) {
            assertSees("$bpm")
            assertTrue(shown(), await { "$bpm bpm" in shown() })
            assertTrue("${going?.shown}", await { wrist(BandTraining.PULSE) == bpm })
        }
        allSay(112)
        band.counters = band.counters.copy(heartRate = 131)
        allSay(131)
        assertTrue("${wrist(BandTraining.SECONDS)} ${seconds()}", await { wrist(BandTraining.SECONDS)!! - seconds() in -2..2 })

        phone.pause()
        assertSees("Em pausa")
        assertTrue(shown(), await { "Pausado" in shown() })
        assertTrue(await { going?.paused == true })
        val at = seconds()
        settle(6_000)
        assertEquals("the time stands still", at, seconds())

        phone.resume()
        assertGone("Em pausa")
        assertTrue(shown(), await { "Pausado" !in shown() })
        assertTrue(await { going?.paused == false })
        assertTrue("the time goes on", await { seconds() > at })

        aMinuteLater()
        assertTrue(await { seconds() > 60 })
        phone.finish()
        assertGone("AO VIVO")
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertTrue("it goes on over there", await { band.exercise == null })
        assertSees("Treino de força")
        with(stored().single()) {
            assertTrue(fromPhone)
            assertEquals(131, maxHr)
            assertEquals(112, minHr)
        }
    }

    /** As the page of any workout on the wrist, that of one begun here asks for the phone's location every few seconds. */
    @Test
    fun `the questions of the band end nothing`() {
        use()
        begin()
        tap("Treinos")
        assertSees("112")
        fun answers() = band.commands.count { it == "8/30" }
        assertTrue("the band stopped asking, or nobody answers", await { answers() >= 4 })
        assertTrue("it ended: ${phone.state.value}", phone.state.value.live != null)
        assertTrue("over there it ended", going != null)
        assertSees("AO VIVO")
        aMinuteLater()
        assertTrue(await { seconds() > 60 })
        phone.finish()
        assertGone("AO VIVO")
        assertTrue("${stored()}", await { stored().size == 1 })
        assertTrue(stored().single().fromPhone)
    }

    @Test
    fun `paused and ended on the wrist, the phone follows`() {
        use()
        begin()
        tap("Treinos")
        assertSees("112")
        band.pauseWorkout()
        assertSees("Em pausa")
        assertTrue(shown(), await { "Pausado" in shown() })
        band.resumeWorkout()
        assertGone("Em pausa")
        aMinuteLater()
        assertTrue(await { seconds() > 60 })
        band.finishWorkout()
        assertGone("AO VIVO")
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertSees("Treino de força")
        assertEquals(1, stored().size)
    }

    @Test
    fun `out of reach it goes on here, and there again once the band is back`() {
        use()
        begin()
        tap("Treinos")
        assertSees("112")
        walkAway()
        assertNull("the band ends one of the phone's as the link drops", band.exercise)
        assertSees("SEM CONTATO")
        assertTrue("${shade()}", await { "Sem contato" in shown() })
        val at = seconds()
        assertTrue("the time goes on", await { seconds() > at + 1 })
        // An old pulse isn't the current one.
        assertSees("— bpm")

        ShadowSystemClock.advanceBy(Duration.ofSeconds(90))
        band.counters = band.counters.copy(heartRate = 140)
        walkBack()
        assertSees("AO VIVO")
        assertSees("140")
        assertGone("SEM CONTATO")
        assertTrue("the wrist goes on with the same time: ${going?.shown}", await { (wrist(BandTraining.SECONDS) ?: 0) > 90 })
        assertTrue("${wrist(BandTraining.SECONDS)} ${seconds()}", await { wrist(BandTraining.SECONDS)!! - seconds() in -2..2 })

        phone.finish()
        assertGone("AO VIVO")
        assertTrue("it goes on over there", await { band.exercise == null })
        assertTrue("${stored()}", await { stored().size == 1 })
    }

    @Test
    fun `Android closes the app in the middle`() {
        use()
        synced()
        begin(bpm = 151)
        tap("Treinos")
        assertSees("AO VIVO")
        assertSees("151")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        // The pulse itself: the digits alone may also be in one of the times that are written down from the first second.
        assertTrue("never written down", await { KeptRecord.read(app)?.record?.session?.maxHeartRate == 151 })
        val before = seconds()

        closedByAndroid(away = 40)
        assertTrue("${shade()}", await { runServices(); shade().any { "Treino de força" in it } })
        band.counters = band.counters.copy(heartRate = 120)
        connected()
        open()
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue("${texts()}", await { sees("120") && seconds() >= before + 40 })
        assertTrue("the highest came before: ${texts()}", sees("151"))
        assertTrue("${going?.shown}", await { (wrist(BandTraining.SECONDS) ?: 0) >= before + 40 })
        phone.finish()
        assertGone("AO VIVO")
        assertTrue("${stored()}", await { stored().size == 1 })
    }

    @Test
    fun `one that goes on at the wrist is left alone`() {
        use()
        band.counters = Counters(4_000, 210, 112, 5)
        band.startWorkout(STRENGTH)
        assertTrue("the app never heard of it", await { app.features.health.workout.value.running })
        phone.begin(RUNNING)
        assertTrue("${phone.state.value}", await { phone.state.value.told?.news == News.BUSY })
        assertFalse(band.exercise!!.byPhone)
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue(shown(), await { "112 bpm" in shown() })
    }

    @Test
    fun `a rule for workouts goes for this one too`() {
        use()
        val rules = app.features.automations
        synced()
        await { rules.view.value != null }
        rules.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.NOBODY))) }
        fun log() = rules.view.value?.log.orEmpty().map { it.event }
        fun buzzes() = rules.lets(call = false, name = "Ana")
        assertTrue(buzzes())
        begin()
        assertTrue("${log()}", await { log() == listOf(Event.ACTED) })
        assertFalse(buzzes())
        walkAway()
        settle(1_000)
        walkBack()
        assertFalse("the workout goes on, and so does the quiet", buzzes())
        // Without that the quiet would end five minutes later.
        assertTrue("nobody told the rules that it goes on", await { rules.view.value!!.state.training == true })
        phone.finish()
        assertTrue("${log()}", await { log() == listOf(Event.ACTED, Event.ENDED) })
        assertTrue(buzzes())
    }

    @Test
    fun `a rule for workouts holds for one that goes on after Android closed the app`() {
        fun buzzes() = app.features.automations.lets(call = false, name = "Ana")
        use()
        synced()
        await { app.features.automations.view.value != null }
        app.features.automations.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.NOBODY))) }
        begin()
        assertTrue("the rule never began", await { !buzzes() })
        closedByAndroid()
        assertTrue("nobody calls for the band", await { runServices(); app.bandManager.link.value !is LinkState.Idle })
        connected()
        assertTrue("it is over", await { app.features.health.workout.value.run { running && lostAt == null } })
        await { app.features.automations.view.value != null }
        assertTrue("the workout goes on, and the quiet doesn't", await { !buzzes() })
    }

    /** The page that it begins from asks for the phone's location, as the page of the one just ended may still do. */
    @Test
    fun `one begun on the wrist as soon as this one is over has its time`() {
        use()
        begin(RUNNING)
        phone.finish()
        assertTrue("it goes on over there", await { band.exercise == null })
        band.startWorkout(RUNNING)
        assertTrue("the app never heard of it", await { app.features.health.workout.value.run { running && !byPhone } })
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue("since when? ${texts()}", await { texts().any { it.endsWith(" tempo") } })
    }

    @Test
    fun `outdoors the distance is the phone's, on the card and on the wrist`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        begin(RUNNING, bpm = 150)
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue("the phone's location is off", await { WorkoutGps.users.value.isNotEmpty() })
        var metres = 0
        while (metres < 1_100 && (phone.state.value.live?.distanceM ?: 0) < 1_000) fix(metres).also { metres += 4 }
        assertTrue("the band never announced the first kilometre: ${going?.shown}", await { going!!.kilometres.map { it.first } == listOf(1) })
        repeat(10) { fix(metres).also { metres += 4 } }
        assertTrue("${going?.shown}", await { (wrist(BandTraining.DISTANCE) ?: 0) in 1_030..1_050 })
        assertTrue("${texts()}", await { texts().any { Regex("1,0[345] km").matches(it) } })
        assertEquals("and only once", 1, going!!.kilometres.size)
        assertTrue(shown("Corrida ao ar livre"), await { Regex("1,0[345] km") in shown("Corrida ao ar livre") })
        phone.finish()
        assertTrue("${stored()}", await { stored().size == 1 })
        assertTrue("the location stays on", await { WorkoutGps.users.value.isEmpty() })
        assertTrue("${stored()}", stored().single().distanceM!! in 1_030..1_050)
    }

    @Test
    fun `outdoors the wrist shows how good the phone's signal is`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        begin(RUNNING, bpm = 150)
        val bars = band.training.bars
        assertTrue("nobody answers the band", await { band.commands.count { it == "8/30" } >= 2 })
        assertEquals("it shows a signal that nobody has", setOf(0), bars.toSet())
        assertTrue("$bars", await { fix(); bars.last() == 5 })
        assertTrue("no places any more: $bars", await { bars.last() == 1 })
        assertEquals("it shakes once", 1, band.training.finds)
    }

    private companion object {
        const val STRENGTH = 308
        const val RUNNING = 1
    }
}
