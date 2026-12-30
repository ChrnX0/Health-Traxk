package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.intake.Intake
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the person noted as they had it: coffee, drink, meal, medicine, with the time. In `files/intake.json`, which app backups include.
 * Writes are of the whole file, which stays small: a few short lines a day.
 */
internal object IntakeStore {
    private val file = JsonFile("intake.json")
    val changes: StateFlow<Long> = file.changes

    private val entries = file.kept { root ->
        root.objects(JsonFile.LIST) { o ->
            val kind = IntakeKind.of(o.getString("kind")) ?: return@objects null
            Intake(o.getLong("id"), kind, o.getLong("at"), o.optInt("count", 1).coerceAtLeast(1), o.optString("name"))
        }.sortedBy { it.at }
    }

    /** Oldest first. */
    fun all(context: Context): List<Intake> = entries(context)

    fun between(context: Context, from: Long, to: Long): List<Intake> = all(context).filter { it.at in from until to }

    /** Saves a new one and gives it back with its id, by which it can be changed or taken away. */
    fun add(context: Context, kind: IntakeKind, at: Long, count: Int = 1, name: String = ""): Intake {
        lateinit var added: Intake
        change(context) { list ->
            // Two in the same millisecond, as from one sentence, must not share it.
            val id = maxOf(System.currentTimeMillis(), (list.maxOfOrNull { it.id } ?: 0) + 1)
            added = Intake(id, kind, at, count, name.trim())
            list + added
        }
        return added
    }

    /** Saves [one] under its own id, over what had it: for what may be told twice, or changed where it was told. */
    fun put(context: Context, one: Intake) = change(context) { list -> list.filterNot { it.id == one.id } + one }

    /** Changes the one of [id] as it is now, not as a page had it: two taps before the page is drawn again are two changes. */
    fun update(context: Context, id: Long, what: (Intake) -> Intake) = change(context) { list -> list.map { if (it.id == id) what(it) else it } }

    fun remove(context: Context, ids: Set<Long>) = change(context) { list -> list.filterNot { it.id in ids } }

    fun countRange(context: Context, times: LongRange): Int = all(context).count { it.at in times }

    fun deleteRange(context: Context, times: LongRange): Int {
        val gone = all(context).filter { it.at in times }.mapTo(HashSet()) { it.id }
        if (gone.isNotEmpty()) {
            remove(context, gone)
            // A copy set aside before may hold them too.
            file.forgetDamaged(context)
        }
        return gone.size
    }

    private fun change(context: Context, what: (List<Intake>) -> List<Intake>) = file.edit(context) { root ->
        val before = root.objects(JsonFile.LIST) { o ->
            val kind = IntakeKind.of(o.getString("kind")) ?: return@objects null
            Intake(o.getLong("id"), kind, o.getLong("at"), o.optInt("count", 1), o.optString("name"))
        }
        val list = JSONArray()
        what(before).sortedBy { it.at }.forEach {
            list.put(JSONObject().put("id", it.id).put("kind", it.kind.key).put("at", it.at).put("count", it.count).put("name", it.name))
        }
        root.put(JsonFile.LIST, list)
    }
}
