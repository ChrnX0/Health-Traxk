package club.touchtech.openmemeband.update

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.rules.ExternalResource

/** GitHub for a test: it holds our releases and gives them away as the real one does. */
class PretendReleases : ExternalResource() {
    /** What each address holds. The rest isn't there. */
    val files = ConcurrentHashMap<String, ByteArray>()

    /** The update.json of the newest version. It isn't there for a moment, while another takes its place. */
    var newest: String?
        get() = files[NEWEST]?.decodeToString()
        set(text) { if (text == null) files.remove(NEWEST) else files[NEWEST] = text.toByteArray() }

    /** Each time that something was asked for: the end of its address, and from which byte on. */
    val asked = CopyOnWriteArrayList<String>()

    /** There is no internet. */
    @Volatile
    var away = false

    /** The network falls after this many bytes, once for each of them. */
    val cuts = CopyOnWriteArrayList<Long>()

    /** No more bytes than this come through, for as long as it is set. */
    @Volatile
    var stuckAt: Long? = null

    /** It begins again each time, whatever byte it was asked for. */
    @Volatile
    var fromTheStart = false

    /** What it answers to everything asked of it, if not what it holds. */
    @Volatile
    var refusal: Int? = null

    private lateinit var real: OkHttpClient

    override fun before() {
        real = Releases.http
        Releases.http = OkHttpClient.Builder().addInterceptor(::answer).build()
    }

    override fun after() {
        Releases.http = real
    }

    private fun answer(chain: Interceptor.Chain): Response {
        val q = chain.request()
        val from = q.header("Range")?.removePrefix("bytes=")?.removeSuffix("-")?.toInt()
        asked += q.url.pathSegments.last() + from?.let { " from $it" }.orEmpty()
        if (away) throw IOException("Unable to resolve host \"github.com\"")
        fun answer(code: Int, body: ByteArray = ByteArray(0), range: String? = null) = Response.Builder().request(q).protocol(Protocol.HTTP_1_1).code(code)
            .message("-").apply { range?.let { header("Content-Range", it) } }.body(Slowly(body, chain)).build()
        refusal?.let { return answer(it) }
        val file = files[q.url.toString()] ?: return answer(404)
        return when {
            from == null || fromTheStart -> answer(200, file)
            from >= file.size -> answer(416, range = "bytes */${file.size}")
            else -> answer(206, file.copyOfRange(from, file.size), "bytes $from-${file.size - 1}/${file.size}")
        }
    }

    /** What comes through the network, as long as there is one. */
    private inner class Slowly(private val bytes: ByteArray, private val chain: Interceptor.Chain) : ResponseBody() {
        private val cut = cuts.firstOrNull()?.also { cuts.removeAt(0) } ?: Long.MAX_VALUE
        private var passed = 0L

        private val source = object : ForwardingSource(Buffer().write(bytes)) {
            override fun read(sink: Buffer, byteCount: Long): Long {
                while (passed >= (stuckAt ?: Long.MAX_VALUE) && !chain.call().isCanceled()) Thread.sleep(2)
                if (chain.call().isCanceled()) throw IOException("Canceled")
                if (passed >= cut) throw IOException("the network fell")
                return super.read(sink, minOf(byteCount, 1_000L, cut - passed, (stuckAt ?: Long.MAX_VALUE) - passed)).also { if (it > 0) passed += it }
            }
        }.buffer()

        override fun contentLength() = bytes.size.toLong()
        override fun contentType(): MediaType? = null
        override fun source(): BufferedSource = source
    }

    private companion object {
        const val NEWEST = "${Releases.AT}latest-debug/update.json"
    }
}
