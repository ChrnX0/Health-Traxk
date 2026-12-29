package club.touchtech.openmemeband.ui

import androidx.activity.compose.setContent
import club.touchtech.openmemeband.features.DailyGoal
import club.touchtech.openmemeband.features.GoalKind
import club.touchtech.openmemeband.ui.today.GoalProgress
import club.touchtech.openmemeband.ui.today.goalHeadline
import org.junit.Assert.assertEquals
import org.junit.Test

/** The headline over the goals of Hoje is a title: one sentence has no period there, as in all other titles, and two are told apart by theirs. */
class GoalHeadlineTest : RealApp() {
    private val burnt = GoalProgress(DailyGoal(GoalKind.CALORIES, 600), 412.0)
    private val trained = GoalProgress(DailyGoal(GoalKind.WORKOUT, 1), 1.0)

    private fun said(vararg goals: GoalProgress, isToday: Boolean = true, hasData: Boolean = true): String {
        var said = ""
        activity.setContent { said = goalHeadline(goals.toList(), isToday, hasData) }
        settle(100)
        return said.replace('\u00a0', ' ')
    }

    private fun all() = listOf(
        said(), said(burnt, hasData = false), said(burnt, isToday = false, hasData = false), said(trained), said(burnt, trained, isToday = false),
        said(burnt), said(burnt, trained), said(burnt.copy(known = false)),
    )

    @Test
    fun `one sentence has no period and two have theirs`() {
        open()
        assertEquals(
            listOf(
                "Escolha até três metas diárias", "Aguardando as medições da pulseira", "Sem dados neste dia", "Metas do dia atingidas", "1 de 2 metas atingidas",
                "Faltam 188 kcal", "Treino concluído. Faltam 188 kcal.", "Aguardando as medições da pulseira",
            ),
            all(),
        )
        dropScreen()
        open(language = "en")
        val waiting = "Nothing counted yet today. Your band will fill this in."
        assertEquals(
            listOf(
                "Pick up to three daily goals to fill this card", waiting, "Nothing was recorded this day", "Every goal met. Nice work.", "1 of 2 goals met",
                "188 kcal left to burn", "Workout done. 188 kcal left to burn.", waiting,
            ),
            all(),
        )
    }
}
