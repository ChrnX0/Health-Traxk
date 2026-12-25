package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandRecordings
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.RecordingSyncer
import club.touchtech.openmemeband.health.RecordingSyncer.Problem
import club.touchtech.openmemeband.protocol.features.SettingKind
import club.touchtech.openmemeband.protocol.features.SleepTrackingSettings
import club.touchtech.openmemeband.protocol.features.SpO2Settings
import club.touchtech.openmemeband.ui.components.ScreenClock
import club.touchtech.openmemeband.ui.nav.Route
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pages of the night recordings in all that they can say: no text cut, torn or covered, and nothing to tap that a screen reader has no words for. */
class WholeNightRecordingsTest : RealRecordings() {
    private val found = mutableListOf<String>()

    @After
    fun clockBack() {
        ScreenClock.millis = System::currentTimeMillis
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun word(@StringRes text: Int, vararg with: Any) = activity.getString(text, *with).replace('\u00a0', ' ').replace("\uFEFF", "")

    /** Looks at the page once it says [text]. */
    private fun look(@StringRes text: Int, vararg with: Any) {
        val says = word(text, *with)
        assertSees(says)
        (badTexts() + unreadTexts()).forEach { found += "with '$says' it $it" }
        unnamed().forEach { found += "with '$says' there is no name for $it" }
        scraps().forEach { found += "with '$says' a screen reader $it" }
    }

    /** Opens the page of all nights, or of one, with its explanation open. */
    private fun page(route: Route) {
        go(route)
        tap(word(R.string.ux_explain))
        assertSees(word(R.string.rec_note_doctor))
    }

    /** From the page of a recording to the night on the sleep page, where a row for each recording of that day leads back. */
    private fun sleepPage(rows: Int) {
        val row = word(R.string.rec_title)
        tap(word(R.string.rec_see_sleep))
        assertTrue("not $rows on ${texts()}", await { texts().count { it.startsWith(row) && '·' in it } == rows })
        (badTexts() + unreadTexts()).filter { row in it || " kB" in it }.forEach { found += "on the sleep page $it" }
        back()
    }

    private fun start(fontScale: Float, language: String, width: Int, bold: Boolean) {
        if (language == "en-rUS") Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        band.recordings.study = BandRecordings.Study(number = 1, on = true, time = 0)
        open(language, height = if (width < 384) 14_000 else 7_000, fontScale = fontScale, width = width, bold = bold)
        band.connect()
    }

    private fun allNights(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        start(fontScale, language, width, bold)
        page(Route.NightRecordings)
        look(R.string.rec_none)
        firstSync()
        // Only what was turned on from this phone has a day since when it is.
        for (on in listOf(false, true)) {
            flip(0)
            assertTrue("the band wasn't told", await { band.recordings.study?.on == on })
        }
        val later = System.currentTimeMillis() + 49 * 3_600_000L
        ScreenClock.millis = { later }
        back()
        page(Route.NightRecordings)
        look(R.string.rec_late)
        val settings = app.features.bandSettings
        settings.values.value.getValue(SettingKind.SPO2).let { settings.write(SettingKind.SPO2, SpO2Settings.read(it).copy(mode = 0).applyTo(it)) }
        look(R.string.rec_needs_oxygen)
        settings.values.value.getValue(SettingKind.HEART_RATE).let { settings.write(SettingKind.HEART_RATE, SleepTrackingSettings.read(it).copy(advanced = false).applyTo(it)) }
        look(R.string.rec_needs_advanced)
        val night = kept(ago = 1, finished = false, blocks = 7)
        kept(ago = 2, asleep = "12:30", awake = "19:00", zone = ZoneId.of("Asia/Tokyo"))
        for (ago in listOf(35, 190, 191, 400)) kept(ago)
        look(R.string.rec_row_open)
        coming(RecordingSyncer.State(receiving = night.id, percent = 100))
        look(R.string.rec_receiving_sub, 100)
        coming(RecordingSyncer.State(problem = Problem.NO_ANSWER))
        look(R.string.rec_no_answer)
        coming(RecordingSyncer.State(problem = Problem.NO_SPACE))
        look(R.string.rec_no_space)
        assertEquals("", found.joinToString("\n"))
    }

    private fun oneNight(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        val whole = kept(ago = 1, blocks = 7)
        slept(ago = 1)
        kept(ago = 1, asleep = "14:00", awake = "15:10")
        slept(ago = 1, asleep = "14:00", awake = "15:10")
        val open = kept(ago = 2, finished = false)
        val leftOpen = kept(ago = 4, finished = false).also { RecordingStore.keep(app, it, at("07:30", 2, "07:30")) }
        val cut = kept(ago = 5, blocks = 2, cut = 24_120)
        val blind = kept(ago = 6, seen = listOf(0, 0, 0))
        start(fontScale, language, width, bold)
        go(Route.NightRecordings)
        page(Route.NightRecording(whole.key))
        look(R.string.rec_see_sleep)
        sleepPage(rows = 2)
        tap(word(R.string.rec_delete))
        look(R.string.rec_delete_question)
        tap(word(R.string.alarms_delete))
        look(R.string.rec_deleted)
        for ((night, says) in listOf(open to R.string.rec_open_sub, leftOpen to R.string.rec_left_open_sub, cut to R.string.rec_cut_sub, blind to R.string.rec_no_beats)) {
            page(Route.NightRecording(night.key))
            look(says)
            back()
        }
        go(Route.NightRecording(whole.key))
        look(R.string.rec_gone)
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `all nights at the usual text size`() = allNights(1f)

    @Test
    fun `all nights with large text`() = allNights(1.5f)

    /** The phone's largest screen zoom leaves the app 320 dp. This is the least room of all for what changes only with large text. */
    @Test
    fun `all nights in bold a little larger with the screen zoom at its largest`() = allNights(1.15f, width = 320, bold = true)

    @Test
    fun `all nights with the screen zoom and the text at their largest`() = allNights(2f, width = 320)

    @Test
    fun `all nights in English with the largest text and the hours in AM and PM`() = allNights(2f, "en-rUS")

    @Test
    fun `one night at the usual text size`() = oneNight(1f)

    @Test
    fun `one night with large text`() = oneNight(1.5f)

    @Test
    fun `one night in bold a little larger with the screen zoom at its largest`() = oneNight(1.15f, width = 320, bold = true)

    @Test
    fun `one night with the screen zoom and the text at their largest`() = oneNight(2f, width = 320)

    @Test
    fun `one night in English with the largest text and the hours in AM and PM`() = oneNight(2f, "en-rUS")
}
