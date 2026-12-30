package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.health.EveningsStore
import club.touchtech.openmemeband.protocol.activity.Evenings
import club.touchtech.openmemeband.health.LabStore
import org.robolectric.shadows.ShadowChoreographer
import club.touchtech.openmemeband.data.BandFaces
import club.touchtech.openmemeband.data.BandPreferences
import club.touchtech.openmemeband.data.FaceFiles
import club.touchtech.openmemeband.data.FaceFiles.Look
import club.touchtech.openmemeband.data.InputDevices
import club.touchtech.openmemeband.data.OpenMeteo
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.data.inGallery
import android.Manifest
import android.app.NotificationManager
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.core.graphics.Insets
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.MainActivity
import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.WholeApp
import club.touchtech.openmemeband.features.PhotoDraft
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.features.ThemeMode
import club.touchtech.openmemeband.features.WeatherPlace
import club.touchtech.openmemeband.health.FeltEffortStore
import club.touchtech.openmemeband.health.HealthConnectAccess
import club.touchtech.openmemeband.health.HomeTestStore
import club.touchtech.openmemeband.health.MyAirClient
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.PretendMyAir
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.SleepDiaryStore.Factor
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.fillBreathing
import club.touchtech.openmemeband.health.fillHrv
import club.touchtech.openmemeband.health.fillMotion
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.omron.Mishap
import club.touchtech.openmemeband.omron.OmronEntry
import club.touchtech.openmemeband.omron.OmronInReach
import club.touchtech.openmemeband.omron.PretendOmron
import club.touchtech.openmemeband.protocol.activity.HeartRateRecovery
import club.touchtech.openmemeband.protocol.activity.MetricQuality
import club.touchtech.openmemeband.protocol.activity.MetricQuality.Grade
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.activity.WorkoutMessage
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.features.Incoming
import club.touchtech.openmemeband.protocol.features.UsageRecord.Line
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Eyes
import club.touchtech.openmemeband.protocol.hometest.OneLegStand.Leg
import club.touchtech.openmemeband.protocol.hometest.OneLegTry
import club.touchtech.openmemeband.protocol.hometest.WalkBody
import club.touchtech.openmemeband.protocol.hometest.WalkDone
import club.touchtech.openmemeband.protocol.hometest.Walked
import club.touchtech.openmemeband.protocol.omron.OmronModel
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.protocol.tv.SimulatedTv
import club.touchtech.openmemeband.tv.FoundTv
import club.touchtech.openmemeband.tv.Pairing
import club.touchtech.openmemeband.tv.PretendHouse
import club.touchtech.openmemeband.tv.TvBandApp
import club.touchtech.openmemeband.tv.TvFeature
import club.touchtech.openmemeband.tv.TvTrouble
import club.touchtech.openmemeband.ui.control.WristMenu
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.today.Period
import club.touchtech.openmemeband.update.PretendReleases
import club.touchtech.openmemeband.update.UpdateFailure
import club.touchtech.openmemeband.update.UpdateHold
import club.touchtech.openmemeband.update.UpdateStep
import club.touchtech.openmemeband.update.looksNow
import club.touchtech.openmemeband.update.putAt
import club.touchtech.openmemeband.updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowSystemClock
import java.io.File
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Walks the real app, with a database made by tools/tour/seed.py, and keeps a picture of every stop. It only runs
 * when TOUR names a script: `name|qualifiers|step>step`. See tools/tour/README.md.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
@Config(sdk = [35], application = WholeApp::class)
class ScreenTour {
    private val out = File(System.getenv("TOUR_OUT") ?: "build/tour").apply { mkdirs() }
    private lateinit var activity: MainActivity
    private var phone: Phone? = null
    private val sky = OpenMeteo()
    private val scratch = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))

    @get:Rule
    val github = PretendReleases()

    @Test
    fun tour() {
        val script = System.getenv("TOUR")?.let(::File)?.takeIf { it.isFile }
        assumeTrue("TOUR is not set", script != null)
        readOnePicture(out)
        val app = RuntimeEnvironment.getApplication() as OpenMemeBandApp
        TourHealthConnect.turnOn(app)
        val dbFile = app.getDatabasePath("health.db")
        val seed = System.getenv("TOUR_DB")?.let(::File)
        if (seed?.isFile != true) {
            app.features.health.store.snapshotTo(out)
            println("TOUR wrote an empty database to $out")
            return
        }
        val store = app.features.health.store
        store.writableDatabase.execSQL("ATTACH DATABASE '${seed.absolutePath}' AS seed")
        val tables = store.writableDatabase.rawQuery("SELECT name FROM seed.sqlite_master WHERE type='table'", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        // By name: a seed made before a column came or went is still good.
        tables.filter { !it.startsWith("sqlite") && it != "android_metadata" }.forEach { table ->
            val columns = store.writableDatabase.rawQuery("SELECT name FROM pragma_table_info('$table', 'seed') WHERE name IN (SELECT name FROM pragma_table_info('$table', 'main'))", null)
                .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.joinToString()
            store.writableDatabase.execSQL("INSERT OR REPLACE INTO main.$table ($columns) SELECT $columns FROM seed.$table")
        }
        store.writableDatabase.execSQL("DETACH DATABASE seed")
        // The app does these as it starts, when there was no night yet.
        store.fillMotion()
        val breathing = store.fillBreathing()
        val variability = store.fillHrv()
        println("TOUR seeded $dbFile ${tables.size} tables, the breathing of $breathing nights and the variability of $variability")
        app.getSharedPreferences("setup", Context.MODE_PRIVATE).edit().putBoolean("skipped", true).commit()
        app.getSharedPreferences("band_card", Context.MODE_PRIVATE).edit().putString("model", "Xiaomi Smart Band 10").commit()
        // The towns are made up, and so is their weather.
        sky.answers(app.features.weather)
        // A birthday, which the heart-rate zones are worked out from.
        app.features.update { it.copy(profile = UserProfile(178, 78f, LocalDate.of(1985, 5, 20), 1, 8_000, 400)) }
        script!!.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
            val (name, qualifiers, steps) = (line.split("|") + listOf("", "")).take(3)
            runCatching { visit(app, name, qualifiers, steps.split(">").map(String::trim).filter(String::isNotEmpty)) }
                .onFailure { println("TOUR FAIL $name: $it"); it.stackTrace.take(6).forEach { l -> println("    $l") } }
        }
    }

    /** The app starts even with no script to follow. Left running, it would take part in every test after this one in the process. */
    @After
    fun end() {
        val work = (RuntimeEnvironment.getApplication() as OpenMemeBandApp).features.scope
        air.cancel()
        OmronInReach.near.clear()
        work.cancel()
        for (i in 1..2_000) {
            if (work.coroutineContext.job.isCompleted) break
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        // Only now: on its way out the app would look for its TV in the house of whoever draws the pictures.
        house.close()
        TvFeature.replacement = null
    }

    private fun visit(app: OpenMemeBandApp, name: String, qualifiers: String, steps: List<String>) {
        phone = if ("lying" in qualifiers) Phone.LYING else if ("typing" in qualifiers) Phone.TYPING else null
        val zoomed = "zoomed" in qualifiers
        val height = phone?.height ?: if ("tall" in qualifiers) 3600 else if ("half" in qualifiers) (if (zoomed) 342 else 400) else 891
        val width = phone?.width ?: if (zoomed) 320 else if ("narrow" in qualifiers) 384 else 411
        val theme = if ("night" in qualifiers) "night" else "notnight"
        val language = if ("english" in qualifiers) "en-rUS" else "pt-rBR"
        RuntimeEnvironment.setQualifiers("+$language-w${width}dp-h${height}dp-${if (width > height) "land" else "port"}-$theme-xhdpi")
        Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, if ("ampm" in qualifiers) "12" else "24")
        val size = Regex("\\bx([\\d.]+)").find(qualifiers)?.groupValues?.get(1)?.toFloat()
        RuntimeEnvironment.setFontScale(size ?: if ("huge" in qualifiers) 2f else if ("big" in qualifiers) 1.5f else 1f)
        runBlocking { FeatureSettings(app).let { s -> s.update { it.copy(themeMode = ThemeMode.SYSTEM, reduceMotion = true) } } }
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // A loading circle that never stops would keep the clock of the test busy.
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        // The app goes on with a refused one as it opens, and here there is nothing to do that work.
        app.features.health.healthConnect.dropHistory()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        activity = controller.get()
        settle(3000)
        coverAll()
        val band = if ("band" in qualifiers) SimulatedBand(app).also { it.connect() } else null
        val devices = InputDevices(app)
        if (band != null) settle(2000)
        for (step in steps) {
            when {
                step.startsWith("tab:") -> navigator().select(Tab.valueOf(step.drop(4)))
                step.startsWith("route:") -> navigator().push(route(step.drop(6)))
                step.startsWith("scroll:") -> scroll(step.drop(7).toFloat())
                step.startsWith("shot:") -> shot("$name-${step.drop(5)}")
                step == "live" -> run(app, band!!)
                step == "lost" -> app.features.health.gps.onDisconnected()
                step == "nights" -> nights(app)
                step == "lifts" -> lifts(app)
                step == "routine" -> routine(app)
                step == "stronger" -> stronger(app)
                step == "going" -> going(app)
                step == "hearts" -> hearts(app)
                step == "unwritten" -> unwritten(app)
                step == "diary" -> diary(app)
                step == "felt" -> felt(app)
                step == "evenings" -> evenings(app)
                step == "used" -> used(app)
                step == "stood" -> stood(app)
                step == "walked" -> walked(app)
                step == "labs" -> labs(app)
                step.startsWith("age:") -> app.features.update { it.copy(profile = it.profile?.copy(birthday = LocalDate.now().minusYears(step.drop(4).toLong()).minusDays(100))) }
                step == "cpap" -> cpap(app)
                step == "moments" -> LivedDays(app).moments()
                step == "omron" -> omron(app)
                step.startsWith("alone:") -> alone(app, step.drop(6))
                step == "tvs" || step.startsWith("tvs:") -> tvs(app, step.drop(4))
                step == "update" || step.startsWith("update:") -> {
                    newerVersion(app)
                    // Which version it is the app asks as it opens. Some of what went wrong it also forgets then.
                    activity = controller.recreate().get()
                    settle(3000)
                    updateAt(app, step.drop(7))
                }
                step == "updated" -> {
                    newerVersion(app)
                    github.install(100_290)
                    activity = controller.recreate().get()
                    settle(3000)
                }
                step == "tvapp" -> band!!.apps += SimulatedBand.QuickApp(TvBandApp.APP, "TV")
                step.startsWith("week:") -> week(app, step.drop(5).split(":").map(String::toInt))
                step.startsWith("history:") -> history(app, step.drop(8))
                step.startsWith("page:") -> {
                    shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
                    band!!.openWorkoutPage(step.drop(5).toInt())
                }
                step == "found" -> app.found()
                step.startsWith("wrist:") -> begun(band!!, step.drop(6).toInt())
                step == "over" -> band!!.run {
                    // Its record stays away for as long as pictures are taken.
                    training.filesAfterMs = Duration.ofDays(1).toMillis()
                    finishWorkout()
                }
                step == "away" -> band!!.disconnect()
                step.startsWith("cities:") -> cities(app, step.drop(7))
                step.startsWith("room:") -> band!!.weather.room = step.drop(5).toInt()
                step.startsWith("faces:") -> faces(app, band!!, step.drop(6))
                step == "camera" -> band!!.appMenu.value = BandPreferences.withCamera()
                step.startsWith("pin:") -> band!!.lock.value = BandPreferences.withPin(locked = step == "pin:locked")
                step == "button" -> devices.taken("Xiaomi Smart Band 10")
                step.startsWith("photos:") -> photos(app, step.drop(7))
                step.startsWith("later:") -> ShadowSystemClock.advanceBy(Duration.ofMinutes(step.drop(6).toLong()))
                step == "dump" -> roots().forEach { dump(it.semanticsOwner.rootSemanticsNode, 0) }
                step.startsWith("wait:") -> settle(step.drop(5).toLong())
                step.startsWith("type:") -> type(step.drop(5).substringBefore('='), step.substringAfter('='))
                step.startsWith("pick:") -> pick(step.drop(5))
                else -> tap(step)
            }
            settle(if (step.startsWith("tab:") || step.startsWith("route:")) 4000 else 900)
            // The step may have opened a window.
            coverAll()
        }
        shot(name)
        println("TOUR OK $name")
        // A workout left going would go on in the next pictures, and what is said of one that is over would stay in them.
        if (band?.exercise?.counts == true) {
            band.finishWorkout()
            settle(900)
        }
        band?.disconnect()
        app.features.health.awaited.close()
        devices.forget()
        controller.pause().stop().destroy()
    }

    /** What a Galaxy S25+ puts over the app, in dp: lying down, its camera at one side and its three buttons at the other; standing, the keyboard. */
    private enum class Phone(val width: Int, val height: Int, val bars: Insets, val camera: Insets, val keyboard: Int) {
        LYING(832, 384, Insets.of(0, 24, 48, 0), Insets.of(36, 0, 0, 0), 0),
        TYPING(384, 832, Insets.of(0, 36, 0, 24), Insets.NONE, 320),
    }

    private fun coverAll() = phone?.let { p ->
        windows().forEach { (view, _) -> cover(view, p.bars, p.camera, p.keyboard) }
        settle(600)
    }

    companion object {
        /** Before the app starts, because it opens Health Connect on its own. */
        @BeforeClass
        @JvmStatic
        fun madeUpHealthConnect() {
            if (System.getenv("TOUR") != null) HealthConnectAccess.replacement = ::TourHealthConnect
        }
    }

    /** Plays 26 minutes of an outdoor run as the band would send it, so the live card has something to show. */
    private fun run(app: OpenMemeBandApp, band: SimulatedBand) {
        val gps = app.features.health.gps
        begun(band, 1, SimulatedBand.Telling.NOTHING)
        for (second in 1..1560) {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            val bpm = (118 + second / 40 + 6 * kotlin.math.sin(second / 90.0)).toInt()
            gps.onBand(Incoming.Workout(WorkoutMessage.Stats(heartRate = bpm, calories = second / 6, steps = second * 27 / 10, distanceM = second * 28 / 10)))
        }
    }

    /** The wrist counts 3, 2, 1 before it begins. */
    private fun begun(band: SimulatedBand, sport: Int, telling: SimulatedBand.Telling = SimulatedBand.Telling.NUMBERS) {
        band.startWorkout(sport, telling)
        repeat(60) { if (band.exercise?.counts != true) settle(300) }
        settle(600)
    }

    /** "São Paulo, Brasil=28;Lisboa, Portugal=17": the weather is on, the first is the main city, and each has those degrees. */
    private fun cities(app: OpenMemeBandApp, list: String) {
        val places = list.split(';').mapIndexed { i, city -> WeatherPlace(city.substringBefore('='), 10.0 + i, 20.0 + i).also { sky[it] = city.substringAfter('=').toInt() } }
        app.features.update { it.copy(weatherOn = true, weatherPlace = places.first(), weatherFollow = false, weatherCities = places.drop(1)) }
    }

    /** Nights that the band recorded: the last one, which it hasn't closed yet, one that is cut, and others that are whole. */
    private fun nights(app: OpenMemeBandApp) = listOf(1, 2, 3, 40, 41).forEach { ago ->
        val start = LocalDate.now().minusDays(ago + 1L).atTime(23, 5 + ago).atZone(ZoneId.systemDefault()).toEpochSecond()
        val night = recording(start, finished = ago > 1, blocks = 48, seen = listOf(571, 520, 473), cut = if (ago == 3) 300_000 else null)
        RecordingStore.keep(app, night, now = System.currentTimeMillis() / 1000)
    }

    /** Three exercises written down in each strength workout of the database, most of them a little heavier than the time before. */
    private fun lifts(app: OpenMemeBandApp) = app.features.health.store.workouts().filter { it.sport == 308 }.sortedBy { it.start }.forEachIndexed { i, w ->
        val more = listOf(0.0, 2.5, 0.0, 5.0, 2.5, 7.5, 7.5, 5.0, 10.0)[i % 9] + 5 * (i / 9)
        app.putSession(
            w.start + 240, "Supino reto" to "10x${50 + more} 8x${55 + more} 6x${60 + more}", "Agachamento" to "10x${70 + 2 * more} 8x${80 + 2 * more} 5x${90 + 2 * more}",
            "Barra fixa" to "${6 + i % 4} ${6 + i % 3} 5",
        )
    }

    /** Three sessions in each of the last fourteen weeks, every one for muscles of its own, two of them with warm-ups. In the last whole week there is an exercise that the app doesn't know. */
    private fun routine(app: OpenMemeBandApp) = (13L downTo 0L).forEach { back ->
        val first = Period.WEEK.startOf(LocalDate.now()).minusWeeks(back)
        val more = listOf(1, 0, 2, 1)[(back % 4).toInt()]
        fun sets(n: Int, each: String) = List(n) { each }.joinToString(" ")
        val push = listOf("Supino reto" to "w12x20 w8x40 " + sets(4 + more, "8x60"), "Desenvolvimento com halteres" to sets(3, "10x16"), "Tríceps na polia" to sets(3, "12x25"))
        val pull = listOf("Barra fixa" to sets(3, "8"), "Remada curvada" to sets(3 + more, "10x50"), "Rosca direta" to sets(3, "12x25"))
        val legs = listOf("Agachamento" to "w10x40 " + sets(4, "8x80"), "Leg press" to sets(3 + more, "10x160"), "Stiff" to sets(3, "10x60"), "Panturrilha em pé" to sets(3, "15x40"))
        val odd = if (back == 1L) listOf("Circuito do professor" to sets(3, "15")) else emptyList()
        listOf(1L to push, 3L to pull, 5L to legs + odd).forEach { (day, exercises) ->
            val at = first.plusDays(day).atTime(18, 5).atZone(ZoneId.systemDefault()).toEpochSecond()
            if (at < System.currentTimeMillis() / 1000) app.putSession(at, *exercises.toTypedArray())
        }
    }

    /**
     * Two strength sessions in each week of the last year. Four exercises go up, each at its own pace, one comes down in the last weeks, one stays where it was,
     * and one was begun two weeks ago.
     */
    private fun stronger(app: OpenMemeBandApp) {
        val luck = Random(11)
        val now = System.currentTimeMillis() / 1000
        for (back in 51L downTo 0L) for (day in listOf(1L, 4L)) {
            val at = Period.WEEK.startOf(LocalDate.now()).minusWeeks(back).plusDays(day).atTime(18, 5).atZone(ZoneId.systemDefault()).toEpochSecond()
            if (at >= now) continue
            val week = 51 - back
            // The first set is the best one: the load that makes it worth so many kilos in one repetition, on a day a little better or worse than others.
            fun sets(worth: Double): String {
                val reps = 8 + luck.nextInt(3)
                val kg = (worth * luck.nextDouble(0.97, 1.03) * (37 - reps) / 36 / 2.5).roundToInt() * 2.5
                return "${reps}x$kg ${reps - 1}x$kg ${reps - 2}x$kg"
            }
            app.putSession(
                at,
                *listOfNotNull(
                    "Agachamento livre" to sets(80 + 0.8 * week),
                    "Supino reto" to sets(66 + 0.4 * week),
                    ("Levantamento terra" to sets(90 + 2.6 * (week - 38))).takeIf { back < 13 },
                    "Barra fixa" to (5 + week / 9 + luck.nextInt(2)).let { "$it ${it - 1} ${it - 2}" },
                    "Remada curvada" to sets(70 - 1.1 * (week - 39).coerceAtLeast(0)),
                    "Rosca direta" to sets(34.0),
                    ("Elevação lateral com halteres" to "12x8 12x8 11x8").takeIf { back < 2 },
                ).toTypedArray(),
            )
        }
    }

    /** A strength session under way, its last set three minutes old, and one that ended half an hour before it began, which may be the same workout. */
    private fun going(app: OpenMemeBandApp) {
        val now = System.currentTimeMillis() / 1000
        // Those of the picture before.
        StrengthLogStore.sessions(app).filter { it.start > now - 86_400 }.forEach { StrengthLogStore.delete(app, it.id) }
        app.putSession(now - 2_400, "Agachamento" to "w10x40 8x80 8x80")
        app.putSession(now - 480, "Supino reto" to "w12x20 w8x40 8x60 8x60", "Remada curvada" to "10x50 10x50")
    }

    /** Seven tests of the balance on one leg in the last half year, the last one yesterday. In one of them nobody closed the eyes. */
    private fun stood(app: OpenMemeBandApp) = listOf(
        Triple(171L, 22.4, 4.1), Triple(140L, 31.0, 5.0), Triple(96L, 28.7, null), Triple(63L, 36.2, 6.3), Triple(41L, 44.9, 7.9), Triple(15L, 41.3, 7.2), Triple(1L, 52.6, 9.4),
    ).forEachIndexed { nth, (daysAgo, open, closed) ->
        val at = LocalDate.now().minusDays(daysAgo).atTime(9, 12).atZone(ZoneId.systemDefault()).toEpochSecond()
        listOf(0.7, 1.0, 0.8).forEachIndexed { i, share ->
            HomeTestStore.save(app, OneLegTry(at + 90 * i, Eyes.OPEN, if (i == 0) Leg.LEFT else Leg.RIGHT, (open * share * 10).toInt() / 10.0, 0.061 - 0.003 * nth))
            if (closed != null) HomeTestStore.save(app, OneLegTry(at + 90 * (3 + i), Eyes.CLOSED, Leg.RIGHT, (closed * share * 10).toInt() / 10.0, 0.142 - 0.004 * nth))
        }
    }

    /** Walks of six minutes in the last half year: five by GPS, one on a course of 30 metres, and yesterday two by GPS, the second one without an answer to how hard it was. */
    /** Three collections of a person that nobody is, half a year apart. */
    private fun labs(app: OpenMemeBandApp) {
        val today = LocalDate.now().toEpochDay()
        fun keep(back: Long, marker: LabMarker, value: Double, low: Double?, high: Double?) =
            LabStore.put(app, LabResult(0, today - back, marker.key, "", value, unit = marker.unit, low = low, high = high))
        listOf(370L to 0, 185L to 1, 6L to 2).forEach { (back, i) ->
            keep(back, LabMarker.CHOLESTEROL, listOf(232.0, 214.0, 183.0)[i], null, 190.0)
            keep(back, LabMarker.HDL, listOf(38.0, 41.0, 46.0)[i], 40.0, null)
            keep(back, LabMarker.GLUCOSE, listOf(104.0, 97.0, 92.0)[i], 70.0, 99.0)
            keep(back, LabMarker.PLATELETS, listOf(231_000.0, 244_000.0, 250_000.0)[i], 150_000.0, 450_000.0)
        }
        LabStore.put(app, LabResult(0, today - 6, LabMarker.CRP.key, "", 0.5, LabSign.UNDER, "mg/L", high = 5.0))
    }

    private fun walked(app: OpenMemeBandApp) {
        fun walk(daysAgo: Long, minute: Int, metres: Double, pace: List<Double>, body: WalkBody.Told, effort: Int?, grade: Grade = Grade.GOOD, course: WalkDone.Course? = null) {
            val at = LocalDate.now().minusDays(daysAgo).atTime(9, minute).atZone(ZoneId.systemDefault()).toEpochSecond()
            val gps = course == null
            val walked = Walked(metres, pace.map { it * metres / pace.sum() }, 0.takeIf { gps }, 0.takeIf { gps }, false.takeIf { gps }, MetricQuality(grade, 350, 98))
            HomeTestStore.save(app, WalkDone(at, walked, body, course, effort))
        }
        fun body(before: Int, end: Int, highest: Int, drop: Int, steps: Int) = WalkBody.Told(before, end, highest, HeartRateRecovery.Drop(drop, exact = drop % 2 == 0), steps)
        val even = listOf(103.0, 101.0, 100.0, 99.0, 98.0, 102.0)
        walk(168, 4, 531.0, even, body(84, 118, 121, 17, 668), 5)
        walk(131, 11, 548.0, even, body(81, 117, 119, 18, 676), 5)
        walk(97, 2, 566.0, even, body(80, 121, 124, 21, 684), 5, Grade.FAIR)
        walk(58, 40, 502.0, even, body(79, 114, 117, 19, 660), 4, course = WalkDone.Course(30.0, 16))
        walk(44, 9, 559.0, even, body(78, 118, 122, 22, 681), 4)
        walk(23, 6, 583.0, even, body(77, 120, 124, 24, 690), 5)
        walk(1, 3, 604.0, listOf(108.0, 104.0, 101.0, 100.0, 98.0, 100.0), body(76, 122, 126, 26, 702), 7)
        walk(1, 41, 598.0, even, body(80, 124, 127, 27, 699), null)
    }

    /** The strength workout of yesterday at noon with its heart rate, and the session of its nine sets. Around the sixth one the band read nothing. */
    private fun hearts(app: OpenMemeBandApp) {
        val noon = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        val noted = app.features.health.store.putLifts(noon, 112, 131, 138, 144, 126, null, 135, 118, 122)
        app.putSession(noted, "Supino reto" to "w12x20 8x60 8x60 7x60", "Remada curvada" to "10x50 10x50 9x50", "Rosca direta" to "12x12.5 11x12.5")
    }

    /** The strength workout of yesterday at noon, of which nobody wrote down a set, and a session of the week before, which has them in rows. */
    private fun unwritten(app: OpenMemeBandApp) {
        val noon = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()
        app.features.health.store.putLifts(noon, 112, 131, 138, 144, 126, 129, 135, 118, 122)
        StrengthLogStore.sessions(app).filter { it.start in noon..noon + 3_600 }.forEach { StrengthLogStore.delete(app, it.id) }
        app.putSession(noon - 7 * 86_400, "Supino reto" to "w12x20 8x60 8x60 8x60", "Remada curvada" to "10x50 10x50 10x50")
    }

    /**
     * The morning diary of every night of the database. After a drink, mostly before a day off, the heart rests 5 bpm higher, its variability is a quarter
     * lower and the night gets a point less. A late coffee, a screen, a nap and a tea, in the user's own words, change nothing. Once a tour.
     */
    /** An alarm ended two nights in three, at times that nobody keeps to, and the bedtime reminder was turned on a month ago. */
    private fun evenings(app: OpenMemeBandApp) {
        val luck = Random(5)
        val nights = app.features.health.store.sleeps(0, System.currentTimeMillis() / 1000).filter { !it.nap }.sortedBy { it.start }.takeLast(90)
        nights.forEachIndexed { i, night ->
            if (i == 0) EveningsStore.reminder(app, false, night.start - 3_600)
            if (i == nights.size - 30) EveningsStore.reminder(app, true, night.start - 3_600)
            val alarm = if (luck.nextInt(3) < 2) night.end + 60 else Evenings.NONE
            EveningsStore.look(app, Evenings.Alarm(night.end - 8 * 3_600, alarm, Evenings.NONE))
        }
    }

    private fun diary(app: OpenMemeBandApp) {
        if (SleepDiaryStore.all(app).isNotEmpty()) return
        val store = app.features.health.store
        val here = ZoneId.systemDefault()
        val luck = Random(3)
        fun one(factor: Factor, percent: Int) = factor.takeIf { luck.nextInt(100) < percent }
        store.sleeps(0, System.currentTimeMillis() / 1000).filter { !it.nap }.forEach { night ->
            val day = Instant.ofEpochSecond(night.end).atZone(here).toLocalDate()
            val drink = one(Factor.ALCOHOL, if (day.dayOfWeek >= DayOfWeek.SATURDAY) 60 else 8)
            val less = if (drink == null) 0 else 1
            val entry = SleepDiaryStore.Entry(
                quality = 3 + luck.nextInt(3) - less, energy = 3 + luck.nextInt(3) - less,
                factors = listOfNotNull(drink, one(Factor.CAFFEINE, 30), one(Factor.SCREEN, 45), one(Factor.NAP, 15)).map { it.key }.toSet() +
                    listOfNotNull("${SleepDiaryStore.OWN}chá de camomila".takeIf { day.toEpochDay() % 4 == 0L }),
            )
            SleepDiaryStore.save(app, day.toEpochDay(), entry)
            if (drink != null) {
                store.writableDatabase.execSQL("UPDATE summaries SET resting_hr = resting_hr + 5 WHERE ts = ?", arrayOf(day.atStartOfDay(here).toEpochSecond()))
                store.writableDatabase.execSQL("UPDATE hrv SET rmssd = rmssd * 0.75 WHERE start < ? AND end_ts > ?", arrayOf(night.end, night.start))
            }
        }
        store.notifyChanged()
    }

    private fun felt(app: OpenMemeBandApp) = app.features.health.store.workouts().sortedBy { it.start }.forEachIndexed { i, w ->
        FeltEffortStore.rate(app, Span(w.start, w.end), listOf(5, 7, 4, 6, 8, 5, 3, 7, 6)[i % 9])
    }

    /** Ten days of what the band notes of its own use: what lit its screen, a shower each morning, one night off the wrist, and three charges. */
    private fun used(app: OpenMemeBandApp) {
        fun at(ago: Long, hour: Int, minute: Int, second: Int = 0) = LocalDate.now().minusDays(ago).atTime(hour, minute, second).atZone(ZoneId.systemDefault()).toEpochSecond()
        fun once(why: Int, at: Long, seconds: Long = 0) = Line(1, "$why", at, seconds, "")
        fun charge(at: Long, minutes: Long, from: Int, to: Int) = Line(3, "3", at, minutes * 60, "$from,${if (to == 100) 2 else 1},$to,4,0,0")
        // Why, how often in a day at least, and for how many seconds at most.
        val why = listOf(Triple(5, 70, 16), Triple(7, 40, 12), Triple(1, 14, 40), Triple(3, 8, 90), Triple(9, 1, 30), Triple(20, 5, 10), Triple(11, 1, 40), Triple(23, 1, 900))
        val lines = (0L..9L).flatMap { ago ->
            val day = Random(ago)
            val lit = why.flatMap { (code, least, longest) -> List(least + day.nextInt(least / 2 + 1)) { once(code, at(ago, 7 + day.nextInt(16), day.nextInt(60), day.nextInt(60)), 1L + day.nextInt(longest)) } }
            val shower = 5 + day.nextInt(15)
            lit + listOf(once(18, at(ago, 7, shower)), once(17, at(ago, 7, shower + 20 + day.nextInt(15))))
        } + listOf(once(18, at(4, 22, 48)), once(17, at(3, 6, 31))) +
            listOf(charge(at(27, 19, 40), 52, 18, 100), charge(at(15, 21, 5), 47, 24, 100), charge(at(4, 7, 8), 21, 31, 66), Line(3, "15", at(15, 21, 55), 0, "2,0,0,0,0,0"))
        app.features.health.store.let { it.putUsage(lines.filter { line -> line.at < System.currentTimeMillis() / 1000 }, it.bandNumber(SimulatedBand.ADDRESS)) }
    }

    /**
     * "120917355543=;365001234=Mãos": the faces of the band, with the first in use. Those that come with it are as it has them, and the ones of
     * them that aren't here are hidden. Any other came in a file, with two looks.
     */
    private fun faces(app: OpenMemeBandApp, band: SimulatedBand, list: String) {
        val came = BandFaces.ofFirmware327().associateBy { it.id }
        band.faces.clear()
        list.split(';').forEachIndexed { i, face ->
            val (id, name) = face.split('=')
            val own = came[id]
            val looks = listOf(Look("Vermelho", 0xFFC02020.toInt()), Look("Azul", 0xFF2040C0.toInt()))
            if (own == null) app.features.files.previews.saveFace(id, FaceFiles.make(id, name, *looks.toTypedArray()))
            band.faces += (own ?: SimulatedBand.Face(id, name, current = false, removable = true, styles = looks.map { it.name })).also {
                it.current = i == 0
                it.hidden = false
            }
        }
        band.faces += (came.values - band.faces.toSet()).onEach { it.hidden = true }
    }

    /** A face of one's own made anew with the pictures in these files, separated by ';'. */
    private fun photos(app: OpenMemeBandApp, files: String) {
        val faces = app.features.photoFaces
        runBlocking {
            faces.draft.filterNotNull().first()
            faces.change { PhotoDraft() }
            faces.add(files.split(';').map { inGallery(File(it).readBytes()) })
        }
    }

    /**
     * The whole history is on its way to Health Connect: with "5" five pieces of it went, with "5!" the one after them was refused. With "steps=5" it is
     * that of the steps alone. For this picture only.
     */
    private fun history(app: OpenMemeBandApp, what: String) = runBlocking {
        val export = app.features.health.healthConnect
        val pieces = what.substringAfter('=')
        export.askForHistory(only = what.substringBefore('=', "").ifEmpty { null })
        repeat(pieces.trimEnd('!').toInt()) { export.sendHistory() }
        if (pieces.endsWith('!')) {
            TourHealthConnect.refuses = true
            export.sendHistory()
            TourHealthConnect.refuses = false
        }
    }

    /** Somebody signed in to a myAir account that nobody has, with a CPAP that was on in most of the nights that the band recorded. Once a tour. */
    private fun cpap(app: OpenMemeBandApp) {
        val health = app.features.health
        if (health.cpap.state.value.signedIn) return
        SoftwareKeyStore.install()
        val luck = Random(7)
        val myAir = PretendMyAir()
        MyAirClient.internet = myAir.http
        val today = LocalDate.now()
        val here = ZoneId.systemDefault()
        fun time(day: LocalDate) = day.atStartOfDay(here).toEpochSecond()
        health.store.sleeps(time(today.minusDays(120)), time(today.plusDays(1))).filter { !it.nap }.forEach { slept ->
            val woke = Instant.ofEpochSecond(slept.end).atZone(here).toLocalDate()
            if (woke != today && luck.nextInt(9) == 0) return@forEach
            val on = slept.start - 60 * (4 + luck.nextInt(14))
            val off = slept.end - 60 * luck.nextInt(25)
            val out = on + (off - on) * (35 + luck.nextInt(30)) / 100
            val mask = listOf(on to out, out + 60 * (6 + luck.nextInt(9)) to off)
            val worn = mask.sumOf { (start, end) -> end - start }
            val events = List(3 + luck.nextInt(16)) {
                val kind = listOf("obstructiveApnea", "obstructiveApnea", "hypopnea", "hypopnea", "hypopnea", "centralApnea", "rera")[luck.nextInt(7)]
                val (start, end) = mask[luck.nextInt(2)]
                PretendMyAir.Event(kind, Instant.ofEpochSecond(start + ((end - start - 90) * luck.nextDouble()).toLong()), 10L + luck.nextInt(12) + if (luck.nextInt(6) == 0) 25 else 0)
            }
            val counted = events.count { it.kind != "rera" } * 3600.0 / worn
            myAir.nights[woke.minusDays(1)] = PretendMyAir.Night(
                (worn / 60).toInt(), events, mask.map { (start, end) -> Instant.ofEpochSecond(start) to Instant.ofEpochSecond(end) }, Math.round(counted * 10) / 10.0,
                leak = Math.round(luck.nextDouble() * 140) / 10.0, score = 88 + luck.nextInt(12),
            )
        }
        runBlocking { health.cpap.signIn(myAir.email, myAir.password) }
        repeat(200) { if (health.cpap.state.value.let { it.running || it.older }) settle(300) }
        println("TOUR cpap ${myAir.nights.size} nights, trouble ${health.cpap.state.value.trouble}")
    }

    /** What the scale and the monitor do by themselves. */
    private val air = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))

    /** A scale and a blood pressure monitor that nobody has, paired with this phone, with all that they measured in two months. Once a tour. */
    private fun omron(app: OpenMemeBandApp) {
        val readers = app.features.health.omron
        if (readers.values.any { it.state.value.on }) return
        SoftwareKeyStore.install()
        shadowOf(app.getSystemService(BluetoothManager::class.java).adapter).setEnabled(true)
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        val luck = Random(3)
        val now = LocalDateTime.now()
        fun times(days: Long, every: Long, vararg hours: Int) = (days downTo 0 step every).flatMap { ago -> hours.map { now.toLocalDate().minusDays(ago).atTime(it, luck.nextInt(60)) } }.filter { it < now }
        val scale = PretendOmron(OmronModel.SCALE)
        for ((i, at) in times(58, 2, 7).withIndex()) {
            val kg = 84.6 - i * 0.08 + luck.nextInt(-4, 5) / 10.0
            scale.weigh(0, at, Math.round(kg * 10) / 10.0, fat = Math.round((29.4 - i * 0.05) * 10) / 10.0, muscle = 31.2 + i / 10 / 10.0, visceral = 12 - i / 15, bmr = 1_742 - i, bmi = Math.round(kg / 3.1684 * 10) / 10.0)
        }
        scale.weigh(1, now.minusDays(1), 61.3, fat = 33.0, muscle = 26.1, visceral = 5, bmr = 1_310, bmi = 23.9)
        val monitor = PretendOmron(OmronModel.PRESSURE)
        for (at in times(29, 1, 7, 21)) {
            val high = luck.nextInt(12) == 0
            monitor.press(0, at, 118 + luck.nextInt(14) + if (high) 16 else 0, 74 + luck.nextInt(10) + if (high) 9 else 0, 60 + luck.nextInt(14), moved = high, irregular = luck.nextInt(20) == 0)
        }
        for (device in listOf(scale, monitor)) {
            val reader = readers.getValue(device.model)
            val reach = OmronInReach(device, air).apply { appear() }
            device.waitsForApp = true
            val known = air.async { (reader.pair {} as? OmronEntry.Who)?.let { reader.choose(it, 0) } }
            settle(600)
            reach.callOut()
            repeat(200) { if (!known.isCompleted) settle(300) }
            println("TOUR ${device.model} paired ${known.isCompleted && reader.state.value.on}, trouble ${reader.state.value.trouble}")
            device.waitsForApp = false
        }
    }

    /**
     * Both devices are read by themselves from now on, and this is how that stands: each "waits" for its next measurement, "rests" for a while because it called with
     * nothing new, was "missed" as it went away in the middle, or "asks", since Android knows it no more. With "deaf" Bluetooth is off, with "silent" the
     * app may show no notifications, and with "off" nobody turned it on.
     */
    private fun alone(app: OpenMemeBandApp, how: String) {
        omron(app)
        if (!OmronInReach.adapter.isEnabled) OmronInReach.radio(true)
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(how != "silent")
        for (reach in OmronInReach.near.values) {
            val reader = app.features.health.omron.getValue(reach.device.model)
            val watch = app.features.health.omronWatch.getValue(reach.device.model)
            fun wait(until: () -> Boolean) = repeat(200) { if (!until()) settle(300) }
            reach.device.mishap = { null }
            reach.bond = BluetoothDevice.BOND_BONDED
            // What the step before left behind goes with a reading that comes to an end.
            if (reader.state.value.run { trouble != null || missedAt != null }) {
                reader.readNow()
                reach.callOut()
                wait { reader.state.value.run { step == null && missedAt == null } }
            }
            reader.readAlone(false)
            settle(600)
            reader.readAlone(how != "off")
            settle(600)
            when (how) {
                "rests" -> reach.callOut().also { wait { watch.state.value.again != null } }
                "missed" -> {
                    reach.device.mishap = { Mishap.GONE }
                    reach.callOut()
                    wait { reader.state.value.missedAt != null }
                }
                "asks" -> {
                    reach.bond = BluetoothDevice.BOND_NONE
                    reach.callOut()
                    wait { reader.state.value.trouble != null }
                }
            }
            println("TOUR ${reach.device.model} by itself: ${reader.state.value.alone}, ${watch.state.value}, trouble ${reader.state.value.trouble}, missed ${reader.state.value.missedAt}")
        }
        if (how == "deaf") OmronInReach.radio(false)
    }

    /** Five days of blood pressure measurements that began so many days ago, with three each morning and evening since, but without so many of the last ones. */
    private fun week(app: OpenMemeBandApp, args: List<Int>) {
        val now = LocalDateTime.now()
        val from = now.toLocalDate().minusDays(args[0].toLong())
        val luck = Random(5)
        val times = (0L until 5).flatMap { day -> listOf(7, 20).flatMap { hour -> (1..3).map { from.plusDays(day).atTime(hour, it * 2) } } }
        val readings = times.filter { it < now }.dropLast(args.getOrElse(1) { 0 }).map {
            PressureReading(it, 118 + luck.nextInt(14), 74 + luck.nextInt(8), 60 + luck.nextInt(14), moved = false, irregular = false, cuffWell = true, wristWell = true)
        }
        app.features.health.store.putOmron(readings.mapIndexed { i, it -> OmronRecord(i, byteArrayOf(i.toByte()), it) }, OmronOwner("5f1c09aa", 0))
        app.features.pressureWeek.keep(Week(Plan(from, 5, LocalTime.of(7, 0), LocalTime.of(20, 0)), reminds = true))
    }

    private fun navigator() = ViewModelProvider(activity)[Navigator::class.java]

    private fun route(name: String): Route {
        val (kind, arg) = (name.split(":", limit = 2) + "").take(2)
        return when (kind) {
            "Sleep" -> Route.Sleep()
            "Metric" -> Route.MetricDetail(Metric.valueOf(arg))
            "Settings" -> Route.SettingsSub(SettingsPage.valueOf(arg))
            "Tips" -> Route.Tips()
            "Workout" -> Route.Workout(arg.toLong())
            "StrengthSession" -> Route.StrengthSession(arg.toLong())
            "StrengthExercise" -> Route.StrengthExercise(arg)
            "ActiveMinutes" -> Route.ActiveMinutes()
            "LightMovement" -> Route.LightMovement()
            "TrainingWeeks" -> Route.TrainingWeeks(arg.ifEmpty { null })
            "TrainingMonths" -> Route.TrainingMonths(arg.ifEmpty { null })
            "OtherApp" -> Route.OtherAppMetric(arg)
            "AppRules" -> Route.AppRules(arg)
            // By how many days ago it ended.
            "CpapNight" -> Route.CpapNight(LocalDate.now().minusDays(arg.toLong() + 1))
            "Omron" -> Route.Omron(OmronModel.valueOf(arg))
            "HeartMover" -> Route.HeartMover(LifeThing.Kind.valueOf(arg.substringBefore(':')), arg.substringAfter(':'))
            "OnlyOnBand" -> Route.OnlyOnBand(arg.ifEmpty { null }?.let(WristMenu::valueOf))
            "HealthArea" -> Route.HealthArea(HealthArea.valueOf(arg))
            "LabDay" -> Route.LabDay(LocalDate.now().toEpochDay() - 6)
            "LabSeries" -> Route.LabSeries(LabStore.all(RuntimeEnvironment.getApplication()).last { it.marker == arg }.series)
            else -> Class.forName("club.touchtech.openmemeband.ui.nav.Route\$$kind").getField("INSTANCE").get(null) as Route
        }
    }

    /** The app is one that was published, and there is a newer one. */
    private fun newerVersion(app: OpenMemeBandApp) {
        github.install(100_287)
        github.publish(
            100_290, "Os dados do dia chegam assim que a pulseira conecta, para quem está com o app aberto", "Com o celular cheio, o app continua aberto, avisa e guarda depois",
            "TV pelo pulso: a pulseira vira controle remoto da TV com Google TV", bytes = ByteArray(14_419_304),
        )
        app.updater.looksNow()
    }

    /**
     * That one is as far as [at] says: a percent of its download, "installing", what it waits for ("workout", "sending") or why it failed
     * ("no_answer", "no_room", "wrong_file", "refused", "unverified").
     */
    private fun updateAt(app: OpenMemeBandApp, at: String) = app.updater.putAt(
        when {
            at.isEmpty() -> UpdateStep.Offered
            at.toIntOrNull() != null -> UpdateStep.Downloading(at.toInt())
            at == "installing" -> UpdateStep.Installing
            else -> UpdateHold.entries.find { it.name.lowercase() == at }?.let { UpdateStep.Held(it) } ?: UpdateStep.Failed(UpdateFailure.valueOf(at.uppercase()))
        },
    )

    private var house = PretendHouse()

    /**
     * A house with three TVs, of which this phone commands the bedroom's and the living room's, the one in use. That one is on, or how [now] says: "off", out
     * of the wall when "away", with no memory of this phone when it "refuses" it, and out of its reach when the phone has "nowifi". With "none" no TV is paired.
     */
    private fun tvs(app: OpenMemeBandApp, now: String) {
        SoftwareKeyStore.install()
        val feature = app.features.tv
        feature.remote.rest()
        feature.tvs.read().list.forEach { feature.tvs.forget(it.id) }
        house.close()
        house = PretendHouse()
        TvFeature.replacement = house
        val names = listOf("Quarto", "Sala de estar", "Escritório")
        val there = names.mapIndexed { i, name -> house.put(SimulatedTv("Chromecast", "AA:BB:CC:DD:EE:0$i"), "192.168.0.2$i", name) }
        if (now != "none") for (i in 0..1) {
            feature.pairer.begin(FoundTv(names[i], "192.168.0.2$i", there[i].mac))
            repeat(200) { if (feature.pairer.state.value !is Pairing.Code) settle(60) }
            feature.pairer.code(there[i].code.orEmpty())
            repeat(200) { if (feature.pairer.state.value !is Pairing.Done) settle(60) }
            feature.pairer.stop()
        }
        println("TOUR paired with ${feature.tvs.read().list.map { it.name }}")
        when (now) {
            "off" -> there[1].turn(false)
            "away" -> there[1].unplug()
            "refuses" -> there[1].forgetPhones()
            "nowifi" -> house.barred = TvTrouble.NO_NETWORK
        }
        feature.remote.rest()
    }

    /** Lets the background readers finish (real threads) and then the screen (the paused main looper). */
    private fun settle(ms: Long) {
        val looper = shadowOf(Looper.getMainLooper())
        repeat((ms / 60).toInt().coerceAtLeast(1)) {
            Thread.sleep(35)
            looper.idleFor(Duration.ofMillis(60))
            // Nothing draws a frame here on its own, and Compose lays out what changed only when one is drawn.
            windows().forEach { (view, _) ->
                if (view.isLayoutRequested && view.width > 0) {
                    view.measure(View.MeasureSpec.makeMeasureSpec(view.width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(view.height, View.MeasureSpec.EXACTLY))
                    view.layout(view.left, view.top, view.right, view.bottom)
                }
                view.draw(scratch)
            }
        }
    }

    private fun windows(): List<Pair<View, WindowManager.LayoutParams>> {
        val type = Class.forName("android.view.WindowManagerGlobal")
        val global = type.getMethod("getInstance").invoke(null)
        fun list(field: String) = type.getDeclaredField(field).apply { isAccessible = true }.get(global) as List<*>
        return list("mViews").map { it as View }.zip(list("mParams").map { it as WindowManager.LayoutParams }).filter { it.first.isShown || it.first == activity.window.decorView }
    }

    private fun roots(): List<RootForTest> = windows().reversed().flatMap { found(it.first) }

    private fun found(view: View): List<RootForTest> = when {
        view is RootForTest -> listOf(view)
        view is ViewGroup -> (0 until view.childCount).flatMap { found(view.getChildAt(it)) }
        else -> emptyList()
    }

    /** Of a field, what it asks for. The spaces that hold a line together are written as any other in the script. */
    private fun words(n: SemanticsNode): String = listOf(
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text },
        n.config.getOrNull(SemanticsProperties.HintText).orEmpty(),
        n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" "),
    ).filter(String::isNotBlank).joinToString(" ").replace('\u00a0', ' ').trim()

    private fun all(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::all)

    /** Whether [n] is on the page in front. The weeks beside it are ready too, with buttons, charts and lists of their own. */
    private fun inFront(n: SemanticsNode): Boolean = n.positionInRoot.x in 0f..<(n.root as View).width.toFloat()

    /** All there is, what is in front first. */
    private fun nodes(): List<SemanticsNode> = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }.sortedBy { !inFront(it) }

    private fun tap(label: String) {
        val hit = nodes().filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.let { c ->
            c.firstOrNull { words(it) == label } ?: c.firstOrNull { words(it).startsWith(label) } ?: c.firstOrNull { words(it).contains(label, true) }
        }
        if (hit == null) println("TOUR no '$label'") else hit.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun type(label: String, text: String) {
        val field = nodes().firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null && label in words(it) }
        if (field == null) println("TOUR no field '$label'") else field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))
    }

    /** The next value of the chart on the card that has [label], as a screen reader asks for it. */
    private fun pick(label: String) {
        val charts = nodes().filter { n -> SemanticsActions.CustomActions in n.config && listOfNotNull(n, n.parent).any { label in words(it) } }
        val chart = charts.lastOrNull(::inFront) ?: charts.lastOrNull()
        if (chart == null) println("TOUR no chart '$label'") else chart.config[SemanticsActions.CustomActions].first().action()
    }

    private fun scroll(dp: Float) {
        val px = dp * activity.resources.displayMetrics.density
        nodes()
            .filter { it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
            .maxByOrNull { it.size.height }?.config?.get(SemanticsActions.ScrollBy)?.action?.invoke(0f, px)
    }

    private fun dump(n: SemanticsNode, depth: Int) {
        val w = words(n)
        if (w.isNotEmpty()) println("DUMP " + " ".repeat(depth) + (if (n.config.getOrNull(SemanticsActions.OnClick) != null) "* " else "") + w + " " + n.boundsInRoot)
        n.children.forEach { dump(it, depth + 1) }
    }

    private fun shot(name: String) {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        windows().forEach { (view, params) ->
            if (view.width == 0) return@forEach
            if (params.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND != 0) canvas.drawColor(((params.dimAmount * 255).toInt() shl 24))
            val at = IntArray(2)
            view.getLocationOnScreen(at)
            var x = at[0].toFloat()
            var y = at[1].toFloat()
            if (view != decor && view.width < decor.width && x == 0f) x = (decor.width - view.width) / 2f
            if (view != decor && view.height < decor.height && y == 0f) y = (decor.height - view.height) / 2f
            canvas.save()
            canvas.translate(x, y)
            view.draw(canvas)
            canvas.restore()
        }
        phone?.let { p ->
            val dp = activity.resources.displayMetrics.density
            val shade = Paint().apply { color = 0x40808080 }
            fun strip(left: Int, top: Int, right: Int, bottom: Int) = canvas.drawRect(left * dp, top * dp, right * dp, bottom * dp, shade)
            strip(0, 0, p.camera.left, p.height)
            strip(p.width - p.bars.right, 0, p.width, p.height)
            strip(0, p.height - p.keyboard, p.width, p.height)
        }
        File(out, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
