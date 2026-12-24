package club.touchtech.openmemeband.backup

import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

/** Only accesses this OAuth client's private appDataFolder. */
internal object DriveBackupApi {
    private const val FILE_NAME = "Health-Traxk-backup.zip"
    private val api = "https://www.googleapis.com/drive/v3/".toHttpUrl()
    private val upload = "https://www.googleapis.com/upload/drive/v3/".toHttpUrl()
    private val json = "application/json; charset=utf-8".toMediaType()
    private val zip = "application/zip".toMediaType()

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

    fun account(token: String): String {
        val url = api.newBuilder().addPathSegment("about").addQueryParameter("fields", "user(emailAddress)").build()
        return response(request(token).url(url).build()) {
            bodyJson(it).getJSONObject("user").getString("emailAddress")
        }
    }

    /** One saved copy. [size] is in bytes. */
    data class Copy(val id: String, val modifiedAt: Long, val size: Long)

    /** Every copy in the account, newest first. */
    fun copies(token: String): List<Copy> {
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
            val result = response(request(token).url(url).build()) { bodyJson(it) }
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
     * Sends [archive] and returns the id of the copy that now holds it. It only ever writes over [own], the copy
     * this installation made, and not even that when the new one is much smaller: a fresh or emptied app must not
     * replace the history saved before it. Every other copy stays as it is.
     */
    fun upload(token: String, archive: File, own: String?): String {
        val replaced = own?.let { id -> copies(token).firstOrNull { it.id == id } }?.takeIf { replaces(archive.length(), it.size) }?.id
        val url = upload.newBuilder().addPathSegment("files").apply { replaced?.let { addPathSegment(it) } }
            .addQueryParameter("uploadType", "resumable").addQueryParameter("fields", "id").build()
        val metadata = JSONObject().put("name", FILE_NAME)
        if (replaced == null) metadata.put("parents", JSONArray().put("appDataFolder"))
        val initialize = request(token).url(url)
            .header("X-Upload-Content-Type", "application/zip")
            .header("X-Upload-Content-Length", archive.length().toString())
            .method(if (replaced == null) "POST" else "PATCH", metadata.toString().toRequestBody(json))
            .build()
        val session = response(initialize) { result ->
            result.header("Location")?.toHttpUrl()?.takeIf {
                it.isHttps && it.host == upload.host && it.encodedPath.startsWith("/upload/drive/v3/")
            } ?: throw IOException("Invalid Drive upload session")
        }
        return response(request(token).url(session).put(archive.asRequestBody(zip)).build()) { bodyJson(it).getString("id") }
    }

    /** Whether an archive of [size] bytes may take the place of one of [old] bytes. */
    private fun replaces(size: Long, old: Long) = size * 2 >= old

    fun download(token: String, id: String, target: File) {
        val url = api.newBuilder().addPathSegment("files").addPathSegment(id).addQueryParameter("alt", "media").build()
        response(request(token).url(url).build()) { result ->
            val body = result.body ?: throw IOException("Missing Drive backup")
            body.byteStream().use { input ->
                target.outputStream().buffered().use { output -> AppBackup.copyRestoreArchive(input, output) }
            }
        }
    }

    private fun request(token: String) = Request.Builder().header("Authorization", "Bearer $token")

    private fun <T> response(request: Request, action: (Response) -> T): T = http.newCall(request).execute().use {
        if (!it.isSuccessful) throw HttpFailure(it.code, reason(it))
        action(it)
    }

    private fun reason(response: Response): String? = runCatching {
        bodyJson(response).getJSONObject("error").getJSONArray("errors").getJSONObject(0).getString("reason")
    }.getOrNull()

    private fun bodyJson(response: Response) = JSONObject(response.body?.string() ?: throw IOException("Missing Drive response"))
}
