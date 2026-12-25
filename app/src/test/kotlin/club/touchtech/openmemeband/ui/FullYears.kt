package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.OpenMemeBandApp
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.ExternalRow
import club.touchtech.openmemeband.health.OmronOwner
import club.touchtech.openmemeband.health.RecordingStore
import club.touchtech.openmemeband.health.SleepDiaryStore
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.WellbeingStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.putCpap
import club.touchtech.openmemeband.health.putExternal
import club.touchtech.openmemeband.health.putOmron
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.health.recording
import club.touchtech.openmemeband.health.sleeps
import club.touchtech.openmemeband.health.workouts
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapNight
import club.touchtech.openmemeband.protocol.cpap.MachineEvent
import club.touchtech.openmemeband.protocol.features.UsageRecord
import club.touchtech.openmemeband.protocol.omron.BodyReading
import club.touchtech.openmemeband.protocol.omron.OmronRecord
import club.touchtech.openmemeband.protocol.omron.PressureReading
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import org.json.JSONArray
import org.json.JSONObject

/**
 * What tools/tour/seed.py leaves out of the years in the app's store, as full as somebody's who uses all of the app: the sets of every workout,
 * the diary of each morning, a mood a day and a symptom a week, each night on a CPAP, a weight and a blood pressure a day, what the band noted
 * of its own use, the person's own scale and blood pressure monitor, and the last nights recorded for the study of apnea. The same years always
 * get the same.
 */
internal class FullYears(private val app: OpenMemeBandApp) {
    private val store = app.features.health.store
    private val zone = ZoneId.systemDefault()
    private val luck = Random(5)
    private val nights = store.sleeps(0, System.currentTimeMillis() / 1000).filter { !it.nap && it.end - it.start > 4 * 3_600 }

    fun add() {
        lifts()
        mornings()
        cpap()
        otherApps()
        used()
        omron()
        // Nobody keeps years of these: over half a megabyte each.
        nights.takeLast(60).forEach { RecordingStore.keep(app, recording(it.start - 600, awake = it.end, blocks = ((it.end - it.start) / 600).toInt(), seen = listOf(571, 520, 473)), now = it.end) }
    }

    private fun day(at: Long): LocalDate = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()

    /**
     * Puts [root] where the app has its file [name]. The app writes all of a file again for each thing noted in it, which takes minutes with
     * years of them. [touch] is a change of the app's own that changes nothing: whoever has read the file hears that it is another.
     */
    private fun write(name: String, root: JSONObject, touch: () -> Unit) {
        File(app.filesDir, name).writeText(root.toString())
        touch()
    }

    private fun <T> array(from: Iterable<T>, of: (T) -> Any) = JSONArray(from.map(of))

    /** Six exercises of four sets in each workout, a little heavier every month. */
    private fun lifts() {
        val workouts = store.workouts().map { it.start }.sorted()
        val sessions = array(workouts.withIndex()) { (i, start) ->
            val exercises = array(0..5) { k ->
                val sets = array(0..3) { s -> JSONObject().put("reps", 12 - 2 * s).put("kg", 20.0 + i / 12 + 2.5 * s).put("at", start + (k * 4 + s) * 120) }
                JSONObject().put("name", LIFTS[(i * 3 + k) % LIFTS.size]).put("sets", sets)
            }
            JSONObject().put("id", "$start").put("start", start).put("note", "").put("exercises", exercises)
        }
        write("strength_log.json", JSONObject().put("sessions", sessions)) { StrengthLogStore.change(app, 0) { it } }
        check(StrengthLogStore.sessions(app).sumOf { it.setCount } == workouts.size * 24)
    }

    private fun mornings() {
        val diary = JSONObject()
        nights.forEach { night ->
            val factors = SleepDiaryStore.Factor.entries.filter { luck.nextInt(8) == 0 }.map { it.key }
            diary.put("${day(night.end).toEpochDay()}", JSONObject().put("quality", 1 + luck.nextInt(5)).put("energy", 1 + luck.nextInt(5)).put("factors", JSONArray(factors)).put("note", "").put("updatedAt", night.end * 1000))
        }
        write("sleep_diary.json", diary) { SleepDiaryStore.update(app, 0) { it } }
        check(SleepDiaryStore.all(app).size == diary.length())
        val felt = JSONObject()
            .put("moods", array(nights) { JSONObject().put("id", "m${it.end}").put("at", it.end + 12 * 3_600).put("level", 1 + luck.nextInt(5)) })
            .put("symptoms", array(nights.chunked(7)) { week -> JSONObject().put("id", "s${week[0].end}").put("name", listOf("Dor de cabeça", "Azia")[luck.nextInt(2)]).put("start", week[0].end + 7 * 3_600).put("intensity", 1 + luck.nextInt(5)).put("note", "") })
        write("wellbeing.json", felt) { WellbeingStore.deleteMood(app, "") }
        check(WellbeingStore.moods(app).size == nights.size && WellbeingStore.symptoms(app).isNotEmpty())
    }

    /** The mask off once in the night, and as many events as a treated apnea still has. */
    private fun cpap() {
        val worn = nights.associateBy { day(it.start - 12 * 3_600) }.map { (evening, night) ->
            val middle = (night.start + night.end) / 2
            val mask = listOf("maskOn" to night.start - 300, "maskOff" to middle, "maskOn" to middle + 600, "maskOff" to night.end)
            val events = List(4 + luck.nextInt(18)) {
                val at = night.start + luck.nextLong(night.end - night.start - 60)
                BreathingEvent(listOf("obstructiveApnea", "hypopnea", "centralApnea", "rera")[luck.nextInt(4)], at, at + 15, 15)
            }.sortedBy { it.start }
            val minutes = ((night.end - night.start) / 60 - 5).toInt()
            CpapNight(evening, minutes, events.count { it.name != "rera" } * 60.0 / minutes, leak = 8.4, maskTimes = 2, score = 92, breathing = events, machine = mask.map { (what, at) -> MachineEvent(what, at) })
        }
        check(store.putCpap(worn) == worn.size)
    }

    /** A scale and an Omron that write to Health Connect. */
    private fun otherApps() = store.putExternal(
        nights.flatMap {
            val at = it.end + 900
            listOf(
                ExternalRow("w$at", "weight", at, at, null, 78 + luck.nextDouble(3.0), app = "com.scale"),
                ExternalRow("p$at", "pressure", at + 60, at + 60, null, 112.0 + luck.nextInt(20), 70.0 + luck.nextInt(14), app = "com.cuff"),
            )
        },
        pass = 1,
    )

    /** Some 140 lines a day: what lit its screen, a shower each morning, and a charge every eleven days. */
    private fun used() {
        fun line(type: Int, code: Int, at: Long, seconds: Long = 0, rest: String = "") = UsageRecord.Line(type, "$code", at, seconds, rest)
        val lines = nights.withIndex().flatMap { (i, night) ->
            val lit = List(140) { line(1, listOf(5, 5, 5, 7, 7, 1, 3, 20)[luck.nextInt(8)], night.end + luck.nextLong(16 * 3_600), 1 + luck.nextLong(16)) }
            val shower = listOf(line(1, 18, night.end + 1_200), line(1, 17, night.end + 2_600))
            lit + shower + if (i % 11 == 0) listOf(line(3, 3, night.end + 14 * 3_600, 3_000, "18,2,100,4,0,0")) else emptyList()
        }.distinct()
        check(store.putUsage(lines, store.bandNumber(SimulatedBand.ADDRESS)) == lines.size)
    }

    /** A weighing each morning, and the blood pressure after it and in the evening. */
    private fun omron() {
        fun clock(at: Long) = Instant.ofEpochSecond(at).atZone(zone).toLocalDateTime()
        val weighed = nights.mapIndexed { i, night ->
            BodyReading(clock(night.end + 1_200), 78 + luck.nextDouble(3.0), 22 + luck.nextDouble(2.0), 34 + luck.nextDouble(1.0), 8, 1_700 + luck.nextInt(60), 25.1, number = i + 1)
        }
        val taken = nights.flatMap { listOf(it.end + 1_500, it.end + 14 * 3_600) }.map { at ->
            PressureReading(clock(at), 112 + luck.nextInt(20), 70 + luck.nextInt(14), 55 + luck.nextInt(15), moved = false, irregular = false, cuffWell = true, wristWell = true)
        }
        val records = (weighed + taken).map { OmronRecord(0, byteArrayOf(1), it) }
        check(store.putOmron(records, OmronOwner("5f1c09aa", 0), zone) == records.size)
    }

    companion object {
        val LIFTS = listOf("Supino reto", "Agachamento", "Remada curvada", "Desenvolvimento", "Levantamento terra", "Rosca direta", "Tríceps corda", "Barra fixa", "Leg press")
    }
}
