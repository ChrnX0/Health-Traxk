package club.touchtech.openmemeband.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.app.AppOpsManager
import android.content.Intent
import android.content.res.Configuration
import android.os.Process
import android.provider.Settings
import androidx.lifecycle.ViewModelProvider
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.PhoneCalendar.Event
import club.touchtech.openmemeband.data.PhoneCalendar.Guest
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.FeatureSettings
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.health.HeartLife
import club.touchtech.openmemeband.health.MomentLog
import club.touchtech.openmemeband.protocol.discovery.HeartMovers
import club.touchtech.openmemeband.protocol.discovery.LifeMoments
import club.touchtech.openmemeband.protocol.discovery.LifeThing
import club.touchtech.openmemeband.protocol.discovery.LifeThing.Kind
import club.touchtech.openmemeband.protocol.discovery.StayPoints
import club.touchtech.openmemeband.ui.LivedDays.Companion.BANK
import club.touchtech.openmemeband.ui.LivedDays.Companion.BOARD
import club.touchtech.openmemeband.ui.LivedDays.Companion.CARLOS
import club.touchtech.openmemeband.ui.LivedDays.Companion.LONG
import club.touchtech.openmemeband.ui.LivedDays.Companion.MARISA
import club.touchtech.openmemeband.ui.LivedDays.Companion.OFFICE
import club.touchtech.openmemeband.ui.LivedDays.Companion.RAFAEL
import club.touchtech.openmemeband.ui.LivedDays.Companion.SOCIAL
import club.touchtech.openmemeband.ui.LivedDays.Companion.UNNAMED
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Navigator
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** What the pages of "O que mexe com o seu coração" say of somebody's days, held against what was put into these days, and all that can be done there. */
class HeartMoversPageTest : RealUse() {
    private lateinit var lived: LivedDays
    private val top get() = ViewModelProvider(activity)[Navigator::class.java].top

    /** Opens [route] over the last [days], with a reading [every] so many minutes and none for 0. [before] changes something of these days first. */
    private fun page(route: Route = Route.HeartMovers, days: Int = 42, every: Int = 1, before: LivedDays.() -> Unit = {}) {
        lived = LivedDays(app, days).apply {
            if (every > 0) pulse(every)
            moments()
            before()
        }
        open(height = 9_000)
        go(route)
        assertGone("Comparando os seus dias")
    }

    private fun on(vararg sources: MomentSource) = runBlocking { FeatureSettings(app).update { it.copy(moments = sources.toSet()) } }

    /** The account that the pages are made of, asked for beside them. */
    private fun account(): HeartLife =
        waitFor { HeartLife.of(app, app.features.health.store, MomentLog.get(app), app.features.state.value.moments, ZoneId.systemDefault()) }

    private fun account(kind: Kind, key: String): HeartMovers.Found = account().found.getValue(LifeThing(kind, key))

    /** What stands under [title], down to the next title of the page. */
    private fun list(title: String): List<String> = texts().dropWhile { it != title }.drop(1).takeWhile { it !in TITLES }

    /** A row that tells a difference, with how much it is and where it should be. */
    private data class Told(val says: String, val by: Int, val from: Int, val until: Int)

    private fun rows(title: String): List<Told> =
        list(title).mapNotNull { says -> TOLD.find(says)?.destructured?.let { (by, from, until) -> Told(says, by.beats, from.beats, until.beats) } }

    private val String.beats: Int get() = replace('−', '-').toInt()

    /** Back in the app after Android's question or its settings. */
    private fun backFromAndroid() {
        leave()
        comeBack()
    }

    private fun usageAccess(yes: Boolean) = shadowOf(app.getSystemService(AppOpsManager::class.java))
        .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, if (yes) AppOpsManager.MODE_ALLOWED else AppOpsManager.MODE_IGNORED)

    // ------------------------------------------------------------------ What it says

    @Test
    fun `what was put into the days is told, the strongest first, with how much it is and how sure`() {
        page()
        tap("Mostrar mais")
        val (faster, calmer) = rows("Acelera") to rows("Acalma")
        for ((all, put) in listOf(
            faster to mapOf("+55 11 98765-4321" to 11, BOARD to 9, RAFAEL to 7, "Banco" to 6, LONG to 5, "Lugar das 18:30 às 19:30" to 5),
            calmer to mapOf(MARISA to -6, "Mãe" to -5, "Casa da mãe" to -4),
        )) {
            for ((name, beats) in put) {
                val row = all.firstOrNull { it.says.startsWith("$name ") } ?: throw AssertionError("nothing of $name in $all")
                assertTrue("$beats was put in: $row", abs(row.by - beats) <= 3)
                assertTrue("the difference lies within its margin: $row", row.by in row.from..row.until)
                assertTrue("a margin that holds zero tells nothing: $row", row.from > 0 || row.until < 0)
            }
        }
        assertEquals("the fastest first", faster.sortedByDescending { it.by }.map { it.by }, faster.map { it.by })
        assertEquals("the calmest first", calmer.sortedBy { it.by }.map { it.by }, calmer.map { it.by })

        go(Route.HeartMoversAll)
        val compared = LISTS.flatMap(::list).count { "bpm" in it }
        assertEquals("the page of them all has the same", faster.map { it.says }, rows("Acelera").map { it.says })
        back()
        assertExactly(
            "${faster.size} coisas aceleram o seu coração e ${calmer.size} acalmam $compared coisas comparadas com a mesma hora de outros dias, já sem o efeito dos passos",
        )
    }

    @Test
    fun `a row says of how many days it is, and the same numbers as the account`() {
        page()
        val found = account(Kind.MEETING, "diretoria")
        val by = checkNotNull(found.by)
        val row = rows("Acelera").first { it.says.startsWith("$BOARD ") }
        assertTrue("where it should be is said beside its bar, once: ${row.says}", "Compromisso · ${found.days} dias Sempre com $CARLOS e Fernanda " in row.says)
        assertEquals(Triple(by.value.roundToInt(), by.low.roundToInt(), by.high.roundToInt()), Triple(row.by, row.from, row.until))
        tap(BOARD)
        assertExactly(
            "Seu coração bate ${row.by} bpm mais rápido Comparado com o seu normal na mesma hora. Pela conta de ${by.nights} dias, a diferença deve ser de +${row.from} a +${row.until} bpm.",
        )
    }

    @Test
    fun `a meeting and those who are always at it are one line, and each of them has a page of its own`() {
        page()
        assertSees("Sempre com $CARLOS e Fernanda")
        go(Route.HeartMoversAll)
        assertEquals("they would be told three times", emptyList<String>(), texts().filter { it.startsWith("Fernanda") || it.startsWith(CARLOS) })
        tap(BOARD)
        assertEquals(Route.HeartMover(Kind.MEETING, "diretoria"), top)
        val along = list("Costuma vir junto")
        assertTrue("$along", "Fernanda Com você num compromisso 100%" in along && "$CARLOS Com você num compromisso 100%" in along)
        assertFalse("that a meeting is one of the meetings goes without saying: $along", along.any { it.startsWith("Compromissos da agenda") })
        assertFalse("nor can it be the office, where the other days are spent too: $along", along.any { it.startsWith("Escritório") })
        tap("Fernanda")
        assertEquals(Route.HeartMover(Kind.MET, "fernanda"), top)
        assertSees("mais rápido")
        // Going to and fro doesn't pile the pages up.
        tap("$BOARD Compromisso")
        assertEquals(Route.HeartMover(Kind.MEETING, "diretoria"), top)
        back()
        assertEquals(Route.HeartMoversAll, top)
        // Nobody else is at this one.
        go(Route.HeartMover(Kind.MEETING, LifeMoments.keyOf(LONG)))
        assertSees("mais rápido")
        assertGone("Compromissos da agenda")
    }

    @Test
    fun `what comes along goes by its own name, and not once more as one of its kind`() {
        page(Route.HeartMover(Kind.APP, BANK)) {
            for (one in MomentLog.get(app).used()) if (one.app == BANK) calendar.events += Event("Fechamento", one.span.start, one.span.end)
        }
        assertEquals(listOf("Fechamento Compromisso 100%"), list("Costuma vir junto").filter { it.endsWith("%") })
        assertFalse("the account knows it", account().found.keys.none { it.kind == Kind.MEETINGS })
    }

    @Test
    fun `three names have room beside a meeting, and of more than that the first two are told`() {
        fun LivedDays.met(title: String, from: String, until: String, vararg guests: String) {
            calendar.events += Event(title, at(from, 3), at(until, 3), guests = guests.map { Guest("${it.lowercase()}@example.com", it) })
        }
        page(Route.HeartMoversAll) {
            met("Conselho", "20:10", "20:40", "Caio", "Davi", "Elisa")
            met("Assembleia", "21:00", "21:45", "Flora", "Gil", "Helena", "Ivo")
        }
        val open = list("Ainda não dá para dizer")
        assertTrue("$open", "Conselho Compromisso · 1 de 5 dias Sempre com Caio, Davi e Elisa" in open)
        assertTrue("$open", "Assembleia Compromisso · 1 de 5 dias Sempre com Flora, Gil e mais 2" in open)
    }

    @Test
    fun `what makes no difference and what nobody can tell yet say so`() {
        page(Route.HeartMoversAll)
        assertTrue(list("Quase sem diferença").toString(), list("Quase sem diferença").any { it.startsWith("Família Grupo de mensagens · ") })
        val open = list("Ainda não dá para dizer")
        assertTrue("$open", "Almoço Compromisso · quase todo dia nessa hora" in open)
        assertTrue("$open", "Dentista Compromisso · 2 de 5 dias" in open)
        assertTrue("now this way and now the other: $open", open.any { it.startsWith("Bia Quando envia mensagem · ") && "−" in it && "+" in it })

        tap("Almoço")
        assertExactly("Ainda não dá para dizer Acontece quase todo dia nessa hora, e faltam dias parecidos sem isso para comparar")
        back()
        tap("Dentista")
        assertExactly("Ainda não dá para dizer Aconteceu em 2 dias que dá para comparar, e são precisos 5")
        back()
        tap("Bia")
        assertSees("e pode ser acaso. Com mais dias, essa faixa diminui.")
        back()
        tap("Família")
        assertSees("Quase sem diferença no seu batimento")
    }

    @Test
    fun `the chart goes from an hour before to an hour after, and only between them the pulse is up`() {
        page(Route.HeartMover(Kind.MEETING, "diretoria"))
        val parts = tips("Antes, durante e depois")
        assertEquals(
            QUARTERS.asReversed().map { "$it antes" } + QUARTERS.map { "$it depois do começo" } + QUARTERS.map { "$it depois do fim" },
            parts.map { it.substringBefore(" · ") },
        )
        for (part in parts) {
            val by = Regex("· ([+−]?\\d+) bpm").find(part)!!.groupValues[1].beats
            assertTrue(part, if ("depois do começo" in part) by in 6..12 else by in -3..3)
        }
    }

    @Test
    fun `each time is there with what is usual, and opens its day`() {
        page(Route.HeartMover(Kind.MEETING, "diretoria"))
        val times = account(Kind.MEETING, "diretoria").moments
        val first = times.first()
        val rows = list("Cada vez").filter { "bpm" in it }
        assertEquals(times.size.coerceAtMost(10), rows.size)
        assertTrue(rows.first(), "10:00 1h 00m · ${first.pulse!!.roundToInt()} bpm" in rows.first() && rows.first().endsWith("+${first.by!!.roundToInt()} bpm"))
        val usual = checkNotNull(first.whole)
        assertTrue(rows.first(), "Acima do seu normal: ${usual.first} a ${usual.last} bpm" in rows.first())
        tap(rows.first())
        assertEquals(Route.MetricDetail(Metric.HEART_RATE, first.span.start.day), top)
    }

    @Test
    fun `where a pulse falls is right for the numbers beside it`() {
        page()
        tap(list("Últimos momentos").first { it.startsWith("Mostrar mais") })
        val latest = list("Últimos momentos").filter { "seu normal: " in it }.map { it to Regex("(\\d+) bpm$") }
        val times = listOf(Kind.MEETINGS to "", Kind.MESSAGES to "", Kind.MUSIC to "", Kind.PLACE to "$UNNAMED").flatMap { (kind, key) ->
            go(Route.HeartMover(kind, key))
            if (sees("Mostrar mais")) tap("Mostrar mais")
            list("Cada vez").filter { "seu normal: " in it }.map { it to Regex(" · (\\d+) bpm") }
        }
        assertTrue("${latest.size} and ${times.size}", latest.size >= 10 && times.size >= 40)
        for ((says, where) in latest + times) {
            val pulse = where.find(says)!!.groupValues[1].toInt()
            val (word, from, until) = checkNotNull(Regex("(Acima do|No|Abaixo do) seu normal: (\\d+) a (\\d+) bpm").find(says)).destructured
            assertEquals(says, if (pulse > until.toInt()) "Acima do" else if (pulse < from.toInt()) "Abaixo do" else "No", word)
        }
    }

    private val Long.day: LocalDate get() = Instant.ofEpochSecond(this).atZone(ZoneId.systemDefault()).toLocalDate()

    @Test
    fun `of what was there often, ten times are in sight and a touch brings the others`() {
        page(Route.HeartMover(Kind.PLACE, "$OFFICE"))
        val times = account(Kind.PLACE, "$OFFICE").moments.count { it.pulse != null }
        assertTrue("$times", times > 20)
        assertEquals(10, list("Cada vez").count { "bpm" in it })
        tap("Mostrar mais")
        assertEquals(times, list("Cada vez").count { "bpm" in it })
        assertGone("Mostrar mais")
    }

    @Test
    fun `the last time of each is there, the newest first, and never all of a kind or who a meeting was with`() {
        page()
        val rows = list("Últimos momentos")
        assertTrue(rows.first(), rows.first().startsWith("$MARISA Ontem, 20:00 · Música"))
        assertEquals("no more than five are in sight", 5, rows.count { it.endsWith(" bpm") })
        tap(rows.first { it.startsWith("Mostrar mais") })
        val all = list("Últimos momentos").filter { it.endsWith(" bpm") }
        assertTrue("$all", all.any { it.startsWith("$BOARD ") })
        assertEquals("$all", emptyList<String>(), all.filter { it.startsWith("Fernanda") || it.startsWith("Mensagens recebidas") || it.startsWith("Estar fora de casa") })
        tap(MARISA)
        assertEquals("a row above it is of the same", Route.HeartMover(Kind.ARTIST, MARISA.lowercase()), top)
    }

    @Test
    fun `the last time is the last one that has a reading`() {
        page {
            // Off the wrist at the newer one of the two.
            val newest = calendar.events.filter { it.title == "Dentista" }.maxOf { it.start }
            app.features.health.store.run {
                writableDatabase.execSQL("DELETE FROM minutes WHERE ts BETWEEN ? AND ?", arrayOf<Any>(newest, newest + 3_600))
                notifyChanged()
            }
        }
        tap(list("Últimos momentos").first { it.startsWith("Mostrar mais") })
        val dentist = list("Últimos momentos").filter { it.startsWith("Dentista ") }
        assertTrue("$dentist", dentist.single().endsWith(" bpm"))
    }

    @Test
    fun `a person who writes and calls has both on each page`() {
        page(Route.HeartMover(Kind.WROTE, "ana"))
        assertEquals("Ana Ao telefone · 1 de 5 dias", list("A mesma pessoa").first())
        tap("Ana Ao telefone")
        assertEquals(Route.HeartMover(Kind.CALLED, "ana"), top)
        assertTrue(list("A mesma pessoa").toString(), list("A mesma pessoa").first().startsWith("Ana Quando envia mensagem · "))
    }

    // ------------------------------------------------------------------ Looking for one

    @Test
    fun `the page of them all shows one kind, or what is called so`() {
        page(Route.HeartMoversAll)
        fun shown() = LISTS.flatMap(::list).filter { "dias" in it || "quase todo dia" in it }
        val all = shown()
        val of = mapOf(
            "Compromissos" to Regex("^Compromissos da agenda | Compromisso · "), "Pessoas" to Regex("^(Chamadas|Mensagens recebidas) | (Ao telefone|Quando envia mensagem|Grupo de mensagens|Com você num compromisso) · "),
            "Apps" to Regex(" App · "), "Lugares" to Regex("^Estar fora de casa |^Lugar das | Lugar · "), "Músicas" to Regex("^Ouvir música | Música · "),
        )
        for ((topic, words) in of) {
            tap(topic)
            assertTrue("nothing of $topic", shown().isNotEmpty())
            assertEquals("$topic shows others", emptyList<String>(), shown().filterNot { words.containsMatchIn(it) })
        }

        type("Buscar pelo nome", " MAE ")
        assertEquals("of whatever kind, and without its accent", listOf("Casa da mãe", "Mãe"), shown().map { it.substringBefore(if ("Lugar" in it) " Lugar" else " Ao") }.sorted())
        assertFalse("a kind chosen before doesn't narrow it", sees("Músicas"))
        for (typed in listOf("+55 11 98765-4321", "987654321", "(11) 98765 43", "98765-")) {
            type("Buscar pelo nome", typed)
            assertEquals("typed as $typed", listOf("+55 11 98765-4321"), shown().map { it.substringBefore(" Ao telefone") })
        }
        type("Buscar pelo nome", "Ninguém")
        assertExactly("Nada encontrado para “Ninguém”.")
        type("Buscar pelo nome", "")
        assertTrue("the kind is still chosen", shown().all { of.getValue("Músicas").containsMatchIn(it) })
        tap("Tudo")
        assertEquals(all, shown())
    }

    @Test
    fun `what is from before the band isn't listed`() {
        page(Route.HeartMoversAll) { for (back in 50..80 step 5) calendar.events += Event("Consulta antiga", at("10:00", back)) }
        type("Buscar pelo nome", "antiga")
        assertExactly("Nada encontrado para “antiga”.")
        assertFalse("the account knows it", account().found.keys.none { it.key == "consulta antiga" })
    }

    /** A row for it could only say the name of its package, which nobody knows it by. */
    @Test
    fun `an app that is no longer on the phone isn't listed, and one left out goes by the name it had`() {
        page(Route.HeartMoversAll)
        tap("Banco")
        repeat(2) { tap("Deixar de fora") }
        assertSees("Rede social App · ")
        leave()
        listOf(BANK, SOCIAL).forEach { shadowOf(app.packageManager).deletePackage(it) }
        // The account is asked for again once nobody has looked at it for some seconds.
        pass(Duration.ofSeconds(8))
        comeBack()
        assertGone("Rede social")
        assertFalse("the account knows it", account().found.keys.none { it.key == SOCIAL })
        assertGone(SOCIAL)
        go(Route.HeartMovers)
        assertSees("Deixados de fora Banco")
    }

    // ------------------------------------------------------------------ With little or nothing to tell

    @Test
    fun `with nothing on, the page says where to begin`() {
        page { on() }
        assertNull(emptyCard("Nenhuma fonte ligada"))
        assertFalse(sees("Acelera"))
        flip(0)
        assertSees(BOARD)
        assertGone("Nenhuma fonte ligada")
    }

    @Test
    fun `before the first reading it says what is missing, and that the days are noted already`() {
        page(every = 0)
        assertNull(emptyCard("Ainda sem batimento para comparar"))
        assertSees("Anotado desde")
        assertEquals("nothing can be told of them", emptyList<String>(), texts().filter { it in listOf("Acelera", "Acalma", "Últimos momentos", "Tudo o que foi comparado") })
    }

    @Test
    fun `after a few days it says how many it takes`() {
        page(days = 6)
        assertNull(emptyCard("Ainda não dá para dizer"))
        assertSees("Cada coisa precisa acontecer em 5 dias, e é comparada com outros 5 dias parecidos sem ela.")
        assertFalse(sees("Acelera"))
        assertTrue("the last times are there from the first day on", list("Últimos momentos").first().startsWith("$MARISA Ontem, 20:00"))
    }

    @Test
    fun `a band that reads seldom is told of, with the way to its setting`() {
        page(every = 10)
        assertSees("A pulseira mede o batimento a cada 10 min. Com uma medição por minuto, diferenças pequenas aparecem em menos dias, mas é o que mais gasta bateria.")
        tap("Mudar")
        assertEquals(Route.SettingsSub(SettingsPage.HEART_RATE), top)
    }

    @Test
    fun `a band that reads every minute isn't`() {
        page()
        assertFalse(sees("A pulseira mede o batimento a cada"))
    }

    // ------------------------------------------------------------------ Where it comes from

    @Test
    fun `a source that is turned off is out at once, and in again with another touch`() {
        page()
        flip(0)
        assertGone(BOARD)
        assertSees("Banco App")
        assertEquals(MomentSource.entries.toSet() - MomentSource.CALENDAR, app.features.state.value.moments)
        flip(0)
        assertSees(BOARD)
        assertEquals(MomentSource.entries.toSet(), app.features.state.value.moments)
    }

    @Test
    fun `what Android keeps back is told and asked for, and what it gives is there at once`() {
        page { shadowOf(app).denyPermissions(READ_CALENDAR) }
        assertUnder("1 fonte ainda precisa de acesso", "Agenda")
        assertSees("Falta permitir a agenda.")
        assertFalse(sees(BOARD))
        tap("Permitir")
        assertSees("Permitir acesso à agenda")
        tap("Agora não")
        assertGone("Permitir acesso à agenda")
        assertSees("Falta permitir a agenda.")

        tap("Permitir")
        tap("Permitir")
        answer(yes = true)
        backFromAndroid()
        assertSees(BOARD)
        assertGone("ainda precisa de acesso")
        assertFalse(sees("Falta permitir"))
    }

    @Test
    fun `turning on what Android keeps back asks for it, and a no leaves everything as it is`() {
        page {
            on(MomentSource.MUSIC)
            shadowOf(app).denyPermissions(READ_CALL_LOG)
        }
        assertFalse("it isn't on", sees("Falta permitir"))
        flip(1)
        assertSees("Permitir registro de chamadas e contatos")
        forgetWhatWasOpened()
        tap("Permitir")
        answer(yes = false)
        backFromAndroid()
        assertNull("the person has just said no", shadowOf(activity).nextStartedActivity)
        assertUnder("1 fonte ainda precisa de acesso", "Chamadas")
        assertSees("Falta permitir o registro de chamadas.")
        assertTrue(MomentSource.CALLS in app.features.state.value.moments)

        tap("Permitir")
        touch("Permitir")
        answer(yes = false, after = 20)
        assertEquals("nobody was asked: only the settings can change it", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }

    @Test
    fun `messages and music wait for one and the same access, which Android gives in its settings`() {
        page { app.letReadNotifications(false) }
        assertUnder("2 fontes ainda precisam de acesso", "Mensagens e Músicas")
        assertEquals("told once, under the last of them", 1, texts().count { it.startsWith("Falta permitir o acesso às notificações.") })
        tap("Permitir")
        assertSees("Permitir acesso às notificações")
        forgetWhatWasOpened()
        tap("Abrir configurações")
        assertEquals(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        app.letReadNotifications()
        backFromAndroid()
        assertGone("Falta permitir")
    }

    @Test
    fun `seeing which apps are used is given in Android's settings, at the switch of this app`() {
        page { usageAccess(false) }
        assertSees("Falta permitir o acesso ao uso dos apps.")
        tap("Permitir")
        assertSees("Permitir acesso ao uso")
        forgetWhatWasOpened()
        tap("Abrir configurações")
        val opened = checkNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(Settings.ACTION_USAGE_ACCESS_SETTINGS to "package:${app.packageName}", opened.action to opened.dataString)
        usageAccess(true)
        backFromAndroid()
        assertGone("Falta permitir")
    }

    @Test
    fun `places need two answers, one after the other`() {
        page { shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION) }
        assertSees("Falta permitir a localização o tempo todo.")
        tap("Permitir")
        assertSees("Permitir a localização exata")
        tap("Permitir")
        assertEquals(listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION), shadowOf(activity).lastRequestedPermission.requestedPermissions.toList())
        answer(yes = true)
        assertSees("Também com o app fechado")
        assertFalse(sees("Permitir a localização exata"))
        tap("Permitir o tempo todo")
        assertEquals(listOf(ACCESS_BACKGROUND_LOCATION), shadowOf(activity).lastRequestedPermission.requestedPermissions.toList())
        answer(yes = true)
        backFromAndroid()
        assertGone("Falta permitir")
        assertFalse(sees("Também com o app fechado"))
    }

    @Test
    fun `a phone turned while Android asks still gets the answer`() {
        page { shadowOf(app).denyPermissions(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION, ACCESS_BACKGROUND_LOCATION) }
        tap("Permitir")
        rotate()
        assertSees("Permitir a localização exata")
        tap("Permitir")
        answer(yes = true)
        rotate()
        assertSees("Também com o app fechado")
    }

    // ------------------------------------------------------------------ Leaving out and erasing

    @Test
    fun `a meeting left out is out of everything, and can be brought back whole`() {
        page()
        tap(BOARD)
        tap("Deixar de fora")
        assertSees("Deixar $BOARD de fora? Não será mais comparado. Na agenda nada muda.")
        tap("Cancelar")
        assertGone("Na agenda nada muda")
        assertExactly(BOARD)

        tap("Deixar de fora")
        tap("Deixar de fora")
        assertEquals("the page of what is gone goes too", Route.HeartMovers, top)
        assertGone("$BOARD Compromisso")
        assertFalse("nor is anything told of who was at it", sees(CARLOS))
        assertSees("Deixados de fora $BOARD")
        tap("Deixados de fora")
        assertSees("$BOARD Compromisso")
        tap("Trazer de volta")
        assertGone("Deixados de fora")
        assertTrue(await { rows("Acelera").any { it.says.startsWith("$BOARD Compromisso · ") } })
    }

    @Test
    fun `of a person left out all is forgotten that was noted, and nothing more is told`() {
        page()
        fun messages() = MomentLog.get(app).messages().count { it.who == RAFAEL }
        assertTrue(messages() > 0)
        tap(RAFAEL)
        tap("Deixar de fora")
        assertSees("Deixar $RAFAEL de fora? As mensagens e as chamadas de apps anotadas são apagadas, e nada mais é anotado nem comparado: nem mensagens, nem chamadas, nem compromissos.")
        tap("Deixar de fora")
        assertGone("$RAFAEL Quando envia mensagem")
        assertTrue(await { messages() == 0 })
        assertSees("Deixados de fora $RAFAEL")
    }

    @Test
    fun `what is all of a kind can't be left out, for its source can be turned off`() {
        page(Route.HeartMover(Kind.MEETINGS, ""))
        assertSees("Compromissos da agenda")
        assertFalse(sees("Deixar de fora"))
    }

    @Test
    fun `erasing takes what was noted here, and leaves the calendar and the calls of the phone`() {
        page()
        assertSees("Anotado desde")
        tap("Apagar o que foi anotado")
        tap("Cancelar")
        assertGone("A agenda e as chamadas do telefone continuam no Android.")
        assertTrue(MomentLog.get(app).noted().any)

        tap("Apagar o que foi anotado")
        assertSees("Apagar as mensagens, as chamadas de apps, as músicas, os apps e os lugares anotados até agora?")
        tap("Apagar")
        assertGone("Banco")
        assertGone(MARISA)
        assertSees("$BOARD Compromisso")
        assertSees("+55 11 98765-4321 Ao telefone")
        assertFalse(MomentLog.get(app).noted().any)
        assertFalse(sees("Anotado desde") || sees("Apagar o que foi anotado"))
    }

    // ------------------------------------------------------------------ Places

    @Test
    fun `a place gets a name, another one, and none`() {
        page(Route.HeartMover(Kind.PLACE, "$UNNAMED"))
        assertExactly("Lugar das 18:30 às 19:30")
        tap("Dar um nome a este lugar")
        type("Nome do lugar", "Academia da")
        rotate()
        assertEquals("a turned phone keeps what was typed", "Academia da", typed("Nome do lugar"))
        type("Nome do lugar", " Academia da praia ")
        tap("Salvar")
        assertExactly("Academia da praia")
        assertGone("Lugar das 18:30")
        go(Route.HeartMoversAll)
        assertSees("Academia da praia Lugar · ")
        back()

        tap("Mudar o nome")
        assertEquals("Academia da praia", typed("Nome do lugar"))
        type("Nome do lugar", "")
        tap("Salvar")
        assertExactly("Lugar das 18:30 às 19:30")
        assertSees("Dar um nome a este lugar")
    }

    @Test
    fun `the map gets the place and never its name`() {
        page(Route.HeartMover(Kind.PLACE, "$OFFICE"))
        assertExactly("Escritório")
        forgetWhatWasOpened()
        tap("Ver no mapa")
        val opened = checkNotNull(shadowOf(activity).nextStartedActivity)
        assertEquals(Intent.ACTION_VIEW to "geo:-23.56000,-46.65000?q=-23.56000,-46.65000", opened.action to opened.dataString)
        assertNull(opened.extras)

        shadowOf(app).checkActivities(true)
        tap("Ver no mapa")
        assertSees("Nenhum app de mapas instalado")
    }

    // ------------------------------------------------------------------ Ways in, and back

    @Test
    fun `there is a way to it from the history, from the pulse and from the settings`() {
        page()
        // A group that was opened stays open.
        val controle = {
            go(Tab.BAND)
            if (!sees("O que mexe com o seu coração")) tap("Você e suas metas")
        }
        for (from in listOf({ go(Tab.TRENDS); tap("Mais análises") }, { go(Route.MetricDetail(Metric.HEART_RATE)) }, controle)) {
            from()
            tap("O que mexe com o seu coração")
            assertEquals(Route.HeartMovers, top)
        }
        controle()
        assertRow("O que mexe com o seu coração", "6 de 6 fontes em uso")
        // The search finds each source by its words, says how it is and leads to where it is changed.
        for ((source, says) in SWITCHES) {
            go(Tab.BAND)
            type("Buscar qualquer ajuste", says.removeSuffix(" com o seu batimento"))
            assertUnder(says, "Ativado")
            app.features.update { it.copy(moments = MomentSource.entries.toSet() - source) }
            assertUnder(says, "Desativado")
            tap(says)
            assertEquals(Route.HeartMovers, top)
            app.features.update { it.copy(moments = MomentSource.entries.toSet()) }
        }
    }

    @Test
    fun `the page of one thing is there again after Android ended the app`() {
        page(Route.HeartMover(Kind.MEETING, "diretoria"))
        assertSees("mais rápido")
        openAgainFrom(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(app.packageName))
        assertEquals(Route.HeartMover(Kind.MEETING, "diretoria"), top)
        assertExactly(BOARD)
        assertSees("mais rápido")
    }

    @Test
    fun `the page of what is gone says so`() {
        page(Route.HeartMover(Kind.APP, "com.example.gone"))
        assertNull(emptyCard("Não há mais nada anotado disto"))
    }

    // ------------------------------------------------------------------ What it says of itself

    @Test
    fun `the explanations have the numbers of the account`() {
        val weeks = HeartMovers.REACH_DAYS / 7
        val call = LifeMoments.AFTER_CALL_S.minutes
        val stay = StayPoints.LEAST_S.minutes
        val said = mapOf(
            R.string.movers_need to listOf(HeartMovers.MIN_DAYS, HeartMovers.MIN_OTHERS),
            R.string.movers_how_compared to listOf(weeks),
            R.string.movers_how_counts to listOf(call, LifeMoments.MESSAGE_S.minutes, LifeMoments.LEAST_APP_S.minutes, LifeMoments.LEAST_MUSIC_S.minutes, stay),
            R.string.movers_how_chance to listOf(HeartMovers.NOTICEABLE.toInt()),
            R.string.movers_source_places_sub to listOf(stay),
            R.string.movers_ask_calls_body to listOf(call),
            R.string.movers_ask_apps_body to listOf(LifeMoments.LEAST_APP_S.minutes),
            R.string.movers_ask_places_body to listOf(stay),
            R.string.movers_ask_places_why1 to listOf(PLACE_EVERY_MIN),
        )
        for (language in listOf("pt-BR", "en")) {
            val words = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) })
            for ((text, numbers) in said) {
                val says = words.getString(text)
                assertEquals("$language: $says", numbers, Regex("\\d+").findAll(says).map { it.value.toInt() }.toList())
            }
        }
        assertEquals("a year", 365, HeartMovers.WINDOW_DAYS)
    }

    private val Long.minutes: Int get() = (this / 60).toInt()

    private companion object {
        val LISTS = listOf("Acelera", "Acalma", "Quase sem diferença", "Ainda não dá para dizer")

        val TITLES = LISTS + setOf(
            "Últimos momentos", "Tudo o que foi comparado", "De onde vem", "Costuma vir junto", "A mesma pessoa", "Cada vez",
        )
        val TOLD = Regex("""([+−]\d+) bpm A diferença deve ser de ([+−]\d+) a ([+−]\d+) bpm\.$""")

        /** Those of an hour. */
        val QUARTERS = listOf("0 a 15 min", "15 a 30 min", "30 a 45 min", "45 a 60 min")

        /** How often [club.touchtech.openmemeband.features.PlaceWatch] asks Android where the phone is. */
        const val PLACE_EVERY_MIN = 10

        val SWITCHES = mapOf(
            MomentSource.CALENDAR to "Comparar compromissos com o seu batimento", MomentSource.CALLS to "Comparar chamadas com o seu batimento",
            MomentSource.MESSAGES to "Comparar mensagens com o seu batimento", MomentSource.MUSIC to "Comparar músicas com o seu batimento",
            MomentSource.APPS to "Comparar apps com o seu batimento", MomentSource.PLACES to "Comparar lugares com o seu batimento",
        )
    }
}
