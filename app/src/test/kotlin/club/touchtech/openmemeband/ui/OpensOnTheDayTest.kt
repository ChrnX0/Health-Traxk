package club.touchtech.openmemeband.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.health.NewHrvScale
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.today.LightViewModel
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.ui.today.TodayViewModel
import club.touchtech.openmemeband.update.PretendReleases
import club.touchtech.openmemeband.update.looksNow
import club.touchtech.openmemeband.updater
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** What is on the screen in the first frame that Android draws of the app, and how long that takes. */
class OpensOnTheDayTest : LitDays() {
    @get:Rule
    val github = PretendReleases()

    private class Frame(val at: Long, val texts: List<String>)

    private val frames = mutableListOf<Frame>()

    /** In the morning Today tells of the night. */
    @Before
    fun inTheAfternoon() = atHour(15)

    @Test
    fun `the app opens with the day on the page, read while its window was being put up`() {
        open(meanwhile = {
            watch()
            untilRead()
        })
        assertEquals(emptyList<String>(), frames.first().texts.filter { READING in it })
        assertTrue("the first frame has no day: ${frames.first().texts}", DAY in frames.first().texts)
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 100)
    }

    /** What takes a month of days to tell comes later, out of sight. */
    @Test
    fun `nothing on the screen moves after the first frame`() {
        worn(at(7, date = today), at(14, date = today), light = { 300 })
        open(height = 832, meanwhile = {
            watch()
            untilRead()
        })
        assertEquals(inSight(), frames.first().texts)
        assertTrue("the day isn't in sight: ${inSight()}", inSight().any { "Seu pulso ao longo do dia" in it })
    }

    /** It is known from the last look, and nothing makes room for it under the eyes of who reads. */
    @Test
    fun `a newer version of the app is told from the first frame on`() {
        github.install(100_283)
        github.publish(100_290, "A noite chega antes")
        app.updater.looksNow()
        open(height = 832, meanwhile = {
            watch()
            untilRead()
        })
        assertEquals(inSight(), frames.first().texts)
        assertTrue("it isn't in sight: ${inSight()}", inSight().any { "Nova versão do app" in it })
    }

    /** It stands above the day, which would go down if it came in later. */
    @Test
    fun `what the app has to say above the day is in the first frame with it`() {
        NewHrvScale.changes(app)
        open(meanwhile = {
            watch()
            untilRead()
        })
        assertTrue("the first frame: ${frames.first().texts}", listOf(NOTICE, DAY).all { it in frames.first().texts })
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 100)
    }

    @Test
    fun `it is there too when that is known a moment after the day`() {
        val untold = MutableStateFlow<Boolean?>(null)
        open(meanwhile = {
            val model = ViewModelProvider(activity)[TodayViewModel::class]
            TodayViewModel::class.java.getDeclaredField("newHrvScale").apply { isAccessible = true }.set(model, untold)
            watch()
            untilRead()
            activity.window.decorView.postDelayed({ untold.value = true }, 120)
        })
        assertTrue("the first frame: ${frames.first().texts}", listOf(NOTICE, DAY).all { it in frames.first().texts })
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 220)
    }

    @Test
    fun `a day that comes a moment after its page is in the first frame all the same`() {
        busyDatabase()
        open(meanwhile = {
            watch()
            activity.window.decorView.postDelayed({
                assertSees(READING)
                freeDatabase()
                untilRead()
            }, 120)
        })
        assertTrue("the first frame has no day: ${frames.first().texts}", DAY in frames.first().texts)
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 220)
    }

    @Test
    fun `a day that takes long to read keeps nobody from the app`() {
        busyDatabase()
        open(meanwhile = ::watch)
        assertTrue("the first frame: ${frames.first().texts}", frames.first().texts.any { READING in it })
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at in FirstFrame.LONGEST_MS..FirstFrame.LONGEST_MS + 100)
        freeDatabase()
        assertTrue("the day never came: ${texts()}", await { !sees(READING) })
    }

    @Test
    fun `a page that a notification asks for doesn't wait for the day`() {
        busyDatabase()
        open(by = RouteRequest.intent(app, RouteRequest.BREATHING), meanwhile = ::watch)
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 100)
        assertSees("Respiração guiada")
    }

    @Test
    fun `nor does a tab that a widget asks for`() {
        busyDatabase()
        open(by = RouteRequest.intent(app, RouteRequest.BAND), meanwhile = ::watch)
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 100)
    }

    @Test
    fun `nor does the page that asks for the band`() {
        busyDatabase()
        open(setup = true, meanwhile = ::watch)
        assertTrue("the first frame came after ${frames.first().at} ms", frames.first().at < 100)
    }

    private fun inSight() = nodes().filter { it.layoutInfo.isPlaced }.map(::words).filter { it.isNotEmpty() }

    /** Android ended the app with the window open. */
    @Test
    fun `a window that is open again says nothing of a day it hasn't read`() {
        open()
        tap("Recuperação")
        assertSees(NO_NIGHT)
        busyDatabase()
        openAgainFrom(RouteRequest.intent(app))
        val says = inFront().map(::words)
        assertTrue("$says", "Recuperação" in says && says.none { NO_NIGHT in it })
        freeDatabase()
        assertTrue("${texts()}", await { sees(NO_NIGHT) })
    }

    /** Android ended the app while another day was open. */
    @Test
    fun `a widget opens on the day it tells of, and shows no other before it`() {
        open()
        ViewModelProvider(activity)[HealthViewModel::class].showDay(day)
        settle(1500)
        val other = texts().single { Regex("\\b${day.dayOfMonth} \\p{L}{3}") in it }
        openAgainFrom(RouteRequest.intent(app, RouteRequest.TODAY), meanwhile = ::watch)
        assertTrue("$other in ${frames.first().texts}", frames.isNotEmpty() && frames.none { other in it.texts })
        assertTrue("${texts()}", DAY in texts())
    }

    /** Keeps the screen still until the day is there, whoever asked for it. */
    private fun untilRead() {
        val models = ViewModelProvider(activity)
        val limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        fun there() = listOf(
            models[NewTodayViewModel::class].cached(today), models[TodayViewModel::class].cachedExtras(today),
            models[HealthViewModel::class].cachedDay(today), models[LightViewModel::class].cachedDay(today),
        ).all { it != null }
        while (!there() && System.nanoTime() < limit) Thread.sleep(5)
        assertTrue("nobody reads the day", there())
        // It is kept a moment before the page is told, which on a busy computer is longer than the frame waits by the clock of this test.
        DelayClock.giveTime(2_000)
    }

    /**
     * Robolectric has no screen to draw on, and never tells of a frame that was drawn: only of one that is about to be, which may still be put
     * off. If it isn't, it is drawn here: Compose lays out what changed only then.
     */
    private fun watch() {
        val begun = SystemClock.uptimeMillis()
        val window = activity.window.decorView
        var asking = false
        window.viewTreeObserver.addOnPreDrawListener {
            if (!asking) window.post {
                asking = true
                val putOff = window.viewTreeObserver.dispatchOnPreDraw()
                asking = false
                if (!putOff) {
                    window.draw(Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)))
                    frames += Frame(SystemClock.uptimeMillis() - begun, inSight())
                }
            }
            true
        }
    }

    private companion object {
        const val READING = "Lendo seu dia"

        const val NOTICE = "Sua VFC noturna mudou de escala"

        /** What Today says in the afternoon of a day with nothing in it. */
        const val DAY = "Nada lido hoje ainda"

        /** What the recovery says once it knows that there was no night to tell it from. */
        const val NO_NIGHT = "A recuperação depende de uma noite com VFC"
    }
}
