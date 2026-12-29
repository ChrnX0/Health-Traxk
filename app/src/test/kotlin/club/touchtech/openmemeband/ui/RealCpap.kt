package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.airsense.AirSenseTrouble
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.MyAirClient
import club.touchtech.openmemeband.health.MyAirSyncer
import club.touchtech.openmemeband.health.PretendMyAir
import club.touchtech.openmemeband.health.putSleep
import club.touchtech.openmemeband.protocol.activity.SleepStage
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before

/** The real app, a myAir account that nobody has and an AirSense 11 that doesn't exist, each with nights of its own, all made up. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class RealCpap : RealRecordings() {
    internal val myAir = PretendMyAir()
    private val internet = MyAirClient.internet
    internal val cpap get() = app.features.health.cpap

    private val beside = lazy { Bedside(app) }

    /** The machine, beside the bed from the first time that a test asks for it. */
    internal val bed: Bedside by beside

    @Before
    fun plugIn() {
        SoftwareKeyStore.install()
        SoftwareKeyStore.broken = false
        MyAirClient.internet = myAir.http
    }

    @After
    fun unplug() {
        if (beside.isInitialized()) bed.takeAway()
        SoftwareKeyStore.broken = false
        cpap.dropAccount()
        MyAirClient.internet = internet
    }

    /** The evening of the night that ended [ago] days ago. */
    protected fun evening(ago: Int): LocalDate = LocalDate.now().minusDays(ago + 1L)

    private fun moment(time: String, ago: Int): Instant = Instant.ofEpochSecond(at(time, ago, "07:30"))

    /** One thing the CPAP noted, at [time] of the night that ended [ago] days ago. */
    internal fun noted(kind: String, time: String, ago: Int, seconds: Long) = PretendMyAir.Event(kind, moment(time, ago), seconds)

    /**
     * myAir has the night that ended [ago] days ago: the mask on from 23:50 to 7:20 but for ten minutes at 3:10, which is 7h 20m, with four pauses, 0.5
     * an hour, and one effort to breathe.
     */
    internal fun used(
        ago: Int,
        minutes: Int = 440,
        ahi: Double = 0.5,
        events: List<PretendMyAir.Event> = listOf(
            noted("hypopnea", "00:35", ago, 14), noted("obstructiveApnea", "02:10", ago, 18), noted("centralApnea", "04:05", ago, 11),
            noted("obstructiveApnea", "04:50", ago, 26), noted("rera", "06:30", ago, 12),
        ),
        mask: List<Pair<String, String>> = listOf("23:50" to "03:10", "03:20" to "07:20"),
    ) {
        myAir.nights[evening(ago)] = PretendMyAir.Night(minutes, events, mask.map { (on, off) -> moment(on, ago) to moment(off, ago) }, ahi)
    }

    /** The band's sleep of the same night, from 23:40 to 7:30, in the stages that [used] has its pauses in: two in light sleep, one in deep and one in REM. */
    protected fun sleptInStages(ago: Int) {
        val stages = listOf(
            SleepStage.LIGHT to "23:40", SleepStage.DEEP to "01:00", SleepStage.LIGHT to "02:30", SleepStage.REM to "04:30", SleepStage.LIGHT to "05:20",
        )
        val times = stages.map { at(it.second, ago, "07:30") } + at("07:30", ago, "07:30")
        fun minutes(stage: SleepStage) = stages.indices.filter { stages[it].first == stage }.sumOf { times[it + 1] - times[it] }.toInt() / 60
        val store = app.features.health.store
        store.putSleep(
            HealthStore.Sleep(
                times.first(), times.last(), here.rules.getOffset(Instant.ofEpochSecond(times.last())).totalSeconds, minutes(SleepStage.DEEP), minutes(SleepStage.LIGHT),
                minutes(SleepStage.REM), 0, null, 55, 96, false,
            ),
            stages.indices.map { HealthStore.Stage(times[it], times[it + 1], stages[it].first) }, "stages$ago",
        )
        store.notifyChanged()
    }

    /** Somebody signed in here before, and all that myAir has came. */
    internal fun signedIn() {
        runBlocking { cpap.signIn(myAir.email, myAir.password) }
        read()
    }

    /** The machine was paired with this phone before, and all that it keeps came. */
    internal fun paired() {
        val pairing = bed.pairing()
        assertTrue("still pairing: ${bed.reader.state.value}", await { pairing.isCompleted && bed.reader.state.value.step == null })
        assertNull(pairing.getCompleted())
        assertNull(bed.reader.state.value.trouble)
    }

    /** Reads the machine once more. Returns what stood in the way. */
    internal fun readTheMachine(): AirSenseTrouble? {
        bed.reader.readNow()
        assertTrue("still reading: ${bed.reader.state.value}", await { bed.reader.state.value.step == null })
        return bed.reader.state.value.trouble
    }

    /** The first [count] things that the page says after [title]. */
    protected fun under(title: String, count: Int): List<String> {
        assertSees(title)
        return texts().dropWhile { it != title }.drop(1).take(count)
    }

    /** The first [count] things that the page says from the one that begins with [start] on. */
    protected fun from(start: String, count: Int): List<String> {
        assertSees(start)
        return texts().dropWhile { !it.startsWith(start) }.take(count)
    }

    protected fun pages(): List<Route> = ViewModelProvider(activity)[Navigator::class.java].stack.toList()

    protected fun assertOnSheet(text: String) {
        val there = await { inFront().any { text in words(it) } }
        assertTrue("'$text' is not on the sheet: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", there)
    }

    /** No sheet is over the page any more. */
    protected fun assertClosed() = assertGone("Alça do painel")

    internal fun field(label: String): SemanticsConfiguration = inFront().first { it.config.getOrNull(SemanticsActions.SetText) != null && label in words(it) }.config

    /** What the field under [label] holds. */
    protected fun held(label: String): String = field(label).getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    /** The button called [name], in the window that a finger reaches. */
    protected fun button(name: String): SemanticsConfiguration = inFront().first { words(it) == name && it.config.getOrNull(SemanticsActions.OnClick) != null }.config

    /** The machine shows a code, and the sheet counts the seconds that are left to type it. */
    protected fun assertCodeAsked() {
        assertOnSheet("Digite o código")
        assertTrue("nothing can be typed yet: ${inFront().map(::words)}", await { left() != null })
    }

    /** The seconds that the sheet says are left to type the code. */
    protected fun left(): Int? = inFront().firstNotNullOfOrNull { Regex("(\\d+) s para digitar").find(words(it)) }?.groupValues?.get(1)?.toInt()

    /** Types what the machine shows, or [code], and sends it. */
    protected fun send(code: String = bed.machine.shows!!) {
        type("Código", code)
        tap("Parear")
    }

    /** Waits for the end of a reading. */
    internal fun read() {
        val over = await { cpap.state.value.let { !it.running && (it.trouble != null || it.readAt != null && !it.older) } }
        assertTrue("still reading: ${cpap.state.value.copy(email = null)}", over)
    }

    /** The real clock can't be moved, so the mark of the last reading goes back. */
    internal fun lastRead(daysAgo: Int) {
        @Suppress("UNCHECKED_CAST")
        val state = MyAirSyncer::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(cpap) as MutableStateFlow<MyAirSyncer.State>
        state.update { it.copy(readAt = it.readAt!! - daysAgo * 86_400L) }
    }

    /** What the sign-in was gives no more nights: from now on myAir wants the account again. */
    internal fun readAgain() {
        myAir.forgetSignIns()
        cpap.readNow()
        read()
    }
}
