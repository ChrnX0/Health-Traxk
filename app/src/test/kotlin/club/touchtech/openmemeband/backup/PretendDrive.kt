package club.touchtech.openmemeband.backup

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.rules.ExternalResource

/** Google Drive for a test: it answers as the real one and keeps its files in memory. */
class PretendDrive : ExternalResource() {
    /** What it holds, by id, oldest first. */
    val files = linkedMapOf<String, ByteArray>()

    /** Status and reason it gives to everything asked of it, if any. */
    var refusal: Pair<Int, String>? = null

    /** No room for another copy. All the rest works. */
    var full = false

    /** Comes before it hands out a copy: a network that takes its time. */
    var beforeDownload = {}

    /** How many copies were sent to it, those it had no room for as well. */
    var offered = 0
        private set
    private var next = 0

    override fun before() {
        real = DriveBackupApi.http
        DriveBackupApi.http = OkHttpClient.Builder().addInterceptor(::answer).build()
    }

    override fun after() {
        DriveBackupApi.http = real
    }

    private fun answer(chain: Interceptor.Chain): Response {
        val q = chain.request()
        fun answer(body: ByteArray, code: Int = 200, location: String? = null) = Response.Builder().request(q)
            .protocol(Protocol.HTTP_1_1).code(code).message("-").apply { location?.let { header("Location", it) } }
            .body(body.toResponseBody("application/json".toMediaType())).build()
        fun answer(body: String, code: Int = 200, location: String? = null) = answer(body.toByteArray(), code, location)
        fun refuse(code: Int, reason: String) = answer("""{"error":{"errors":[{"reason":"$reason"}]}}""", code)
        refusal?.let { (code, reason) -> return refuse(code, reason) }
        return when (q.method) {
            "GET" -> when {
                q.url.pathSegments.last() == "about" -> answer("""{"user":{"emailAddress":"$EMAIL"}}""")
                q.url.queryParameter("alt") == "media" -> {
                    beforeDownload()
                    answer(files.getValue(q.url.pathSegments.last()))
                }
                else -> answer(files.entries.reversed().joinToString(",", """{"files":[""", "]}") { (id, bytes) ->
                    """{"id":"$id","modifiedTime":"2026-12-20T10:00:00.000Z","size":"${bytes.size}"}"""
                })
            }
            "PUT" -> {
                val id = q.url.queryParameter("id")!!
                files[id] = okio.Buffer().also { q.body!!.writeTo(it) }.readByteArray()
                answer("""{"id":"$id"}""")
            }
            else -> {
                offered++
                if (full) return refuse(403, "storageQuotaExceeded")
                val id = if (q.method == "PATCH") q.url.pathSegments.last() else "new${next++}"
                answer("", location = "https://www.googleapis.com/upload/drive/v3/files?id=$id")
            }
        }
    }

    companion object {
        const val EMAIL = "someone@example.com"

        /** What the app itself would call Drive with. */
        internal lateinit var real: OkHttpClient
            private set
    }
}
