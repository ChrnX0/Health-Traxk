package club.touchtech.openmemeband.ui

import android.graphics.RenderNode
import android.os.Looper
import android.view.View.MeasureSpec
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.health.operations
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.discoveries.DiscoveriesViewModel
import club.touchtech.openmemeband.ui.discoveries.Measure
import club.touchtech.openmemeband.ui.discoveries.MeasureReader
import club.touchtech.openmemeband.ui.health.HealthViewModel
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.ui.today.NewTodayViewModel
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.ui.today.PeriodViewModel
import club.touchtech.openmemeband.ui.today.TodayViewModel
import club.touchtech.openmemeband.ui.trends.NightStoryViewModel
import club.touchtech.openmemeband.ui.trends.SleepViewModel
import club.touchtech.openmemeband.ui.trends.TrendRange
import club.touchtech.openmemeband.ui.trends.TrendsViewModel
import com.sun.management.ThreadMXBean
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * Measures the app over years of data. It only runs when SPEED_DB names a database, which is copied and never written to, and
 * SPEED_OUT the file for the results. What the database lacks comes from [FullYears]. See tools/speed/README.md.
 */
class SpeedMeter : RealUse() {
    private val store: HealthStore get() = app.features.health.store
    private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean
    private val looper get() = shadowOf(Looper.getMainLooper())
    private val node = RenderNode("frame")

    private fun measure(work: (say: (String) -> Unit) -> Unit) {
        val years = System.getenv("SPEED_DB")?.let(::File)
        val out = System.getenv("SPEED_OUT")?.let(::File)
        assumeTrue("SPEED_DB or SPEED_OUT is not set", years != null && out != null)
        load(years!!)
        out!!.printWriter().use { file -> work { file.println(it); file.flush() } }
    }

    /** Puts a copy of [years] in the place of the app's database. Whoever still has the old file open goes on with that one. */
    private fun load(years: File) {
        val file = File(store.writableDatabase.path)
        val copy = years.copyTo(File(file.path + ".new"), overwrite = true)
        copy.setWritable(true)
        store.close()
        listOf("-journal", "-wal", "-shm").forEach { File(file.path + it).delete() }
        check(copy.renameTo(file)) { "the database could not be put in place" }
        check(store.workouts().isNotEmpty()) { "the database came out empty" }
        FullYears(app).add()
        store.notifyChanged()
    }

    /**
     * A line with a checksum for everything the screens show of these years. The same file made by another version of the app says
     * whether a number changed. SPEED_SHOW is a pattern of lines to write out whole, and SPEED_ZONE another time zone. Today is left
     * out: it changes while it is read.
     */
    @Test
    fun figures() = measure { say ->
        System.getenv("SPEED_ZONE")?.let { TimeZone.setDefault(TimeZone.getTimeZone(it)) }
        val whole = System.getenv("SPEED_SHOW")?.toRegex()
        fun line(name: String, value: Any?) {
            val text = show(value)
            val sum = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
            say("$name $sum ${text.length}" + if (whole?.containsMatchIn(name) == true) " $text" else "")
        }
        app.features.update { it.copy(profile = UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, 8_000, 400)) }
        val maxHeartRate = first(app.features.state) { it.profile != null }.profile!!.maxHeartRate
        val today = LocalDate.now()
        val sleep = fresh<SleepViewModel>()
        val nights = first(sleep.days).filter { it.date < today }
        line("nights", nights)
        for (night in nights) {
            line("night ${night.date}", first(flow { emit(sleep.loadDay(night)) }))
            line("story ${night.date}", first(flow { emit(NightStoryViewModel(app).load(night, 0)) }))
        }
        for (date in (1L..370L step 6).map(today::minusDays)) {
            line("today $date", first(fresh<NewTodayViewModel>().page(date)))
            line("effort $date", first(fresh<NewTodayViewModel>().effort(date)))
            line("extras $date", first(fresh<TodayViewModel>().extras(date)))
            line("strip $date", first(fresh<TodayViewModel>().apply { setDay(date) }.strip) { days -> days.any { it.date == date } })
            line("day $date", first(fresh<HealthViewModel>().dayData(date)))
        }
        for ((period, count) in listOf(Period.WEEK to 60, Period.MONTH to 13)) for (page in 1..count) {
            val start = period.startAt(period.pageOf(today, today) - page, today)
            line("period $period $start", first(fresh<PeriodViewModel>().data(period, start)))
            line("sleep $period $start", first(sleep.period(period, start)))
        }
        for ((range, count) in listOf(TrendRange.WEEK to 30, TrendRange.MONTH to 13, TrendRange.QUARTER to 4)) for (back in 1..count) {
            line("trends $range $back", first(fresh<TrendsViewModel>().page(range, back, today)))
        }
        line("workouts", first(fresh<HealthViewModel>().workouts))
        val explorer = MeasureReader(app, store, maxHeartRate, today.minusDays(1), ZoneId.systemDefault())
        Measure.entries.forEach { line("measure $it", explorer[it]) }
        line("discoveries", first(fresh<DiscoveriesViewModel>().state) { it.findings.changes != null })
        val midnight = today.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        line("health", HealthFacts.read(app, store, null, maxHeartRate, today.minusDays(1), ZoneId.systemDefault()).overview(midnight))
    }

    /** [value] in full, whatever its class says of itself. Maps and sets are sorted: their order says nothing. */
    private fun show(value: Any?): String = when (value) {
        null -> "-"
        is Map<*, *> -> value.entries.map { show(it.key) + "=" + show(it.value) }.sorted().toString()
        is Set<*> -> value.map(::show).sorted().toString()
        is Iterable<*> -> value.map(::show).toString()
        is Array<*> -> value.map(::show).toString()
        is IntArray -> value.contentToString()
        is LongArray -> value.contentToString()
        is FloatArray -> value.contentToString()
        is DoubleArray -> value.contentToString()
        is Pair<*, *> -> "(${show(value.first)}, ${show(value.second)})"
        is Enum<*> -> value.name
        is Function<*>, is Lazy<*> -> ""
        else -> if (!value.javaClass.name.startsWith("club.touchtech")) value.toString() else {
            generateSequence<Class<*>>(value.javaClass) { it.superclass }.takeWhile { it != Any::class.java }.flatMap { it.declaredFields.asSequence() }
                .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }
                .joinToString(prefix = value.javaClass.simpleName + "(", postfix = ")") { it.isAccessible = true; it.name + "=" + show(it.get(value)) }
        }
    }

    /** A view model that has read nothing yet, and that opens with nothing from before. */
    private inline fun <reified T : ViewModel> fresh(): T {
        if (T::class == HealthViewModel::class) return HealthViewModel(app, SavedStateHandle()) as T
        return ViewModelProvider(ViewModelStore(), ViewModelProvider.AndroidViewModelFactory(app))[T::class.java]
    }

    /** The first thing [flow] says that is [enough], while the main thread goes on as on a phone. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T : Any> first(flow: Flow<T?>, enough: (T) -> Boolean = { true }): T {
        val got = CompletableDeferred<T>()
        val job = CoroutineScope(Dispatchers.Default).launch { got.complete(flow.filterNotNull().first { enough(it) }) }
        while (!got.isCompleted) {
            looper.idle()
            Thread.sleep(0, 200_000)
        }
        job.cancel()
        return got.getCompleted()
    }

    /**
     * What every page costs on a screen as large as an S25+'s: as it opens, in a minute at rest and when something new is stored, and
     * how long its slowest frames take as it is scrolled, the first time and the third. SPEED_ONLY is a pattern of pages.
     */
    @Test
    fun pages() = measure { say ->
        val only = System.getenv("SPEED_ONLY").orEmpty().toRegex()
        val day = LocalDate.now().minusDays(1)
        fun page(name: String, left: Long = 0, open: () -> Unit) {
            val opens = cost(open)
            Thread.sleep(left)
            val rests = cost { pass(seconds = 60) }
            val changes = cost { store.notifyChanged() }
            val down = List(3) { scroll(down = true).also { scroll(down = false) } }
            val worst = listOf(down.first(), down.last()).joinToString(" then ") { "%3.0f".format(it.maxOrNull() ?: 0.0) }
            say("%-44s opens %s | rests %s | changes %s | scrolls %3d frames, worst %s ms".format(name.replace("day=$day, ", ""), opens, rests, changes, down.last().size, worst))
        }
        // The app of somebody whose band is in another room: connected, a page would also have to wait for its answers.
        band.turnOn()
        // A page goes on reading for 5 s, by the real clock, after it is left. Until then something new would cost the next one that too.
        page("the app") { open(width = 384, height = 832) }
        Tab.entries.filter { only.containsMatchIn("$it") }.forEach { page("$it", left = 5_500) { go(it) } }
        // The others open over the tab that reads the least.
        go(Tab.BAND)
        Thread.sleep(5_500)
        pass(seconds = 1)
        val alone = followers()
        for (route in routes(day).filter { only.containsMatchIn("$it") }) {
            page("$route") { go(route) }
            back()
            assertTrue("$route goes on reading", await { followers() <= alone })
        }
    }

    /**
     * Every page there is: on a day, a night and a workout of each sport that have data, and by themselves those that need nothing said. The
     * meter stops when there is one it doesn't know how to open, or a new page would never be measured.
     */
    private fun routes(day: LocalDate): List<Route> {
        val workouts = store.workouts().groupBy { it.sport }.values.map { of -> of.maxOf { it.start } }.sortedDescending()
        val told = Period.entries.map { Route.Sleep(day, it) } + Metric.entries.flatMap { metric -> Period.entries.map { Route.MetricDetail(metric, day, it) } } +
            workouts.map(Route::Workout) + workouts.take(1).map(Route::StrengthSession) + listOf("weight", "pressure").map(Route::OtherAppMetric) +
            OmronModel.entries.map(Route::Omron) + listOf(Route.ActiveMinutes(day), Route.LightMovement(day), Route.StrengthExercise(FullYears.LIFTS[0])) +
            listOf(Route.CpapNight(store.cpapSummaries().maxOf { it.evening }), Route.NightRecording(RecordingStore.list(app).first().key)) +
            listOf(Route.MarkDays(day.minusDays(1), day), Route.AppRules("com.example.chat")) + SettingsPage.entries.map(Route::SettingsSub) + HealthArea.entries.map(Route::HealthArea)
        val others = (Route::class.java.declaredClasses.filter(Route::class.java::isAssignableFrom) - told.map { it.javaClass }.toSet()).sortedBy { it.name }
        val alone = others.associateWith { page ->
            (page.fields.firstOrNull { it.name == "INSTANCE" }?.get(null) ?: page.constructors.firstOrNull { it.parameterCount == 0 }?.newInstance()) as Route?
        }
        val unknown = alone.filterValues { it == null }.keys
        check(unknown.isEmpty()) { "The meter doesn't know how to open ${unknown.map { it.simpleName }}: say it here" }
        return told + alone.values.filterNotNull()
    }

    /** Scrolls the page to its end, or back, at the pace of a thrown finger. Gives how long the main thread took in each frame, in ms. */
    private fun scroll(down: Boolean): List<Double> = buildList {
        val step = if (down) 160f else -160f
        while (size < 1_500) {
            val list = nodes().filter { SemanticsProperties.VerticalScrollAxisRange in it.config && SemanticsActions.ScrollBy in it.config }.maxByOrNull { it.size.height } ?: break
            val range = list.config[SemanticsProperties.VerticalScrollAxisRange]
            if ((if (down) range.maxValue() - range.value() else range.value()) <= 1f) break
            add(frame { list.config[SemanticsActions.ScrollBy].action?.invoke(0f, step) })
        }
    }

    /** One frame, written down as a phone does it: what didn't change isn't drawn again. */
    private fun frame(work: () -> Unit): Double {
        val at = threads.currentThreadCpuTime
        work()
        looper.idleFor(Duration.ofMillis(16))
        val window = activity.window.decorView
        if (window.isLayoutRequested) {
            window.measure(MeasureSpec.makeMeasureSpec(window.width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(window.height, MeasureSpec.EXACTLY))
            window.layout(window.left, window.top, window.right, window.bottom)
        }
        node.setPosition(0, 0, window.width, window.height)
        window.draw(node.beginRecording(window.width, window.height))
        node.endRecording()
        return (threads.currentThreadCpuTime - at) / 1e6
    }

    /** How many readers wait for something new in the store. */
    private fun followers(): Int =
        (HealthStore::class.java.getDeclaredField("_changes").apply { isAccessible = true }.get(store) as MutableStateFlow<*>).subscriptionCount.value

    private fun pass(seconds: Int) = repeat(seconds * 4) { looper.idleFor(Duration.ofMillis(250)) }

    /** What [work] costs, with all that it starts: the operations of the database, and the processor time and memory of who reads and of the main thread. */
    private fun cost(work: () -> Unit): String {
        val before = readers()
        val asked = store.operations()
        val main = threads.currentThreadCpuTime
        work()
        var seen = -1L
        var since = System.nanoTime()
        while (System.nanoTime() - since < 60_000_000) {
            looper.idleFor(Duration.ofMillis(16))
            Thread.sleep(3)
            val now = store.operations() + readers().values.sumOf { it.first } / 200_000
            if (now != seen) since = System.nanoTime()
            seen = now
        }
        val spent = readers().map { (id, now) -> before[id]?.let { now.first - it.first to now.second - it.second } ?: now }
        return "%5d ops %6.1f ms %5.1f MB, main %6.1f ms".format(
            Locale.ROOT, store.operations() - asked, spent.sumOf { it.first } / 1e6, spent.sumOf { it.second } / 1e6, (threads.currentThreadCpuTime - main) / 1e6,
        )
    }

    /** Processor time (ns) and memory made (bytes) so far by each thread that the screens and the service read on. */
    private fun readers(): Map<Long, Pair<Long, Long>> = Thread.getAllStackTraces().keys.filter { it.name.startsWith("DefaultDispatcher") }
        .associate { it.id to (threads.getThreadCpuTime(it.id) to threads.getThreadAllocatedBytes(it.id)) }

    /** What the sync of each hour costs, with all that it sets off, while no screen is open. The band hands over the newest files of these years. */
    @Test
    fun sync() = measure { say ->
        val rounds = 4
        val (minutes, day) = takeBack(rounds)
        use()
        dropScreen()
        val syncer = app.features.health.syncer
        say("at the login " + cost { assertTrue("no sync", await { syncer.status.value.lastSyncMillis != null }) })
        // The readers of the screen that is gone stop by the real clock.
        Thread.sleep(6_000)
        say("a minute at rest " + cost { pass(seconds = 60) })
        repeat(rounds) { round ->
            band.memory.more.clear()
            band.memory.more += day + minutes[round]
            val writes = writes()
            val cost = cost {
                assertTrue("no sync: ${syncer.status.value}", syncer.sync(background = true))
                while (syncer.status.value.running || syncer.status.value.savedFiles == 0) Thread.sleep(2)
            }
            say("an hour later $cost, ${writes() - writes} writes, ${syncer.status.value.savedFiles} files")
        }
    }

    /** Takes the [count] newest files of minutes out of the database, and those of the newest day: its summary and its night. */
    private fun takeBack(count: Int): Pair<List<ActivityFile>, List<ActivityFile>> {
        val db = store.writableDatabase
        fun files(where: String) = db.rawQuery("SELECT bytes, ts, key FROM raw_files WHERE type = 0 AND $where", null).use { c ->
            buildList { while (c.moveToNext()) add(Triple(ActivityFile.parse(c.getBlob(0)), c.getLong(1), c.getString(2))) }
        }
        val minutes = files("subtype = 0 AND detail = 0 ORDER BY ts DESC LIMIT $count")
        val day = files("(subtype = 0 AND detail = 1 OR subtype = 8) ORDER BY ts DESC LIMIT 2")
        db.execSQL("DELETE FROM minutes WHERE ts >= ${minutes.last().second}")
        (minutes + day).forEach { db.execSQL("DELETE FROM raw_files WHERE key = '${it.third}'") }
        return minutes.map { it.first }.reversed() to day.map { it.first }
    }

    /** How many times the database's file was changed so far: each time the phone waits until it is safe on the disk. */
    private fun writes(): Int = File(store.writableDatabase.path).inputStream().use { it.skip(24); java.io.DataInputStream(it).readInt() }
}
