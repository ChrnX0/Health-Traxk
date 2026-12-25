package club.touchtech.openmemeband.backup

import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject

/** Only accesses this OAuth client's private appDataFolder. */
internal object DriveBackupApi {
    private const val FILE_NAME = "Health-Traxk-backup.zip"
    private val api = "https://www.googleapis.com/drive/v3/".toHttpUrl()
    private val upload = "https://www.googleapis.com/upload/drive/v3/".toHttpUrl()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val zip = "application/zip".toMediaType()

    /** What Drive answers while it lacks a part of a copy. */
    private const val INCOMPLETE = 308

    /**
     * With no limit for a whole call: the copy grows with the years, and on a slow network a large one would be cut off every time. What
     * ends a call is a minute in which nothing gets through. Tests put a pretend Drive here.
     */
    internal var http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(1, TimeUnit.MINUTES)
        .writeTimeout(1, TimeUnit.MINUTES)
        .build()

    /** [reason] is Google's word for what went wrong, such as storageQuotaExceeded. */
    class HttpFailure(val status: Int, val reason: String? = null) : IOException("Drive HTTP $status") {
        /** A 403 also means a full Drive or too many requests, which signing in again doesn't fix. */
        val issue: DriveBackup.Issue
            get() = when {
                status == 403 && reason == "storageQuotaExceeded" -> DriveBackup.Issue.STORAGE_FULL
                status == 403 && reason in TEMPORARY -> DriveBackup.Issue.CONNECTION
                status == 401 || status == 403 -> DriveBackup.Issue.AUTHORIZATION
                else -> DriveBackup.Issue.CONNECTION
            }
    }

    private val TEMPORARY = setOf("userRateLimitExceeded", "rateLimitExceeded", "dailyLimitExceeded", "sharingRateLimitExceeded")

    suspend fun account(token: String): String {
        val url = api.newBuilder().addPathSegment("about").addQueryParameter("fields", "user(emailAddress)").build()
        return answer(request(token).url(url).build()) {
            bodyJson(it).getJSONObject("user").getString("emailAddress")
        }
    }

    /** One saved copy. [size] is in bytes. */
    data class Copy(val id: String, val modifiedAt: Long, val size: Long)

    /** Every copy in the account, newest first. */
    suspend fun copies(token: String): List<Copy> {
        val found = ArrayList<Copy>()
        var page: String? = null
        do {
            val url = api.newBuilder().addPathSegment("files")
                .addQueryParameter("spaces", "appDataFolder")
                .addQueryParameter("q", "name = '$FILE_NAME' and trashed = false")
                .addQueryParameter("fields", "nextPageToken,files(id,modifiedTime,size)")
                .addQueryParameter("orderBy", "modifiedTime desc")
                .addQueryParameter("pageSize", "100")
                .apply { page?.let { addQueryParameter("pageToken", it) } }
                .build()
            val result = answer(request(token).url(url).build()) { bodyJson(it) }
            val files = result.getJSONArray("files")
            for (i in 0 until files.length()) {
                val file = files.getJSONObject(i)
                val modified = runCatching { Instant.parse(file.optString("modifiedTime")).toEpochMilli() }.getOrDefault(0L)
                found += Copy(file.getString("id"), modified, file.optString("size").toLongOrNull() ?: 0L)
            }
            page = result.optString("nextPageToken").takeIf { it.isNotEmpty() }
        } while (page != null)
        return found
    }

    /**
     * Has Drive ready to take a copy of [size] bytes, and returns the address to send it to. The copy only ever goes over [own], the one
     * this installation made, and not even over that when it is much smaller: a fresh or emptied app must not replace the history saved
     * before it. Every other copy stays as it is.
     */
    suspend fun open(token: String, size: Long, own: String?): String {
        val replaced = own?.let { id -> copies(token).firstOrNull { it.id == id } }?.takeIf { replaces(size, it.size) }?.id
        val url = upload.newBuilder().addPathSegment("files").apply { replaced?.let { addPathSegment(it) } }
            .addQueryParameter("uploadType", "resumable").addQueryParameter("fields", "id,md5Checksum").build()
        val metadata = JSONObject().put("name", FILE_NAME)
        if (replaced == null) metadata.put("parents", JSONArray().put("appDataFolder"))
        val initialize = request(token).url(url)
            .header("X-Upload-Content-Type", "application/zip")
            .header("X-Upload-Content-Length", size.toString())
            .method(if (replaced == null) "POST" else "PATCH", metadata.toString().toRequestBody(json))
            .build()
        return answer(initialize) { result ->
            result.header("Location")?.toHttpUrl()?.takeIf {
                it.isHttps && it.host == upload.host && it.encodedPath.startsWith("/upload/drive/v3/")
            }?.toString() ?: throw IOException("Invalid Drive upload session")
        }
    }

    /** A copy that is all there: its [id], and Drive's own [md5] of what it holds. */
    class Saved(val id: String, val md5: String?)

    /** Drive's answer to what was sent: the copy, once all of it is there, or else how many bytes are [there]. */
    private class Reply(val saved: Saved?, val there: Long)

    /**
     * Sends [archive] to its [address], and returns once all of it is there. Drive keeps what it got of a copy that was cut, for a week: one
     * that has [begun] goes on from there. [going] hears how many bytes went, some 16 times for each megabyte.
     */
    suspend fun send(token: String, address: String, archive: File, begun: Boolean, going: (Long) -> Unit): Saved {
        val size = archive.length()
        var from = 0L
        if (begun) {
            val reply = put(token, address, "bytes */$size", ByteArray(0).toRequestBody())
            reply.saved?.let { return it }
            from = reply.there
        }
        while (true) {
            val reply = put(token, address, "bytes $from-${size - 1}/$size".takeIf { from > 0 }, Rest(archive, from, going))
            reply.saved?.let { return it }
            // It may keep less than all in one go, but not nothing.
            if (reply.there <= from) throw IOException("Drive keeps nothing of what is sent")
            from = reply.there
        }
    }

    private suspend fun put(token: String, address: String, range: String?, body: RequestBody): Reply {
        val request = request(token).url(address).put(body).apply { range?.let { header("Content-Range", it) } }.build()
        return answer(request, INCOMPLETE) { result ->
            if (result.code == INCOMPLETE) {
                // "bytes=0-42", or nothing at all while it has nothing.
                Reply(null, result.header("Range")?.substringAfterLast('-')?.toLongOrNull()?.plus(1) ?: 0L)
            } else {
                bodyJson(result).let { Reply(Saved(it.getString("id"), it.optString("md5Checksum").ifEmpty { null }), 0L) }
            }
        }
    }

    /** A file from its byte [from] on. OkHttp may not send it again by itself: how much of it arrived has to be asked first. */
    private class Rest(private val file: File, private val from: Long, private val going: (Long) -> Unit) : RequestBody() {
        override fun contentType() = zip
        override fun contentLength() = file.length() - from
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = file.inputStream().use { input ->
            input.channel.position(from)
            val buffer = ByteArray(64 * 1024)
            var sent = from
            while (true) {
                going(sent)
                val read = input.read(buffer)
                if (read < 0) break
                sink.write(buffer, 0, read)
                sent += read
            }
        }
    }

    /** Whether an archive of [size] bytes may take the place of one of [old] bytes. */
    private fun replaces(size: Long, old: Long) = size * 2 >= old

    suspend fun download(token: String, id: String, target: File) {
        val url = api.newBuilder().addPathSegment("files").addPathSegment(id).addQueryParameter("alt", "media").build()
        answer(request(token).url(url).build()) { result ->
            val body = result.body ?: throw IOException("Missing Drive backup")
            body.byteStream().use { input ->
                target.outputStream().buffered().use { output -> AppBackup.copyRestoreArchive(input, output) }
            }
        }
    }

    private fun request(token: String) = Request.Builder().header("Authorization", "Bearer $token")

    /** What [read] makes of Drive's answer. Once nobody waits for it any more, nothing more goes or comes. */
    private suspend fun <T> answer(request: Request, alsoGood: Int? = null, read: (Response) -> T): T = suspendCancellableCoroutine { waiting ->
        val call = http.newCall(request)
        waiting.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) = waiting.resumeWith(
                runCatching {
                    response.use {
                        if (!it.isSuccessful && it.code != alsoGood) throw HttpFailure(it.code, reason(it))
                        read(it)
                    }
                },
            )
        })
    }

    private fun reason(response: Response): String? = runCatching {
        bodyJson(response).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason")
    }.getOrNull()

    private fun bodyJson(response: Response) = JSONObject(response.body?.string() ?: throw IOException("Missing Drive response"))
}
