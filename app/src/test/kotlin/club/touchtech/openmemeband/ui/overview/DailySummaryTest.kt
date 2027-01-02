package club.touchtech.openmemeband.ui.overview

import club.touchtech.openmemeband.data.SoftwareKeyStore
import club.touchtech.openmemeband.health.AssistantVault
import club.touchtech.openmemeband.health.DailySummary
import club.touchtech.openmemeband.health.DailySummaryStore
import club.touchtech.openmemeband.health.SleepAssistantProvider
import club.touchtech.openmemeband.ui.nav.Route
import java.net.UnknownHostException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The summary that goes on its own: only once allowed, with the words of the page, kept to be seen, and not paid for twice. */
@RunWith(RobolectricTestRunner::class)
class DailySummaryTest : RealOverview() {
    private val real = Judge.ask
    private val sent = mutableListOf<String>()

    @After
    fun realAsk() {
        Judge.ask = real
    }

    private fun shortNights() {
        SoftwareKeyStore.install()
        for (back in 27L downTo 0) life.night(back, asleep = 300, resting = 55, hrv = 45.0, breaths = 14.4)
        store.notifyChanged()
        AssistantVault.save(app, SleepAssistantProvider.CLAUDE, "sk-ant-made-for-tests")
        Judge.ask = { _, _, portrait, _, _ ->
            sent += portrait
            """{"messages":[{"item":1,"text":"Durma mais cedo","why":"noites curtas","tip":""}]}"""
        }
    }

    @Test
    fun `nothing leaves before it is allowed, and the same portrait doesn't leave twice`() = runBlocking {
        shortNights()
        DailySummary.send(app)
        assertTrue(sent.isEmpty())
        DailySummary.setEnabled(app, true)
        DailySummary.send(app)
        DailySummary.send(app)
        assertEquals(1, sent.size)
        val kept = DailySummaryStore.all(app).single()
        assertEquals(sent.single(), kept.sent)
        assertEquals("Durma mais cedo", kept.kept?.messages?.single()?.text)
        assertTrue(kept.costUsd > 0)
    }

    @Test
    fun `without network it is tried again and nothing is listed as gone`() = runBlocking {
        shortNights()
        Judge.ask = { _, _, _, _, _ -> throw UnknownHostException() }
        DailySummary.setEnabled(app, true)
        assertFalse(DailySummary.send(app))
        assertTrue(DailySummaryStore.all(app).isEmpty())
    }

    @Test
    fun `what left unanswered doesn't leave again, and what was erased stays erased`() = runBlocking {
        shortNights()
        Judge.ask = { _, _, portrait, _, _ ->
            sent += portrait
            DailySummaryStore.clear(app)
            throw java.net.SocketTimeoutException()
        }
        DailySummary.setEnabled(app, true)
        DailySummary.send(app)
        DailySummary.send(app)
        assertEquals(1, sent.size)
        assertTrue(DailySummaryStore.all(app).isEmpty())
    }

    @Test
    fun `what came on its own is on the page, also with the asking switched off`() {
        shortNights()
        DailySummary.setEnabled(app, true)
        runBlocking { DailySummary.send(app) }
        openTab()
        go(Route.DayNotes)
        assertSees("Durma mais cedo")
        go(Route.NoteSettings)
        assertSees("O que já saiu")
    }

    @Test
    fun `switching it on shows first what would leave`() {
        shortNights()
        openTab()
        go(Route.NoteSettings)
        tap("Resumo diário do Claude")
        assertSees("Autorizar todo dia")
        assertFalse(DailySummary.enabled(app))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `while the answer is on its way the page says so, not that it failed`() {
        shortNights()
        DailySummary.setEnabled(app, true)
        val gate = CompletableDeferred<Unit>()
        Judge.ask = { _, _, portrait, _, _ ->
            sent += portrait
            gate.await()
            throw java.net.SocketTimeoutException()
        }
        val going = CoroutineScope(Dispatchers.IO).launch { DailySummary.send(app) }
        assertTrue(await { sent.isNotEmpty() })
        // Let go also where the page is wrong: the sending holds the turn that the other tests need.
        try {
            openTab()
            go(Route.DayNotes)
            assertSees("Aguardando resposta")
        } finally {
            gate.complete(Unit)
            runBlocking { going.join() }
        }
        assertSees("Não foi possível obter a resposta")
    }

    @Test
    fun `one that is called off on the way is no longer awaited`() {
        shortNights()
        DailySummary.setEnabled(app, true)
        Judge.ask = { _, _, portrait, _, _ ->
            sent += portrait
            awaitCancellation()
        }
        val going = CoroutineScope(Dispatchers.IO).launch { DailySummary.send(app) }
        assertTrue(await { sent.isNotEmpty() })
        runBlocking { going.cancelAndJoin() }
        assertEquals(null, DailySummary.awaited)
    }
}
