package club.touchtech.openmemeband.ui

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.data.SimulatedBand.Counters
import club.touchtech.openmemeband.data.SimulatedBand.Telling
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.KeptWorkout
import club.touchtech.openmemeband.health.WorkoutGps
import club.touchtech.openmemeband.health.workoutsIn
import club.touchtech.openmemeband.protocol.rules.Action
import club.touchtech.openmemeband.protocol.rules.Audience
import club.touchtech.openmemeband.protocol.rules.AutomationLog.Event
import club.touchtech.openmemeband.protocol.rules.AutomationRule
import club.touchtech.openmemeband.protocol.rules.Trigger
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowSystemClock

/** A workout started on the wrist, from its first second to its place in the list, while the link comes and goes. */
class WholeWorkoutTest : RealUse() {
    private fun begin(telling: Telling = Telling.NUMBERS, bpm: Int = 112) {
        band.counters = Counters(4_000, 210, bpm, 5)
        band.startWorkout(STRENGTH, telling)
        assertTrue("the app never heard of it", await { app.features.health.gps.state.value.running })
    }

    /** The workout's own numbers have begun to come. */
    private fun firstNumbers() = assertTrue("the band says nothing of it", await { app.features.health.gps.state.value.kcal != null })

    /** The first sync is over, and what the band had stored is on the screens. */
    private fun synced() = assertTrue("no sync came", await { app.features.health.syncer.status.value.lastSyncMillis != null })

    private fun walkAway() {
        band.carryAway()
        await { app.bandManager.link.value !is LinkState.Connected }
    }

    private fun walkBack() {
        band.turnOn()
        connected()
    }

    /** The workout's notification, empty until it is there; the connection's own isn't there at the same time. */
    private fun shown(): String = shade().singleOrNull { "Treino de força" in it }.orEmpty()

    /** The time on the card: "0:07". */
    private fun time(): String = written().first { Regex("\\d+:\\d\\d").matches(it) }

    /** It stands in the place of the connection's notification, with a button that opens the app. */
    @Test
    fun `the notification of the phone's GPS opens the workout it is lent to`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        WorkoutGps.users.value = setOf(WorkoutGps(app, app.features.scope) {})
        val title = app.getString(R.string.notif_workout_gps)
        fun shown() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications.firstOrNull { it.extras.getCharSequence(Notification.EXTRA_TITLE) == title }
        assertTrue("no '$title' in ${shade()}", await { shown() != null })
        val notification = shown()!!
        WorkoutGps.users.value = emptySet()
        for ((what, tap) in mapOf("the notification" to notification.contentIntent, "its button" to notification.actions.single().actionIntent)) {
            go(Tab.TODAY)
            assertGone("Zonas de batimentos")
            openFrom(shadowOf(tap).savedIntent)
            val there = await { texts().any { it == "Zonas de batimentos" } }
            assertTrue("$what opens ${texts().take(20)}", there)
        }
    }

    @Test
    fun `the card and the notification say the same all along`() {
        use()
        begin()
        tap("Treinos")
        assertSees("AO VIVO")
        fun bothSay(bpm: Int) {
            assertSees("$bpm")
            assertTrue(shown(), await { "$bpm bpm" in shown() })
        }
        bothSay(112)
        band.counters = band.counters.copy(heartRate = 131)
        bothSay(131)

        band.pauseWorkout()
        assertSees("Em pausa")
        assertTrue(shown(), "Pausado" in shown())
        val at = time()
        settle(6_000)
        assertEquals("the time stands still", at, time())

        band.resumeWorkout()
        assertGone("Em pausa")
        assertTrue(shown(), await { "Pausado" !in shown() })
        assertTrue("the time goes on", await { time() != at })

        val done = band.finishWorkout()
        assertGone("AO VIVO")
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertTrue("its file never came", await { app.features.health.store.workoutsIn(0, Long.MAX_VALUE).isNotEmpty() })
        assertSees("Treino de força")
        with(app.features.health.store.workoutsIn(0, Long.MAX_VALUE).single()) {
            assertEquals(done.kcal, kcal)
            assertEquals(131, maxHr)
        }
    }

    @Test
    fun `out of reach, the card says what the notification says`() {
        use()
        begin()
        tap("Treinos")
        assertSees("112")

        walkAway()
        assertTrue("${shade()}", await { "Sem contato" in shown() })
        assertSees("SEM CONTATO")
        // "Sem contato com a pulseira desde 12:29"
        assertSees(shown().substringAfter(" | ").substringBefore("\n"))
        assertFalse("${texts()}", sees("AO VIVO"))
        // An old pulse isn't the current one.
        assertSees("— bpm")
        assertFalse("${texts()}", texts().any { Regex("Zona \\d agora").matches(it) })
        val at = time()
        settle(6_000)
        assertEquals("nobody knows what came after", at, time())

        band.counters = band.counters.copy(heartRate = 140)
        walkBack()
        assertSees("AO VIVO")
        assertSees("140")
        assertGone("SEM CONTATO")
    }

    /** The band falls silent at once. The phone needs a while to find out, and goes on as if nothing had happened. */
    @Test
    fun `out of reach begins when the band was last heard`() {
        use()
        begin()
        firstNumbers()
        tap("Treinos")
        assertSees("112")
        band.carryAway(noticedAfterMs = 1_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(50))
        assertTrue("${shade()}", await { "Sem contato" in shown() })
        val workout = app.features.health.gps.state.value
        val after = workout.lostAt!! - workout.pulseAt!!
        assertTrue("$after ms after its last pulse", after in -1_000..2_000)
        assertSees("SEM CONTATO")
        val (minutes, seconds) = ((workout.lostAt!! - workout.startedAt!!) / 1_000).let { it / 60 to it % 60 }
        assertEquals("the time stands where the last word left it", "%d:%02d".format(minutes, seconds), time())
    }

    /** A band in a pause says nothing, so no number of its own tells that the workout is still there. */
    @Test
    fun `out of reach during a pause, it is still paused afterwards`() {
        use()
        begin()
        firstNumbers()
        tap("Treinos")
        assertSees("AO VIVO")
        band.pauseWorkout()
        assertSees("Em pausa")
        val at = time()
        walkAway()
        assertTrue("${shade()}", await { "Sem contato" in shown() })

        walkBack()
        assertTrue("${shade()}", await { "Pausado" in shown() })
        assertSees("Em pausa")
        assertEquals("the time stands still", at, time())

        band.resumeWorkout()
        assertGone("Em pausa")
        assertTrue("the time goes on", await { time() != at })
        assertTrue("${shade()}", await { "112 bpm" in shown() })
    }

    private fun finishedAway(filesAfterMs: Long) {
        use()
        begin()
        firstNumbers()
        band.pauseWorkout()
        assertTrue("${shade()}", await { "Pausado" in shown() })
        walkAway()
        band.training.filesAfterMs = filesAfterMs
        band.finishWorkout()
        walkBack()
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertTrue("its file never came", await { app.features.health.store.workoutsIn(0, Long.MAX_VALUE).size == 1 })
        tap("Treinos")
        assertSees("Treino de força")
        assertFalse("${texts()}", sees("Em pausa") || sees("AO VIVO") || sees("SEM CONTATO"))
    }

    @Test
    fun `finished out of reach after a pause, it is over`() = finishedAway(filesAfterMs = 7_000)

    /** A real band had none 5 s after the end. Until it has, the workout looks like one that is still paused. */
    @Test
    fun `and it is over all the same when the band takes longer to write it down`() = finishedAway(filesAfterMs = 20_000)

    /** Its numbers tell that it goes on, a moment after the files of the day were asked for. While it runs its own are in no list. */
    @Test
    fun `back in reach during one that goes on, the band is asked for its files only once`() {
        fun lists() = band.commands.count { it == "8/1" }
        band.deafTo += "8/29"
        use()
        synced()
        begin()
        firstNumbers()
        walkAway()
        val before = lists()
        walkBack()
        assertTrue("no sync after the login", await { lists() > before })
        assertTrue("${shade()}", await { "112 bpm" in shown() })
        pass(Duration.ofSeconds(35))
        assertEquals("${band.commands.takeLast(30)}", before + 1, lists())
    }

    /** It goes on for longer than the minute under which the band keeps none. */
    private fun goesOn() = repeat(3) {
        ShadowSystemClock.advanceBy(Duration.ofSeconds(30))
        settle(6_000)
    }

    private fun records() = app.features.health.store.workoutsIn(0, Long.MAX_VALUE)

    /** The band says at once that it is over, and has no file of it for a while yet. */
    @Test
    fun `ended on the wrist, it is on its way until it is there`() {
        use()
        synced()
        begin()
        goesOn()
        tap("Treinos")
        assertSees("AO VIVO")
        band.training.filesAfterMs = 40_000
        val done = band.finishWorkout()
        assertSees("Treino de força a caminho")
        assertSees("Entra aqui sozinho assim que a pulseira entregar o registro.")
        assertFalse("${texts()}", sees("AO VIVO"))
        settle(30_000)
        assertTrue("it can't be there yet", records().isEmpty())
        assertSees("Treino de força a caminho")
        assertGone("Treino de força a caminho")
        assertEquals(listOf(done.kcal), records().map { it.kcal })
        assertSees("Treino de força")
    }

    @Test
    fun `the next one can run while the last is still on its way`() {
        use()
        synced()
        begin()
        goesOn()
        tap("Treinos")
        assertSees("AO VIVO")
        band.training.filesAfterMs = 20_000
        band.finishWorkout()
        assertSees("Treino de força a caminho")
        begin()
        assertSees("AO VIVO")
        assertSees("Treino de força a caminho")
        fun top(text: String) = parts().first { text in words(it) }.boundsInRoot.top
        assertTrue("what runs now comes first", top("AO VIVO") < top("Treino de força a caminho"))
        assertTrue("its record never came", await { records().size == 1 })
        assertGone("Treino de força a caminho")
        assertSees("AO VIVO")
    }

    @Test
    fun `lost for long, it comes once the band is back`() {
        use()
        synced()
        begin()
        goesOn()
        tap("Treinos")
        assertSees("AO VIVO")
        walkAway()
        assertSees("SEM CONTATO")
        band.finishWorkout()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(11))
        assertGone("SEM CONTATO")
        assertSees("Treino de força na pulseira")
        assertSees("Sem contato com a pulseira desde")
        assertSees("O registro vem quando ela se conectar de novo.")
        walkBack()
        // Asked, the band says that it has none going: so it is over, and its record is on its way.
        assertTrue("its record never came", await { records().size == 1 })
        assertGone("Treino de força na pulseira")
        assertGone("Treino de força a caminho")
        assertSees("Treino de força")
    }

    /** The phone stays at home and the run ends at its door. Nobody told the app of it, and at the login the band has no file of it yet. */
    @Test
    fun `one of which the phone knew nothing comes by itself too`() {
        use()
        synced()
        tap("Treinos")
        walkAway()
        ShadowSystemClock.advanceBy(Duration.ofMinutes(2))
        settle(300)
        band.counters = Counters(4_000, 210, 112, 5)
        band.startWorkout(STRENGTH, Telling.NUMBERS)
        assertTrue("the wrist never began it", await { band.exercise?.counts == true })
        goesOn()
        band.training.filesAfterMs = 20_000
        val done = band.finishWorkout()
        walkBack()
        val from = DelayClock.now()
        assertTrue("its record never came", await { records().isNotEmpty() })
        // The clock on the wall stands as good as still here, as that of a phone does that is set back meanwhile. Neither may hold it up.
        val took = Duration.ofNanos(DelayClock.now() - from).seconds
        assertTrue("only $took s after the band was back", took < 60)
        assertEquals(listOf(done.kcal), records().map { it.kcal })
        assertSees("Treino de força")
    }

    /** The band asks whether to end it all the same, and says that it is over as of any other. */
    @Test
    fun `one that the band throws away is promised to nobody`() {
        use()
        synced()
        begin()
        tap("Treinos")
        assertSees("AO VIVO")
        band.finishWorkout(tooShort = true)
        assertGone("AO VIVO")
        // Long enough to have looked for it a few times.
        val before = band.commands.count { it == "8/1" }
        assertTrue("nobody looked for it", await { band.commands.count { it == "8/1" } >= before + 3 })
        assertFalse("${texts()}", sees("a caminho"))
        assertTrue(records().isEmpty())
    }

    @Test
    fun `the highest pulse of a workout in the pocket is the day's highest`() {
        atHour(12)
        band.memory.add(Instant.now().epochSecond - 600, BandMinute(steps = 3_900, heartRate = 74))
        use()
        synced()
        begin()
        leave()
        band.counters = band.counters.copy(heartRate = 151)
        assertTrue(shown(), await { "151 bpm" in shown() })
        band.counters = band.counters.copy(heartRate = 120)
        assertTrue(shown(), await { "120 bpm" in shown() })
        comeBack()
        assertSees("Ao vivo 120 bpm 74 – 151 bpm")
    }

    /** The day's file, which has the workout's first minutes too, comes through the same link as its numbers. */
    private fun syncedInTheMiddle(telling: Telling) {
        atHour(12)
        band.memory.add(Instant.now().epochSecond - 600, BandMinute(steps = 3_900, heartRate = 74))
        use()
        synced()
        begin(telling)
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue("${texts()}", await { sees("112") && "112 bpm" in shown() })
        val at = seconds()

        band.memory.add(Instant.now().epochSecond - 60, BandMinute(steps = 130, heartRate = 109))
        band.counters = Counters(4_060, 215, 127, 5)
        val syncer = app.features.health.syncer
        val before = syncer.status.value.lastSyncMillis
        // A no only says that the pass before, whose result is out already, is still ending: this one follows it.
        syncer.sync(background = false)
        assertTrue("no sync came", await { syncer.status.value.lastSyncMillis != before })

        assertSees("AO VIVO")
        assertTrue("${texts()} ${shade()}", await { sees("127") && "127 bpm" in shown() })
        assertTrue("the time goes on: ${time()}", await { seconds() > at })
        tap("Hoje")
        assertSees("Ao vivo 127 bpm 74 – 127 bpm")
        assertSees("4.060")

        band.finishWorkout()
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertTrue("its file never came", await { app.features.health.store.workoutsIn(0, Long.MAX_VALUE).isNotEmpty() })
        tap("Treinos")
        assertGone("AO VIVO")
        assertSees("Treino de força")
    }

    @Test
    fun `a sync in the middle brings the day up to date and leaves the workout alone`() = syncedInTheMiddle(Telling.NUMBERS)

    @Test
    fun `and so it does when the workout sends no numbers`() = syncedInTheMiddle(Telling.NOTHING)

    /** The time on the card, in seconds. */
    private fun seconds() = time().split(":").fold(0) { sum, part -> sum * 60 + part.toInt() }

    private fun closedInTheMiddle(telling: Telling) {
        use()
        synced()
        begin(telling, bpm = 151)
        tap("Treinos")
        assertSees("AO VIVO")
        assertSees("151")
        // What it has counted is written down every half minute.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(31))
        // The pulse itself: the digits alone may also be in one of the times that are written down from the first second.
        assertTrue("never written down", await { KeptWorkout.read(app)?.session?.maxHeartRate == 151 })
        val before = seconds()

        closedByAndroid(away = 20)
        // With the band this near it can be back before anyone reads that it was out of reach.
        assertTrue("${shade()}", await { runServices(); shade().any { "Treino de força" in it } })
        band.counters = band.counters.copy(heartRate = 120)
        connected()
        open()
        tap("Treinos")
        assertSees("AO VIVO")
        assertTrue("${texts()}", await { sees("120") && seconds() >= before + 20 })
        assertTrue("the highest came before: ${texts()}", sees("151"))
        assertTrue(shown(), await { "120 bpm" in shown() })

        band.finishWorkout()
        assertGone("AO VIVO")
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
    }

    @Test
    fun `Android closes the app in the middle of a workout`() = closedInTheMiddle(Telling.NUMBERS)

    @Test
    fun `and of one that sends no numbers`() = closedInTheMiddle(Telling.NOTHING)

    private fun quietWhileTraining(telling: Telling) {
        use()
        val rules = app.features.automations
        synced()
        await { rules.view.value != null }
        rules.edit { listOf(AutomationRule("quiet", Trigger.WorkoutStarted, Action.LetThrough(Audience.NOBODY))) }
        fun log() = rules.view.value?.log.orEmpty().map { it.event }
        fun buzzes() = rules.lets(call = false, name = "Ana")
        assertTrue(buzzes())

        begin(telling)
        assertTrue("${log()}", await { log() == listOf(Event.ACTED) })
        assertFalse(buzzes())
        walkAway()
        settle(1_000)
        walkBack()
        assertFalse("the workout goes on, and so does the quiet", buzzes())
        assertTrue("the app never found it again", await { app.features.health.gps.state.value.running })
        assertFalse(buzzes())
        assertEquals("one workout, one line in the history", listOf(Event.ACTED), log())

        band.finishWorkout()
        assertTrue("${log()}", await { log() == listOf(Event.ACTED, Event.ENDED) })
        assertTrue(buzzes())
    }

    @Test
    fun `a rule for workouts lasts through a lost connection`() = quietWhileTraining(Telling.NUMBERS)

    @Test
    fun `it lasts too for a workout that sends no numbers`() = quietWhileTraining(Telling.NOTHING)

    /** The band tells of a workout only whoever was there as it began. */
    private fun begunAlone(sport: Int, name: String) {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        synced()
        walkAway()
        band.counters = Counters(4_000, 210, 125, 5)
        band.startWorkout(sport)
        assertTrue("it never began", await { band.exercise!!.pulse.isNotEmpty() })
        assertTrue("${shade()}", shade().none { name in it })
        walkBack()
        tap("Treinos")
        assertSees("AO VIVO")
        assertSees("125")
        assertTrue("${shade()}", await { shade().any { name in it && "125 bpm" in it } })
    }

    @Test
    fun `begun out of reach, it is there once the band is back`() {
        begunAlone(STRENGTH, "Treino de força")
        // It tells of the pause and of the end just as little: the app asks once a minute.
        band.pauseWorkout()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
        assertSees("Em pausa")
        band.finishWorkout()
        ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
        assertGone("Em pausa")
        assertTrue("${shade()}", await { shade().none { "Treino de força" in it } })
        assertTrue("its file never came", await { app.features.health.store.workoutsIn(0, Long.MAX_VALUE).size == 1 })
        assertSees("Treino de força")
    }

    @Test
    fun `begun out of reach outdoors, it gets the phone's location once the band is back`() {
        begunAlone(RUNNING, "Corrida ao ar livre")
        assertTrue(await { WorkoutGps.users.value.isNotEmpty() })
        band.finishWorkout()
        assertGone("AO VIVO")
        assertTrue(await { WorkoutGps.users.value.isEmpty() })
    }

    /** How often the band has had an answer about the phone's location. */
    private fun answers() = band.commands.count { it == "8/30" }

    private fun aFewQuestions() {
        val before = answers()
        assertTrue("the band stopped asking, or nobody answers", await { answers() >= before + 3 })
    }

    @Test
    fun `whoever only looks at the page of a sport has no workout`() {
        use()
        synced()
        tap("Treinos")
        band.openWorkoutPage(STRENGTH)
        // Left, this page asks on.
        band.leaveWorkoutPage()
        aFewQuestions()
        assertFalse(app.features.health.workout.value.running)
        assertFalse("${texts()}", sees("AO VIVO"))
        assertTrue("${shade()}", shade().none { "Treino de força" in it })
        assertFalse("nobody needs its pulse", app.features.health.gps.state.value.heartRate != null)

        band.startWorkout(STRENGTH)
        assertSees("AO VIVO")
        assertTrue("${shade()}", await { shade().any { "Treino de força" in it } })
        aFewQuestions()
        val at = seconds()
        assertTrue("the questions don't start its time again", at > 10)
        band.finishWorkout()
        assertGone("AO VIVO")
    }

    @Test
    fun `before a run begins on the wrist, Treinos says how the phone's location is`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        synced()
        tap("Treinos")
        band.openWorkoutPage(RUNNING)
        assertSees("Corrida ao ar livre na pulseira")
        assertSees("Aguardando sinal do GPS")
        aFewQuestions()
        assertEquals("the wrist shows a signal that nobody has", setOf(0), band.training.bars.toSet())
        fix()
        assertTrue("${band.training.bars}", await { band.training.bars.last() == 5 })
        assertEquals("it shakes once", 1, band.training.finds)
        assertSees("Comece o treino na pulseira")
        assertFalse("nothing goes on yet: ${texts()}", sees("AO VIVO"))
        assertTrue("${shade()}", shade().none { "Corrida ao ar livre" in it })
        // One can still begin from here, and the band asking doesn't close what is open.
        tap("Começar um treino")
        aFewQuestions()
        assertSees("Trocar de esporte")
        tap("Fechar painel")

        band.leaveWorkoutPage()
        settle(1_000)
        ShadowSystemClock.advanceBy(Duration.ofSeconds(60))
        assertGone("Corrida ao ar livre na pulseira")
        assertTrue("the location stays on", await { WorkoutGps.users.value.isEmpty() })
    }

    @Test
    fun `the wrist shows how good the phone's signal is all through a run`() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        use()
        synced()
        band.startWorkout(RUNNING)
        assertTrue("the phone's location is off", await { WorkoutGps.users.value.isNotEmpty() })
        val bars = band.training.bars
        // A place shows one bar more than an answer of the same strength, but for the best.
        for ((metres, wanted) in listOf(5f to setOf(5), 35f to setOf(4, 3), 90f to setOf(2, 1), 5f to setOf(5))) {
            assertTrue("$metres m: $bars", await { fix(accuracy = metres); bars.last() in wanted })
            val (from, before) = bars.size to answers()
            assertTrue("the band stopped asking, or nobody answers", await { fix(accuracy = metres); answers() >= before + 2 })
            assertEquals("$metres m: $bars", wanted, bars.drop(from).toSet())
        }
        assertTrue("no places any more: $bars", await { bars.last() == 1 })
        assertEquals("it shakes only as the first is found", 1, band.training.finds)
        band.finishWorkout()
    }

    private companion object {
        const val STRENGTH = 308
        const val RUNNING = 1
    }
}
