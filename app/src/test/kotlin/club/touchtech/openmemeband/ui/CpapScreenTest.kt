package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import club.touchtech.openmemeband.health.cpapNights
import club.touchtech.openmemeband.health.cpapSummaries
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.today.monthFormat
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The page of the CPAP: getting into the account and out of it, what went wrong and what to do about it, and the nights that came. */
class CpapScreenTest : RealCpap() {
    private fun page() {
        open(height = 7_000)
        go(Route.Cpap)
    }

    /** Fills in the sheet that is open. */
    private fun fill(email: String = myAir.email, password: String = myAir.password) {
        type("E-mail", email)
        type("Senha", password)
        tap("Entrar")
    }

    private fun signIn(email: String = myAir.email, password: String = myAir.password) {
        tap("Entrar na conta do myAir")
        fill(email, password)
    }

    private fun assertOnSheet(text: String) {
        val there = await { inFront().any { text in words(it) } }
        assertTrue("'$text' is not on the sheet: ${inFront().map(::words).filter { it.isNotEmpty() }.distinct()}", there)
    }

    private fun field(label: String) = inFront().first { it.config.getOrNull(SemanticsActions.SetText) != null && label in words(it) }.config

    /** What the field under [label] holds. */
    private fun held(label: String): String = field(label).getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()

    /** What the field under [label] looks like. */
    private fun drawn(label: String): String {
        val laid = mutableListOf<TextLayoutResult>()
        field(label)[SemanticsActions.GetTextLayoutResult].action?.invoke(laid)
        return laid.single().layoutInput.text.text
    }

    private fun evenings() = app.features.health.store.cpapNights(LocalDate.MIN, LocalDate.MAX).map { it.evening }

    // --- getting in ---

    @Test
    fun `before anybody signs in it says what it is and what it risks, and asks nothing of myAir`() {
        page()
        assertSees("Sem cartão de memória")
        assertSees("O caminho não é oficial")
        assertSees("em teste")
        assertFalse("there is no account to leave", sees("Sair da conta"))
        assertFalse("there are no nights", sees("Últimos 30 dias") || sees("Apagar as noites do CPAP"))
        assertEquals(emptyList<String>(), myAir.asked)
    }

    @Test
    fun `an email and a password bring the last night, the account and the machine`() {
        used(ago = 1)
        myAir.sent = java.time.Instant.now().minusSeconds(3_600)
        page()
        signIn()
        assertGone("Entrar no myAir")
        assertEquals(listOf("Tempo de uso 7h 20m", "Eventos por hora 0,5"), under(nightNames().first(), 2))
        assertSees(myAir.email)
        assertSees("AirSense 11 AutoSet")
        assertFalse("the risk was read before signing in", sees("O caminho não é oficial") || sees("Entrar na conta do myAir"))
    }

    @Test
    fun `a wrong password stays on the sheet to be put right`() {
        used(ago = 1)
        page()
        signIn(password = "errada")
        assertOnSheet("O myAir não aceitou o e-mail e a senha")
        assertEquals(myAir.email, held("E-mail"))
        assertFalse(cpap.state.value.signedIn)
        type("Senha", myAir.password)
        tap("Entrar")
        assertGone("Entrar no myAir")
        assertSees("7h 20m")
    }

    @Test
    fun `nothing is sent before both fields are filled in`() {
        page()
        tap("Entrar na conta do myAir")
        type("E-mail", myAir.email)
        val button = inFront().first { words(it) == "Entrar" && it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertTrue("it can be pressed without a password", SemanticsProperties.Disabled in button.config)
        assertEquals(emptyList<String>(), myAir.asked)
    }

    @Test
    fun `a space that comes with the email or with the code is not part of it`() {
        myAir.wantsCode = true
        page()
        tap("Entrar na conta do myAir")
        type("E-mail", " ${myAir.email} \n")
        assertEquals(myAir.email, held("E-mail"))
        type("Senha", myAir.password)
        tap("Entrar")
        assertOnSheet("Digite o código")
        type("Código", " 123 456\n")
        assertEquals("123456", held("Código"))
    }

    @Test
    fun `an account that wants a code gets in with the last one it sent`() {
        used(ago = 1)
        myAir.wantsCode = true
        withScreenReader()
        page()
        signIn()
        assertOnSheet("Digite o código")
        assertEquals(listOf("CPAP pelo myAir", "Entrar no myAir", "Digite o código"), spoken())
        assertEquals(1, myAir.mailed.size)
        type("Código", "000000")
        tap("Confirmar")
        assertOnSheet("Este código não vale")
        tap("Enviar outro código")
        assertTrue("no other code came", await { myAir.mailed.size == 2 })
        val told = await { inFront().none { "Este código não vale" in words(it) } }
        assertTrue("the new code is called wrong before it is typed", told)
        assertEquals("", held("Código"))
        type("Código", " ${myAir.mailed.last()} ")
        tap("Confirmar")
        assertGone("Digite o código")
        assertSees("7h 20m")
    }

    @Test
    fun `whatever keeps the person out is told on the sheet, with what to do about it`() {
        page()
        tap("Entrar na conta do myAir")
        val ways = listOf<Pair<String, (Boolean) -> Unit>>(
            "Sem resposta do myAir" to { myAir.offline = it },
            "O myAir está fora do ar" to { myAir.signInStatus = 503.takeIf { _ -> it } },
            "Sua conta do myAir está bloqueada" to { myAir.standing = "LOCKED_OUT".takeIf { _ -> it } },
            "O myAir pede uma senha nova" to { myAir.standing = "PASSWORD_EXPIRED".takeIf { _ -> it } },
            "Falta um passo no app myAir" to { myAir.authorizeError = "consent_required".takeIf { _ -> it } },
            "O app não entendeu a resposta do myAir" to { myAir.authorizeState = "outro".takeIf { _ -> it } },
        )
        for ((says, happens) in ways) {
            happens(true)
            fill()
            assertOnSheet(says)
            assertFalse("signed in with '$says'", cpap.state.value.signedIn)
            happens(false)
        }
        assertFalse("a password that got nobody in was kept", app.getSharedPreferences("myair_vault", 0).all.isNotEmpty())
    }

    @Test
    fun `nights of another account are not mixed with these`() {
        used(ago = 1)
        signedIn()
        cpap.dropAccount()
        myAir.email = "outra@example.com"
        page()
        assertSees("7h 20m")
        signIn()
        assertOnSheet("Já há noites de outra conta aqui")
        assertFalse(cpap.state.value.signedIn)
    }

    @Test
    fun `what is typed survives turning the phone and is never written down`() {
        used(ago = 1)
        page()
        tap("Entrar na conta do myAir")
        type("E-mail", myAir.email)
        type("Senha", "segredo-do-cpap")
        val saved = savedState()
        assertFalse("the email is in the saved state", myAir.email in saved)
        assertFalse("the password is in the saved state", "segredo-do-cpap" in saved)
        rotate()
        assertOnSheet("Entrar no myAir")
        assertEquals(myAir.email, held("E-mail"))
        myAir.password = "segredo-do-cpap"
        tap("Entrar")
        assertGone("Entrar no myAir")
        assertSees("7h 20m")
        assertFalse(savedState().let { myAir.email in it || "segredo-do-cpap" in it })
    }

    @Test
    fun `the password shows only while it is asked to`() {
        page()
        tap("Entrar na conta do myAir")
        type("Senha", "segredo-do-cpap")
        assertEquals("•".repeat(15), drawn("Senha"))
        tap("Mostrar: Senha")
        assertTrue("it doesn't show: ${drawn("Senha")}", await { drawn("Senha") == "segredo-do-cpap" })
        tap("Ocultar: Senha")
        assertTrue("it still shows: ${drawn("Senha")}", await { drawn("Senha") == "•".repeat(15) })
    }

    @Test
    fun `a sheet that was closed keeps nothing of what was typed`() {
        page()
        tap("Entrar na conta do myAir")
        type("E-mail", myAir.email)
        type("Senha", myAir.password)
        tap("Alça do painel")
        assertGone("Entrar no myAir")
        tap("Entrar na conta do myAir")
        assertEquals("", held("E-mail"))
        val button = inFront().first { words(it) == "Entrar" && it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertTrue("the password is still there", SemanticsProperties.Disabled in button.config)
    }

    @Test
    fun `whoever closes the sheet before the answer isn't signed in behind their back`() {
        used(ago = 1)
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        myAir.onAsked = { request ->
            if (request.url.encodedPath.endsWith("/token")) {
                asked.countDown()
                answer.await(20, TimeUnit.SECONDS)
            }
        }
        page()
        signIn()
        assertTrue("myAir wasn't asked", await { asked.count == 0L })
        assertOnSheet("Entrando…")
        tap("Alça do painel")
        assertGone("Entrar no myAir")
        answer.countDown()
        settle(1_500)
        assertFalse("signed in with the sheet closed", cpap.state.value.signedIn)
        assertTrue("the password was kept", app.getSharedPreferences("myair_vault", 0).all.isEmpty())
        assertSees("Entrar na conta do myAir")
    }

    // --- what stands in the way later ---

    @Test
    fun `with no internet the nights stay, and it can be tried again from here`() {
        used(ago = 1)
        signedIn()
        page()
        myAir.offline = true
        tap("Ler agora")
        assertSees("Sem resposta do myAir")
        assertSees("Confira a internet do celular. O app tenta de novo sozinho.")
        assertSees("7h 20m")
        myAir.offline = false
        tap("Tentar de novo")
        assertGone("Sem resposta do myAir")
    }

    @Test
    fun `a password changed in myAir is asked for here, for the account that is here`() {
        used(ago = 1)
        signedIn()
        myAir.password = "senha nova"
        readAgain()
        page()
        assertSees("O myAir não aceitou o e-mail e a senha")
        assertFalse("it would only be refused again", sees("Ler agora") || sees("O app tenta de novo sozinho"))
        tap("Entrar de novo")
        assertOnSheet("Entrar no myAir")
        assertEquals(myAir.email, held("E-mail"))
        type("Senha", "senha nova")
        tap("Entrar")
        assertGone("Entrar no myAir")
        assertGone("O myAir não aceitou o e-mail e a senha")
        assertSees("Ler agora")
    }

    @Test
    fun `a code that myAir wants later is asked for without the password`() {
        used(ago = 1)
        signedIn()
        myAir.wantsCode = true
        readAgain()
        page()
        assertSees("O myAir quer confirmar que é você")
        assertEquals("a code was sent that nobody asked for", 0, myAir.mailed.size)
        tap("Receber o código")
        assertOnSheet("Digite o código")
        type("Código", myAir.mailed.single())
        tap("Confirmar")
        assertGone("Digite o código")
        assertGone("O myAir quer confirmar que é você")
    }

    @Test
    fun `a password that changed before the code was asked for is asked for first`() {
        used(ago = 1)
        signedIn()
        myAir.wantsCode = true
        readAgain()
        page()
        myAir.password = "senha nova"
        tap("Receber o código")
        assertOnSheet("O myAir não aceitou o e-mail e a senha")
        assertEquals(myAir.email, held("E-mail"))
        type("Senha", "senha nova")
        tap("Entrar")
        assertOnSheet("Digite o código")
        type("Código", myAir.mailed.single())
        tap("Confirmar")
        assertGone("Digite o código")
        assertSees("Ler agora")
    }

    @Test
    fun `a maintenance says when it ends, by the clock`() {
        used(ago = 1)
        signedIn()
        val end = java.time.ZonedDateTime.now().plusDays(1).withHour(14).withMinute(5)
        myAir.fault = """{"errorType":"serviceUnavailable","errorCode":"x","additionalInfo":{"serverOutage":{"endTime":${end.toEpochSecond()}}}}"""
        readAgain()
        page()
        assertSees("O myAir está fora do ar")
        assertTrue("no end of the maintenance: ${texts()}", await { texts().any { "A ResMed diz que volta" in it && "14:05" in it } })
    }

    @Test
    fun `a night that myAir doesn't have yet is told, with when the CPAP last sent one`() {
        used(ago = 3)
        myAir.sent = LocalDate.now().minusDays(3).atTime(8, 15).atZone(here).toInstant()
        signedIn()
        page()
        assertSees("A noite passada não está no myAir")
        assertTrue("${texts()}", texts().any { "Último envio dele" in it && "08:15" in it })
    }

    @Test
    fun `with last night here nothing is said to be missing`() {
        used(ago = 0)
        used(ago = 1)
        signedIn()
        page()
        assertSees("7h 20m")
        settle(600)
        assertFalse(sees("A noite passada não está no myAir"))
    }

    /** The morning after, before the app has asked again. */
    @Test
    fun `a reading from before last night was over doesn't say that it is missing`() {
        used(ago = 1)
        signedIn()
        lastRead(daysAgo = 1)
        page()
        assertSees("7h 20m")
        settle(600)
        assertFalse(sees("A noite passada não está no myAir"))
    }

    @Test
    fun `without a machine to its name, the account says what is left to do in myAir`() {
        myAir.fault = """{"errorType":"badRequest","errorCode":"equipmentNotAssigned"}"""
        page()
        signIn()
        assertGone("Entrar no myAir")
        assertSees("Falta um passo no app myAir")
        myAir.fault = null
        used(ago = 1)
        tap("Tentar de novo")
        assertSees("7h 20m")
        assertGone("Falta um passo no app myAir")
    }

    @Test
    fun `an account with no night on it says so, and not that something went wrong`() {
        page()
        signIn()
        assertSees("Nenhuma noite por enquanto")
        assertEquals(null, emptyCard("Nenhuma noite por enquanto"))
        assertEquals(null, cpap.state.value.trouble)
        assertFalse("${texts()}", sees("Últimos 30 dias") || sees("A noite passada não está no myAir"))
    }

    /** "Noites", and right under it "Dezembro", said one thing twice. */
    @Test
    fun `nights of one month stand under one title`() {
        used(ago = 0)
        signedIn()
        page()
        assertExactly("Noites")
        assertFalse(month(0) in texts())
    }

    @Test
    fun `those of more than one month stand under the name of each, and under no other title`() {
        used(ago = 0)
        used(ago = 40)
        signedIn()
        page()
        listOf(0, 40).forEach { ago -> assertExactly(month(ago)) }
        assertFalse("a title with nothing under it but the next title", "Noites" in texts())
    }

    /** A night belongs to the month of the day on which it ended. */
    private fun month(ago: Int): String =
        monthFormat(Locale.forLanguageTag("pt-BR")).format(evening(ago).plusDays(1)).replace('\u00a0', ' ').replaceFirstChar(Char::titlecase)

    // --- getting out ---

    @Test
    fun `signing out leaves the nights, which can then be erased`() {
        used(ago = 1)
        used(ago = 2)
        signedIn()
        page()
        assertFalse("they would come back at the next reading", sees("Apagar as noites do CPAP"))
        assertEquals("the button stands in the middle of the page", 20f, beginsAt("Sair da conta"), 0.5f)
        tap("Sair da conta")
        assertSees("Entrar na conta do myAir")
        assertGone(myAir.email)
        assertSees("7h 20m")
        assertEquals(listOf(evening(2), evening(1)), evenings())
        assertEquals("the button stands in the middle of the page", 20f, beginsAt("Apagar as noites do CPAP"), 0.5f)
        tap("Apagar as noites do CPAP")
        assertSees("Elas continuam no myAir")
        tap("Cancelar")
        assertEquals(2, evenings().size)
        tap("Apagar as noites do CPAP")
        tap("Apagar")
        assertGone("7h 20m")
        assertEquals(emptyList<LocalDate>(), evenings())
        assertSees("Sem cartão de memória")
    }

    @Test
    fun `nights that couldn't be erased are still here, and it is said`() {
        used(ago = 1)
        signedIn()
        cpap.dropAccount()
        page()
        // The tests of one process share the database: what this one breaks it also mends.
        val db = app.features.health.store.writableDatabase
        db.execSQL("CREATE TRIGGER unerasable BEFORE DELETE ON cpap_events BEGIN SELECT RAISE(ABORT, 'no'); END")
        try {
            tap("Apagar as noites do CPAP")
            tap("Apagar")
            assertSees("Não foi possível apagar as noites do CPAP.")
        } finally {
            db.execSQL("DROP TRIGGER unerasable")
        }
        assertSees("7h 20m")
        assertEquals(listOf(evening(1)), app.features.health.store.cpapSummaries().map { it.evening })
    }

    // --- the nights ---

    @Test
    fun `the last thirty days weigh each night by its hours, and don't call an empty day one without the CPAP`() {
        used(ago = 1)
        used(ago = 2, minutes = 300, ahi = 2.0)
        used(ago = 40, minutes = 600, ahi = 9.0)
        signedIn()
        page()
        // (0.5 × 440 + 2.0 × 300) ÷ 740 = 1.1; a plain mean of the two would be 1.3.
        assertEquals(listOf("Noites com o CPAP 2", "Uso médio 6h 10m", "Eventos por hora 1,1"), under("Últimos 30 dias", 3))
        val said = tips("Tempo de uso de cada noite")
        assertEquals("${said.size}", 2, said.count { "h " in it })
        assertTrue("$said", said.any { "7h 20m" in it } && said.any { "5h 00m" in it } && said.none { "10h" in it })
        assertTrue("$said", said.filterNot { "h " in it }.let { rest -> rest.isNotEmpty() && rest.all { "sem noite no myAir" in it } })
        assertFalse(texts().any { "sem uso" in it })
    }

    /** myAir's day goes from noon to noon: a nap with the mask on, after lunch, is already of the night to come. */
    @Test
    fun `a nap of this afternoon is the last of the thirty days, after last night`() {
        used(ago = 0)
        used(ago = -1, minutes = 60)
        signedIn()
        page()
        assertEquals(listOf("7h 20m", "1h 00m"), tips("Tempo de uso de cada noite").takeLast(2).map { it.substringAfterLast(" · ") })
    }

    @Test
    fun `every night has its row, under its month, and opens on its own page`() {
        used(ago = 1)
        used(ago = 2, minutes = 300, ahi = 2.0)
        used(ago = 70, minutes = 390, ahi = 1.4)
        signedIn()
        page()
        assertSees("6h 30m · 1,4 por hora")
        val months = listOf(1, 2, 70).map { YearMonth.from(evening(it).plusDays(1)) }.distinct()
        assertTrue(months.size > 1)
        val names = java.text.SimpleDateFormat("LLLL 'de' yyyy", java.util.Locale.forLanguageTag("pt-BR"))
        months.forEach { month ->
            val name = names.format(java.util.Date.from(month.atDay(1).atStartOfDay(here).toInstant())).replaceFirstChar(Char::titlecase)
            assertTrue("no '$name' in ${texts()}", name in texts())
        }
        val row = texts().first { "5h 00m · 2,0 por hora" in it }
        tap(row)
        assertGone("Últimos 30 dias")
        assertSees("5h 00m")
        assertTrue("another night: ${nightNames()}", row.startsWith(nightNames().first()))
    }

    @Test
    fun `a night of which myAir told only the hours says nothing of events`() {
        used(ago = 1)
        signedIn()
        val store = app.features.health.store
        store.writableDatabase.execSQL("UPDATE cpap_nights SET ahi = NULL")
        page()
        assertEquals(listOf("Tempo de uso 7h 20m", "Eventos por hora — sem dados"), under(nightNames().first(), 2))
        assertFalse("${texts()}", texts().any { "por hora" in it && "7h 20m" in it })
        assertEquals("Eventos por hora — sem dados", under("Últimos 30 dias", 3).last())
    }
}
