package club.touchtech.openmemeband.features

import androidx.annotation.StringRes
import club.touchtech.openmemeband.R
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/** The lists the band keeps, as the history of changes names them. */
object BandListKeys {
    const val ALARMS = "list_alarms"
    const val TASKS = "list_tasks"
    const val CLOCKS = "list_clocks"
    const val VIBRATIONS = "list_vibrations"
    const val REPLIES = "list_replies"
    const val SOS = "list_sos"
    const val DAYS_OFF = "list_days_off"
    const val CITIES = "list_cities"

    /** Only whether they work is kept of these. */
    const val FACE_STYLE = "face_style"
    const val USAGE = "usage_record"
    const val PHOTO_FACE = "photo_face"
    const val FACE_BACK = "face_back"
}

/** What was done to an entry of a list, and what to say when the band doesn't answer. */
enum class ListEdit(@StringRes val unanswered: Int) {
    SAVE(R.string.band_save_no_answer),
    DELETE(R.string.band_delete_no_answer),
    RESTORE(R.string.band_restore_no_answer),
}

/** Why the band didn't take a change. */
enum class BandRefusal { REFUSED, FULL }

/** How the band says no about one of the lists it keeps: to reading it, and to changing it. */
class ListAnswers {
    private val _readRefused = MutableStateFlow(false)

    /** The last request for the list was refused, so what the band holds is unknown. */
    val readRefused: StateFlow<Boolean> = _readRefused.asStateFlow()

    private val _refusals = MutableSharedFlow<BandRefusal>(extraBufferCapacity = 4)

    /** Emits each time the band turns down a change. */
    val refusals: SharedFlow<BandRefusal> = _refusals.asSharedFlow()

    /** The list was last asked for by a screen that keeps itself in step: an answer with nothing new isn't worth a line in the log. */
    @Volatile var routine = false
        private set

    @Volatile private var askedHere = false
    @Volatile private var everGiven = false

    /** Asking once more can bring something new: the band has given the list, on this connection or, if it was asked in vain on this one, before. */
    val worthAsking: Boolean get() = askedHere && everGiven

    /** The list is about to be asked for. */
    fun asked(routine: Boolean = false) {
        this.routine = routine
        askedHere = true
        if (!routine) _readRefused.value = false
    }

    /** The list came. */
    fun given() {
        everGiven = true
        _readRefused.value = false
    }

    fun onDisconnected() {
        askedHere = false
        _readRefused.value = false
    }

    fun readRefused() {
        _readRefused.value = true
    }

    fun refused(why: BandRefusal = BandRefusal.REFUSED) {
        _refusals.tryEmit(why)
    }
}
