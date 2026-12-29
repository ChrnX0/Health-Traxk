package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.LocalDate
import java.time.ZonedDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pages of the CPAP in all that they can say: no text cut, torn or covered, and nothing to tap that a screen reader has no words for. */
class WholeCpapTest : RealCpap() {
    private val found = mutableListOf<String>()

    @After
    fun clockBack() {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "24")
    }

    private fun word(@StringRes text: Int, vararg with: Any) = activity.getString(text, *with).replace('\u00a0', ' ').replace("\uFEFF", "")

    /** Looks at the screen once it says [text]. */
    private fun look(@StringRes text: Int, vararg with: Any) = lookFor(word(text, *with))

    private fun lookFor(says: String) {
        assertSees(says)
        // The dots of a long password go on past the edge of its field.
        (badTexts() + unreadTexts()).filterNot { '•' in it }.forEach { found += "with '$says' it $it" }
        unnamed().forEach { found += "with '$says' there is no name for $it" }
        scraps().forEach { found += "with '$says' a screen reader $it" }
    }

    private fun start(fontScale: Float, language: String, width: Int, bold: Boolean) {
        if (language == "en-rUS") Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        open(language, height = if (width < 384) 18_000 else 9_000, fontScale = fontScale, width = width, bold = bold)
    }

    /** Fills in the sheet that is open. */
    private fun enter(password: String = myAir.password) {
        type(word(R.string.qrc_type_email), myAir.email)
        type(word(R.string.h_import_password), password)
        tap(word(R.string.cpap_enter_do))
    }

    /** From the first look at the page to the account being gone again, with whatever can stand in the way. */
    private fun account(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        myAir.email = "maria.aparecida.fernandes@example.com"
        start(fontScale, language, width, bold)
        go(Route.Cpap)
        tap(word(R.string.ux_how_it_works))
        look(R.string.cpap_note_password)
        tap(word(R.string.cpap_sign_in))
        look(R.string.cpap_enter)
        val ways = listOf<Pair<Int, (Boolean) -> Unit>>(
            R.string.cpap_offline to { myAir.offline = it },
            R.string.cpap_down to { myAir.signInStatus = 503.takeIf { _ -> it } },
            R.string.cpap_locked to { myAir.standing = "LOCKED_OUT".takeIf { _ -> it } },
            R.string.cpap_new_password to { myAir.standing = "PASSWORD_EXPIRED".takeIf { _ -> it } },
            R.string.cpap_unfinished to { myAir.authorizeError = "consent_required".takeIf { _ -> it } },
            R.string.cpap_unreadable to { myAir.authorizeState = "other".takeIf { _ -> it } },
            R.string.cpap_not_kept to { SoftwareKeyStore.broken = it },
        )
        for ((says, happens) in ways) {
            happens(true)
            enter()
            look(says)
            happens(false)
        }
        enter(password = "wrong")
        look(R.string.cpap_refused)
        myAir.wantsCode = true
        enter()
        look(R.string.cpap_code)
        type(word(R.string.traxk_move_code), "000000")
        tap(word(R.string.cpap_confirm))
        look(R.string.cpap_wrong_code)
        type(word(R.string.traxk_move_code), myAir.mailed.last())
        tap(word(R.string.cpap_confirm))
        look(R.string.cpap_none)

        used(ago = 10)
        used(ago = 3, minutes = 611, ahi = 12.4)
        for (ago in listOf(45, 80, 360)) used(ago, minutes = 659, ahi = 10.9)
        myAir.sent = LocalDate.now().minusDays(3).atTime(22, 15).atZone(here).toInstant()
        myAir.wantsCode = false
        readAgain()
        look(R.string.cpap_late)
        myAir.offline = true
        readAgain()
        look(R.string.cpap_offline)
        myAir.offline = false
        myAir.fault = outage(null)
        readAgain()
        look(R.string.cpap_down)
        myAir.fault = outage(ZonedDateTime.now().plusDays(1).withHour(22).withMinute(45))
        readAgain()
        look(R.string.cpap_down)
        myAir.fault = """{"errorType":"badRequest","errorCode":"equipmentNotAssigned"}"""
        readAgain()
        look(R.string.cpap_unfinished)
        myAir.fault = null
        myAir.wantsCode = true
        myAir.forgetPhones()
        readAgain()
        look(R.string.cpap_wants_code)
        myAir.offline = true
        tap(word(R.string.cpap_get_code))
        look(R.string.cpap_offline)
        myAir.offline = false
        myAir.password = "another one"
        tap(word(R.string.band_retry))
        look(R.string.cpap_enter)
        tap(word(R.string.sheet_handle))

        tap(word(R.string.cpap_sign_out))
        look(R.string.cpap_erase)
        myAir.email = "another.person@example.com"
        tap(word(R.string.cpap_sign_in))
        enter()
        look(R.string.cpap_another)
        assertEquals("", found.joinToString("\n"))
    }

    private fun outage(end: ZonedDateTime?) =
        """{"errorType":"serviceUnavailable","errorCode":"x","additionalInfo":{"serverOutage":{${end?.let { """"endTime":${it.toEpochSecond()}""" }.orEmpty()}}}}"""

    private fun pause(kind: String, time: String, ago: Int, seconds: Int?) = at(time, ago, "07:30").let { BreathingEvent(kind, it, seconds?.let { s -> it + s }, seconds) }

    private fun mask(ago: Int, vararg times: String) =
        times.mapIndexed { i, time -> MachineEvent(if (i % 2 == 0) "maskOn" else "maskOff", at(time, ago, "07:30")) }

    /** Opens the page of the night that ended [ago] days ago with all there is to open. */
    private fun night(ago: Int, @StringRes says: Int, events: Boolean = true) {
        go(Route.CpapNight(evening(ago)))
        assertSees(word(says))
        if (events) tap(word(R.string.cpap_each))
        tap(word(R.string.ux_how_it_works))
        assertSees(word(R.string.cpap_note_doctor))
        look(says)
        if (events) heldCharts().forEach { found += "with '${word(says)}' it $it" }
        back()
    }

    /** The nights that say the most and those of which myAir told the least, each on its own page and on the page of the sleep. */
    private fun nights(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        for (ago in 1..5) sleptInStages(ago)
        val every = listOf(
            pause("hypopnea", "23:55", 1, 14), pause("obstructiveApnea", "02:10", 1, 118), pause("centralApnea", "04:05", 1, 11), pause("apnea", "04:50", 1, 75),
            pause("rera", "06:30", 1, 12), pause("flowLimitation", "06:40", 1, null), BreathingEvent("obstructiveApnea", null, null, 20),
        )
        val kept = listOf(
            CpapNight(
                evening(1), usageMinutes = 659, ahi = 12.4, apneas = 10.1, hypopneas = 12.3, apneaSeconds = 3_545, leak = 24.8, maskTimes = 3, score = 100,
                usageScore = 70, leakScore = 20, ahiScore = 5, maskScore = 5, breathing = every, machine = mask(1, "23:50", "03:10", "03:20", "05:15", "05:25", "07:20"),
            ),
            CpapNight(evening(2), usageMinutes = 440, breathing = listOf(pause("hypopnea", "00:35", 2, 14)), machine = mask(2, "23:50")),
            CpapNight(evening(3), usageMinutes = 440, ahi = 0.0, breathing = emptyList(), machine = mask(3, "23:50", "03:20")),
            CpapNight(evening(4), usageMinutes = 440, ahi = 10.5),
            CpapNight(evening(5), ahi = 10.5, machine = mask(5, "23:50", "07:20")),
        )
        app.features.health.store.putCpap(kept)
        start(fontScale, language, width, bold)
        night(1, R.string.cpap_score)
        night(2, R.string.cpap_no_index)
        night(3, R.string.cpap_quiet, events = false)
        night(4, R.string.cpap_untimed, events = false)
        night(5, R.string.cpap_untimed, events = false)
        go(Route.CpapNight(evening(6)))
        look(R.string.cpap_gone)
        back()
        for (ago in 1..5) {
            go(Route.Sleep(LocalDate.now().minusDays(ago.toLong())))
            look(R.string.cpap_see_night)
            back()
        }
        go(Route.SettingsSub(SettingsPage.SYNCED_DATA))
        tap(word(R.string.traxk_delete_action))
        look(R.string.cpap_with_sleep_deleted)
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `the account at the usual text size`() = account(1f)

    @Test
    fun `the account with large text`() = account(1.5f)

    /** The phone's largest screen zoom leaves the app 320 dp. This is the least room of all for what changes only with large text. */
    @Test
    fun `the account in bold a little larger with the screen zoom at its largest`() = account(1.15f, width = 320, bold = true)

    @Test
    fun `the account with the screen zoom and the text at their largest`() = account(2f, width = 320)

    @Test
    fun `the account in English with the largest text and the hours in AM and PM`() = account(2f, "en-rUS")

    @Test
    fun `the nights at the usual text size`() = nights(1f)

    @Test
    fun `the nights with large text`() = nights(1.5f)

    @Test
    fun `the nights in bold a little larger with the screen zoom at its largest`() = nights(1.15f, width = 320, bold = true)

    @Test
    fun `the nights with the screen zoom and the text at their largest`() = nights(2f, width = 320)

    @Test
    fun `the nights in English with the largest text and the hours in AM and PM`() = nights(2f, "en-rUS")
}
