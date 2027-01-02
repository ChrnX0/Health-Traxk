package club.touchtech.openmemeband.ui.labs

import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.ui.RealUse
import club.touchtech.openmemeband.ui.nav.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CacaLabsSheetTest : RealUse() {
    private fun saveCustomAndAnother(name: String, value: String, unit: String) {
        open(height = 9_000, width = 384)
        go(Route.Labs)
        tap(app.getString(R.string.labs_add))
        type(app.getString(R.string.labs_search), name)
        tap(app.getString(R.string.labs_add_named, name))
        type(app.getString(R.string.labs_value), value)
        type(app.getString(R.string.labs_unit), unit)
        tap(app.getString(R.string.labs_save_another))
        assertEquals(1, LabStore.all(app).size)
        assertSees(app.getString(R.string.labs_which))
    }

    @Test
    fun `exame recem-salvo aparece em Ja anotados ao usar Salvar e anotar outro`() {
        saveCustomAndAnother("Ácido fólico", "10,5", "ng/mL")
        try {
            assertSees(app.getString(R.string.labs_noted_before))
            assertExactly("Ácido fólico")
        } finally {
            tap(app.getString(R.string.cancel))
        }
    }

    @Test
    fun `Salvar e anotar outro nao permite duplicar exame personalizado sem acento`() {
        saveCustomAndAnother("Ácido fólico", "10,5", "ng/mL")
        try {
            type(app.getString(R.string.labs_search), "Acido folico")
            assertFalse(
                "Ofereceu criar duplicata sem acento do exame recem-salvo: ${texts()}",
                sees(app.getString(R.string.labs_add_named, "Acido folico")),
            )
        } finally {
            tap(app.getString(R.string.cancel))
        }
    }
}
