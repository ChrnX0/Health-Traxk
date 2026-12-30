package club.touchtech.openmemeband.ui

import android.Manifest.permission.ACCESS_BACKGROUND_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.Manifest.permission.READ_CALL_LOG
import android.app.AppOpsManager
import android.graphics.Bitmap
import android.os.Process
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.data.SimulatedBand
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.features.MomentSource
import club.touchtech.openmemeband.features.PressureReminder.Week
import club.touchtech.openmemeband.protocol.activity.PressureWeek.Plan
import club.touchtech.openmemeband.protocol.overview.HealthArea
import club.touchtech.openmemeband.ui.nav.Metric
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.ui.nav.Tab
import club.touchtech.openmemeband.ui.theme.LightOmbColors
import club.touchtech.openmemeband.ui.today.Period
import java.time.LocalTime
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/**
 * What opens from the bottom begins and ends in one way. Each sheet had an order and a width of its own for its title, its texts and its buttons, and nothing
 * on many of those that save something said how to leave without saving it.
 */
abstract class Sheets : WholeTexts() {
    private val wrong = mutableListOf<String>()

    private val SemanticsNode.dp get() = layoutInfo.density.density
    private val SemanticsNode.left get() = boundsInRoot.left / dp
    private val SemanticsNode.right get() = boundsInRoot.right / dp

    private fun Bitmap.at(x: Float, y: Float) = getPixel(x.toInt().coerceIn(0, width - 1), y.toInt().coerceIn(0, height - 1))

    /** Whether one colour lies on the line of [y] from the edge of the sheet to [to]. */
    private fun Bitmap.plain(to: Float, y: Float) = (2 until to.toInt() - 1).all { near(at(it.toFloat(), y), at(2f, y)) }

    private fun name(button: SemanticsNode) = all(button).map(::words).firstOrNull(String::isNotEmpty).orEmpty()

    /** What is wrong with the sheet in front. [foot] are the buttons that it ends with: the first does what it was opened for, and the others are the ways out. */
    private fun look(foot: List<String>): List<String> {
        val page = screen()
        val all = inFront().first().root.let { root -> parts().filter { it.root === root && inWindow(it) } }
        val texts = all.filter { SemanticsActions.GetTextLayoutResult in it.config && SemanticsActions.SetText !in it.config && it.boundsInRoot.height > 2 }
        val dp = texts.first().dp
        val end = page.width / dp - 24
        // Small capitals may stand over the title.
        val title = texts.take(2).firstOrNull { SemanticsProperties.Heading in it.config }
        val head = when {
            title == null -> "no title over '${words(texts.first())}'"
            title.laid().layoutInput.style.fontSize != 24.sp || title.left != 24f -> "the title '${words(title)}' is of ${title.laid().layoutInput.style.fontSize} at ${title.left} dp"
            spoken().last() != words(title) -> "a screen reader says '${spoken().last()}' as it opens, and its title is '${words(title)}'"
            else -> null
        }
        val fields = all.filter { SemanticsActions.SetText in it.config }
        val bare = texts.filter { it.laid().layoutInput.style.textAlign != TextAlign.Center && page.plain(it.boundsInRoot.left, it.boundsInRoot.top + it.laid().getLineBottom(0) / 2) }
        // What is said of a field stands under it, on the line of its words.
        val astray = bare.filter { text -> text.left != 24f && fields.none { text.left == 40f && (text.boundsInRoot.top - it.boundsInRoot.bottom) / dp in 0f..12f } }.map { "'${words(it).take(50)}' begins at ${it.left} dp" }
        // Two that find no room beside each other stand as far apart as all else on the sheet.
        val crowded = fields.sortedBy { it.boundsInRoot.top }.zipWithNext().filter { (one, next) ->
            (next.boundsInRoot.top - one.boundsInRoot.bottom) / dp in 0f..<15f && texts.none { it.boundsInRoot.center.y in one.boundsInRoot.bottom..next.boundsInRoot.top }
        }.map { (one, next) -> "'${name(next)}' stands ${(next.boundsInRoot.top - one.boundsInRoot.bottom) / dp} dp under '${name(one)}'" }
        // Several of a few words each are pills, with a check for each one that is on.
        val loose = all.filter { SemanticsProperties.ToggleableState in it.config && !(it.config[SemanticsProperties.Role] == Role.Checkbox && it.boundsInRoot.height / dp < 40) }.filter { row ->
            val y = row.boundsInRoot.center.y
            row.boundsInRoot.width / dp < end - 25 || near(page.at(6 * dp, y), page.at(28 * dp, y))
        }.map { "'${name(it).take(50)}' is turned by no row of a card" }
        val buttons = all.filter { SemanticsActions.OnClick in it.config && SemanticsActions.SetText !in it.config && it.config.getOrNull(SemanticsProperties.Role) in setOf(null, Role.Button) }
            .filter { it.boundsInRoot.height / dp in 30f..56f }.sortedWith(compareBy({ it.boundsInRoot.top }, { it.left }))
        fun beside(one: SemanticsNode) = buttons.filter { it.boundsInRoot.center.y in one.boundsInRoot.run { top..bottom } }
        // With a ground of its own, on the sheet itself.
        val short = buttons.filter { b ->
            val y = b.boundsInRoot.center.y
            beside(b).size == 1 && page.plain(b.boundsInRoot.left - dp, y) && !near(page.at(2f, y), page.at(b.boundsInRoot.left + 5 * dp, y)) && (abs(b.left - 24) > 1 || abs(b.right - end) > 1)
        }.map { "the button '${name(it)}' goes from ${it.left} to ${it.right} dp" }
        val main = buttons.filter { near(page.at(it.boundsInRoot.left + 20 * dp, it.boundsInRoot.center.y), LightOmbColors.primary.toArgb()) }.map(::name)
        val last = buttons.takeLast(foot.size)
        val ways = last.drop(1).groupBy { it.boundsInRoot.top }.values
        val under = when {
            foot.isEmpty() -> "nobody said that it ends with $main".takeIf { main.isNotEmpty() }
            last.map(::name) != foot -> "it ends with ${last.map(::name)}, and not with $foot"
            ways.any { line -> abs(line.first().left - 24) > 1 || abs(line.last().right - end) > 1 } -> "the ways out go from ${ways.map { it.first().left }} to ${ways.map { it.last().right }} dp"
            else -> null
        }
        return listOfNotNull(head) + astray + crowded + loose + short + listOfNotNull(under)
    }

    private fun sheet(where: String, labels: Array<out String>, foot: List<String>, once: String? = null, start: () -> Unit) {
        start()
        settle(300)
        labels.forEach(::tap)
        settle(600)
        if (once != null) assertTrue("no '$once' on $where: ${texts()}", await { inFront().any { once in words(it) } })
        wrong += look(foot).map { "$where > ${labels.joinToString(" > ")}: $it" }
        tap("Alça do painel")
        settle(600)
    }

    /** Looks at the sheet that [labels] open on [route], pressed one after the other: [once] it says so, where it takes a while to get there. */
    protected fun sheet(route: Route, vararg labels: String, foot: List<String> = emptyList(), once: String? = null) = sheet("$route", labels, foot, once) { go(route) }.also { back() }

    protected fun sheet(tab: Tab, vararg labels: String, foot: List<String> = emptyList(), once: String? = null) = sheet("$tab", labels, foot, once) { go(tab) }

    protected fun sheet(page: SettingsPage, vararg labels: String, foot: List<String> = emptyList()) = sheet(Route.SettingsSub(page), *labels, foot = foot)

    protected fun assertAlike() = assertEquals("", wrong.joinToString("\n"))

    /** A day with something of everything, and the app open on it. */
    protected fun used() {
        aDay()
        lit()
        app.putSession(at(12, 0), "Supino" to "8x60 5x72.5 12")
        withScreenReader()
        show()
    }
}

class SheetsTest : Sheets() {
    @Test
    fun `the sheets of Hoje and of a night are alike`() {
        used()
        sheet(Tab.TODAY, "Editar", foot = listOf("Salvar metas", "Cancelar"))
        sheet(Tab.TODAY, "Todas")
        sheet(Tab.TODAY, "Todas", "Rotina para dormir")
        sheet(Tab.TODAY, "Todas", "Relatório de saúde em PDF", foot = listOf("Revisar relatório", "Cancelar"))
        sheet(Tab.TODAY, "Todas", "Medir em repouso", foot = listOf("Começar", "Cancelar"))
        sheet(Tab.TODAY, "Ver o dia por momentos", "Como ler a fita")
        listOf("Pulseira conectada", "Recuperação", "Ver medições e referências").forEach { sheet(Tab.TODAY, it) }
        sheet(Route.Sleep(), "Perguntar sobre esta noite", foot = listOf("Enviar para Claude", "Cancelar"))
        sheet(Route.Sleep(), "Perguntar sobre esta noite", "Comparar com um segundo provedor", foot = listOf("Enviar para Claude e Gemini", "Cancelar"))
        sheet(Route.Sleep(), "Perguntar sobre esta noite", "Conferir dados que serão enviados", "O que já foi enviado", foot = listOf("Enviar para Claude", "Cancelar"))
        sheet(Route.Sleep(), "Diário matinal", foot = listOf("Salvar diário", "Cancelar"))
        sheet(Route.Sleep(), "Registro errado?")
        sheet(Route.Sleep(), "Ajustar horários", foot = listOf("Salvar ajuste", "Cancelar"))
        sheet(Route.MetricDetail(Metric.STEPS, period = Period.DAY), "Ver em texto")
        sheet(Route.Symptoms, "Outro sintoma", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.Discoveries, "Começar um teste", foot = listOf("Sortear as noites", "Cancelar"))
        sheet(Route.Explorer, "Passos")
        sheet(Route.Vo2Max, "Estimativa em repouso", "Exercício em uma semana comum")
        app.features.update { it.copy(todayClassic = true) }
        sheet(Tab.TODAY, "Escolher cartões do resumo", foot = listOf("Salvar", "Cancelar"))
        assertAlike()
    }

    @Test
    fun `the sheets of the workouts are alike`() {
        used()
        sheet(Tab.WORKOUTS, "Começar um treino", foot = listOf("Começar", "Cancelar"))
        sheet(Tab.WORKOUTS, "Começar um treino", "Trocar de esporte")
        sheet(Route.TrainingCalendar, "Planejar treino", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.TrainingCalendar, "Metas da semana", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.SportZones, "Definir para um esporte")
        sheet(Route.SportZones, "Definir para um esporte", "Corrida ao ar livre", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.StrengthSession(at(12, 0)), "60 kg", foot = listOf("Salvar", "Remover série", "Cancelar"))
        sheet(Route.MuscleSets, "Peito")
        listOf("Meta de repetições", "Comparar com quem compete", "Músculos").forEach { sheet(Route.StrengthExercise("Supino"), it) }
        sheet(Route.Workout(at(18, 10)), "Dar uma nota")
        sheet(Route.Workout(at(18, 10)), "Exportar", "Compartilhar como TCX", foot = listOf("Compartilhar como TCX", "Cancelar"))
        assertAlike()
    }

    @Test
    fun `the sheets of the health as a whole and of its areas are alike`() {
        used()
        sheet(Tab.HEALTH, "Relatório", foot = listOf("Revisar relatório", "Cancelar"))
        sheet(Tab.HEALTH, "Relatório", "Revisar relatório", foot = listOf("Compartilhar PDF", "Editar"), once = "Revise antes de compartilhar")
        sheet(Route.HealthArea(HealthArea.SLEEP), "Relatório em PDF", foot = listOf("Revisar relatório", "Cancelar"))
        assertAlike()
    }

    @Test
    fun `the sheets of a week of blood pressure are alike`() {
        used()
        sheet(Route.OtherAppMetric("pressure"), "Começar", foot = listOf("Começar", "Cancelar"))
        app.features.pressureWeek.keep(Week(Plan(today.minusDays(1), 5, LocalTime.of(7, 0), LocalTime.of(20, 0)), reminds = true))
        sheet(Route.OtherAppMetric("pressure"), "Mudar", foot = listOf("Salvar", "Encerrar a semana", "Cancelar"))
        assertAlike()
    }
}

class BandSheetsTest : Sheets() {
    @Test
    fun `the sheets of Controle are alike`() {
        used()
        sheet(Route.Alarms, "Novo alarme", "OK", foot = listOf("Salvar na pulseira", "Cancelar"))
        sheet(Route.Tasks, "Nova tarefa", foot = listOf("Salvar na pulseira", "Cancelar"))
        sheet(Route.Tasks, "Pagar a conta de luz", foot = listOf("Salvar na pulseira", "Excluir", "Cancelar"))
        sheet(Route.DaysOff, "Adicionar datas", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.QrCodes, "Adicionar código", foot = listOf("Salvar", "Cancelar"))
        sheet(Route.WeatherMusic, "Local")
        sheet(Route.WorldClocks, "Adicionar")
        sheet(Route.Vibrations, "Chamada recebida")
        sheet(Route.Automations, "Quando eu dormir, deixe passar só chamadas", "Nova regra")
        sheet(Route.DisplayLock, "Criar PIN", foot = listOf("Criar PIN", "Cancelar"))
        // The Band 10 has no contacts of its own.
        another()
        show(model = SimulatedBand.ANOTHER)
        sheet(Route.SosContacts, "Digitar um número", foot = listOf("Adicionar", "Cancelar"))
        assertAlike()
    }

    @Test
    fun `the sheets of the settings are alike`() {
        used()
        sheet(SettingsPage.SHARED_ACCESS, "Nova chave", foot = listOf("Criar a chave", "Cancelar"))
        sheet(SettingsPage.PROFILE, "Editar perfil e metas", foot = listOf("Salvar", "Cancelar"))
        sheet(SettingsPage.SENSOR_PROFILES, "Ver mudanças", foot = listOf("Enviar à pulseira", "Cancelar"))
        sheet(SettingsPage.SYNC_INTEGRATIONS, "Webhook HTTPS", foot = listOf("Salvar e ativar", "Cancelar"))
        sheet(Route.Cpap, "Entrar no myAir", foot = listOf("Entrar", "Cancelar"))
        sheet(Route.Cpap, "Parear com este celular", foot = listOf("Procurar", "Cancelar"))
        assertAlike()
    }

    /** Each source of what moves the heart waits for something else, and the page asks for the first that Android holds back. */
    @Test
    fun `the sheets that ask Android for something are alike`() {
        used()
        LivedDays(app).allowed()
        app.features.update { it.copy(moments = MomentSource.entries.toSet()) }
        fun asks(with: String) = sheet(Route.HeartMovers, "Permitir", foot = listOf(with, "Agora não"))
        val place = arrayOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION)
        for ((held, with) in listOf(arrayOf(READ_CALENDAR) to "Permitir", arrayOf(READ_CALL_LOG) to "Permitir", place to "Permitir", arrayOf(ACCESS_BACKGROUND_LOCATION) to "Permitir o tempo todo")) {
            shadowOf(app).denyPermissions(*held)
            asks(with)
            shadowOf(app).grantPermissions(*held)
        }
        app.letReadNotifications(false)
        asks("Abrir configurações")
        app.letReadNotifications()
        shadowOf(app.getSystemService(AppOpsManager::class.java))
            .setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), app.packageName, AppOpsManager.MODE_IGNORED)
        asks("Abrir configurações")
        assertAlike()
    }
}
