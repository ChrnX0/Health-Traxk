package club.touchtech.openmemeband.ui

import android.appwidget.AppWidgetManager
import android.content.Intent
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.IntakeStore
import club.touchtech.openmemeband.health.TraxkNotes
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.health.LocalRecords
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.RecordKind
import club.touchtech.openmemeband.health.RecordTime
import club.touchtech.openmemeband.protocol.intake.IntakeKind
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.widget.IntakeWidget
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Coffee, drink, meal and medicine noted with one tap, by a sentence and from the home screen. */
class IntakeInUseTest : RealApp() {
    private fun noted() = IntakeStore.all(app)

    @Test
    fun `a tap on Hoje and one on the button notes a coffee, and it can be undone`() {
        open()
        tap("Anotar")
        tap("Café")
        assertTrue("noted: ${noted()}", await { noted().singleOrNull()?.kind == IntakeKind.COFFEE })
        assertSees("Café anotado às")
        tap("Desfazer")
        assertTrue("taken back: ${noted()}", await { noted().isEmpty() })
    }

    @Test
    fun `a sentence is read, shown, and only then saved`() {
        open()
        go(Route.Intake)
        type("Escreva ou fale", "duas cervejas e tomei o losartana")
        tap("Entender")
        assertSees("É isso?")
        assertTrue("nothing saved yet", noted().isEmpty())
        tap("Salvar")
        assertTrue("saved: ${noted()}", await { noted().size == 2 })
        assertEquals(2, noted().first { it.kind == IntakeKind.DRINK }.count)
        assertEquals("losartana", noted().first { it.kind == IntakeKind.MEDICINE }.name)
        assertSees("2× Bebida")
        assertSees("Remédio: losartana")
    }

    @Test
    fun `the widget's button notes without opening the app, and deleting the diary takes the notes too`() {
        IntakeWidget().onReceive(app, Intent(app, IntakeWidget::class.java).setAction("club.touchtech.openmemeband.NOTE_INTAKE").putExtra("kind", "meal"))
        assertEquals(IntakeKind.MEAL, noted().single().kind)
        IntakeWidget().onUpdate(app, AppWidgetManager.getInstance(app), intArrayOf())
        val records = LocalRecords(app, HealthStore.get(app))
        assertEquals(1, records.count(RecordKind.DIARY, RecordTime.ALL).all)
        records.delete(RecordKind.DIARY, RecordTime.ALL)
        assertTrue(noted().isEmpty())
    }

    @Test
    fun `the page is whole on a small phone with large letters`() {
        IntakeStore.add(app, IntakeKind.MEDICINE, System.currentTimeMillis() / 1000, 3, "Hidroclorotiazida")
        open(width = 320, fontScale = 2f, height = 7000)
        go(Route.Intake)
        assertSees("Hidroclorotiazida")
        assertEquals(emptyList<String>(), cutTexts())
        assertEquals(emptyList<String>(), brokenWords())
    }

    @Test
    fun `a reminder of a medicine is made on the page, and I took it notes it once`() {
        open()
        go(Route.Intake)
        tap("Lembrar de um remédio")
        type("Nome do remédio", "losartana")
        tap("Salvar")
        assertTrue("kept: ${WristQuestionStore.questions(app)}", await { WristQuestionStore.questions(app).singleOrNull()?.medicine == "losartana" })
        assertSees("Todo dia às")
        val q = WristQuestionStore.questions(app).single()
        WristClock.answer(app, q.id, 20_000, true)
        WristClock.answer(app, q.id, 20_000, true)
        assertEquals("losartana", noted().single().name)
        WristClock.answer(app, q.id, 20_000, false)
        assertTrue(noted().isEmpty())
    }

    @Test
    fun `what the wrist noted comes in once, and a change there takes its place`() {
        fun note(id: String, what: String) = JSONObject().put("k", "in").put("i", id).put("m", "one").put("w", what).put("at", System.currentTimeMillis() / 1000)
        TraxkNotes.take(app, JSONArray().put(note("a", "coffee")))
        TraxkNotes.take(app, JSONArray().put(note("a", "coffee")))
        assertEquals(IntakeKind.COFFEE, noted().single().kind)
        TraxkNotes.take(app, JSONArray().put(note("b", "meal")))
        assertEquals(IntakeKind.MEAL, noted().single().kind)
    }
}
