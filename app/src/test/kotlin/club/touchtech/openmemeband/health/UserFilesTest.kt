package club.touchtech.openmemeband.health

import android.content.Context
import club.touchtech.openmemeband.features.CycleData
import club.touchtech.openmemeband.features.CycleFile
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts
import club.touchtech.openmemeband.protocol.activity.Readiness
import club.touchtech.openmemeband.protocol.activity.SportZones
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.activity.TrainingPlan
import club.touchtech.openmemeband.protocol.activity.WearLog
import club.touchtech.openmemeband.protocol.activity.Wellbeing
import club.touchtech.openmemeband.protocol.activity.WristQuestions
import club.touchtech.openmemeband.protocol.cycle.Period
import club.touchtech.openmemeband.protocol.data.BatteryDrain
import club.touchtech.openmemeband.protocol.data.Span
import club.touchtech.openmemeband.protocol.discovery.NightMetric
import club.touchtech.openmemeband.protocol.discovery.SelfTrial
import club.touchtech.openmemeband.protocol.features.SensorField
import club.touchtech.openmemeband.protocol.features.SensorProfile
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The JSON files of things the user entered: what is written comes back, and damage never erases them. JUnit 4, for Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class UserFilesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun clean() {
        context.filesDir.listFiles().orEmpty().forEach { it.deleteRecursively() }
    }

    @Test
    fun `every zone version comes back`() {
        val first = SportZones.Version(1, 0, 10, SportZones.Method.RESERVE, listOf(100, 120, 140, 160, 175), 185, 60)
        val cleared = SportZones.Version(1, 50, 20, SportZones.Method.CUSTOM, null)
        SportZonesStore.add(context, first)
        SportZonesStore.add(context, cleared)
        assertEquals(listOf(first, cleared), SportZonesStore.all(context))
    }

    @Test
    fun `old dismissals are dropped`() {
        WorkoutSuggestionStore.dismiss(context, 100L..200L, 0)
        WorkoutSuggestionStore.dismiss(context, 1000L..1200L, 500)
        assertEquals(listOf(1000L..1200L), WorkoutSuggestionStore.dismissed(context))
    }

    @Test
    fun `planned workouts and goals don't overwrite each other`() {
        val a = TrainingPlan.Session("a", 20_000, 1080, 1, 30, 5000, "easy")
        val b = TrainingPlan.Session("b", 20_001, null, 6, null, null, "", TrainingPlan.Status.DONE, 1_728_000_000)
        TrainingPlanStore.save(context, listOf(a, b))
        TrainingPlanStore.setGoals(context, TrainingPlan.Goals(150, 0))
        TrainingPlanStore.save(context, listOf(a.copy(minutes = 45)))
        assertEquals(setOf(a.copy(minutes = 45), b), TrainingPlanStore.sessions(context).toSet())
        assertEquals(TrainingPlan.Goals(150, 0), TrainingPlanStore.goals(context))
        TrainingPlanStore.setGoals(context, TrainingPlan.Goals())
        TrainingPlanStore.delete(context, "a")
        assertEquals(listOf(b), TrainingPlanStore.sessions(context))
        assertEquals(TrainingPlan.Goals(), TrainingPlanStore.goals(context))
    }

    @Test
    fun `strength sets come back with body weight apart from a load, a warm-up from the others, and one that has no time from those that do`() {
        val sets = listOf(
            StrengthLog.Entry(12, 20.0, 5, warmUp = true), StrengthLog.Entry(8, 42.5, 10), StrengthLog.Entry(12, null, 90, estimated = true),
            StrengthLog.Entry(12, null, 91, later = true),
        )
        val s = StrengthLog.Session("1", 1, listOf(StrengthLog.Exercise("Row", sets)), "ok")
        StrengthLogStore.change(context, 1) { s }
        StrengthLogStore.change(context, 2) { s.copy(id = "2") }
        assertEquals(listOf(s, s.copy(id = "2")), StrengthLogStore.sessions(context))
        StrengthLogStore.delete(context, "1")
        assertEquals(listOf("2"), StrengthLogStore.sessions(context).map { it.id })
    }

    @Test
    fun `a strength session comes back as ended as it was, and one that goes on as it was before`() {
        val sets = listOf(StrengthLog.Exercise("Row", listOf(StrengthLog.Entry(8, 42.5, 1_010))))
        val going = StrengthLog.Session("1000", 1_000, sets)
        val ended = StrengthLog.finish(StrengthLog.Session("9000", 9_000, sets.map { e -> e.copy(sets = e.sets.map { it.copy(at = 9_010) }) }), 9_100)
        StrengthLogStore.change(context, 1_000) { going }
        StrengthLogStore.change(context, 9_000) { ended }
        assertEquals(listOf(going, ended), StrengthLogStore.sessions(context))
        assertEquals(listOf(false, true), StrengthLogStore.sessions(context).map { it.ended })
        StrengthLogStore.change(context, 9_000) { StrengthLog.resume(it) }
        assertEquals("nothing is left of it in the file", listOf(null, null), StrengthLogStore.sessions(context).map { it.doneAt })
        assertFalse("doneAt" in File(context.filesDir, "strength_log.json").readText())
    }

    @Test
    fun `wellbeing notes share a file without touching each other`() {
        val symptom = Wellbeing.Symptom("s", "Headache", 100, 4, null, "after lunch")
        val breath = Wellbeing.Breathing(200, 180, "BOX", 4, null, 72, null)
        val tip = Wellbeing.Tip("t", "Walk", 20_000, 20_007)
        val pause = Wellbeing.Pause("p", 20_000, 20_002, "trip")
        val mood = Wellbeing.Mood("m", 300, 2)
        WellbeingStore.save(context, mood)
        WellbeingStore.save(context, symptom)
        WellbeingStore.save(context, breath)
        WellbeingStore.save(context, tip)
        WellbeingStore.save(context, pause)
        WellbeingStore.save(context, tip.copy(outcome = Wellbeing.Outcome.HELPED))
        assertEquals(listOf(symptom), WellbeingStore.symptoms(context))
        assertEquals(listOf(breath), WellbeingStore.breathing(context))
        assertEquals(listOf(tip.copy(outcome = Wellbeing.Outcome.HELPED)), WellbeingStore.tips(context))
        WellbeingStore.deleteSymptom(context, "s")
        assertEquals(emptyList<Wellbeing.Symptom>(), WellbeingStore.symptoms(context))
        assertEquals(listOf(pause), WellbeingStore.pauses(context))
        WellbeingStore.save(context, mood.copy(level = 5))
        assertEquals(listOf(mood.copy(level = 5)), WellbeingStore.moods(context))
        WellbeingStore.deleteMood(context, "m")
        assertEquals(emptyList<Wellbeing.Mood>(), WellbeingStore.moods(context))
    }

    @Test
    fun `what is made of a file is made again only once it is another`() {
        val file = JsonFile("words.json")
        val made = mutableListOf<String>()
        val words = file.kept { root -> root.keys().asSequence().joinToString().also(made::add) }
        assertEquals("", words(context) + words(context))
        file.edit(context) { it.put("a", 1) }
        assertEquals("a a", words(context) + " " + words(context))
        // Not by the app: as a test does.
        val onDisk = File(context.filesDir, "words.json")
        onDisk.writeText("""{"b": 1, "c": 2}""")
        assertEquals("b, c", words(context))
        onDisk.delete()
        assertEquals("", words(context))
        assertEquals(listOf("", "a", "b, c", ""), made)
        // Damage is set aside, as when it is read.
        onDisk.writeText("""{"b": 1, "c""")
        assertEquals("", words(context))
        assertTrue(File(context.filesDir, "words.json.damaged").isFile)
        file.edit(context) { it.put("d", 1) }
        assertEquals("d", words(context))
    }

    /** All that a screen shows of a day asks for them, some of it while it is drawn. */
    @Test
    fun `what grows by the day is read once for all who ask, and again when it is another`() {
        SleepDiaryStore.save(context, 20_000, SleepDiaryStore.Entry(3, 3))
        val diary = SleepDiaryStore.all(context)
        assertSame(diary, SleepDiaryStore.all(context))
        SleepDiaryStore.update(context, 20_000) { it.copy(energy = 5) }
        assertEquals(5, SleepDiaryStore.all(context).getValue(20_000).energy)
        assertEquals(3, diary.getValue(20_000).energy)

        WellbeingStore.save(context, Wellbeing.Mood("m", 300, 2))
        assertSame(WellbeingStore.moods(context), WellbeingStore.moods(context))
        assertSame(WellbeingStore.pauses(context), WellbeingStore.pauses(context))
        WellbeingStore.save(context, Wellbeing.Pause("p", 20_000, 20_002, "trip"))
        assertEquals(listOf("p"), WellbeingStore.pauses(context).map { it.id })
        assertEquals(listOf(2), WellbeingStore.moods(context).map { it.level })
    }

    @Test
    fun `a damaged file is set aside before anything is written over it`() {
        val file = File(context.filesDir, "sport_zones.json")
        file.writeText("{ half a fi")
        SportZonesStore.add(context, SportZones.Version(0, 0, 1, SportZones.Method.CUSTOM, listOf(90, 110, 130, 150, 170)))
        assertEquals(1, SportZonesStore.all(context).size)
        assertTrue(File(context.filesDir, "sport_zones.json.damaged").readText().startsWith("{ half"))
    }

    @Test
    fun `a damaged diary, correction or privacy file is never lost to the next save`() {
        val damaged = "{\"20000\": {\"quality\": 4, \"no"
        listOf("sleep_diary.json", "sleep_adjustments.json", "route_privacy.json").forEach { File(context.filesDir, it).writeText(damaged) }
        SleepDiaryStore.save(context, 20_001, SleepDiaryStore.Entry(3, 3))
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 9_500, 2_000, 9_000))
        RoutePrivacyStore.setDefaultTrimMeters(context, 200.0)
        assertEquals(setOf(20_001L), SleepDiaryStore.all(context).keys)
        assertEquals(1, SleepAdjustmentsStore.count(context))
        assertEquals(200.0, RoutePrivacyStore.load(context).defaultTrimMeters, 0.0)
        listOf("sleep_diary.json", "sleep_adjustments.json", "route_privacy.json").forEach {
            assertEquals(it, damaged, File(context.filesDir, "$it.damaged").readText())
        }
    }

    @Test
    fun `diary, corrections and privacy zones written by earlier versions still read`() {
        File(context.filesDir, "sleep_diary.json").writeText(
            """{"20000":{"quality":4,"energy":2,"factors":["stress"],"note":"late","updatedAt":7},"19999":{"energy":5,"factors":[],"note":"","updatedAt":7}}""",
        )
        File(context.filesDir, "sleep_adjustments.json").writeText("""{"1000":{"start":2000,"end":9000,"updatedAt":7}}""")
        File(context.filesDir, "route_privacy.json").writeText("""{"defaultTrimMeters":150,"zones":[{"id":"z","label":"Home","lat":1.5,"lon":2.5,"radiusMeters":300}]}""")
        assertEquals(
            mapOf(20_000L to SleepDiaryStore.Entry(4, 2, setOf("stress"), "late", 7), 19_999L to SleepDiaryStore.Entry(null, 5, emptySet(), "", 7)),
            SleepDiaryStore.all(context),
        )
        assertEquals("the factors were in sight, and it had none", SleepDiaryStore.Factor.entries.associate { it.key to false }, SleepDiaryStore.get(context, 19_999)?.told)
        assertEquals(Span(2_000, 9_000), times(1_000, 9_500))
        assertEquals(RoutePrivacyStore.Config(150.0, listOf(RoutePrivacyStore.SavedZone("z", "Home", 1.5, 2.5, 300.0))), RoutePrivacyStore.load(context))
        SleepDiaryStore.save(context, 20_001, SleepDiaryStore.Entry(5, 5))
        SleepAdjustmentsStore.save(context, 90_000, 99_000, 91_000, 98_000)
        assertEquals(setOf(19_999L, 20_000L, 20_001L), SleepDiaryStore.all(context).keys)
        assertEquals(1, SleepDiaryStore.deleteRange(context, 20_000, 20_000))
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 9_500, 1_000, 9_500))
        assertEquals(1, SleepAdjustmentsStore.count(context))
    }

    /** The new times of the sleep recorded at [start]–[end], if it was corrected. */
    private fun times(start: Long, end: Long): Span? =
        SleepAdjustmentsStore.timesOf(listOf(HealthStore.Sleep(start, end, 0, null, null, null, null, null, null, null, false)), SleepAdjustmentsStore.all(context))[start]

    @Test
    fun `a corrected night keeps its times when the band sends it again with another start`() {
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 30_000, 2_000, 29_000))
        assertEquals(Span(2_000, 29_000), times(1_300, 30_000))
        assertNull("a nap after it", times(28_000, 33_000))
        assertTrue(SleepAdjustmentsStore.save(context, 1_300, 30_000, 3_000, 29_000))
        assertEquals("the older correction is replaced", 1, SleepAdjustmentsStore.count(context))
        assertTrue("its own times take the correction away", SleepAdjustmentsStore.save(context, 1_600, 30_000, 1_600, 30_000))
        assertEquals(0, SleepAdjustmentsStore.count(context))
    }

    @Test
    fun `only what the user changed in a night stops following the band`() {
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 15_000, 2_000, 15_000))
        assertEquals("it went on after the start was corrected", Span(2_000, 30_000), times(1_000, 30_000))
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 15_000, 2_000, 14_000))
        assertEquals("a few minutes apart in another file", Span(2_000, 14_000), times(1_000, 15_300))
        assertEquals("the end was given to a night that wasn't over", Span(2_000, 30_000), times(1_000, 30_000))
        assertEquals("nor past what is left of the record", Span(2_000, 9_000), times(1_000, 9_000))
        assertTrue(SleepAdjustmentsStore.save(context, 1_000, 15_000, 1_000, 14_000))
        assertEquals(Span(1_120, 14_000), times(1_120, 15_000))
        assertNull("nothing left to correct", times(1_000, 1_800))
    }

    @Test
    fun `one unreadable period costs only itself, and a damaged cycle file is set aside`() {
        val file = File(context.filesDir, "cycle.json")
        file.writeText("""{"enabled":true,"periods":[{"start":"2026-01-05","end":"2026-01-09","updated":3},{"start":"bad"}],"cycleDays":30,"modified":9}""")
        val read = CycleFile.load(context)
        assertEquals(listOf(Period(LocalDate.of(2026, 1, 5), LocalDate.of(2026, 1, 9), 3)), read.periods)
        assertEquals(30, read.settings.cycleDays)
        CycleFile.save(context, read)
        assertEquals(read, CycleFile.load(context))
        file.writeText("{ half")
        assertEquals(CycleData(), CycleFile.load(context))
        CycleFile.save(context, read)
        assertEquals("{ half", File(context.filesDir, "cycle.json.damaged").readText())
        CycleFile.save(context, CycleData())
        assertTrue(context.filesDir.list().orEmpty().none { it.startsWith("cycle.json") })
    }

    @Test
    fun `alert choices come back and HRV can't be left out of the recovery score`() {
        assertEquals(PersonalAlertNotifier.Choices(), PersonalAlertNotifier.choices(context))
        val choices = PersonalAlertNotifier.Choices(setOf(PersonalAlerts.Kind.HRV_DOWN), 5, 1380, 420)
        PersonalAlertNotifier.change(context) { choices }
        assertEquals(choices, PersonalAlertNotifier.choices(context))
        GuidancePrefs.changeLeftOut(context) { setOf(Readiness.Factor.HRV, Readiness.Factor.LOAD) }
        assertEquals(setOf(Readiness.Factor.LOAD), GuidancePrefs.leftOut(context))
    }

    @Test
    fun `battery samples are kept per band and tagged with its profile`() {
        BatteryLogStore.record(context, "A|…1111", 80, false, now = 1_000)
        BatteryLogStore.record(context, "A|…1111", 80, false, now = 2_000)
        val applied = SensorProfileStore.Applied(SensorProfile.ENDURANCE, mapOf(SensorField.HEART_RATE_INTERVAL to SensorField.OFF, SensorField.STRESS to 1), 2_500)
        SensorProfileStore.save(context, "A|…1111", applied)
        BatteryLogStore.record(context, "A|…1111", 79, false, now = 3_000)
        BatteryLogStore.record(context, "B|…2222", 50, true, now = 3_000)
        assertEquals(
            listOf(BatteryDrain.Sample(1_000, 80, false), BatteryDrain.Sample(3_000, 79, false, "ENDURANCE")),
            BatteryLogStore.list(context, "A|…1111"),
        )
        assertEquals(1, BatteryLogStore.list(context, "B|…2222").size)
        assertEquals(applied, SensorProfileStore.read(context, "A|…1111"))
        SensorProfileStore.save(context, "A|…1111", null)
        assertEquals(null, SensorProfileStore.read(context, "A|…1111"))
    }

    @Test
    fun `asleep and worn are kept in separate logs, and an app restart leaves neither open`() {
        SleepSignalStore.record(context, "A", WearLog.Event.ON, now = 1_000)
        SleepSignalStore.record(context, "A", WearLog.Event.ON, now = 1_500)
        WearLogStore.record(context, "A", WearLog.Event.OFF, now = 2_000)
        SleepSignalStore.closeOpen(context)
        assertEquals(listOf(WearLog.Entry(1_000, WearLog.Event.ON), WearLog.Entry(1_001, WearLog.Event.UNKNOWN)), SleepSignalStore.list(context, "A"))
        assertEquals(listOf(WearLog.Entry(2_000, WearLog.Event.OFF)), WearLogStore.list(context, "A"))
    }

    @Test
    fun `answers are kept apart for each firmware`() {
        FirmwareAnswersStore.record(context, "M2459", "3.2.7", mapOf("sos" to false, "setting_spo2" to true), now = 1_000)
        FirmwareAnswersStore.record(context, "M2459", "3.2.7", mapOf("sos" to false), now = 2_000)
        FirmwareAnswersStore.record(context, "M2459", "3.3.0", mapOf("sos" to true), now = 3_000)
        val (new, old) = FirmwareAnswersStore.list(context)
        assertEquals("3.3.0" to listOf(FirmwareAnswersStore.Answer("sos", true, 3_000)), new.version to new.answers)
        assertEquals(listOf(true to 1_000L, false to 1_000L), old.answers.map { it.offered to it.at })
    }

    @Test
    fun `alert reasons and trials share a file without touching each other`() {
        val trial = DiscoveryStore.Trial("t", "caffeine", SelfTrial.plan(NightMetric.HRV, 20_000, 6, 2, 7), setOf(20_001))
        val other = trial.copy(id = "u", factor = "Late dinner", notFollowed = emptySet())
        DiscoveryStore.setReason(context, 100, true)
        DiscoveryStore.save(context, trial.copy(notFollowed = emptySet()))
        DiscoveryStore.save(context, other)
        DiscoveryStore.save(context, trial)
        DiscoveryStore.setReason(context, 101, false)
        assertEquals(DiscoveryStore.Saved(mapOf(100L to true, 101L to false), listOf(trial, other)), DiscoveryStore.read(context))
        DiscoveryStore.setReason(context, 100, null)
        DiscoveryStore.deleteTrial(context, "t")
        assertEquals(DiscoveryStore.Saved(mapOf(101L to false), listOf(other)), DiscoveryStore.read(context))
        assertEquals(0, DiscoveryStore.deleteReasons(context, 0, 100))
        assertEquals(1, DiscoveryStore.deleteReasons(context, 101, 200))
        assertEquals(listOf(other), DiscoveryStore.read(context).trials)
    }

    @Test
    fun `two days of a trial marked in a row are both kept`() {
        val trial = DiscoveryStore.Trial("t", "caffeine", SelfTrial.plan(NightMetric.HRV, 20_000, 6, 2, 7))
        DiscoveryStore.save(context, trial)
        DiscoveryStore.setFollowed(context, "t", 20_001, followed = false)
        DiscoveryStore.setFollowed(context, "t", 20_003, followed = false)
        DiscoveryStore.setFollowed(context, "gone", 20_004, followed = false)
        assertEquals(setOf(20_001L, 20_003L), DiscoveryStore.read(context).trials.single().notFollowed)
        DiscoveryStore.setFollowed(context, "t", 20_001, followed = true)
        assertEquals(setOf(20_003L), DiscoveryStore.read(context).trials.single().notFollowed)
    }

    @Test
    fun `a question made after its hour waits for tomorrow and one made before is asked today`() {
        val now = LocalDate.of(2026, 12, 22).atTime(21, 5).atZone(ZoneId.of("America/Sao_Paulo"))
        val past = WristQuestions.Question("a", "Medicine?", 21 * 60)
        val ahead = WristQuestions.Question("b", "Stretch?", 21 * 60 + 30)
        WristQuestionStore.save(context, past, now)
        WristQuestionStore.save(context, ahead, now)
        fun due(at: ZonedDateTime) = WristQuestions.due(WristQuestionStore.questions(context), WristQuestionStore.asked(context), at).map { it.question.id }
        assertEquals("the app starting again", emptyList<String>(), due(now.plusMinutes(1)))
        assertEquals("a phone that was restarting at 21:30", listOf("b"), due(now.plusMinutes(40)))
        assertEquals(listOf("a"), due(now.plusDays(1)))
    }
}
