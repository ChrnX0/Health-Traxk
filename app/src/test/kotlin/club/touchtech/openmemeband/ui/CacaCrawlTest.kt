package club.touchtech.openmemeband.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import club.touchtech.openmemeband.health.*
import club.touchtech.openmemeband.ui.nav.*
import club.touchtech.openmemeband.ui.today.Period
import org.junit.Test
import java.io.File
import java.time.*

/** Abre todas as telas em cada combinação e toca em tudo que é tocável; guarda o texto e qualquer exceção. */
class CacaCrawlTest : CacaAppBase() {
    @Test fun crawl() {
        val cfg = System.getenv("CRAWL") ?: return
        val (lang, theme, scale, data) = cfg.split(",")
        val dir = File("/tmp/crawl/$cfg").apply { mkdirs() }
        if (data == "seeded") seed("/tmp/seed.db")
        if (data == "make") { store.writableDatabase; store.snapshotTo(File("/tmp/seedmk").apply { mkdirs() }); return }
        val errors = File(dir, "ERRORS.txt").printWriter()
        val prior = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> errors.println("BG ${t.name}: ${e.stackTraceToString().take(1500)}"); errors.flush() }
        open(lang, theme == "night", scale.toFloat(), 3600)
        val workout = store.workoutsIn(0, System.currentTimeMillis() / 1000).lastOrNull()?.start ?: 1L
        val routes: List<Pair<String, () -> Unit>> = Tab.entries.map { t -> "tab-$t" to { navigator().select(t) } } + (
            Metric.entries.flatMap { m -> Period.entries.map { p -> Route.MetricDetail(m, null, p) } } +
            Period.entries.map { Route.Sleep(null, it) } + SettingsPage.entries.map { Route.SettingsSub(it) } + listOf(
                Route.Workout(workout), Route.OtherAppMetric("weight"), Route.SportZones, Route.TrainingCalendar, Route.StrengthLog, Route.Symptoms, Route.Discoveries,
                Route.RibbonField, Route.Explorer, Route.Breathing, Route.Tips(), Route.GoalPauses, Route.WristQuestions, Route.LifeModes, Route.Alarms, Route.Tasks, Route.WorldClocks,
                Route.FacesApps, Route.Navigation, Route.QrCodes, Route.TraxkBand, Route.DisplayLock, Route.BandLayout, Route.BandWidgets, Route.WeatherMusic, Route.Cycle, Route.Alerts,
                Route.AppPicker, Route.AppRulesList, Route.AppRules("com.whatsapp"), Route.Automations, Route.QuickReplies, Route.Vibrations, Route.FavouriteContacts, Route.SosContacts,
                Route.Setup, Route.ControlHistory)
        ).map { r -> r.toString().replace(Regex("[^A-Za-z0-9_=]+"), "_") to { navigator().select(Tab.TODAY); navigator().push(r) } }
        val only = System.getenv("CRAWL_ONLY")?.let(::Regex)
        val monkey = System.getenv("MONKEY") == "1"
        var n = 0
        for ((name, openIt) in routes) {
            if (only != null && !only.containsMatchIn(name)) continue
            runCatching {
                openIt(); settle(1800)
                File(dir, "$name.txt").writeText(texts().joinToString("\n") { it.replace("\n", " / ") })
                shot("$cfg-$name")
                if (monkey) {
                    val labels = clickable()
                    for (l in labels.take(40)) {
                        if (Regex("Sair|Compartilhar|Abrir Conex|Instalar|Apagar e desv").containsMatchIn(l)) continue
                        runCatching {
                            openIt(); settle(500); dismiss(); tap(l); settle(700)
                            File(dir, "$name.txt").appendText("\n### $l\n" + texts().joinToString("\n") { it.replace("\n", " / ") })
                            n++
                            dismiss()
                        }.onFailure { errors.println("TAP $name > $l: ${it.stackTraceToString().take(1800)}"); errors.flush() }
                    }
                }
            }.onFailure { errors.println("OPEN $name: ${it.stackTraceToString().take(1800)}"); errors.flush() }
            println("OUT $cfg $name")
        }
        println("OUT total toques $n")
        errors.close(); Thread.setDefaultUncaughtExceptionHandler(prior)
    }
    private fun clickable() = roots().flatMap { all(it.semanticsOwner.rootSemanticsNode) }.filter { it.config.getOrNull(SemanticsActions.OnClick) != null }.map(::words).filter { it.isNotEmpty() }.distinct()
    private fun dismiss() { repeat(3) { if (windows().size > 1) { windows().last().first.let { v ->
        v.dispatchKeyEvent(android.view.KeyEvent(0, 4)); v.dispatchKeyEvent(android.view.KeyEvent(1, 4)) }; settle(500) } } }
}
