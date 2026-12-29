package club.touchtech.openmemeband.ui

import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BundledApp
import club.touchtech.openmemeband.features.BundledApps
import club.touchtech.openmemeband.features.carriedApps
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.TvBandApp
import club.touchtech.openmemeband.tv.TvTrouble
import club.touchtech.openmemeband.ui.nav.Route
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of the TVs, and each step of pairing one, in all that they can say: no text cut, torn or covered, and nothing to tap that a screen reader has no words for. */
class WholeTvTest : RealTv() {
    private val found = mutableListOf<String>()

    @After
    fun forgetWhatIsCarried() {
        carriedApps.remove(BundledApps.TV_ASSET)
    }

    private fun word(@StringRes text: Int, vararg with: Any) = activity.getString(text, *with).replace('\u00a0', ' ').replace("\uFEFF", "")

    /** Looks at the screen once it says [text]. */
    private fun look(@StringRes text: Int, vararg with: Any) = lookFor(word(text, *with))

    private fun lookFor(says: String) {
        assertSees(says)
        (badTexts() + unreadTexts()).forEach { found += "with '$says' it $it" }
        unnamed().forEach { found += "with '$says' there is no name for $it" }
    }

    private fun start(fontScale: Float, language: String, width: Int, bold: Boolean) =
        open(language, height = if (width < 384) 14_000 else 7_000, fontScale = fontScale, width = width, bold = bold)

    private fun codeOf(tv: SimulatedTv): String {
        assertTrue("no code", await { tv.code != null })
        return tv.code!!
    }

    /** From the first look at the page to a TV that is paired, past all that may keep it from that. */
    private fun pairing(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        start(fontScale, language, width, bold)
        go(Route.TvRemote)
        look(R.string.tv_intro)
        tap(word(R.string.ux_how_it_works))
        look(R.string.tv_how_unseen, word(R.string.control_testing))
        house.barred = TvTrouble.PERMISSION
        tap(word(R.string.tv_pair))
        look(R.string.tv_permission_sub)
        house.barred = TvTrouble.NO_NETWORK
        look(R.string.tv_no_wifi_sub)
        house.barred = null
        look(R.string.tv_none_yet)

        val field = word(R.string.tv_address_field)
        tap(word(R.string.tv_by_hand))
        look(R.string.tv_address_sub)
        type(field, "192.168.100.200")
        tap(word(R.string.going_continue))
        look(R.string.tv_not_away_typed)
        house.putOther("192.168.100.201")
        type(field, "192.168.100.201")
        tap(word(R.string.going_continue))
        look(R.string.tv_not_a_tv_sub)

        tap(word(R.string.tv_by_search))
        house.announce(FoundTv(NAME, "192.168.0.20", null))
        tap(NAME)
        look(R.string.tv_not_away_found)
        val slow = CountDownLatch(1)
        house.slow = slow
        val sala = tv(NAME, "192.168.0.20")
        tap(NAME)
        look(R.string.tv_asking_sub)
        slow.countDown()
        look(R.string.tv_code_hint)
        val code = codeOf(sala)
        type(word(R.string.traxk_move_code), "%02X".format((code.take(2).toInt(16) + 1) and 0xFF) + code.drop(2))
        look(R.string.tv_code_wrong)
        sala.hangUp()
        type(word(R.string.traxk_move_code), code)
        look(R.string.tv_not_code_found)
        SoftwareKeyStore.broken = true
        tap(NAME)
        look(R.string.tv_not_kept_sub)
        SoftwareKeyStore.broken = false
        tap(NAME)
        look(R.string.tv_code_sub)
        type(word(R.string.traxk_move_code), codeOf(sala))
        look(R.string.tv_on)
        assertEquals("", found.joinToString("\n"))
    }

    /** Two TVs with long names, all that can happen to them, and the app on the band before it is there, and when this one has a newer version of it. */
    private fun paired(fontScale: Float, language: String = "pt-rBR", width: Int = 384, bold: Boolean = false) {
        carriedApps[BundledApps.TV_ASSET] = Result.success(BundledApp(BundledApps.TV_ASSET, AppFile(TvBandApp.APP, "TV", "10.10.10", 1010)))
        start(fontScale, language, width, bold)
        val quarto = tv("Google TV do quarto dos hóspedes", "192.168.0.21")
        val sala = tv(NAME, "192.168.0.20")
        paired(quarto, "Google TV do quarto dos hóspedes", "192.168.0.21")
        go(Route.TvRemote)
        look(R.string.tv_pair_other)
        back()
        paired(sala, NAME, "192.168.0.20")
        go(Route.TvRemote)
        look(R.string.tv_on)
        sala.turn(false)
        look(R.string.tv_off)
        tap(word(R.string.tv_pair_other))
        look(R.string.tv_known)
        tap(word(R.string.cancel))
        tap(word(R.string.tv_remove, NAME))
        look(R.string.tv_remove_q, NAME)
        tap(word(R.string.cancel))
        house.barred = TvTrouble.PERMISSION
        look(R.string.tv_permission_sub)
        house.barred = TvTrouble.NO_NETWORK
        look(R.string.tv_no_wifi_sub)
        house.barred = null
        sala.unplug()
        app.features.tv.remote.rest()
        tap(NAME)
        look(R.string.tv_away_sub)
        look(R.string.tv_no_answer)
        sala.plug()
        sala.forgetPhones()
        tap(word(R.string.band_retry))
        look(R.string.tv_pair_again_sub)
        look(R.string.tv_refused)
        band.connect()
        look(R.string.tv_install_body)
        band.apps += SimulatedBand.QuickApp(TvBandApp.APP, "TV")
        app.features.files.refresh()
        look(R.string.tv_update_sub)
        look(R.string.tv_app_remove_sub)
        tap(word(R.string.qrc_remove))
        look(R.string.tv_app_remove_q)
        tap(word(R.string.cancel))
        band.disconnect()
        look(R.string.tv_needs_band)
        assertEquals("", found.joinToString("\n"))
    }

    @Test
    fun `pairing at the usual text size`() = pairing(1f)

    @Test
    fun `pairing with large text`() = pairing(1.5f)

    /** The phone's largest screen zoom leaves the app 320 dp. This is the least room of all for what changes only with large text. */
    @Test
    fun `pairing in bold a little larger with the screen zoom at its largest`() = pairing(1.15f, width = 320, bold = true)

    @Test
    fun `pairing with the screen zoom and the text at their largest`() = pairing(2f, width = 320)

    @Test
    fun `pairing in English with the text at its largest`() = pairing(2f, "en-rUS")

    @Test
    fun `the TVs at the usual text size`() = paired(1f)

    @Test
    fun `the TVs with large text`() = paired(1.5f)

    @Test
    fun `the TVs in bold a little larger with the screen zoom at its largest`() = paired(1.15f, width = 320, bold = true)

    @Test
    fun `the TVs with the screen zoom and the text at their largest`() = paired(2f, width = 320)

    @Test
    fun `the TVs in English with the text at its largest`() = paired(2f, "en-rUS")

    private companion object {
        const val NAME = "Televisão da sala de estar do apartamento"
    }
}
