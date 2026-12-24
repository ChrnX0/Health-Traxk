package club.touchtech.openmemeband.ui.alerts

import android.app.Application
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.DeletedVibration
import club.touchtech.openmemeband.features.ListEdit
import club.touchtech.openmemeband.features.VibrationPreset
import club.touchtech.openmemeband.features.VibrationStatus
import club.touchtech.openmemeband.protocol.features.VibrationSegment
import club.touchtech.openmemeband.ui.band.BandMessage
import club.touchtech.openmemeband.ui.band.BandScreenViewModel
import club.touchtech.openmemeband.ui.band.undoable
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** The band's vibrations, for their list and for the rhythm editor. How each change ended is said in a message. */
class VibrationsViewModel(application: Application) : BandScreenViewModel(application) {
    private val vibrations = hub.vibrations
    val settings = vibrations.settings
    val status = vibrations.status
    val rhythms = vibrations.rhythms

    private val _saved = MutableStateFlow(false)

    /** A new rhythm is on the band and nobody was told yet: the editor closes, and the list says so. */
    val saved: StateFlow<Boolean> = _saved.asStateFlow()

    init {
        viewModelScope.launch {
            vibrations.deleted.collect { gone ->
                say(if (gone.rhythm == null) BandMessage(R.string.vib_deleted) else undoable(R.string.vib_deleted) { restore(gone) })
            }
        }
    }

    fun refresh() = vibrations.refresh()

    fun saySaved() {
        _saved.value = false
        say(R.string.vib_saved)
    }

    /** Whether [name] is another vibration's: not the one called [except], nor one with this very [rhythm]. */
    fun taken(name: String, except: String? = null, rhythm: List<VibrationSegment>? = null) = vibrations.taken(name, except, rhythm)

    /** Plays [rhythm] on the wrist. False, with a message, when the band is out of reach. */
    fun play(rhythm: List<VibrationSegment>): Boolean = vibrations.play(rhythm).also(::orSayWhy)

    fun playStored(eventType: Int, id: Int) = orSayWhy(vibrations.playStored(eventType, id))

    fun stop() {
        vibrations.stop()
    }

    private fun orSayWhy(sent: Boolean) {
        if (!sent) say(R.string.band_not_connected)
    }

    fun choose(eventType: Int, preset: VibrationPreset) = change(ListEdit.SAVE) { vibrations.choose(eventType, preset) }

    fun choose(eventType: Int, name: String) = change(ListEdit.SAVE) { vibrations.choose(eventType, name) }

    fun chooseStored(eventType: Int, id: Int) = change(ListEdit.SAVE) { vibrations.chooseStored(eventType, id) }

    fun create(name: String, rhythm: List<VibrationSegment>, eventType: Int?) =
        change(ListEdit.SAVE, done = { _saved.value = true }) { vibrations.create(name, rhythm, eventType) }

    fun rename(id: Int, name: String) = change(ListEdit.SAVE) { vibrations.rename(id, name) }

    fun delete(id: Int) = change(ListEdit.DELETE) { vibrations.delete(id) }

    private fun restore(gone: DeletedVibration) = change(ListEdit.RESTORE, done = { say(R.string.vib_restored) }) { vibrations.restore(gone) }

    /** Drops a rhythm that is only on the phone. */
    fun forget(name: String) {
        val rhythm = rhythms.value[name] ?: return
        vibrations.forget(name)
        say(undoable(R.string.vib_deleted) { vibrations.keep(name, rhythm) })
    }

    fun full() = say(R.string.vib_full)

    /** Runs [ask] and then [done], or says why the band didn't change, with a way to try again. */
    private fun change(edit: ListEdit, done: () -> Unit = {}, ask: () -> Deferred<VibrationStatus>?) {
        val end = ask() ?: return say(if (link.value is LinkState.Connected) R.string.vib_saving else R.string.band_not_connected)
        fun failed(@StringRes why: Int) = say(BandMessage(why, action = R.string.band_retry, about = R.string.vib_title, onAction = { change(edit, done, ask) }))
        viewModelScope.launch {
            when (end.await()) {
                VibrationStatus.IDLE -> done()
                VibrationStatus.FULL -> full()
                VibrationStatus.REFUSED -> failed(R.string.band_change_refused)
                VibrationStatus.NO_ANSWER -> failed(edit.unanswered)
                else -> failed(R.string.vib_not_saved)
            }
        }
    }
}
