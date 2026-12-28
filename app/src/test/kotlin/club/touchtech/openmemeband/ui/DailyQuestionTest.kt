package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.features.WristClock
import club.touchtech.openmemeband.health.PhoneDay
import club.touchtech.openmemeband.health.WristQuestionStore
import club.touchtech.openmemeband.protocol.activity.WristQuestions.Question
import club.touchtech.openmemeband.ui.nav.Route
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The daily question on the phone, on the wrist and in the app: one question, however it is answered. */
class DailyQuestionTest : RealUse() {
    /** The question's hour comes, and with it the phone's alarm. */
    private fun asked() {
        WristQuestionStore.save(app, Question("q", TEXT, 20 * 60 + 30))
        later(31)
        WristClock.check(app)
        assertTrue("${shade()}", await { onPhone() })
    }

    private fun start() {
        atHour(20, 0)
        use()
    }

    private fun onPhone() = shade().any { TEXT in it }

    private fun onWrist() = band.notices.values.count { it.title == TEXT }

    private val answers get() = WristQuestionStore.answers(app).map { it.day to it.yes }
    private val today get() = LocalDate.now().toEpochDay()

    @Test
    fun `answered in the app, nobody asks any more`() {
        start()
        asked()
        assertTrue(await { onWrist() == 1 })
        go(Route.WristQuestions)
        tap("Não")
        assertTrue(await { answers == listOf(today to false) })
        assertTrue("still on the wrist", await { onWrist() == 0 })
        assertTrue("still on the phone: ${shade()}", await { !onPhone() })
    }

    @Test
    fun `answered before its hour, nobody asks`() {
        start()
        WristQuestionStore.save(app, Question("q", TEXT, 20 * 60 + 30))
        go(Route.WristQuestions)
        tap("Sim")
        assertTrue(await { answers == listOf(today to true) })
        later(31)
        WristClock.check(app)
        settle(3_000)
        assertEquals("on the wrist", 0, onWrist())
        assertFalse("on the phone: ${shade()}", onPhone())
    }

    @Test
    fun `deleted, nobody asks any more`() {
        start()
        asked()
        assertTrue(await { onWrist() == 1 })
        go(Route.WristQuestions)
        tap("Excluir")
        assertSees("Excluir esta pergunta e as respostas dela?")
        tap("Excluir")
        assertTrue("still on the wrist", await { onWrist() == 0 })
        assertTrue("still on the phone: ${shade()}", await { !onPhone() })
    }

    @Test
    fun `switched off, nobody asks any more`() {
        start()
        asked()
        assertTrue(await { onWrist() == 1 })
        go(Route.WristQuestions)
        flip(0)
        assertTrue("still on the wrist", await { onWrist() == 0 })
        assertTrue("still on the phone: ${shade()}", await { !onPhone() })
    }

    @Test
    fun `its card says whether it is asked and when, and changes both`() {
        start()
        WristQuestionStore.save(app, Question("q", TEXT, 22 * 60))
        go(Route.WristQuestions)
        assertRow("Todo dia às", "22:00")
        tap("Fazer esta pergunta")
        assertTrue(await { !WristQuestionStore.questions(app).single().on })
        // Its hour can be put right before it is asked again.
        tap("Todo dia às")
        tap("23 horas")
        tap("OK")
        assertTrue(await { WristQuestionStore.questions(app).single().minute == 23 * 60 })
        tap("Fazer esta pergunta")
        assertTrue(await { WristQuestionStore.questions(app).single().on })
    }

    /** The example stood there as the name of the field, and went up over what was typed. */
    @Test
    fun `the field of a new question has a name, and an example until something is typed`() {
        start()
        go(Route.WristQuestions)
        assertSees("Por exemplo: tomou a creatina?")
        type("Pergunta", TEXT)
        assertGone("Por exemplo: tomou a creatina?")
        tap("Todo dia às")
        tap("21 horas")
        tap("OK")
        tap("Adicionar a pergunta")
        assertTrue("${WristQuestionStore.questions(app)}", await { WristQuestionStore.questions(app).map { it.text to it.minute } == listOf(TEXT to 21 * 60) })
        assertEquals("", typed("Pergunta"))
    }

    @Test
    fun `asked with the band away, the wrist asks once it is back`() {
        start()
        band.carryAway()
        assertTrue(await { app.bandManager.link.value !is LinkState.Connected })
        asked()
        band.turnOn()
        connected()
        assertTrue("${band.commands}", await { onWrist() == 1 })
        band.openOnPhone(band.notices.keys.single())
        assertTrue(await { answers == listOf(today to true) })
        assertTrue(await { onWrist() == 0 && !onPhone() })
    }

    @Test
    fun `today's takes the place of yesterday's`() {
        start()
        asked()
        assertTrue(await { onWrist() == 1 })
        val yesterdays = band.notices.keys.single()
        WristQuestionStore.save(app, Question("q", TEXT, 10)) // from now on at ten past midnight
        later(4 * 60)
        WristClock.check(app)
        assertTrue("${band.notices.keys}", await { onWrist() == 1 && band.notices.keys.single() != yesterdays })
        band.openOnPhone(band.notices.keys.single())
        assertTrue(await { answers.isNotEmpty() })
        assertEquals(listOf(today to true), answers)
        assertTrue(await { onWrist() == 0 })
    }

    @Test
    fun `an answer after midnight is about the new day`() {
        atHour(23, 58)
        WristQuestionStore.save(app, Question("q", TEXT, 9 * 60))
        open()
        go(Route.WristQuestions)
        tap("Sim")
        assertTrue(await { answers == listOf(today to true) })
        val before = today
        later(3)
        assertEquals(before + 1, today)
        assertTrue(await { PhoneDay.current.value == LocalDate.now() })
        tap("Não")
        assertTrue("$answers", await { answers.toSet() == setOf(before to true, today to false) })
    }

    private companion object {
        const val TEXT = "Tomou o remédio?"
    }
}
