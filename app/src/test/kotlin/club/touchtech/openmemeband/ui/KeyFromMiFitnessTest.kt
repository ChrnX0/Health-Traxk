package club.touchtech.openmemeband.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.SimulatedBand
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf

/** The second step of the setup takes the band's key out of the file in which Mi Fitness shares its own log. */
class KeyFromMiFitnessTest : RealApp() {
    private val band by lazy { SimulatedBand(app) }

    private fun device(key: String, name: String, mac: String) =
        """2026-11-13 21:50 I DeviceList {"detail": {"authKey": null, "encryptKey": "$key", "mac": "$mac"}, "model": "miwear.watch.o66gl", "name": "$name"}"""

    /** As its "Share logs" makes it, with the band's name as Mi Fitness writes it. */
    private fun log(vararg lines: String) = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("logs/XiaomiFit.main.log"))
            zip.write(lines.joinToString("\n").toByteArray())
        }
    }.toByteArray().inputStream()

    /** The key's step of the setup, and in the phone's own list of files the one that [file] opens. */
    private fun pick(file: () -> InputStream) {
        open(setup = true)
        band.connect()
        settle(1500)
        tap("Buscar no Mi Fitness")
        val uri = Uri.parse("content://files/log.zip")
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { file() }
        val asked = shadowOf(activity).nextStartedActivityForResult
        shadowOf(activity).receiveResult(asked.intent, Activity.RESULT_OK, Intent().setData(uri))
    }

    private fun saved() = runBlocking { app.bandManager.settings.settings.first().authKey?.toHex() }

    @Test
    fun `the key found in the file is the one that is saved`() {
        pick { log(device(KEY, "Xiaomi Smart Band 10   ", "4A:81"), device(OTHER, "Redmi Watch 5", "11:22")) }
        assertSees("Chave encontrada para Xiaomi Smart Band 10 · 4A:81.")
        tap("Salvar e conectar")
        assertTrue("saved: ${saved()}", await { saved() == KEY })
    }

    @Test
    fun `with two bands in the file the person says which one`() {
        pick { log(device(KEY, "Xiaomi Smart Band 10", "4A:81"), device(OTHER, "Xiaomi Smart Band 10", "11:22")) }
        assertSees("Vários dispositivos encontrados")
        tap("Xiaomi Smart Band 10 · 11:22")
        assertSees("Chave encontrada para Xiaomi Smart Band 10 · 11:22.")
        tap("Salvar e conectar")
        assertTrue("saved: ${saved()}", await { saved() == OTHER })
    }

    @Test
    fun `a file without a key says which file to pick`() {
        pick { log("2026-11-13 21:50 I nothing of a band") }
        assertSees("Chave não encontrada. Selecione o ZIP gerado pela opção de compartilhar registros no Mi Fitness.")
    }

    /** A file in the cloud with no internet, or one erased meanwhile. The phone's own words for it are for programmers, and in English. */
    @Test
    fun `a file that can't be read is said in words of the app`() {
        pick { throw FileNotFoundException("open failed: ENOENT (No such file or directory)") }
        assertSees("Não foi possível ler o arquivo. Escolha-o de novo ou gere outro no Mi Fitness.")
        assertEquals("the phone's own words", emptyList<String>(), texts().filter { "ENOENT" in it })
    }

    private companion object {
        const val KEY = "00112233445566778899aabbccddeeff"
        const val OTHER = "ffeeddccbbaa99887766554433221100"
    }
}
