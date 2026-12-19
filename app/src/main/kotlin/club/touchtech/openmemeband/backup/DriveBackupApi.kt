package club.touchtech.openmemeband.backup

import java.io.File
import java.io.IOException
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
    private val http = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(3, TimeUnit.MINUTES)
        .build()

    class HttpFailure(val status: Int) : IOException("Drive HTTP $status")

    fun account(token: String): String {
        val url = api.newBuilder().addPathSegment("about").addQueryParameter("fields", "user(emailAddress)").build()
        return response(request(token).url(url).build()) {
            bodyJson(it).getJSONObject("user").getString("emailAddress")
        }
    }

    private fun latest(token: String): String? {
        val url = api.newBuilder().addPathSegment("files")
            .addQueryParameter("spaces", "appDataFolder")
            .addQueryParameter("q", "name = '$FILE_NAME' and trashed = false")
            .addQueryParameter("fields", "files(id)")
            .addQueryParameter("orderBy", "modifiedTime desc")
            .addQueryParameter("pageSize", "1")
            .build()
        return response(request(token).url(url).build()) {
            bodyJson(it).getJSONArray("files").optJSONObject(0)?.getString("id")
        }
    }

    fun upload(token: String, archive: File) {
        val id = latest(token)
        val url = upload.newBuilder().addPathSegment("files").apply { id?.let { addPathSegment(it) } }
            .addQueryParameter("uploadType", "resumable").build()
        val metadata = JSONObject().put("name", FILE_NAME)
        if (id == null) metadata.put("parents", JSONArray().put("appDataFolder"))
        val initialize = request(token).url(url)
            .header("X-Upload-Content-Type", "application/zip")
            .header("X-Upload-Content-Length", archive.length().toString())
            .method(if (id == null) "POST" else "PATCH", metadata.toString().toRequestBody(json))
            .build()
        val session = response(initialize) { result ->
            result.header("Location")?.toHttpUrl()?.takeIf {
                it.isHttps && it.host == upload.host && it.encodedPath.startsWith("/upload/drive/v3/")
            } ?: throw IOException("Invalid Drive upload session")
        }
        response(request(token).url(session).put(archive.asRequestBody(zip)).build()) {}
    }

    fun download(token: String, target: File): Boolean {
        val id = latest(token) ?: return false
        val url = api.newBuilder().addPathSegment("files").addPathSegment(id).addQueryParameter("alt", "media").build()
        return response(request(token).url(url).build()) { result ->
            val body = result.body ?: throw IOException("Missing Drive backup")
            body.byteStream().use { input ->
                target.outputStream().buffered().use { output -> AppBackup.copyRestoreArchive(input, output) }
            }
            true
        }
    }

    private fun request(token: String) = Request.Builder().header("Authorization", "Bearer $token")

    private fun <T> response(request: Request, action: (Response) -> T): T = http.newCall(request).execute().use {
        if (!it.isSuccessful) throw HttpFailure(it.code)
        action(it)
    }

    private fun bodyJson(response: Response) = JSONObject(response.body?.string() ?: throw IOException("Missing Drive response"))
}
