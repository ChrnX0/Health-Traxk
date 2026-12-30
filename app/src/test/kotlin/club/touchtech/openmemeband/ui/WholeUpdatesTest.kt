package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.ui.nav.Route
import club.touchtech.openmemeband.ui.nav.SettingsPage
import club.touchtech.openmemeband.update.AppUpdater
import club.touchtech.openmemeband.update.PretendReleases
import club.touchtech.openmemeband.update.UpdateFailure
import club.touchtech.openmemeband.update.UpdateHold
import club.touchtech.openmemeband.update.UpdateLook
import club.touchtech.openmemeband.update.UpdateOffer
import club.touchtech.openmemeband.update.UpdateStep
import club.touchtech.openmemeband.update.looksNow
import club.touchtech.openmemeband.update.putAt
import club.touchtech.openmemeband.updater
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** All that the app says of its own updates, whole at every letter size and in both languages. JUnit 4, for Robolectric. */
class WholeUpdatesTest : WholeTexts() {
    @get:Rule
    val github = PretendReleases()

    private val steps = UpdateHold.entries.map { UpdateStep.Held(it) } + UpdateStep.Offered + UpdateStep.Downloading(100) + UpdateStep.Installing +
        UpdateFailure.entries.map { UpdateStep.Failed(it) }

    @Before
    fun aNewerVersion() {
        github.install(100_283)
        // The longest titles that the changes of this project had until the end of 2026, and more of them than the page lists.
        github.publish(
            100_290, "A pergunta da pulseira pela localização não começa, não termina nem reinicia um treino, e o pulso mostra o sinal de verdade",
            "Conexão Saúde: o que é apagado sai de lá mesmo se o app fechou no envio, e reler os arquivos não muda nenhum número",
            *Array(20) { "Mudança ${it + 1}" },
        )
        app.updater.looksNow()
        shadowOf(app.packageManager).setCanRequestPackageInstalls(false)
    }

    private fun <T> kept(name: String): MutableStateFlow<T> {
        @Suppress("UNCHECKED_CAST")
        return AppUpdater::class.java.getDeclaredField(name).apply { isAccessible = true }.get(app.updater) as MutableStateFlow<T>
    }

    /** What is wrong with the texts of the page at each [step] of the update. */
    private fun atEachStep(): List<String> = steps.flatMap { step ->
        app.updater.putAt(step)
        settle(300)
        assertSees(
            told(
                when (step) {
                    is UpdateStep.Held -> when (step.by) {
                        UpdateHold.WORKOUT -> R.string.upd_held_workout
                        UpdateHold.WALK -> R.string.upd_held_walk
                        UpdateHold.LISTENING -> R.string.upd_held_listening
                        UpdateHold.SENDING -> R.string.upd_held_sending
                        UpdateHold.AFTER_WORKOUT -> R.string.upd_held_after
                    }
                    is UpdateStep.Failed -> FAILURES.getValue(step.why)
                    UpdateStep.Installing -> R.string.upd_installing
                    UpdateStep.Offered -> R.string.upd_update
                    is UpdateStep.Downloading -> R.string.upd_progress
                },
            ).substringBefore('%'),
        )
        still().map { "$step: $it" }
    }

    @Test
    fun `on Hoje`() = atEverySize {
        // It tells of it from the moment the app is opened.
        app.updater.putAt(UpdateStep.Offered)
        assertSees(told(R.string.upd_new))
        atEachStep()
    }

    @Test
    fun `on its page`() = atEverySize {
        go(Route.SettingsSub(SettingsPage.UPDATES))
        val found = atEachStep().toMutableList()
        val offer = kept<UpdateOffer?>("_offer")
        val looks = kept<UpdateLook>("_look")
        val known = offer.value
        val looked = looks.value
        app.updater.putAt(UpdateStep.Offered)
        // What Android has to allow first.
        tap(told(R.string.upd_update))
        assertSees(told(R.string.upd_perm_title))
        still().forEach { found += "permission: $it" }
        tap(told(R.string.perm_not_now))
        offer.value = null
        for (look in listOf(looked, looked.copy(running = true), looked.copy(failed = true), UpdateLook(null))) {
            looks.value = look
            settle(300)
            still().forEach { found += "$look: $it" }
        }
        offer.value = known
        looks.value = looked
        found
    }

    private companion object {
        val FAILURES = mapOf(
            UpdateFailure.NO_ANSWER to R.string.upd_no_answer, UpdateFailure.NO_ROOM to R.string.upd_no_room, UpdateFailure.WRONG_FILE to R.string.upd_wrong_file,
            UpdateFailure.REFUSED to R.string.upd_refused, UpdateFailure.UNVERIFIED to R.string.upd_unverified,
        )
    }
}
