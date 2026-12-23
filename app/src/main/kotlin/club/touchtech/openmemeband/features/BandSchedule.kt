package club.touchtech.openmemeband.features

import android.content.Context
import android.icu.text.TimeZoneNames
import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandList
import club.touchtech.openmemeband.protocol.features.BandTask
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.TaskDraft
import club.touchtech.openmemeband.protocol.features.TaskRepeat
import club.touchtech.openmemeband.protocol.features.Tasks
import club.touchtech.openmemeband.protocol.features.WorldClocks
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A world clock city: the band's city code with its zone and [english] name
 * (spec-worldclock-reminders.md §2.5), and its [name] in the phone's language.
 */
data class City(val code: String, val zone: ZoneId, val name: String, val english: String = name)

/** The city table in assets, loaded once per language. */
object WorldCities {
    @Volatile private var cache: Pair<Locale, List<City>>? = null

    fun all(context: Context): List<City> {
        val locale = context.resources.configuration.locales[0]
        cache?.takeIf { it.first == locale }?.let { return it.second }
        return synchronized(this) {
            load(context, locale).also { cache = locale to it }
        }
    }

    fun byCode(context: Context): Map<String, City> = all(context).associateBy { it.code }

    private fun load(context: Context, locale: Locale): List<City> {
        val local = CityNames(locale)
        return context.assets.open("worldclock_cities.tsv").bufferedReader().useLines { lines ->
            lines.drop(1).mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size < 3) return@mapNotNull null
                // Phones with tz data older than 2022 know Kyiv only by its old ID.
                val zone = runCatching { ZoneId.of(parts[1]) }.getOrNull()
                    ?: OLD_IDS[parts[1]]?.let { runCatching { ZoneId.of(it) }.getOrNull() }
                    ?: return@mapNotNull null
                City(parts[0], zone, local.of(parts[2], zone), parts[2])
            }.toList()
        }
    }

    private val OLD_IDS = mapOf("Europe/Kyiv" to "Europe/Kiev")
}

/**
 * City names in the phone's language. Android knows the one each time zone is named after; the
 * others that change in Portuguese are listed here, and any other keeps its English name.
 */
internal class CityNames(private val locale: Locale) {
    private val local = TimeZoneNames.getInstance(locale)
    private val english = TimeZoneNames.getInstance(Locale.ENGLISH)

    fun of(name: String, zone: ZoneId): String {
        if (locale.language == "en") return name
        if (locale.language == "pt") PORTUGUESE[name]?.let { return it }
        // Only when the zone is named after this very city: Milan is in Rome's.
        return if (english.getExemplarLocationName(zone.id) == name) local.getExemplarLocationName(zone.id) ?: name else name
    }

    private companion object {
        val PORTUGUESE = mapOf(
            "Alaska" to "Alasca", "Ankara" to "Ancara", "Beijing" to "Pequim", "Belize City" to "Cidade de Belize",
            "Bengaluru" to "Bangalore", "Canary Islands" to "Ilhas Canárias", "Cape Town" to "Cidade do Cabo",
            "Cape Verde" to "Cabo Verde", "Cayman Islands" to "Ilhas Cayman", "Delhi" to "Délhi",
            "Dominican Republic" to "República Dominicana", "Easter Island" to "Ilha de Páscoa", "Frankfurt am Main" to "Frankfurt",
            "Geneva" to "Genebra", "Guangzhou" to "Cantão", "Guatemala City" to "Cidade da Guatemala", "Hamburg" to "Hamburgo",
            "Hanoi" to "Hanói", "Hawaii" to "Havaí", "Ho Chi Minh City" to "Cidade de Ho Chi Minh", "Kraków" to "Cracóvia",
            "Kuwait City" to "Cidade do Kuwait", "Mexico City" to "Cidade do México", "Milan" to "Milão", "Munich" to "Munique",
            "New Delhi" to "Nova Délhi", "New Orleans" to "Nova Orleans", "New South Wales" to "Nova Gales do Sul",
            "New York City" to "Nova York", "Newfoundland" to "Terra Nova", "Panama City" to "Cidade do Panamá",
            "Philadelphia" to "Filadélfia", "Qatar" to "Catar", "Saint Lucia" to "Santa Lúcia",
            "Saint Petersburg" to "São Petersburgo", "San Francisco" to "São Francisco", "Sanaa" to "Saná",
            "Santo Domingo" to "São Domingos", "South Pole" to "Polo Sul", "Vatican City" to "Cidade do Vaticano",
        )
    }
}

/**
 * The band's task list as it last sent it. [tickable] is true when the band keeps a done state for
 * every entry: it has the to-do capability bit, or (no capability word) some entry already carries
 * a done state. Otherwise only entries that carry one can be ticked.
 */
data class TaskBook(val tasks: List<BandTask>, val max: Int, val tickable: Boolean) {
    fun canTick(t: BandTask): Boolean = tickable || t.hasStatus
}

/**
 * Tasks that are copies of one another: the same text (ignoring case and spacing), the same time
 * of day and the same repeat. What "the same date" means depends on the repeat:
 * - once: the same date;
 * - daily: any date;
 * - weekly: the same weekdays, any start date;
 * - monthly: the same day of the month; yearly: the same day and month;
 * - no time: the text alone;
 * - a repeat set in another app: the same date and raw repeat value, as we can't tell what it does.
 *
 * For repeating ones the start date only says when the first ring is. The copy that starts first
 * rings on every day a later copy would, so that's the one kept; the others can go. A copy that's
 * done is only a copy of another done one.
 */
object TaskDuplicates {
    /** Each set of copies (two or more), the one to keep first. */
    fun groups(list: List<BandTask>, zone: ZoneId): List<List<BandTask>> =
        list.groupBy { key(it, zone) }
            .values
            .filter { it.size > 1 }
            .map { group -> group.sortedWith(compareBy<BandTask>({ it.start ?: Instant.MAX }, { it.id })) }

    /** The copies to delete: every one but the first of each group. */
    fun extras(list: List<BandTask>, zone: ZoneId): List<BandTask> = groups(list, zone).flatMap { it.drop(1) }

    private val spaces = Regex("\\s+")

    private fun key(r: BandTask, zone: ZoneId): List<Any?> {
        val title = r.title.trim().replace(spaces, " ").lowercase(Locale.ROOT)
        val t = r.start?.atZone(zone) ?: return listOf(title, r.repeat, r.rawRepeat, r.done)
        val day: Any? = when (r.repeat) {
            TaskRepeat.ONCE -> t.toLocalDate()
            TaskRepeat.DAILY, TaskRepeat.NO_TIME -> null
            TaskRepeat.WEEKLY -> r.days and 0x7F
            TaskRepeat.MONTHLY -> t.dayOfMonth
            TaskRepeat.YEARLY -> t.monthValue * 100 + t.dayOfMonth
            TaskRepeat.OTHER -> listOf(t.toLocalDate(), r.days)
        }
        return listOf(title, r.repeat, r.rawRepeat, r.done, t.hour, t.minute, day)
    }
}

/**
 * World clocks and the band's task list, as the band last reported them, plus the user's edits.
 * The band is the only store: every change is sent, then the list is read back. Logs ids, counts
 * and codes only, never task text.
 */
class BandSchedule(
    private val connection: BandLink,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The to-do capability bit, or null when the band didn't send its capabilities. */
    private val tasksCapable: () -> Boolean?,
) {
    private val _clocks = MutableStateFlow<List<String>?>(null)

    /** City codes on the band; null until read on this connection. */
    val clocks: StateFlow<List<String>?> = _clocks.asStateFlow()

    private val _tasks = MutableStateFlow<TaskBook?>(null)

    /** The tasks as the band last sent them; null until read on this connection. */
    val tasks: StateFlow<TaskBook?> = _tasks.asStateFlow()

    private val _shownTasks = MutableStateFlow<TaskBook?>(null)

    /** [tasks] with the ticks on their way already in them, for the screens. */
    val shownTasks: StateFlow<TaskBook?> = _shownTasks.asStateFlow()

    private val _lastTasks = MutableStateFlow<TaskBook?>(null)

    /** [shownTasks], kept while the band is out of reach. A tick it hadn't kept when it left isn't in here, for it may never have got it. */
    val lastTasks: StateFlow<TaskBook?> = _lastTasks.asStateFlow()

    val clockAnswers = ListAnswers()
    val taskAnswers = ListAnswers()

    /** A tick sent and not yet seen in the band's list. */
    private class PendingTick(val done: Boolean, val sentAt: Long, val viaEdit: Boolean)

    /** By task. Also the lock for what is shown: taps and lists come at the same time. */
    private val ticks = ConcurrentHashMap<Int, PendingTick>()
    private var reread: Job? = null
    private var ticksByMark = 0
    private var ticksByEdit = 0
    private var bandTicks = 0

    fun refresh() {
        refreshClocks()
        refreshTasks()
    }

    private fun refreshClocks() {
        clockAnswers.asked()
        connection.send(WorldClocks.listRequest(), "world clock list request")
    }

    private fun refreshTasks() {
        taskAnswers.asked()
        connection.send(Tasks.listRequest(), "task list request")
    }

    /** Asks once more for the cities: the band says nothing when one is changed on the wrist. */
    fun readClocksAgain() {
        if (!clockAnswers.worthAsking) return
        clockAnswers.asked(routine = true)
        connection.send(WorldClocks.listRequest(), "world clock list request", quiet = true)
    }

    /** As [readClocksAgain], for the tasks: the band only tells when one is ticked. */
    fun readTasksAgain() {
        if (!taskAnswers.worthAsking) return
        taskAnswers.asked(routine = true)
        connection.send(Tasks.listRequest(), "task list request", quiet = true)
    }

    fun onDisconnected() {
        _clocks.value = null
        synchronized(ticks) {
            _tasks.value?.let { _lastTasks.value = it }
            _tasks.value = null
            _shownTasks.value = null
            ticks.clear()
            reread?.cancel()
        }
        clockAnswers.onDisconnected()
        taskAnswers.onDisconnected()
    }

    fun addClock(code: String): Boolean {
        if (_clocks.value?.contains(code) == true) return true
        return connection.send(WorldClocks.add(listOf(code)), "add world clock")
    }

    fun removeClock(code: String): Boolean = connection.send(WorldClocks.remove(listOf(code)), "remove world clock")

    /** What the band last said, with the ticks on their way already in it. */
    private fun showTasks() {
        val book = _tasks.value ?: return
        val shown = book.copy(tasks = book.tasks.map { task -> ticks[task.id]?.takeIf { it.done != task.done }?.let { task.marked(it.done) } ?: task })
        _shownTasks.value = shown
        _lastTasks.value = shown
    }

    /** A new entry ([task] null) or an edit of [task] as it was when the page was opened. */
    fun saveTask(task: BandTask?, draft: TaskDraft): Boolean {
        val zone = ZoneId.systemDefault()
        val asTask = _tasks.value?.tickable ?: (tasksCapable() == true)
        return if (task == null) {
            connection.send(Tasks.create(draft, zone, asTask, now()), "new task")
        } else {
            // It may have been ticked since, and the whole task goes out.
            val current = _shownTasks.value?.tasks?.firstOrNull { it.id == task.id } ?: task
            connection.send(Tasks.edit(task, draft, zone, now(), stampIt = asTask, now = current), "edit task ${task.id}")
        }
    }

    /** Puts a just-deleted task back exactly as the band had it (under a new id). */
    fun restoreTask(task: BandTask): Boolean = connection.send(Tasks.restore(task), "restore task")

    /** Deletes several tasks in one 17/18 (the band takes a list of ids). */
    fun deleteTasks(ids: List<Int>): Boolean {
        if (ids.isEmpty()) return true
        return connection.send(Tasks.delete(ids), "delete ${ids.size} tasks")
    }

    /**
     * Ticks or unticks [task] with 17/20 and shows it so, then reads the list back. If the band
     * kept the old state, the same change goes once more as an edit (17/17 with only field 8 and
     * the stamp changed).
     */
    fun setDone(task: BandTask, done: Boolean): Boolean {
        if (!connection.send(Tasks.mark(task, done, now()), "tick task ${task.id} (${if (done) "done" else "open"})")) return false
        ticksByMark++
        synchronized(ticks) {
            ticks[task.id] = PendingTick(done, clock(), viaEdit = false)
            showTasks()
        }
        rereadSoon()
        return true
    }

    private fun rereadSoon() {
        reread?.cancel()
        reread = scope.launch {
            delay(TICK_SETTLE_MS)
            refreshTasks()
            // Without a list, show what the band last said.
            delay(ANSWER_MS)
            synchronized(ticks) {
                ticks.clear()
                showTasks()
            }
        }
    }

    /** Matches pending ticks against a fresh list: done, retried as an edit, or given up. */
    private fun checkTicks(book: TaskBook) {
        val now = clock()
        for ((id, tick) in ticks.entries.toList()) {
            if (now - tick.sentAt < TICK_SETTLE_MS) continue
            val task = book.tasks.firstOrNull { it.id == id }
            when {
                task == null || task.done == tick.done -> ticks.remove(id)
                !tick.viaEdit -> {
                    LogBook.i("Band kept task $id as it was after 17/20; sending the change as an edit")
                    if (connection.send(Tasks.editDone(task, tick.done, now()), "tick task $id by edit")) {
                        ticksByEdit++
                        ticks[id] = PendingTick(tick.done, now, viaEdit = true)
                    } else {
                        ticks.remove(id)
                    }
                }
                else -> {
                    ticks.remove(id)
                    LogBook.w("Band kept task $id as it was after 17/20 and 17/17")
                    taskAnswers.refused()
                }
            }
        }
    }

    fun onBand(event: Incoming) {
        when (event) {
            is Incoming.WorldClockList -> {
                clockAnswers.given()
                if (!clockAnswers.routine || event.codes != _clocks.value) LogBook.i("Band has ${event.codes.size} world clocks")
                _clocks.value = event.codes
            }
            is Incoming.WorldClocksChanged -> {
                when (event.status) {
                    WorldClocks.STATUS_OK -> Unit
                    WorldClocks.STATUS_FULL -> clockAnswers.refused(BandRefusal.FULL)
                    else -> clockAnswers.refused()
                }
                if (event.status != WorldClocks.STATUS_OK) LogBook.w("World clock 17/${event.subtype} status ${event.status}")
                refreshClocks()
            }
            is Incoming.TaskList -> {
                taskAnswers.given()
                val book = TaskBook(event.tasks, event.max, tasksCapable() ?: event.tasks.any { it.hasStatus })
                if (!taskAnswers.routine || book != _tasks.value) {
                    LogBook.i(
                        "Band has ${event.tasks.size} tasks (max ${event.max}): ${event.tasks.count { it.done }} done, " +
                            "${event.tasks.count { it.status == null }} without a done state, sources ${event.tasks.groupingBy { it.source }.eachCount()}",
                    )
                }
                synchronized(ticks) {
                    _tasks.value = book
                    checkTicks(book)
                    showTasks()
                }
                if (ticks.isNotEmpty()) rereadSoon()
            }
            is Incoming.TasksChanged -> {
                if ((event.error ?: 0) != 0 || (event.subtype == Tasks.SUB_CREATE && event.newId == null)) {
                    LogBook.w("Band refused task change 17/${event.subtype} (error ${event.error})")
                    taskAnswers.refused()
                }
                refreshTasks()
            }
            is Incoming.ListRefused -> when (event.list) {
                BandList.CLOCKS -> clockAnswers.readRefused()
                BandList.TASKS -> taskAnswers.readRefused()
                else -> Unit
            }
            is Incoming.TaskMarked -> {
                // Ticked on the band, after anything that was still on its way from here. One that says the same as that is no proof yet.
                val mark = event.mark
                synchronized(ticks) {
                    if (ticks[mark.id]?.done != mark.done) ticks.remove(mark.id)
                    _tasks.update { book -> book?.copy(tasks = book.tasks.map { if (it.id == mark.id && it.done != mark.done) it.marked(mark.done) else it }) }
                    showTasks()
                }
                bandTicks++
                LogBook.i("Band ticked task ${mark.id} (${if (mark.done) "done" else "open"})")
                rereadSoon()
            }
            else -> Unit
        }
    }

    private fun now() = clock() / 1000

    fun report(): List<String> {
        val book = _tasks.value
        return listOf(
            "World clocks: ${_clocks.value?.size ?: "not read"}; tasks: ${book?.tasks?.size ?: "not read"} (max ${book?.max ?: "-"}, " +
                "done ${book?.tasks?.count { it.done } ?: "-"}, to-do bit: ${tasksCapable() ?: "unknown"}, tick for all: ${book?.tickable ?: "-"}); ticks sent $ticksByMark, " +
                "by edit $ticksByEdit, from the band $bandTicks",
        )
    }

    private companion object {
        const val TICK_SETTLE_MS = 1_500L

        /** With the wait before it, as long as the screen waits before it says that the band didn't answer. */
        const val ANSWER_MS = 6_500L
    }
}
