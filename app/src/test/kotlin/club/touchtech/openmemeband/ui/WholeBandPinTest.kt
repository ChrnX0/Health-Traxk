package club.touchtech.openmemeband.ui

import android.provider.Settings
import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.BandPins
import club.touchtech.openmemeband.features.PinEdit
import club.touchtech.openmemeband.features.SettingOutcome
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.Tab
import org.junit.Test

/** The PIN of the band is read whole at any text size: its card, the window where it is typed, the questions, and all that they say of a change. */
class WholeBandPinTest : WholeTexts() {
    private val memory get() = app.features.settingMemory

    /** What is wrong at each of the places looked at. */
    private val found = mutableListOf<String>()

    /** Looks at the screen once it says [text]. */
    private fun look(@StringRes text: Int) {
        val says = told(text).substringBefore('%')
        assertSees(says)
        still().forEach { found += "with '$says' it $it" }
    }

    /** The [last] thing done with the PIN ended like that, at an hour that takes the most room. */
    private fun done(last: PinEdit, how: SettingOutcome) {
        memory.sent(BandPins.KEY, before = null, after = last.name)
        memory.ended(BandPins.KEY, how)
    }

    /** The page of a band that has a PIN or not, and that nothing was done with yet. */
    private fun page(pin: Boolean) {
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "12")
        memory.clearChanges()
        band.lock.value = if (pin) BandPreferences.withPin() else BandPreferences.LOCK
        go(Route.DisplayLock)
        assertSees(told(if (pin) R.string.pin_has else R.string.pin_none))
    }

    /** All that was found since the last time. */
    private fun all() = found.toList().also { found.clear() }

    @Test
    fun `the card, whatever the band has and however a change ended`() {
        aDay()
        atEverySize {
            page(pin = false)
            tap(told(R.string.ux_how_it_works))
            look(R.string.pin_how_wrong)
            done(PinEdit.CREATE, SettingOutcome.KEPT_OTHER)
            look(R.string.pin_still_none)
            done(PinEdit.CREATE, SettingOutcome.REFUSED)
            look(R.string.pin_refused)
            done(PinEdit.CREATE, SettingOutcome.CONFIRMED)
            band.lock.value = BandPreferences.withPin()
            look(R.string.pin_test)
            done(PinEdit.REMOVE, SettingOutcome.KEPT_OTHER)
            look(R.string.pin_still_there)
            band.lock.value = BandPreferences.withPin(locked = true)
            look(R.string.pin_locked)
            done(PinEdit.CHANGE, SettingOutcome.NO_REPLY)
            look(R.string.pin_which)
            go(Tab.BAND)
            tap(told(R.string.control_group_screen))
            look(R.string.pin_which)
            all()
        }
    }

    @Test
    fun `the window where it is typed`() {
        aDay()
        atEverySize {
            page(pin = true)
            val button = told(R.string.pin_change)
            tap(button)
            look(R.string.pin_sheet_kept)
            type(told(R.string.pin_field), "731904")
            type(told(R.string.pin_field_again), "731905")
            look(R.string.pin_differ)
            type(told(R.string.pin_field_again), "731904")
            band.deafTo += "2/21"
            tap(button)
            look(R.string.control_sending)
            memory.ended(BandPins.KEY, SettingOutcome.NO_REPLY)
            look(R.string.pin_which)
            band.disconnect()
            look(R.string.band_not_connected)
            band.deafTo -= "2/21"
            tap(told(R.string.sheet_handle))
            all()
        }
    }

    @Test
    fun `the questions before it is taken away`() {
        aDay()
        atEverySize {
            page(pin = true)
            tap(told(R.string.pin_remove))
            look(R.string.pin_remove_ask)
            band.lock.value = BandPreferences.withPin(locked = true)
            look(R.string.pin_remove_ask_locked)
            tap(told(R.string.cancel))
            all()
        }
    }

    @Test
    fun `what the history says was done with it`() {
        aDay()
        atEverySize {
            page(pin = true)
            val ends = listOf(PinEdit.CREATE to SettingOutcome.KEPT_OTHER, PinEdit.CHANGE to SettingOutcome.NO_REPLY, PinEdit.REMOVE to SettingOutcome.REFUSED)
            for ((edit, how) in ends) done(edit, how)
            go(Route.ControlHistory)
            look(R.string.pin_still_none)
            look(R.string.pin_refused)
            all()
        }
    }

    @Test
    fun `the page of another band, with a switch in its place`() = wholeAtEverySize(Route.DisplayLock, "Defina o PIN na pulseira.", model = SimulatedBand.ANOTHER)
}
