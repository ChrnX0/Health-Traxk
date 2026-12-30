package club.touchtech.openmemeband.ui

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.HealthIngest
import club.touchtech.openmemeband.health.hrv
import club.touchtech.openmemeband.health.hrvWaits
import club.touchtech.openmemeband.health.nightFile
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.trends.NoHrv
import club.touchtech.openmemeband.ui.trends.SleepViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** A night without a number for its HRV says why on the Sono page, for only one of the reasons is something to mend. JUnit 4, for Robolectric. */
class NoHrvTest : RealApp() {
    private val zone = ZoneId.systemDefault()
    private val day = LocalDate.now().minusDays(1)
    private val store get() = app.features.health.store

    private fun bed(date: LocalDate) = date.minusDays(1).atTime(23, 0).atZone(zone).toEpochSecond()

    /** What the band sends of the eight hours until 7:00 of [date], [breaths] a minute at each second of them, as in [nightFile]. */
    private fun night(date: LocalDate = day, breaths: ((Long) -> Double?)? = null) {
        val file = nightFile(bed(date), minutes = 480, breaths = breaths)
        store.putRaw(file)
        HealthIngest(store).ingest(file)
    }

    private fun show(date: LocalDate = day) {
        open(height = 9000)
        page(date)
    }

    /** With all that is read of the night: only then is it said why something is missing. */
    private fun page(date: LocalDate) {
        go(Route.Sleep(date))
        assertSees("Leituras da noite")
        settle(600)
    }

    private val title = "Sem VFC nesta noite"
    private val noBeats = "A pulseira não enviou o tempo entre uma batida e outra nesta noite, e é dele que sai a VFC"
    private val tooSteady = "O coração variou menos do que a pulseira consegue medir"
    private val fewBeats = "Houve menos de uma hora de batidas limpas, e a VFC pede pelo menos isso"

    @Test
    fun `a night with a number needs no reason`() {
        night { 14.0 }
        show()
        assertSees("VFC noturna ${store.hrv(0, Long.MAX_VALUE).single().rmssd!!.roundToInt()} ms")
        assertGone(title)
    }

    @Test
    fun `without any beats the settings of the band may be why, and they are a tap away`() {
        night()
        show()
        assertSees(title)
        assertSees(noBeats)
        tap("Monitoramento do sono")
        assertGone(title)
        assertSees("Monitoramento do sono")
    }

    @Test
    fun `a heart that varied less than the band can tell is nothing to mend`() {
        night { 0.0 }
        show()
        assertSees(title)
        assertSees(tooSteady)
        assertGone("Monitoramento do sono")
        explain(title)
        assertSees("a noite fica sem VFC")
    }

    @Test
    fun `less than an hour of beats is too little`() {
        night { at -> if (at < bed(day) + 40 * 60) 14.0 else null }
        show()
        assertSees(title)
        assertSees(fewBeats)
        assertGone("Monitoramento do sono")
    }

    /** As an update of the app finds them, until it has worked them out. */
    @Test
    fun `of nights that wait to be worked out again nothing is said`() {
        night(day.minusDays(1)) { 0.0 }
        night { 14.0 }
        store.writableDatabase.execSQL("UPDATE hrv SET account = NULL")
        show()
        assertGone(title)
        page(day.minusDays(1))
        assertGone(title)
        assertTrue("they wait no more", store.hrvWaits())
    }

    /** It would come and go before the eyes of whoever closed it. */
    @Test
    fun `nothing is said until it is known what was closed`() {
        night { 0.0 }
        val closed = MutableStateFlow<Map<NoHrv, Long>?>(null)
        open(height = 9000, meanwhile = {
            val model = ViewModelProvider(activity)[SleepViewModel::class]
            SleepViewModel::class.java.getDeclaredField("noHrvHiddenThrough").apply { isAccessible = true }.set(model, closed)
        })
        page(day)
        assertGone(title)
        closed.value = emptyMap()
        assertSees(title)
    }

    /** The one of a night without beats is the only one that asks for something: it isn't to be lost for another that was closed. */
    @Test
    fun `a reason that was closed stays away, and the others are still told`() {
        night(day.minusDays(3)) { 0.0 }
        night(day.minusDays(2))
        night(day.minusDays(1)) { 0.0 }
        show(day.minusDays(3))
        assertSees(tooSteady)
        tap("Ocultar")
        assertGone(title)
        page(day.minusDays(1))
        assertGone(title)
        page(day.minusDays(2))
        assertSees(noBeats)
        rotate()
        page(day.minusDays(1))
        assertGone(title)
    }

    @Test
    fun `what was closed is told again once there was HRV in between`() {
        night(day.minusDays(2)) { 0.0 }
        night(day.minusDays(1)) { 14.0 }
        night { 0.0 }
        app.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE).edit().putLong("no_hrv_steady_dismissed_at", bed(day.minusDays(2))).commit()
        show(day.minusDays(2))
        assertGone(title)
        page(day)
        assertSees(tooSteady)
    }
}
