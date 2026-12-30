package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.text.AnnotatedString
import club.touchtech.openmemeband.data.DelayClock
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.health.GuidancePrefs
import club.touchtech.openmemeband.health.PersonalAlertNotifier
import club.touchtech.openmemeband.health.StrengthLogStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.WorkWeekStore
import club.touchtech.openmemeband.protocol.activity.Guidance
import club.touchtech.openmemeband.protocol.activity.PersonalAlerts.Kind
import club.touchtech.openmemeband.protocol.activity.Readiness.Factor
import club.touchtech.openmemeband.protocol.activity.StrengthLog
import club.touchtech.openmemeband.protocol.features.HeartRateSettings
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import java.time.DayOfWeek
import java.time.Instant
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a page saves is made of what it drew. What changed since then, on the wrist or by another finger, must still be there afterwards. */
class ChangedMeanwhileTest : RealApp() {
    private val now = Instant.now().epochSecond
    private val start = now - 1_200
    private fun sets() = StrengthLogStore.sessions(app).single().exercises.flatMap { e -> e.sets.map { "${e.name} ${it.reps}" } }

    private fun session(note: String = "") = StrengthLog.Session(
        start.toString(), start, listOf(StrengthLog.Exercise("Supino", listOf(StrengthLog.Entry(8, 40.0, start + 60, wrist = true), StrengthLog.Entry(7, 40.0, start + 200)))), note,
    )

    /** The band app passes on a set noted on the wrist. */
    private fun fromTheWrist(reps: Int) {
        TraxkNotes.take(app, JSONArray("""[{"i":"set-$reps","k":"set","st":$start,"at":${now - 60 + reps},"x":"Supino","r":$reps,"w":40}]"""), now)
    }

    /** As the page is now. What is done with it later is what a finger does to a page that hasn't been drawn again. */
    private fun drawn(name: String): SemanticsNode = able(name) { find(name, ::inFront) { SemanticsActions.OnClick in it.config || SemanticsActions.SetText in it.config } }

    /** The switches called [names], pressed before the page can be drawn again. */
    private fun together(vararg names: String) = names.map { drawn(it).config[SemanticsActions.OnClick].action!! }.forEach { it() }

    private fun opened() {
        StrengthLogStore.change(app, start) { session() }
        open()
        go(Route.StrengthSession(start))
        assertSees("Supino")
    }

    @Test
    fun `a set noted on the wrist stays when one is added on the phone at that moment`() {
        opened()
        type("Exercício", "Supino")
        val add = drawn("Adicionar série").config[SemanticsActions.OnClick].action!!
        fromTheWrist(6)
        add()
        assertEquals(listOf("Supino 8", "Supino 7", "Supino 6", "Supino 7"), sets())
    }

    @Test
    fun `and when one is taken out`() {
        opened()
        tap("1. 8 × 40 kg")
        val remove = drawn("Remover série").config[SemanticsActions.OnClick].action!!
        fromTheWrist(6)
        remove()
        assertEquals(listOf("Supino 7", "Supino 6"), sets())
    }

    @Test
    fun `and when one is put right`() {
        opened()
        tap("1. 8 × 40 kg")
        tap("Mais, 8")
        val save = drawn("Salvar").config[SemanticsActions.OnClick].action!!
        fromTheWrist(6)
        save()
        assertEquals(listOf("Supino 9", "Supino 7", "Supino 6"), sets())
    }

    /** The first set of the session, taken back on the wrist. */
    private fun takenOutOnTheWrist() {
        val set = StrengthLogStore.sessions(app).single().exercises.single().sets.first()
        StrengthLogStore.change(app, start) { StrengthLog.takeBack(it, StrengthLog.Said(start, set.at), set.at) }
    }

    @Test
    fun `a set taken out on the wrist doesn't come back by its sheet`() {
        opened()
        tap("1. 8 × 40 kg")
        tap("Mais, 8")
        val save = drawn("Salvar").config[SemanticsActions.OnClick].action!!
        takenOutOnTheWrist()
        save()
        assertEquals(listOf("Supino 7"), sets())
    }

    @Test
    fun `nor does its sheet stay open`() {
        opened()
        tap("1. 8 × 40 kg")
        assertSees("Remover série")
        takenOutOnTheWrist()
        assertGone("Remover série")
        assertSees("1. 7 × 40 kg")
    }

    @Test
    fun `and while a note is being written`() {
        opened()
        val write = drawn("Anotação").config[SemanticsActions.SetText].action!!
        fromTheWrist(6)
        write(AnnotatedString("ombro bem"))
        assertTrue("the note", await { StrengthLogStore.sessions(app).single().note == "ombro bem" })
        assertEquals(listOf("Supino 8", "Supino 7", "Supino 6"), sets())
    }

    /** The note as it is after a letter, or some of them, in much less time than its typing takes to rest. */
    private fun write(note: String) {
        drawn("Anotação").config[SemanticsActions.SetText].action!!(AnnotatedString(note))
        settle(120)
    }

    private fun note() = StrengthLogStore.sessions(app).single().note

    @Test
    fun `a note goes to the file once, and not at each letter`() {
        opened()
        val before = StrengthLogStore.changes.value
        fun writes() = StrengthLogStore.changes.value - before
        val whole = "ombro bem"
        // The clock that the typing has to rest by goes on while a busy computer draws a letter. One that takes half a second makes it rest.
        val letters = whole.indices.map { i -> DelayClock.now().also { write(whole.take(i + 1)) } } + List(2) { DelayClock.now() }
        val rests = letters.windowed(3).count { it.last() - it.first() >= 500_000_000 }
        assertTrue("while it is being written: ${writes()} times, with $rests rests", writes() <= rests)
        assertTrue(note(), await { note() == whole })
        settle(2_000)
        assertTrue("${writes()} times, with $rests rests", writes() in 1..rests + 1)
    }

    @Test
    fun `a note being written stays when the phone is turned, and when its page is left`() {
        opened()
        write("ombro")
        rotate()
        assertEquals("ombro", typed("Anotação"))
        write("ombro bem")
        back()
        assertTrue(note(), await { note() == "ombro bem" })
    }

    @Test
    fun `a note changed while another page was over it is the one shown on coming back`() {
        opened()
        write("ombro")
        assertTrue(note(), await { note() == "ombro" })
        go(Route.StrengthExercises)
        StrengthLogStore.note(app, start.toString(), "joelho")
        back()
        assertEquals("joelho", typed("Anotação"))
    }

    @Test
    fun `a session deleted while its note is being written doesn't come back for it`() {
        opened()
        write("ombro bem")
        StrengthLogStore.delete(app, start.toString())
        assertGone("Anotação")
        settle(2_000)
        assertEquals(emptyList<StrengthLog.Session>(), StrengthLogStore.sessions(app))
    }

    @Test
    fun `two free days chosen at the same moment are both kept`() {
        open()
        go(Route.DaysOff)
        tap("Seus dias livres")
        together("Segunda-feira", "Terça-feira")
        val kept = await { WorkWeekStore.free(app) == WorkWeekStore.WEEKEND + DayOfWeek.MONDAY + DayOfWeek.TUESDAY }
        assertTrue("${WorkWeekStore.free(app)}", kept)
    }

    @Test
    fun `two switches of the heart rate page are both changed`() {
        open()
        val band = SimulatedBand(app).apply { connect() }
        go(Route.SettingsSub(SettingsPage.HEART_RATE))
        together("Alertar sobre frequência alta", "Alertar sobre frequência baixa")
        fun kept() = HeartRateSettings.read(band.heartRate.value)
        val both = await { kept().highAlert && kept().lowAlert }
        assertTrue("${kept()}", both)
    }

    @Test
    fun `two subjects of the morning notice are both taken out`() {
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        together("Tempo de sono", "Horário de dormir")
        assertEquals(setOf(Guidance.Topic.COVERAGE), GuidancePrefs.morning(app).topics)
    }

    /** With none left the notice would go back to all three, which is what an empty list means. */
    @Test
    fun `the last two subjects can't both go`() {
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        tap("Tempo de sono")
        assertTrue("two left", await { GuidancePrefs.morning(app).topics.size == 2 })
        settle(200)
        together("Horário de dormir", "Qualidade do registro")
        assertEquals(setOf(Guidance.Topic.COVERAGE), GuidancePrefs.morning(app).topics)
    }

    @Test
    fun `two parts of the recovery score are both left out`() {
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        together("Horas de sono", "Frequência em repouso")
        assertEquals(setOf(Factor.SLEEP, Factor.RESTING_HR), GuidancePrefs.leftOut(app))
    }

    @Test
    fun `two personal alerts are both turned on`() {
        open()
        go(Route.SettingsSub(SettingsPage.GUIDANCE))
        together("VFC baixa para você", "Noites pelo menos 1 h mais curtas que o seu normal")
        assertEquals(setOf(Kind.HRV_DOWN, Kind.SHORT_SLEEP), PersonalAlertNotifier.choices(app).kinds)
    }
}
