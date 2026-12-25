package club.touchtech.openmemeband.backup

import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.ForwardingSink
import okio.buffer
import org.junit.rules.ExternalResource

/** Google Drive for a test: it answers as the real one and keeps its files in memory. */
class PretendDrive : ExternalResource() {
    /** What it holds, by id, oldest first. */
    val files = linkedMapOf<String, ByteArray>()

    /** The Google account that lets the app in. */
    var email = EMAIL

    /** Status and reason it gives to everything asked of it, if any. */
    var refusal: Pair<Int, String>? = null

    /** No room for another copy. All the rest works. */
    var full = false

    /** Comes before it hands out a copy: a network that takes its time. */
    var beforeDownload = {}

    /** Comes before it gets ready for another copy. */
    var beforeOffer = {}

    /** How many copies were sent to it, those it had no room for as well. */
    var offered = 0
        private set

    /** How many bytes of copies came over the network. */
    @Volatile
    var received = 0L
        private set

    private val coming = AtomicInteger()

    /** Whether a copy is coming in right now. */
    val busy get() = coming.get() > 0

    /** It has no time for what is sent to it. All the rest works. */
    var overloaded = false

    /** The network falls once this many bytes of the next sending came in. */
    var cutAfter: Long? = null

    /** How many bytes it keeps of each sending, however many come. */
    var keepsAtOnce: Int? = null

    /** The network falls once all of the next sending is there, before Drive gets to say so. */
    var answerLost = false

    /** The network lets no more bytes of a sending through than this, for as long as it is set. */
    @Volatile
    var stuckAt: Long? = null

    /** Drive puts something else together than what was sent to it. */
    var garbled = false

    /** It doesn't say what the copy that it holds adds up to. */
    var withoutSum = false
    private var next = 0

    /** A copy on its way: what is there of it, and how much there will be. */
    private class Sending(val id: String, val size: Long) {
        var there = ByteArray(0)
    }

    private val sendings = linkedMapOf<String, Sending>()

    /** Drive knows nothing any more of the copies on their way, as after a week. */
    fun forgetSendings() = sendings.clear()

    override fun before() {
        real = DriveBackupApi.http
        DriveBackupApi.http = OkHttpClient.Builder().addInterceptor(::answer).build()
    }

    override fun after() {
        DriveBackupApi.http = real
    }

    private fun answer(chain: Interceptor.Chain): Response {
        val q = chain.request()
        fun answer(body: ByteArray, code: Int = 200, header: Pair<String, String>? = null) = Response.Builder().request(q)
            .protocol(Protocol.HTTP_1_1).code(code).message("-").apply { header?.let { (name, value) -> header(name, value) } }
            .body(body.toResponseBody("application/json".toMediaType())).build()
        fun answer(body: String, code: Int = 200, header: Pair<String, String>? = null) = answer(body.toByteArray(), code, header)
        fun refuse(code: Int, reason: String) = answer("""{"error":{"errors":[{"reason":"$reason"}]}}""", code)
        refusal?.let { (code, reason) -> return refuse(code, reason) }
        return when (q.method) {
            "GET" -> when {
                q.url.pathSegments.last() == "about" -> answer("""{"user":{"emailAddress":"$email"}}""")
                q.url.queryParameter("alt") == "media" -> {
                    beforeDownload()
                    answer(files.getValue(q.url.pathSegments.last()))
                }
                else -> answer(files.entries.reversed().joinToString(",", """{"files":[""", "]}") { (id, bytes) ->
                    """{"id":"$id","modifiedTime":"2026-12-20T10:00:00.000Z","size":"${bytes.size}"}"""
                })
            }
            "PUT" -> {
                if (overloaded) return refuse(503, "backendError")
                val sending = sendings[q.url.queryParameter("upload_id")] ?: return refuse(404, "notFound")
                coming.incrementAndGet()
                try { take(chain, sending) } finally { coming.decrementAndGet() }
                if (sending.there.size < sending.size) {
                    val last = sending.there.size - 1
                    return answer("", 308, ("Range" to "bytes=0-$last").takeIf { last >= 0 })
                }
                files[sending.id] = if (garbled) sending.there.reversedArray() else sending.there
                if (answerLost) {
                    answerLost = false
                    throw IOException("the network fell")
                }
                val sum = files.getValue(sending.id).toByteString().md5().hex()
                answer(if (withoutSum) """{"id":"${sending.id}"}""" else """{"id":"${sending.id}","md5Checksum":"$sum"}""")
            }
            else -> {
                beforeOffer()
                offered++
                if (full) return refuse(403, "storageQuotaExceeded")
                val id = if (q.method == "PATCH") q.url.pathSegments.last() else "new${next++}"
                val address = "sending${sendings.size}"
                sendings[address] = Sending(id, q.header("X-Upload-Content-Length")!!.toLong())
                answer("", header = "Location" to "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=$address")
            }
        }
    }

    /** What comes in for [sending]. Of what was on its way when the network fell, it keeps only whole pieces. */
    private fun take(chain: Interceptor.Chain, sending: Sending) {
        val q = chain.request()
        val range = q.header("Content-Range")?.removePrefix("bytes ")
        if (range != null) require(range.substringAfter('/').toLong() == sending.size) { "$range of ${sending.size}" }
        // Nothing comes: it only asks how much is there.
        if (range?.startsWith("*/") == true) return
        val from = range?.substringBefore('-')?.toInt() ?: 0
        require(from == sending.there.size) { "from $from, with ${sending.there.size} there" }
        val came = Buffer()
        val cut = cutAfter
        cutAfter = null
        val network = object : ForwardingSink(came) {
            override fun write(source: Buffer, byteCount: Long) {
                while (came.size + byteCount > (stuckAt ?: Long.MAX_VALUE)) {
                    if (chain.call().isCanceled()) throw IOException("Canceled")
                    Thread.sleep(5)
                }
                val room = cut?.let { it - came.size } ?: byteCount
                val passes = minOf(byteCount, room)
                super.write(source, passes)
                received += passes
                if (passes < byteCount) throw IOException("the network fell")
            }
        }
        try {
            network.buffer().also { q.body!!.writeTo(it) }.flush()
            val kept = minOf(came.size, keepsAtOnce?.toLong() ?: came.size)
            sending.there = sending.there.copyOf(from) + came.readByteArray(kept)
        } catch (cut: IOException) {
            sending.there = sending.there.copyOf(from) + came.readByteArray(came.size - came.size % PIECE)
            throw cut
        }
    }

    companion object {
        const val EMAIL = "someone@example.com"

        /** The real one keeps pieces of 256 KB, more than a copy of these tests weighs. */
        const val PIECE = 1024L

        /** What the app itself would call Drive with. */
        internal lateinit var real: OkHttpClient
            private set
    }
}
