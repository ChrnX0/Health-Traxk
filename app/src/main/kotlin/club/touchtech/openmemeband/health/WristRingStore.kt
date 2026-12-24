package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.features.WristRing
import kotlinx.coroutines.flow.StateFlow

/** What became of the phone's last alarm on the wrist (`files/phone_alarm.json`, not in backups: it is about this phone). */
internal object WristRingStore {
    private val file = JsonFile("phone_alarm.json")
    val changes: StateFlow<Long> = file.changes

    /** [at] is when the phone began to ring, in seconds. */
    data class Last(val at: Long, val end: WristRing)

    fun last(context: Context): Last? {
        val root = file.read(context)
        val end = WristRing.entries.firstOrNull { it.name == root.optString("end") } ?: return null
        return Last(root.optLong("at"), end)
    }

    fun keep(context: Context, at: Long, end: WristRing) = file.edit(context) { it.put("at", at).put("end", end.name) }
}
