package club.touchtech.openmemeband.update

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Our releases on GitHub. It is asked for their files, and hears nothing about the person, the phone or the band. */
internal object Releases {
    /** Every version stays there, in a release of its own. */
    val AT get() = told.getOrNull(0) ?: "https://github.com/ChrnX0/Health-Traxk/releases/download/"

    /** Each publication puts a new one there (publish-apk.yml). */
    private val NEWEST get() = told.getOrNull(1) ?: "${AT}latest-debug/update.json"

    /** Only in this trial, which never goes to main: where the releases are stands in a file that it writes. */
    private val told by lazy { File("/data/data/com.healthtraxk.app.debug/files/releases.txt").takeIf { it.exists() }?.readLines().orEmpty() }
    private const val TOO_LONG = 1_000_000L

    /** So many tries in a row that bring nothing end a download. */
    private const val TRIES = 3
    private const val PAUSE_MS = 1_500L

    /** A whole download has no limit: what ends it is half a minute in which nothing comes. Tests put a pretend GitHub here. */
    internal var http = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    class Refused(val status: Int) : IOException("GitHub HTTP $status")

    /** What came isn't what was promised. */
    class AnotherFile(what: String) : IOException(what)

    /** The update.json of the newest version. There is none for a second or two while another takes its place. */
    suspend fun newest(): String = answer(NEWEST) { response ->
        val source = response.body!!.source()
        if (source.request(TOO_LONG)) throw AnotherFile("over $TOO_LONG bytes")
        source.buffer.readUtf8()
    }

    /**
     * Brings the [size] bytes at [url] to [file], and goes on from what is there of them already. [told] hears, in the background, how many are there.
     */
    suspend fun bring(url: String, file: File, size: Long, told: (Long) -> Unit) {
        var inVain = 0
        while (file.length() != size) {
            val before = file.length()
            try {
                take(url, file, size, told)
                if (file.length() != size) throw AnotherFile("${file.length()} of $size bytes")
            } catch (e: AnotherFile) {
                file.delete()
                throw e
            } catch (e: IOException) {
                if (e is Refused && e.status < 500) throw e
                inVain = if (file.length() > before) 0 else inVain + 1
                if (inVain == TRIES) throw e
                delay(PAUSE_MS)
            }
        }
    }

    private suspend fun take(url: String, file: File, size: Long, told: (Long) -> Unit) = answer(url, from = file.length()) { response ->
        // It may send the whole file again, although only the rest of it was asked for.
        var there = if (response.code == PARTIAL) file.length() else 0L
        FileOutputStream(file, there > 0).use { out ->
            val input = response.body!!.byteStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                told(there)
                val read = input.read(buffer)
                if (read < 0) break
                there += read
                if (there > size) throw AnotherFile("over $size bytes")
                out.write(buffer, 0, read)
            }
        }
    }

    private const val PARTIAL = 206
    private const val BEYOND_THE_END = 416

    /**
     * What [read] makes in the background of what is at [url], from its byte [from] on. When nobody waits for it any more, the connection is closed
     * and [read] ends before the caller goes on.
     */
    private suspend fun <T> answer(url: String, from: Long = 0L, read: (Response) -> T): T = coroutineScope {
        val call = http.newCall(Request.Builder().url(url).apply { if (from > 0) header("Range", "bytes=$from-") }.build())
        val waiting = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { response ->
                    when {
                        response.code == BEYOND_THE_END -> throw AnotherFile("no more than $from bytes")
                        !response.isSuccessful -> throw Refused(response.code)
                        else -> read(response)
                    }
                }
            }
        } finally {
            waiting.cancel()
        }
    }
}
