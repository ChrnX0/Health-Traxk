package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronReader
import club.touchtech.openmemeband.omron.OmronStep
import club.touchtech.openmemeband.omron.OmronTrouble
import club.touchtech.openmemeband.omron.OmronWatch
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.omron.AloneSteps
import club.touchtech.openmemeband.ui.omron.OmronAlone
import club.touchtech.openmemeband.ui.omron.OmronTroubleBanner
import club.touchtech.openmemeband.ui.omron.OmronVisit
import club.touchtech.openmemeband.ui.omron.pick
import club.touchtech.openmemeband.ui.omron.why
import club.touchtech.openmemeband.ui.theme.OpenMemeBandTheme
import java.time.LocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pages of the scale and of the monitor in all that they can say: no text cut, torn or covered, and nothing to tap that a screen reader has no words for. */
class WholeOmronTest : RealOmron() {
    private val found = mutableListOf<String>()

    @After
    fun clockBack() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun plain(text: String) = text.replace('\u00a0', ' ').replace("\uFEFF", "")

    private fun word(@StringRes text: Int, vararg with: Any) = plain(activity.getString(text, *with))

    /** Looks at the screen once it says [text]. */
    private fun look(@StringRes text: Int, vararg with: Any) = lookFor(word(text, *with))

    private fun lookFor(says: String) {
        assertSees(says)
        (badTexts() + unreadTexts()).forEach { found += "with '$says' it $it" }
        unnamed().forEach { found += "with '$says' there is no name for $it" }
    }

    private fun start(fontScale: Float, language: String, width: Int, bold: Boolean, height: Int = if (width < 384) 18_000 else 9_000) {
        if (language == "en-rUS") Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        open(language, height = height, fontScale = fontScale, width = width, bold = bold)
    }

    /**
     * What the two people of [device] measured, this month and the one before, in the longest numbers that its display has. In the scale the first of each is of a year ahead,
     * and the third is the one that it says no to.
     */
    private fun measure(device: PretendOmron) = (0..1).forEach { person ->
        val before = today("00:01").minusDays(40)
        if (device === scale) {
            for (at in listOf(LocalDateTime.now().plusYears(1), before, before.plusMinutes(1), today("00:02"))) scale.weigh(person, at, 149.9, fat = 58.9, muscle = 41.8, visceral = 30, bmr = 3_998, bmi = 48.8)
        } else {
            for (at in listOf(before, today("00:02"))) monitor.press(person, at, 259, 214, 180, moved = true, irregular = true, cuffWell = false, wristWell = false)
        }
    }

    /** From the first look at the page of [device] to the device being forgotten again. */
    private fun visit(device: PretendOmron) {
        val model = device.model
        go(Route.Omron(model))
        tap(word(R.string.ux_how_it_works))
        look(R.string.omron_note_unseen)
        tap(word(R.string.omron_pair))
        look(R.string.omron_step_accept)
        tap(word(R.string.omron_search))
        look(model.pick(R.string.omron_looking_scale, R.string.omron_looking_monitor))
        measure(device)
        hold(device)
        look(R.string.omron_who)
        tap(word(R.string.omron_user, 1))
        look(R.string.omron_over_time)

        // The second time it is known here, and pressing its button is enough.
        tap(word(R.string.omron_you))
        look(R.string.omron_person)
        tap(word(R.string.omron_search))
        press(device)
        look(R.string.omron_who)
        tap(word(R.string.omron_user, 2))
        look(R.string.omron_change_do)
        tap(word(R.string.cancel))
        tap(word(R.string.sheet_handle))

        val figure = if (device === scale) "149" else "259/214"
        val row = nodes().map(::words).first { figure in it && it.startsWith(word(R.string.h_today)) && it != figure }
        tap(row)
        look(R.string.omron_delete)
        tap(word(R.string.omron_delete))
        look(R.string.alarms_delete)
        tap(word(R.string.cancel))
        tap(word(R.string.sheet_handle))

        tap(word(R.string.cpap_read_now))
        look(R.string.omron_not_found)
        tap(word(R.string.omron_forget))
        look(R.string.omron_forget_question)
        tap(word(R.string.omron_forget_do))
        look(R.string.omron_pair)
        back()
    }

    private fun visits(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        start(fontScale, language, width, bold)
        scale.clockSet = false
        scale.mishap = { word -> Mishap.REFUSAL.takeIf { word == "read 0300 32" } }
        monitor.clock = LocalDateTime.now().minusDays(400)
        visit(scale)
        val yesterday = at("22:50", back = 1)
        store.putExternal(listOf(ExternalRow("a", "pressure", yesterday, yesterday, null, 128.0, 82.0, app = "jp.co.omron.healthcare.omron_connect")), 1)
        visit(monitor)
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `at the usual text size`() = visits(1f)

    @Test
    fun `with large text`() = visits(1.5f)

    /** The phone's largest screen zoom leaves the app 320 dp. This is the least room of all for what changes only with large text. */
    @Test
    fun `in bold a little larger with the screen zoom at its largest`() = visits(1.15f, width = 320, bold = true)

    @Test
    fun `with the screen zoom and the text at their largest`() = visits(2f, width = 320)

    @Test
    fun `in English with the largest text and the hours in AM and PM`() = visits(2f, "en-rUS")

    /** One under the other, with no device to bring each of them about: some come only on phones of years ago. */
    @Test
    fun `all that can stand in the way, and each step of a visit`() {
        for ((size, width, bold) in listOf(Triple(1f, 384, false), Triple(1.5f, 384, false), Triple(1.15f, 320, true), Triple(2f, 320, false))) for (language in listOf("pt-rBR", "en-rUS")) {
            start(size, language, width, bold, height = 40_000)
            activity.setContent {
                OpenMemeBandTheme(reduceMotion = true) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (model in OmronModel.entries) for (pairing in listOf(true, false)) {
                            OmronTrouble.entries.forEach { OmronTroubleBanner(it, it.why(model, name = "HEM-7155T-EBK".takeIf { pairing }, pairing = pairing)) }
                            listOf(OmronStep.Looking, OmronStep.Connecting, OmronStep.Reading(99, 100)).forEach { OmronVisit(it, model, pairing, onLeave = {}) }
                        }
                        OmronTroubleBanner(OmronTrouble.NOT_ALLOWED, stringResource(R.string.omron_not_allowed_place))
                    }
                }
            }
            look(R.string.omron_not_allowed_place)
            dropScreen()
        }
        assertEquals("", found.joinToString("\n"))
    }

    /** Where the app may not show notifications, and before any real device has done it: then each of them has the most to say. */
    @Test
    fun `each way in which reading by itself can stand`() {
        val on = OmronReader.State(paired = true, person = 0, alone = true)
        val ways = listOf(
            Triple(R.string.omron_alone_off, on.copy(alone = false), OmronWatch.State()),
            Triple(R.string.omron_alone_waits, on, OmronWatch.State(listening = true)),
            Triple(null, on, OmronWatch.State(again = System.currentTimeMillis())),
            Triple(R.string.omron_alone_reads, on.copy(step = OmronStep.Reading(99, 100)), OmronWatch.State(listening = true)),
            Triple(R.string.omron_alone_pair, on.copy(trouble = OmronTrouble.BOND_LOST), OmronWatch.State()),
            Triple(R.string.omron_alone_asks, on.copy(trouble = OmronTrouble.ASKS), OmronWatch.State()),
            Triple(R.string.omron_alone_no_bluetooth, on, OmronWatch.State(trouble = OmronTrouble.BLUETOOTH_OFF)),
            Triple(R.string.omron_alone_not_allowed, on, OmronWatch.State(trouble = OmronTrouble.NOT_ALLOWED)),
            Triple(R.string.omron_alone_tries, on.copy(missedAt = at("08:50")), OmronWatch.State(trouble = OmronTrouble.NO_SEARCH)),
        )
        for ((size, width, bold) in listOf(Triple(1f, 384, false), Triple(1.5f, 384, false), Triple(1.15f, 320, true), Triple(2f, 320, false))) for (language in listOf("pt-rBR", "en-rUS")) {
            start(size, language, width, bold, height = 18_000)
            activity.setContent {
                OpenMemeBandTheme(reduceMotion = true) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((_, state, watch) in ways) OmronAlone(state, watch, proven = false, told = false, AloneSteps({}, {}, {}))
                    }
                }
            }
            for ((says) in ways) if (says != null) assertSees(word(says))
            look(R.string.omron_alone_missed)
            dropScreen()
        }
        assertEquals("", found.joinToString("\n"))
    }
}
