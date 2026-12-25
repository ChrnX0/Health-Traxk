package club.touchtech.openmemeband.ui

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.putMinutes
import club.touchtech.openmemeband.health.putRaw
import club.touchtech.openmemeband.health.putRoute
import club.touchtech.openmemeband.health.putSamples
import club.touchtech.openmemeband.health.putWorkout
import club.touchtech.openmemeband.health.putWorkoutFields
import club.touchtech.openmemeband.protocol.activity.ActivityFile
import club.touchtech.openmemeband.protocol.activity.ActivityFileId
import club.touchtech.openmemeband.protocol.activity.MinuteSample
import club.touchtech.openmemeband.protocol.activity.WorkoutField
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.settings.TrackImportViewModel
import club.touchtech.openmemeband.ui.workouts.WorkoutsViewModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.CRC32

/** What a workout's page tells beyond its summary: calories along the way, the numbers of its own sport and the race forecasts. */
class WorkoutMeasuresTest : RealApp() {
    private val store get() = app.features.health.store
    private val start = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** A workout from the band: [fields] is what its summary filled in besides the columns of the workouts table. */
    private fun workout(
        at: Long, minutes: Int, sport: Int, subtype: Int, distanceM: Int? = null, cadence: Int? = null, steps: Int? = null, pace: Int? = null,
        up: Int? = null, down: Int? = null, fields: Map<WorkoutField, Number>,
    ) {
        store.putWorkout(
            HealthStore.Workout(
                start = at, end = at + minutes * 60, tz = 0, sport = sport, fileSubtype = subtype, durationS = minutes * 60, distanceM = distanceM,
                kcal = fields[WorkoutField.TOTAL_KCAL]?.toInt(), avgHr = 120, maxHr = 150, minHr = 80, steps = steps, avgPaceS = pace, avgCadence = cadence,
                ascentM = up, descentM = down, load = null, effect = null,
            ),
            null,
        )
        store.putWorkoutFields(at, fields.mapKeys { it.key.id })
    }

    private fun strength(at: Long, minutes: Int, active: Int, total: Int = active + 65) = workout(
        at, minutes, sport = 308, subtype = 8,
        fields = mapOf(WorkoutField.DURATION to minutes * 60, WorkoutField.ACTIVE_KCAL to active, WorkoutField.TOTAL_KCAL to total),
    )

    private fun aRun(at: Long) = workout(
        at, 30, sport = 1, subtype = 22, distanceM = 5_000, cadence = 168, steps = 5_040, pace = 344,
        fields = mapOf(
            WorkoutField.MAX_CADENCE to 182, WorkoutField.AVG_GROUND_CONTACT to 245, WorkoutField.AVG_PACE to 344, WorkoutField.FASTEST_PACE to 271,
            WorkoutField.AVG_SPEED to 10.5, WorkoutField.MAX_SPEED to 13.3,
            WorkoutField.PREDICTED_5K to 1_721, WorkoutField.PREDICTED_10K to 3_550, WorkoutField.PREDICTED_HALF to 7_925, WorkoutField.PREDICTED_MARATHON to 17_100,
        ),
    )

    private fun aRide(at: Long) = workout(
        at, 60, sport = 6, subtype = 23, distanceM = 24_300, cadence = 84, up = 120, down = 95,
        fields = mapOf(
            WorkoutField.TOTAL_KCAL to 612, WorkoutField.AVG_CYCLING_CADENCE to 84, WorkoutField.AVG_SPEED to 24.3, WorkoutField.MAX_SPEED to 41.0,
            WorkoutField.MAX_ALTITUDE to 792, WorkoutField.MIN_ALTITUDE to 741,
        ),
    )

    /** Forty lengths of a pool; the zeros are what the band sends for what isn't of this sport. */
    private fun aSwim(at: Long) = workout(
        at, 40, sport = 9, subtype = 9, distanceM = 1_000,
        fields = mapOf(
            WorkoutField.LENGTHS to 40, WorkoutField.POOL_LENGTH to 25, WorkoutField.STROKES to 620, WorkoutField.AVG_STROKE_RATE to 28,
            WorkoutField.MAX_STROKE_RATE to 34, WorkoutField.AVG_SWOLF to 42, WorkoutField.BEST_SWOLF to 38, WorkoutField.SWIM_STYLE to 2,
            WorkoutField.STEPS to 0, WorkoutField.MAX_CADENCE to 0, WorkoutField.SETS to 0, WorkoutField.JUMPS to 0, WorkoutField.AVG_GROUND_CONTACT to 0,
        ),
    )

    /** One calorie every [every] seconds. */
    private fun burnt(minutes: Int, every: Int) = List(minutes * 60) { if (it % every == 0) 1 else 0 }

    /** The band's file with every second of a strength workout: when each stretch began, from the start, and its calories. */
    private fun seconds(at: Long, vararg stretches: Pair<Int, List<Int>>) {
        val body = ByteArrayOutputStream().apply {
            fun le(v: Long) = repeat(4) { write((v shr (8 * it)).toInt() and 0xFF) }
            write(ActivityFileId(at, 0, 3, 1, 8, 0).toBytes())
            write(0)
            // Heart, calories, oxygen and stress, all of them there.
            repeat(2) { write(0xCC) }
            stretches.forEach { (from, kcal) ->
                le(kcal.size.toLong())
                le(at + from)
                write(0)
                kcal.forEach { listOf(120, it, 0, 0).forEach(::write) }
            }
        }.toByteArray()
        val crc = CRC32().apply { update(body) }.value
        store.putRaw(ActivityFile.parse(body + ByteArray(4) { (crc shr (8 * it)).toByte() }))
    }

    /** As wide as a Galaxy S25+, which is narrower than most. */
    private fun show(at: Long = start, fontScale: Float = 1f, language: String = "pt-rBR") {
        open(language, height = 6000, fontScale = fontScale, width = 384)
        go(Route.Workout(at))
    }

    @Test
    fun `calories are told minute by minute`() {
        strength(start, minutes = 20, active = 180, total = 245)
        seconds(start, 0 to burnt(10, every = 10) + burnt(10, every = 5))
        show()
        assertSees("Calorias por minuto")
        assertSees("média 9,0 · máx. 12,0")
        assertSees("180 kcal de atividade, das 245 kcal do treino")
        assertFalse("nothing to hold it against yet", sees("Linha tracejada"))
        assertEquals(List(20) { "$it:00 · ${if (it < 10) "6,0" else "12,0"} kcal/min" }, tips("Calorias por minuto"))
        tap("Como é calculado")
        assertSees("Cada barra é a média de 1 min de treino")
    }

    @Test
    fun `seconds that don't add up to the band's total draw nothing`() {
        strength(start, minutes = 20, active = 300)
        seconds(start, 0 to burnt(20, every = 10))
        show()
        assertSees("Ainda não há com o que comparar")
        assertFalse(sees("Calorias por minuto"))
    }

    @Test
    fun `a pause is an empty space with nothing to say`() {
        strength(start, minutes = 20, active = 90, total = 90)
        seconds(start, 0 to burnt(5, every = 10), 15 * 60 to burnt(5, every = 5))
        show()
        assertEquals((0..4).map { "$it:00 · 6,0 kcal/min" } + (15..19).map { "$it:00 · 12,0 kcal/min" }, tips("Calorias por minuto"))
        assertFalse("there is nothing besides the activity", sees("kcal de atividade, das"))
        tap("Como é calculado")
        assertSees("Espaço vazio é pausa")
        assertFalse(sees("um total maior"))
    }

    @Test
    fun `a long workout has wider bars and says so`() {
        strength(start, minutes = 150, active = 900)
        seconds(start, 0 to burnt(150, every = 10))
        show()
        assertEquals(List(30) { i -> "${if (i < 12) "${i * 5}" else "${i / 12}:${"%02d".format(i % 12 * 5)}"}:00 · 6,0 kcal/min" }, tips("Calorias por minuto"))
        tap("Como é calculado")
        assertSees("Cada barra é a média de 5 min de treino")
    }

    @Test
    fun `workouts like it give the usual rate from the fourth on`() {
        // 6, 8, 10 and 12 a minute, the day before being the oldest of the numbers.
        listOf(120, 160, 200, 240).forEachIndexed { i, kcal -> strength(start - (i + 1) * DAY, minutes = 20, active = kcal) }
        strength(start, minutes = 20, active = 180)
        seconds(start, 0 to burnt(10, every = 10) + burnt(10, every = 5))
        seconds(start - DAY, 0 to burnt(20, every = 10))
        show()
        assertSees("Linha tracejada: seu normal, 9,0 kcal/min (treinos comparados: 4)")
        back()
        go(Route.Workout(start - DAY))
        assertSees("média 6,0 · máx. 6,0")
        assertFalse("only three came before it", sees("Linha tracejada"))
    }

    @Test
    fun `a workout without a file of its seconds has the page it always had`() {
        strength(start, minutes = 20, active = 180)
        show()
        assertSees("Ainda não há com o que comparar")
        assertFalse(sees("Calorias por minuto"))
        assertFalse("strength fills in nothing else", sees("Mais medidas deste treino"))
        assertFalse(sees("Previsão de prova"))
    }

    @Test
    fun `a swim tells the numbers of a swim, and none that came empty`() {
        aSwim(start)
        show()
        assertSees("Mais medidas deste treino")
        listOf("Piscinas 40 de 25 m", "Braçadas 620 28 por min · máx. 34", "SWOLF médio 42 melhor: 38").forEach(::assertSees)
        listOf("Cadência", "Passos", "Séries", "Remadas", "Pulos", "Contato com o solo").forEach { assertFalse("$it came empty", sees(it)) }
        tap("Como é calculado")
        assertSees("SWOLF soma os segundos e as braçadas de uma piscina")
    }

    @Test
    fun `a swim's pace per kilometre, which its page doesn't tell, isn't compared either`() {
        fun swim(at: Long, pace: Int) = workout(at, 40, sport = 9, subtype = 9, distanceM = 1_000, pace = pace, fields = mapOf(WorkoutField.LENGTHS to 40))
        for (day in 1..4) swim(start - day * DAY, pace = 1_500)
        swim(start, pace = 1_350)
        show()
        assertSees("Um treino como os seus outros")
        tap("Comparar")
        assertSees("Contra o último parecido")
        listOf("Mais rápido", "Ritmo", "/km").forEach { assertFalse(it, sees(it)) }
    }

    @Test
    fun `metres that mean nothing for a sport don't choose the workouts it is compared with`() {
        fun lifting(at: Long, metres: Int?) = workout(at, 40, sport = 308, subtype = 8, distanceM = metres, fields = emptyMap())
        listOf(null, 40, 300, 12).forEachIndexed { i, metres -> lifting(start - (i + 1) * DAY, metres) }
        lifting(start, 90)
        show()
        assertSees("Um treino como os seus outros")
        tap("Comparar")
        assertSees("Contra o último parecido")
    }

    /** As Mi Fitness exports some, and as a file from an app that knew no pulse brings them. The band was on the wrist: one beat more each minute. */
    private fun withoutPulse(at: Long, bpm: Int, sport: Int = 308, subtype: Int = 8, distanceM: Int? = null) {
        store.putWorkout(
            HealthStore.Workout(
                start = at, end = at + 1_800, tz = 0, sport = sport, fileSubtype = subtype, durationS = 1_800, distanceM = distanceM, kcal = 240, avgHr = null,
                maxHr = null, minHr = null, steps = null, avgPaceS = null, avgCadence = null, ascentM = null, descentM = null, load = null, effect = null,
            ),
            null,
        )
        store.putMinutes(0, List(31) { MinuteSample(at + it * 60, heartRate = bpm + it) })
    }

    @Test
    fun `a workout that came without a pulse has that of its minutes in the list, on its page and when compared`() {
        withoutPulse(start - DAY, 100)
        withoutPulse(start, 120)
        show()
        assertSees("média 135 · máx. 150")
        assertTrue("on top of the page: ${texts()}", await { ("Frequência cardíaca média" to "135 bpm") in texts().zipWithNext() })
        tap("Comparar")
        assertSees("Frequência cardíaca média +20 bpm")
        go(Tab.WORKOUTS)
        assertSees("240 kcal · 135 bpm")
        assertSees("240 kcal · 115 bpm")
    }

    @Test
    fun `earlier workouts that came without a pulse count for what is usual`() {
        for (day in 1..4) withoutPulse(start - day * DAY, 100)
        withoutPulse(start, 120)
        show()
        assertSees("Batimento acima do seu normal")
        assertSees("Seu normal: 115 bpm (treinos comparados: 4)")
        assertSees("A cor é o batimento contra o que este esporte costuma pedir de você")
    }

    @Test
    fun `a run on the same way that came without a pulse is compared by that of its minutes`() {
        fun run(at: Long, bpm: Int) {
            withoutPulse(at, bpm, sport = 1, subtype = 22, distanceM = 3_000)
            store.putRoute(at, List(31) { HealthStore.Point(at + it * 60, -23.55 + it * 0.0009, -46.63, null, null) }, source = 1)
        }
        run(start - DAY, 100)
        run(start, 120)
        show()
        tap("Comparar")
        assertSees("No mesmo percurso")
        assertSees("Frequência cardíaca média 135 bpm 115 bpm")
        assertSees("Batimento máximo 150 bpm 130 bpm")
    }

    @Test
    fun `a ride's cadence is in turns of the pedal, not in steps`() {
        aRide(start)
        show()
        assertSees("Cadência 84 rpm")
        assertSees("Velocidade média 24,3 km/h máx. 41,0")
        assertSees("Ganho de elevação 120 m descida: 95 m")
        assertSees("Ponto mais alto 792 m mais baixo: 741 m")
        assertFalse(sees("ppm"))
    }

    @Test
    fun `a run tells its form and the race times the band forecasts`() {
        aRun(start)
        show()
        listOf("Cadência 168 ppm máx. 182", "Passos 5.040", "Passada 0,99 m", "Contato com o solo 245 ms", "Ritmo mais rápido 4:31 /km").forEach(::assertSees)
        assertSees("Previsão de prova")
        listOf("5 km 28:41", "10 km 59:10", "Meia maratona 2:12:05", "Maratona 4:45:00").forEach(::assertSees)
        assertFalse("the pace is in the big card already", sees("Velocidade média"))
        tap("Como é calculado")
        assertSees("Contato com o solo é quanto tempo o pé fica no chão")
        assertFalse("nobody swam", sees("SWOLF"))
    }

    @Test
    fun `a best that is no better than the average is not told, nor the height of a treadmill`() {
        workout(
            start, 30, sport = 3, subtype = 3, distanceM = 5_000, cadence = 168, pace = 344, up = 120, down = 95,
            fields = mapOf(WorkoutField.MAX_CADENCE to 168, WorkoutField.FASTEST_PACE to 350, WorkoutField.MAX_ALTITUDE to 792),
        )
        workout(
            start + 7_200, 40, sport = 9, subtype = 9, distanceM = 1_000,
            fields = mapOf(WorkoutField.STROKES to 620, WorkoutField.AVG_STROKE_RATE to 28, WorkoutField.MAX_STROKE_RATE to 28, WorkoutField.AVG_SWOLF to 42, WorkoutField.BEST_SWOLF to 42),
        )
        show()
        assertSees("Cadência 168 ppm")
        listOf("máx. 168", "Ritmo mais rápido", "Ganho de elevação", "Ponto mais alto").forEach { assertFalse(it, sees(it)) }
        back()
        go(Route.Workout(start + 7_200))
        assertSees("Braçadas 620 28 por min")
        assertSees("SWOLF médio 42")
        listOf("máx. 28", "melhor:").forEach { assertFalse(it, sees(it)) }
    }

    @Test
    fun `machines, ropes, gloves and frisbees have their own numbers too`() {
        fun one(sport: Int, subtype: Int, vararg fields: Pair<WorkoutField, Number>, sees: List<String>) {
            workout(start, 20, sport, subtype, fields = fields.toMap())
            back()
            go(Route.Workout(start))
            sees.forEach(::assertSees)
        }
        strength(start, minutes = 20, active = 100)
        show()
        one(13, 13, WorkoutField.ROWING_STROKES to 480, WorkoutField.AVG_ROWING_RATE to 24, WorkoutField.MAX_ROWING_RATE to 30, sees = listOf("Remadas 480 24 por min · máx. 30"))
        one(14, 14, WorkoutField.JUMPS to 1_250, WorkoutField.AVG_JUMP_RATE to 120, WorkoutField.MAX_JUMP_RATE to 0, WorkoutField.JUMP_INTERRUPTIONS to 3, sees = listOf("Pulos 1.250 120 por min", "Interrupções 3"))
        one(308, 8, WorkoutField.SETS to 12, sees = listOf("Séries 12"))
        one(500, 8, WorkoutField.PUNCHES to 320, WorkoutField.PERFECT_PUNCHES to 120, WorkoutField.GOOD_PUNCHES to 150, WorkoutField.MISSED_PUNCHES to 50, sees = listOf("Socos 320", "Perfeitos 120", "Bons 150", "Errados 50"))
        one(807, 8, WorkoutField.LIGHT_THROWS to 20, WorkoutField.MEDIUM_THROWS to 15, WorkoutField.HARD_THROWS to 0, sees = listOf("Arremessos leves 20", "Arremessos médios 15"))
        assertFalse(sees("Arremessos fortes"))
    }

    @Test
    fun `nothing is cut at the usual size`() {
        strength(start, minutes = 20, active = 180)
        aRide(start + 7_200)
        show()
        for ((at, said) in listOf(start to "Ainda não há com o que comparar", start + 7_200 to "Mais medidas deste treino")) {
            back()
            go(Route.Workout(at))
            assertSees("Frequência cardíaca média")
            assertSees(said)
            assertEquals(said, emptyList<String>(), cutTexts())
            assertEquals(said, emptyList<String>(), brokenWords())
        }
    }

    @Test
    fun `nothing is cut with large text`() {
        // Four workouts like it, so that the calories card has every line it can have.
        listOf(120, 160, 200, 240).forEachIndexed { i, kcal -> strength(start - (i + 1) * DAY, minutes = 20, active = kcal) }
        strength(start, minutes = 20, active = 180)
        seconds(start, 0 to burnt(10, every = 10) + burnt(10, every = 5))
        // Heart rates in all five zones.
        store.putSamples(start, List(120) { HealthStore.Sample(start + it * 10, 95 + it % 5 * 18, null, null) })
        aRun(start + 7_200)
        aSwim(start + 14_400)
        // The largest text Android offers.
        show(fontScale = 2f)
        for ((at, said) in listOf(start to "Linha tracejada", start to "VO₂ máximo", start + 7_200 to "Previsão de prova", start + 14_400 to "SWOLF médio")) {
            back()
            go(Route.Workout(at))
            assertSees(said)
            assertEquals(said, emptyList<String>(), cutTexts())
            assertEquals(said, emptyList<String>(), brokenWords())
            assertEquals(said, emptyList<String>(), unnamed())
        }
    }

    /** The page holds what it has read against what comes next, and compares the workout with all the others again when they differ. */
    @Test
    fun `the same readings are never told as something new`() {
        val minutes = 11
        store.putSets(start, 30, 32, 28, 31)
        store.putWorkoutFields(start, mapOf(WorkoutField.ACTIVE_KCAL.id to minutes * 6))
        seconds(start, 0 to burnt(minutes, every = 10))
        val run = start + 7_200
        aRun(run)
        store.putSamples(run, List(1_800) { HealthStore.Sample(run + it, 120 + it / 60, 2.8, 168) })
        store.putRoute(run, List(181) { HealthStore.Point(run + it * 10, -23.55 + it * 0.00025, -46.63, 760.0, 5.0) }, source = 1)
        open(height = 6000, width = 384)
        val page = WorkoutsViewModel(app)
        fun twice(at: Long) = runBlocking { page.workout(at)!!.let { page.extras(it) to page.extras(it) } }

        val (sets, setsAgain) = twice(start)
        assertTrue("rests, calories and zones: ${sets.falls.any}, ${sets.calories}, ${sets.zones}", sets.falls.any && sets.calories != null && sets.zones != null)
        assertTrue("a strength workout", sets == setsAgain)
        val (ran, ranAgain) = twice(run)
        assertTrue("a way with kilometres: ${ran.splits.size}", ran.route.size == 181 && ran.splits.size >= 5)
        assertTrue("a run", ran == ranAgain)
    }

    @Test
    fun `a file's workout is offered with the time and the distance that its page will have`() {
        fun at(second: Int) = Instant.ofEpochSecond(start + second)
        // 28 minutes and 40 seconds of running in 35 on the clock.
        val file = """
            <TrainingCenterDatabase xmlns="http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2"><Activities><Activity Sport="Running"><Id>${at(0)}</Id>
            <Lap StartTime="${at(0)}"><TotalTimeSeconds>1720</TotalTimeSeconds><DistanceMeters>5250</DistanceMeters><Track>
            <Trackpoint><Time>${at(0)}</Time><HeartRateBpm><Value>120</Value></HeartRateBpm></Trackpoint>
            <Trackpoint><Time>${at(2_100)}</Time><HeartRateBpm><Value>140</Value></HeartRateBpm></Trackpoint>
            </Track></Lap></Activity></Activities></TrainingCenterDatabase>
        """.trimIndent()
        val uri = Uri.parse("content://files/run.tcx")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file.byteInputStream() }
        open(height = 6000, width = 384)
        go(Route.SettingsSub(SettingsPage.IMPORT_TRACKS))
        ViewModelProvider(activity)[TrackImportViewModel::class.java].read(listOf(uri))
        assertSees("Corrida ao ar livre")
        assertSees("28:40 · 5,3 km")
        tap("Importar")
        assertSees("Treinos importados: 1")
        back()
        go(Route.Workout(start))
        listOf("5,3", "28:40").forEach(::assertSees)
    }

    private companion object {
        const val DAY = 86_400L
    }
}
