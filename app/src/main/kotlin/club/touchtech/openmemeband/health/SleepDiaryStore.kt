package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.protocol.discovery.Habits
import kotlin.math.abs
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local 10-second morning sleep diary keyed by wake-up epoch day (`LocalDate.toEpochDay()`): all that was said of a
 * morning, in the quick card of the Sleep screen as in the longer diary.
 * Stored separately from raw band data (`files/sleep_diary.json`) and included in app backups.
 */
internal object SleepDiaryStore {
    enum class Factor(val key: String) {
        CAFFEINE("caffeine"),
        LATE_WORKOUT("late_workout"),
        STRESS("stress"),
        SCREEN("screen"),
        TRAVEL("travel"),
        ILLNESS("illness"),
        SHIFT_WORK("shift_work"),
        ATYPICAL("atypical"),
        ALCOHOL("alcohol"),
        NOISE("noise"),
        NAP("nap"),
    }

    /** What makes a day no usual one. */
    internal val ATYPICAL_KEYS = setOf(
        Factor.TRAVEL.key,
        Factor.ILLNESS.key,
        Factor.SHIFT_WORK.key,
        Factor.ATYPICAL.key,
    )

    /** Before a tag in the person's own words, among the [Entry.factors]. */
    const val OWN = "own:"

    private val EVERY = Factor.entries.map { it.key }.toSet()

    /** Those that the quick card always has in sight. */
    private val COMMON = setOf(Factor.CAFFEINE.key, Factor.LATE_WORKOUT.key, Factor.TRAVEL.key, Factor.SHIFT_WORK.key, Factor.ATYPICAL.key)

    data class Entry(
        /** Null when the person didn't answer: a grade nobody gave would weigh on every comparison. */
        val quality: Int? = null,
        /** How one woke up. The quick card asks it in three answers: [Waking]. */
        val energy: Int? = null,
        /** The key of each [Factor], and each tag in the person's own words after [OWN]. */
        val factors: Set<String> = emptySet(),
        val note: String = "",
        val updatedAt: Long = System.currentTimeMillis(),
        /** Which of them were in sight while this was answered. */
        val asked: Set<String> = EVERY,
    ) {
        val isEmpty: Boolean get() = quality == null && energy == null && factors.isEmpty() && note.isBlank()

        /** The tags in the person's own words. */
        val words: List<String> get() = factors.filter { it.startsWith(OWN) }.map { it.removePrefix(OWN) }.sortedWith(String.CASE_INSENSITIVE_ORDER)

        /** Whether the day had each thing that somebody was asked for. Of what isn't here nobody told: that is no "without". */
        val told: Map<String, Boolean> get() = (asked + factors).associateWith { it in factors }

        /** With the tag [typed]: the factor that the diary has that name for, or a word of one's own, spelled as here or in the [known] factors if it is there. */
        fun tagged(typed: String, known: Iterable<String> = emptyList()): Entry {
            val tag = typed.trim().take(MAX_LETTERS)
            if (tag.isEmpty() || tag.any(Char::isISOControl)) return this
            val key = NAMES[tag.lowercase()]?.key ?: (factors + known).firstOrNull { it.equals(OWN + tag, ignoreCase = true) } ?: (OWN + tag)
            return if (key.startsWith(OWN) && words.size >= MAX_WORDS) this else copy(factors = factors + key)
        }
    }

    /** How one woke up, in the three answers of the quick card: the [energy] that each is in the diary. */
    enum class Waking(val energy: Int) {
        TIRED(2), OKAY(3), RESTED(4);

        companion object {
            /** The answer that [energy], from 1 to 5, belongs to. */
            fun of(energy: Int?): Waking? = energy?.let { if (it < OKAY.energy) TIRED else if (it == OKAY.energy) OKAY else RESTED }
        }
    }

    /** How long a tag of one's own can be, and how many a morning can have. */
    const val MAX_LETTERS = 32
    const val MAX_WORDS = 8

    fun Entry.isAtypicalContext(): Boolean = factors.any { it in ATYPICAL_KEYS }

    private val file = JsonFile("sleep_diary.json")
    val changes: StateFlow<Long> = file.changes

    fun get(context: Context, epochDay: Long): Entry? = all(context)[epochDay]

    private val entries = file.kept { root ->
        buildMap {
            for (key in root.keys()) {
                val day = key.toLongOrNull() ?: continue
                put(day, entry(root, day) ?: continue)
            }
        }
    }

    fun all(context: Context): Map<Long, Entry> {
        adoptQuickNotes(context)
        return entries(context)
    }

    private fun entry(root: JSONObject, day: Long): Entry? {
        val obj = root.optJSONObject(day.toString()) ?: return null
        fun texts(name: String): Set<String> {
            val list = obj.optJSONArray(name) ?: return emptySet()
            return (0 until list.length()).mapNotNull { list.optString(it).takeIf(String::isNotBlank) }.toSet()
        }
        val entry = Entry(
            quality = obj.intOrNull("quality")?.coerceIn(1, 5),
            energy = obj.intOrNull("energy")?.coerceIn(1, 5),
            factors = texts("factors"),
            note = obj.optString("note", ""),
            updatedAt = obj.optLong("updatedAt", 0L),
            asked = texts("asked"),
        )
        if (obj.has("asked")) return entry
        // Earlier versions didn't write it down. What their quick card never had comes from the longer diary, which had it all in sight.
        val longer = entry.energy != null || entry.note.isNotBlank() || !COMMON.containsAll(entry.factors)
        return entry.copy(asked = if (longer) EVERY else COMMON)
    }

    /** An entry with no answer left in it is no entry. */
    private fun put(root: JSONObject, day: Long, entry: Entry) {
        if (entry.isEmpty) {
            root.remove(day.toString())
            return
        }
        root.put(
            day.toString(),
            JSONObject()
                .putOpt("quality", entry.quality?.coerceIn(1, 5))
                .putOpt("energy", entry.energy?.coerceIn(1, 5))
                .put("factors", JSONArray(entry.factors.sorted()))
                .put("asked", JSONArray(entry.asked.sorted()))
                .put("note", entry.note.trim().take(280))
                .put("updatedAt", System.currentTimeMillis()),
        )
    }

    /** Changes one answer of a morning and leaves the others as they are. */
    fun update(context: Context, epochDay: Long, change: (Entry) -> Entry) {
        adoptQuickNotes(context)
        file.edit(context) { root -> put(root, epochDay, change(entry(root, epochDay) ?: Entry(asked = emptySet()))) }
    }

    /** The same while the factors are in sight: those that aren't among the answers are answers too. */
    fun answer(context: Context, epochDay: Long, change: (Entry) -> Entry) = update(context, epochDay) { before ->
        val entry = change(before)
        // A word that was mistyped and taken off is on offer no more, and nobody was ever asked for it.
        entry.copy(asked = entry.asked.filterNot { it.startsWith(OWN) }.toSet() + offered(entries(context) + (epochDay to entry), epochDay))
    }

    /** Adds the tag [typed], spelled as on the other mornings. */
    fun tag(context: Context, epochDay: Long, typed: String) =
        answer(context, epochDay) { entry -> entry.tagged(typed, entries(context).values.flatMap { it.factors }) }

    /** What the quick card has in sight on a morning: the [COMMON] factors, what was told of in the weeks around it, and all that the morning has. */
    fun offered(context: Context, epochDay: Long): Set<String> = offered(all(context), epochDay)

    private fun offered(entries: Map<Long, Entry>, epochDay: Long): Set<String> {
        val near = entries.filterKeys { abs(it - epochDay) <= Habits.REACH_DAYS }.values.flatMap { it.factors }.groupingBy { it }.eachCount()
        val own = near.filterKeys { it.startsWith(OWN) }.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(MAX_WORDS).map { it.key }
        val here = entries[epochDay]?.factors.orEmpty().filter { it.startsWith(OWN) }
        return (EVERY.filter { it in COMMON || it in near } + (own + here).distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)).toSet()
    }

    /**
     * The quick answers on the Sleep screen used to be kept apart from this diary, so what was said there of a night
     * counted for nothing here, and stayed when the diary was deleted. They are moved in once, and again after an old
     * backup is restored. The diary's own answers win.
     */
    private fun adoptQuickNotes(context: Context) {
        val notes = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        val old = notes.all.filterKeys { key -> listOf(RATING, ATYPICAL, QUALITY, TAGS).any(key::startsWith) }
        if (old.isEmpty()) return
        file.edit(context) { root ->
            val known = entries(context).values.flatMapTo(LinkedHashSet()) { it.factors }
            old.entries.groupBy { it.key.substringAfterLast('_').toLongOrNull() }.toList().sortedBy { it.first }.forEach { (day, answers) ->
                if (day == null) return@forEach
                val entry = answers.fold(entry(root, day) ?: Entry(asked = emptySet())) { entry, (key, value) ->
                    when {
                        key.startsWith(RATING) -> entry.copy(energy = entry.energy ?: Waking.entries.firstOrNull { it.name == value }?.energy)
                        key.startsWith(QUALITY) -> entry.copy(quality = entry.quality ?: QUICK_QUALITY[value], asked = entry.asked + COMMON)
                        key.startsWith(ATYPICAL) -> if (value == true) entry.copy(factors = entry.factors + Factor.ATYPICAL.key, asked = entry.asked + COMMON) else entry
                        else -> (value as? Set<*>)?.filterIsInstance<String>().orEmpty().sorted().fold(entry.copy(asked = entry.asked + COMMON)) { told, tag -> told.tagged(tag, known) }
                    }
                }
                known += entry.factors
                put(root, day, entry)
            }
        }
        notes.edit().apply { old.keys.forEach(::remove) }.commit()
    }

    private const val RATING = "rating_"
    private const val ATYPICAL = "atypical_"
    private const val QUALITY = "quality_"
    private const val TAGS = "tags_"
    private val QUICK_QUALITY = mapOf("POOR" to 2, "FAIR" to 3, "GOOD" to 4)

    /** What the diary calls each factor in both languages, and what the quick card of earlier versions did, which saved the words themselves. */
    private val NAMES = mapOf(
        "late caffeine" to Factor.CAFFEINE, "cafeína tarde" to Factor.CAFFEINE,
        "late workout" to Factor.LATE_WORKOUT, "treino tarde" to Factor.LATE_WORKOUT,
        "evening workout" to Factor.LATE_WORKOUT, "treino à noite" to Factor.LATE_WORKOUT,
        "stress" to Factor.STRESS, "estresse" to Factor.STRESS,
        "late screen" to Factor.SCREEN, "tela à noite" to Factor.SCREEN,
        "travel" to Factor.TRAVEL, "viagem" to Factor.TRAVEL,
        "illness" to Factor.ILLNESS, "doença" to Factor.ILLNESS,
        "shift change" to Factor.SHIFT_WORK, "mudança de turno" to Factor.SHIFT_WORK,
        "atypical night" to Factor.ATYPICAL, "noite atípica" to Factor.ATYPICAL,
        "alcohol" to Factor.ALCOHOL, "álcool" to Factor.ALCOHOL,
        "noise" to Factor.NOISE, "barulho" to Factor.NOISE,
        "daytime nap" to Factor.NAP, "cochilo" to Factor.NAP,
    )

    /** What the longer diary says of a morning. */
    fun save(context: Context, epochDay: Long, entry: Entry) = answer(context, epochDay) { entry }

    fun delete(context: Context, epochDay: Long) {
        if (get(context, epochDay) != null) file.edit(context) { it.remove(epochDay.toString()) }
    }

    private fun days(context: Context, fromEpochDay: Long, toEpochDay: Long) = all(context).keys.filter { it in fromEpochDay..toEpochDay }

    /** How many entries [deleteRange] would delete. */
    fun countRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int = days(context, fromEpochDay, toEpochDay).size

    fun deleteRange(context: Context, fromEpochDay: Long, toEpochDay: Long): Int {
        val gone = days(context, fromEpochDay, toEpochDay)
        if (gone.isNotEmpty()) file.edit(context) { root -> gone.forEach { root.remove(it.toString()) } }
        return gone.size
    }
}
