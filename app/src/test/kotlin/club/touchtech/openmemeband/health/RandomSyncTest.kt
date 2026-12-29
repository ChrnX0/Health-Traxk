package club.touchtech.openmemeband.health

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.Cursor
import androidx.core.content.edit
import club.touchtech.openmemeband.data.BandFiles
import club.touchtech.openmemeband.data.BandMinute
import club.touchtech.openmemeband.data.BandOccurrence
import club.touchtech.openmemeband.data.BandSleep
import club.touchtech.openmemeband.data.BandWorkout
import club.touchtech.openmemeband.data.FakeBandLink
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivitySync
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.messages.BatteryStatus
import club.touchtech.openmemeband.protocol.session.BandEvent
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.TreeMap
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * What the syncs of real days go through: one is cut at any message, a file is lost, broken, sent twice or late, the app is closed, the
 * phone is full, the night is handed over meanwhile. Whatever came before, a sync that goes through leaves here all that the band has
 * measured: the same as on a phone that was never here and takes everything from the same band in one go.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RandomSyncTest {
    private enum class Act { WALK, TRAIN, DOZE, GET_UP, NOTICE, MIDNIGHT, AWAY, RESTART, LONG_AFTER, SYNC }

    /** What goes wrong at one message of the app's. */
    private enum class Fault { SILENT, BROKEN, TWICE, LATE, LOST, GONE, CLOSED, FULL, WEAK, MEANWHILE }

    private data class Step(val act: Act, val way: Int, val fault: Fault? = null, val at: Int = 0, val meanwhile: Act = Act.WALK) {
        override fun toString() = "$act way $way" + (fault?.let { ", $it at message $at" + if (it == Fault.MEANWHILE) " ($meanwhile)" else "" } ?: "")
    }

    private val scheduler = TestCoroutineScheduler()
    private val zone = ZoneId.systemDefault()
    private val here: Context = RuntimeEnvironment.getApplication()
    private val place = File(here.cacheDir, "phones").apply { mkdirs() }
    private var phones = 0

    /** A phone of its own: its database and its settings are nobody else's. */
    private inner class Phone : ContextWrapper(here) {
        private val number = phones++
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = super.getSharedPreferences("$number-$name", mode)
        override fun getDatabasePath(name: String) = File(place, "$number-$name")
    }

    private fun day(time: Long): LocalDate = Instant.ofEpochSecond(time).atZone(zone).toLocalDate()

    /** What a band has measured until [now], and the files it makes of it. A finished one goes once the app has said that it has it. */
    private inner class Wrist {
        var now = LocalDate.now(zone).minusDays(12).atTime(7, 0).atZone(zone).toEpochSecond()
        private val minutes = TreeMap<Long, BandMinute>()
        private val notices = mutableListOf<BandOccurrence>()
        private val runs = mutableListOf<BandWorkout>()
        private val nights = mutableListOf<List<BandSleep>>()

        /** The last night may still go on. */
        var open = false
            private set
        private val given = mutableSetOf<String>()

        private fun pass(count: Int, seen: (Int) -> BandMinute) = repeat(count) {
            minutes[now / 60 * 60] = seen(it)
            now += 60
        }

        fun walk(way: Int) = pass(5 + way % 60) { BandMinute(steps = 60 + (way + it) % 50, kcal = 4, meters = 45, heartRate = 90 + (way + it) % 25, stress = 20 + it % 30, energy = 60) }

        fun train(way: Int) {
            val start = now
            pass(10 + way % 15) { BandMinute(steps = 150, kcal = 9, meters = 140, heartRate = 130 + (way + it) % 30) }
            runs += BandWorkout(sport = 1, start, now, List((now - start).toInt()) { 125 + (way + it / 60) % 40 }, kcal = 9 * (10 + way % 15))
        }

        fun doze(way: Int) {
            val piece = BandSleep(now, listOf(1 to 10 + way % 9, 2 to 20 + way % 13, 3 to 12, 1 to 8 + way % 5))
            if (open) nights[nights.lastIndex] = nights.last() + piece else nights += listOf(piece)
            open = true
            pass(((piece.end - now) / 60).toInt()) { BandMinute(heartRate = 50 + it % 7, spo2 = 96, stress = 8, energy = 70) }
            // The next piece never begins the moment this one ends.
            pass(3) { BandMinute(steps = 4, heartRate = 66) }
        }

        fun close() {
            open = false
        }

        fun notice(way: Int) {
            notices += BandOccurrence(kind = 1 + way % 4, now, now + 600, limit = 120, readings = List(10) { 121 + (way + it) % 9 })
            pass(10) { BandMinute(heartRate = 121 + it) }
        }

        fun midnight(way: Int) {
            now = day(now).plusDays(1).atStartOfDay(zone).toEpochSecond() + way % 300 * 60
        }

        private fun files(): List<ActivityFile> = (minutes.keys + notices.map { it.start }).map(::day).distinct().flatMap { d ->
            val measured = minutes.filterKeys { day(it) == d }
            val daily = if (measured.isEmpty()) emptyList() else listOf(BandFiles.details(measured), BandFiles.summary(d, measured, resting = 48 + d.dayOfMonth % 12, standing = 0))
            daily + notices.filter { day(it.start) == d }.groupBy { it.kind }.values.map { BandFiles.occurrences(d, it) }
        } + runs.flatMap(BandFiles::workout) + nights.map { BandFiles.sleep(it) }

        private fun grows(file: ActivityFile) =
            file.id.type == 0 && if (file.id.subtype == SLEEP) open && file.id == night()?.id else day(file.id.timestamp) == day(now)

        /** What it lists as of today, or as earlier: the night is always among the earlier ones. [all]: also what the app has already. */
        fun listed(today: Boolean, all: Boolean = false) =
            files().filter { ((it.id.type != 0 || it.id.subtype != SLEEP) && day(it.id.timestamp) == day(now)) == today && (all || it.id.key() !in given) }

        /** Finished, and the app hasn't said that it has them. */
        fun owed() = (listed(true) + listed(false)).filterNot(::grows)

        fun night(): ActivityFile? = nights.lastOrNull()?.let { BandFiles.sleep(it) }

        fun file(ofRequest: ByteArray, all: Boolean) = files().firstOrNull { ofRequest.contentEquals(ActivitySync.request(listOf(it.id))) && (all || it.id.key() !in given) }

        /** The app has [had]. What has grown since it was sent stays listed. */
        fun acknowledged(had: ActivityFile) {
            val file = files().firstOrNull { it.id == had.id } ?: return
            if (!grows(file) && file.raw.contentEquals(had.raw)) given += file.id.key()
        }
    }

    /** Someone who listens to the band in the app's place: a process of the app, on [phone]. */
    private inner class App(val phone: Phone, before: App? = null, hear: (App, ByteArray) -> Unit) {
        val link = FakeBandLink()
        val store = HealthStore(phone)
        private val io = StandardTestDispatcher(scheduler)
        private val scope = CoroutineScope(SupervisorJob() + io)
        val syncer = ActivitySyncer(phone, link, scope, store, io)

        /** What was here when the screens last heard that something had changed. A new process begins by looking. */
        var shown: List<String> = rows()
            private set

        /** What was here when those who wait for new data were last called, in this process or in the one [before]. */
        var announced: List<String> = before?.announced ?: rows()
            private set

        init {
            link.onSend = { hear(this, it) }
            scope.launch { store.changes.collect { shown = rows() } }
            scope.launch { syncer.completedWithData.collect { announced = rows() } }
            syncer.start()
        }

        fun rows(): List<String> = store.readableDatabase.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name", null)
            .use { c -> c.map { it.getString(0) } }.filterNot { it in NOT_MEASURED }
            .flatMap { table -> store.readableDatabase.rawQuery("SELECT * FROM $table", null).use { c -> c.map { "$table ${it.row()}" } } }.sorted()

        private fun Cursor.row() = (0 until columnCount).filterNot { getColumnName(it) in WHEN_IT_CAME }.joinToString { i ->
            getColumnName(i) + "=" + if (getType(i) == Cursor.FIELD_TYPE_BLOB) "${getBlob(i).size} bytes ${getBlob(i).contentHashCode()}" else getString(i)
        }

        fun has(file: ActivityFile) = store.readableDatabase.rawQuery("SELECT bytes FROM raw_files WHERE key = ?", arrayOf(file.id.key(1)))
            .use { it.moveToFirst() && it.getBlob(0).contentEquals(file.raw) }

        /** How many files are here and weren't read. */
        fun unread() = store.readableDatabase.rawQuery("SELECT COUNT(*) FROM raw_files WHERE parsed != 1", null).use { it.moveToFirst(); it.getInt(0) }

        fun end() = scope.cancel()
    }

    /** [app] and what it is given by the [wrist], through all that can go wrong. */
    private inner class World {
        val wrist = Wrist()
        private val air = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
        private var app: App = App(Phone(), hear = ::hear)
        private val ended = mutableListOf<App>()
        private var step = Step(Act.WALK, 0)
        private var messages = 0
        private var struck = false
        private var sending = mutableMapOf<String, ActivityFile>()

        /** The night that the band last handed over by itself, if the app heard it. */
        private var handed: ActivityFile? = null
        var wrong: String? = null
            private set

        private fun hear(by: App, sent: ByteArray) {
            // Closed by Android. What it still does reaches nobody.
            if (by !== app) return
            val command = FakeBandLink.commandOf(sent)
            val fault = step.fault.takeIf { ++messages == step.at && step.act == Act.SYNC }
            if (fault != null) struck = true
            if (command == "8/5") {
                val had = sending.values.first { sent.contentEquals(ActivitySync.ack(it.id)) }
                if (!by.has(had)) wrong = "said to have ${had.id}, which isn't in the store"
                if (fault != Fault.SILENT && (fault != Fault.LOST || step.way % 2 == 0)) wrist.acknowledged(had)
            }
            when (fault) {
                Fault.SILENT -> return
                Fault.LOST -> return lose()
                Fault.GONE -> {
                    by.link.gone = true
                    air.launch {
                        delay(40_000)
                        if (by === app) lose()
                    }
                    return
                }
                Fault.CLOSED -> return close()
                Fault.FULL -> room(step.way % 4)
                Fault.MEANWHILE -> act(step.meanwhile, step.way)
                else -> Unit
            }
            val broken = fault == Fault.BROKEN
            val answer: (() -> Unit)? = when (command) {
                "8/1", "8/2" -> Incoming.ActivityFileIds(today = command == "8/1", wrist.listed(command == "8/1").map { it.id }.takeUnless { broken }).let { { by.syncer.onBand(it) } }
                "8/3" -> wrist.file(sent, all = false)?.let { { give(by, it, broken) } }
                else -> null
            }
            air.launch {
                delay(if (fault == Fault.LATE) 25_000 else 300)
                repeat(if (fault == Fault.TWICE) 2 else 1) {
                    if (by === app && by.link.isReady && !by.link.gone) answer?.invoke()
                    delay(50)
                }
            }
        }

        private fun give(to: App, file: ActivityFile, broken: Boolean = false) {
            sending[file.id.key()] = file
            to.link.activity.tryEmit(if (broken) BandEvent.ActivityFileError("checksum") else BandEvent.ActivityFileReceived(file))
        }

        private fun handOver() {
            val night = wrist.night() ?: return
            val to = app
            air.launch {
                delay(200)
                if (to === app && to.link.isReady && !to.link.gone) {
                    handed = night
                    give(to, night)
                }
            }
        }

        private fun lose() {
            app.link.lose()
            app.syncer.onDisconnected()
        }

        /** Android ends the app at once: only what is written down is there for the next one. */
        private fun close() {
            val old = app
            val next = Phone()
            old.store.writableDatabase.execSQL("VACUUM INTO '${next.getDatabasePath("health.db").path}'")
            next.settings().edit(commit = true) {
                for ((key, value) in old.phone.settings().all) when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Long -> putLong(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                    is Set<*> -> putStringSet(key, value.map { "$it" }.toSet())
                    else -> error("$key is a ${value?.javaClass}")
                }
            }
            app = App(next, old, ::hear)
            old.end()
            ended += old
        }

        private fun Phone.settings() = getSharedPreferences("activity_sync", Context.MODE_PRIVATE)

        /** No more than [pages] of the database's pages can be added from here on; null for as many as it wants. */
        private fun room(pages: Int?) = with(app.store.writableDatabase) {
            beginTransaction()
            try {
                val now = rawQuery("PRAGMA page_count", null).use { it.moveToFirst(); it.getLong(0) }
                rawQuery("PRAGMA max_page_count = ${pages?.let { now + it } ?: 1_000_000_000}", null).use { it.moveToFirst() }
            } finally {
                endTransaction()
            }
        }

        private fun act(act: Act, way: Int) {
            when (act) {
                Act.WALK -> {
                    wrist.walk(way)
                    // Up for good: the band closes the night and hands it over once more.
                    if (wrist.open && way % 3 == 0) {
                        wrist.close()
                        handOver()
                    }
                }
                Act.TRAIN -> wrist.train(way)
                Act.DOZE -> wrist.doze(way)
                Act.GET_UP -> if (wrist.open) handOver()
                Act.NOTICE -> wrist.notice(way)
                Act.MIDNIGHT -> wrist.midnight(way)
                Act.AWAY -> if (app.link.isReady) lose()
                Act.RESTART -> close()
                Act.LONG_AFTER -> app.phone.settings().let { s -> s.edit(commit = true) { putLong("resume_saved_at", s.getLong("resume_saved_at", 0) - 20 * 60_000) } }
                Act.SYNC -> {
                    app.link.isReady = true
                    app.link.gone = false
                    if (step.fault == Fault.WEAK) {
                        app.syncer.batteryAdaptiveEnabled = true
                        app.link.state.value = LinkState.Connected(battery = BatteryStatus(4, charging = false))
                    }
                    app.syncer.sync(background = true)
                }
            }
        }

        fun live(next: Step) {
            step = next
            messages = 0
            handed = null
            struck = next.act == Act.SYNC && next.fault == Fault.WEAK
            act(next.act, next.way)
            scheduler.advanceUntilIdle()
            ended.onEach { it.store.close() }.clear()
            room(null)
            app.link.state.value = LinkState.Connected()
            if (wrong != null) return
            val now = app.rows()
            if (app.shown != now) wrong = "the screens weren't told of what is new:\n      ${difference(app.shown, now)}"
            if (next.act != Act.SYNC && handed?.let(app::has) == false) wrong = "the night that the band handed over wasn't kept"
            if (next.act == Act.RESTART && app.unread() > 0) wrong = "the app opened again, and what was waiting wasn't read"
            // The page may only say so when it's true. What the wrist did in the middle of the sync comes with the next one.
            if (next.act == Act.SYNC && next.fault !in UNTOLD && !app.syncer.status.value.interrupted) {
                val left = (wrist.listed(today = true) + wrist.listed(today = false)).filterNot(app::has)
                if (left.isNotEmpty() || app.unread() > 0) wrong = "the page says that all came, but not ${left.map { it.id }}, and ${app.unread()} weren't read"
            }
            if (next.act != Act.SYNC || struck || wrong != null) return
            if (app.syncer.status.value.run { running || interrupted }) wrong = "the page says that the sync didn't end: ${app.syncer.status.value}"
            if (app.announced != now) wrong = "nobody was called to what is new:\n      ${difference(app.announced, now)}"
            val whole = elsewhere()
            if (whole != now) wrong = "not what the band has:\n      ${difference(whole, now)}"
            wrist.owed().let { if (it.isNotEmpty()) wrong = "never told the band that it has ${it.map { file -> file.id }}" }
        }

        /** What a phone that was never here takes from this band. */
        private fun elsewhere(): List<String> {
            val other = App(Phone()) { by, sent ->
                when (val command = FakeBandLink.commandOf(sent)) {
                    "8/1", "8/2" -> by.syncer.onBand(Incoming.ActivityFileIds(today = command == "8/1", wrist.listed(command == "8/1", all = true).map { it.id }))
                    "8/3" -> by.link.activity.tryEmit(BandEvent.ActivityFileReceived(checkNotNull(wrist.file(sent, all = true))))
                }
            }
            other.syncer.sync(background = true)
            scheduler.advanceUntilIdle()
            return other.rows().also {
                other.end()
                scheduler.advanceUntilIdle()
                other.store.close()
            }
        }

        fun end() {
            app.end()
            air.cancel()
            scheduler.advanceUntilIdle()
            app.store.close()
            place.listFiles()?.forEach { it.delete() }
        }
    }

    private fun difference(expected: List<String>, now: List<String>): String {
        val missing = expected - now.toSet()
        val others = now - expected.toSet()
        return "${missing.size} rows missing, the first ${missing.firstOrNull()?.take(400)}\n      ${others.size} others, the first ${others.firstOrNull()?.take(400)}"
    }

    private fun play(steps: List<Step>): Pair<Int, String>? {
        val world = World()
        try {
            steps.forEachIndexed { i, step ->
                world.live(step)
                world.wrong?.let { return i to it }
            }
        } finally {
            world.end()
        }
        return null
    }

    /** The fewest of the [steps] that still go wrong. */
    private fun shortest(steps: List<Step>): List<Step> {
        var left = steps
        do {
            val before = left.size
            for (i in left.indices.reversed()) {
                val fewer = left.filterIndexed { k, _ -> k != i }
                if (play(fewer) != null) left = fewer
            }
        } while (left.size < before)
        return left
    }

    private fun stepsOf(seed: Int): List<Step> {
        val luck = Random(seed)
        return List(4 + luck.nextInt(14)) {
            when (val act = OFTEN.random(luck)) {
                Act.SYNC -> Step(act, luck.nextInt(1_000), Fault.entries.random(luck).takeIf { luck.nextInt(5) < 4 }, 1 + luck.nextInt(1 + luck.nextInt(30)), MEANWHILE.random(luck))
                else -> Step(act, luck.nextInt(1_000))
            }
        } + Step(Act.SYNC, 0)
    }

    private fun live(vararg seeds: Int) {
        val wrong = seeds.toList().mapNotNull { seed ->
            play(stepsOf(seed))?.let { (at, _) ->
                val steps = shortest(stepsOf(seed).take(at + 1))
                "life $seed:\n" + steps.joinToString("\n") { "   $it" } + "\n   ${play(steps)?.second}"
            }
        }
        if (wrong.isNotEmpty()) fail("${wrong.size} of ${seeds.size} lives went wrong\n" + wrong.joinToString("\n"))
    }

    /**
     * Chosen so that 15 errors put into the sync on purpose are each noticed by two or more of them. After a change of the sync try the first
     * thousand: `live(*IntArray(1_000) { it })`.
     */
    @Test
    fun `a sync that goes through brings all that the band has, whatever came before`() = live(
        9, 15, 17, 25, 27, 41, 43, 50, 64, 72, 73, 77, 83, 100, 102, 113, 115, 119, 125, 139, 178, 222, 239, 260, 261, 348, 447, 570, 575,
    )

    private companion object {
        const val SLEEP = 8
        val OFTEN = Act.entries + listOf(Act.WALK, Act.TRAIN, Act.DOZE, Act.DOZE, Act.GET_UP) + List(9) { Act.SYNC }
        val MEANWHILE = listOf(Act.WALK, Act.TRAIN, Act.DOZE, Act.GET_UP, Act.MIDNIGHT, Act.SYNC)

        /** After these the page's word can't be held against the band as it is now, or it says itself that something was left for later. */
        val UNTOLD = setOf(Fault.WEAK, Fault.MEANWHILE, Fault.CLOSED)

        /** What Android and SQLite keep for themselves, which phone it is, and what still waits to go to Health Connect. */
        val NOT_MEASURED = setOf("android_metadata", "sqlite_sequence", "sqlite_stat1", "bands", "health_export_pending")
        val WHEN_IT_CAME = setOf("received_at")
    }
}
