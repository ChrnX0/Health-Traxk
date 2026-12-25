package club.touchtech.openmemeband.features

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import club.touchtech.openmemeband.data.BandConnection
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.BandScreenshot
import club.touchtech.openmemeband.protocol.features.ScreenshotAssembler
import club.touchtech.openmemeband.protocol.features.Screenshots
import java.io.IOException
import java.util.zip.CRC32
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Fetches screenshots taken on the band and saves them in the phone's gallery. Off until the user
 * turns it on, and always off with a band that takes none; while off, the band isn't told about it and
 * its bulk data is ignored.
 */
class BandScreenshots(
    private val context: Context,
    private val connection: BandConnection,
    private val scope: CoroutineScope,
    private val settings: StateFlow<FeatureState>,
    private val support: BandSupport,
) {
    /** What happened on this connection. */
    data class Status(val asked: Boolean = false, val saved: Int = 0, val failed: Int = 0)

    private val _status = MutableStateFlow(Status())
    val status: StateFlow<Status> = _status.asStateFlow()

    private val assembler = ScreenshotAssembler()
    private val on get() = settings.value.bandScreenshots && !support.never(BandSupport.SCREENSHOTS)

    fun start() {
        scope.launch {
            combine(settings, support.known) { _, _ -> on }.distinctUntilChanged().collect { on ->
                // Used by the next login; a band that is already connected, and that has pictures to give, is told now.
                val changed = connection.takesScreenshots != on
                connection.takesScreenshots = on
                if (changed && connection.isReady && !support.never(BandSupport.SCREENSHOTS)) {
                    connection.sendCapabilities()
                    if (on) request()
                }
            }
        }
        scope.launch {
            connection.bulk.collect { segment -> if (on) onSegment(segment) else assembler.reset() }
        }
    }

    /** After the login reads, well apart from them: the band drops System requests that arrive together. */
    suspend fun onReady() {
        if (!on) return
        delay(READY_DELAY_MS)
        request()
    }

    suspend fun request() {
        delay(SPACING_MS)
        if (on && connection.isReady && connection.send(Screenshots.request(), "screenshot request")) _status.update { it.copy(asked = true) }
    }

    /** Saving through MediaStore needs no permission on Android 10 and later, so the answer is always yes. */
    fun onPermissionQuery() {
        if (on) connection.send(Screenshots.permissionGranted(), "screenshot permission")
    }

    private suspend fun onSegment(segment: ByteArray) {
        when (val r = assembler.feed(segment)) {
            is ScreenshotAssembler.Result.Complete -> runCatching { withContext(Dispatchers.IO) { save(r.screenshot) } }
                .onSuccess { new -> if (new) _status.update { it.copy(saved = it.saved + 1) } }
                .onFailure { fail("not saved: ${it.message}") }
            is ScreenshotAssembler.Result.Error -> fail(r.reason)
            is ScreenshotAssembler.Result.Progress, ScreenshotAssembler.Result.NotScreenshot -> Unit
        }
    }

    private fun fail(reason: String) {
        LogBook.w("Band screenshot dropped: $reason")
        _status.update { it.copy(failed = it.failed + 1) }
    }

    /** False when this picture is already in the gallery: the band may send the same one again. */
    private fun save(shot: BandScreenshot): Boolean {
        val resolver = context.contentResolver
        val images = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // Named after its contents, never after the text the band sent.
        val name = "band-%08x.png".format(CRC32().apply { update(shot.png) }.value)
        val known = resolver.query(images, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.DISPLAY_NAME} = ?", arrayOf(name), null)
            ?.use { it.count > 0 } ?: false
        if (known) return false
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
            // Hidden from other apps until the file is whole.
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(images, values) ?: throw IOException("no gallery entry")
        try {
            resolver.openOutputStream(uri)?.use { it.write(shot.png) } ?: throw IOException("no file")
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null) // only the unfinished entry created above
            throw e
        }
        return true
    }

    fun onDisconnected() {
        _status.value = Status()
    }

    fun report(): List<String> = listOf("Band screenshots on: $on; ${_status.value}")

    private companion object {
        const val FOLDER = "Health-Traxk"
        const val READY_DELAY_MS = 20_000L
        const val SPACING_MS = 600L
    }
}
