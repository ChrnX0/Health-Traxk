package club.touchtech.openmemeband.update

import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.os.Looper
import club.touchtech.openmemeband.OpenMemeBandApp
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.flow.MutableStateFlow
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
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.rules.ExternalResource
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSigningInfo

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

    private var installed = 0L
    private lateinit var real: OkHttpClient

    /** The phone has version [code] of the app, published and signed by us. */
    fun install(code: Long) {
        installed = code
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).apply {
            longVersionCode = code
            versionName = "build.$code+${commit(code)}-debug"
            signingInfo = signedBy("us")
        }
        // The app of a test begins before the test does, as a version that was never published.
        if (app is OpenMemeBandApp) OpenMemeBandApp::class.java.getDeclaredField("updater\$delegate").apply { isAccessible = true }.set(app, lazy { AppUpdater(app) })
    }

    /** Version [code] comes out, with [changes] that the one installed lacks. Its file holds [bytes], and [within] is what Android finds in it. */
    fun publish(code: Long, vararg changes: String, bytes: ByteArray = Random(code).nextBytes(100_000), sum: String = bytes.sum(), within: PackageInfo.() -> Unit = {}) {
        val app = RuntimeEnvironment.getApplication()
        val url = "${AT}debug-${commit(code)}/Health-Traxk-debug.apk"
        files[url] = bytes
        val since = changes.mapIndexed { i, text -> commit(code + i * 1_000_000) to text }
        val commits = JSONArray((since + (commit(installed) to "O que já está instalado")).map { (id, text) -> JSONObject().put("id", id).put("text", text) })
        newest = JSONObject().put("versionCode", code).put("versionName", "build.$code+${commit(code)}").put("url", url).put("sha256", sum).put("size", bytes.size)
            .put("commits", commits).toString()
        val inside = PackageInfo().apply { packageName = app.packageName; longVersionCode = code; signingInfo = signedBy("us") }
        shadowOf(app.packageManager).setPackageArchiveInfo(File(app.cacheDir, "updates/$code.apk").path, inside.apply(within))
    }

    fun signedBy(who: String) = SigningInfo().also { Shadow.extract<ShadowSigningInfo>(it).setSignatures(arrayOf(Signature(who.toByteArray()))) }

    private fun commit(code: Long) = "%07x".format(code)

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
        const val AT = Releases.AT
        const val NEWEST = "${AT}latest-debug/update.json"

        fun ByteArray.sum() = MessageDigest.getInstance("SHA-256").digest(this).toHexString()
    }
}

/** Asks which version is the newest and hears the answer, whether the app is open or not. */
internal fun AppUpdater.looksNow() {
    val answer = look()
    val limit = System.nanoTime() + 20_000_000_000
    while (!answer.isCompleted && System.nanoTime() < limit) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(2)
    }
    assertTrue("no answer: ${look.value}", answer.isCompleted)
}

/** Puts the update that is offered at [step], without what it takes to get there. */
internal fun AppUpdater.putAt(step: UpdateStep) {
    @Suppress("UNCHECKED_CAST")
    val offer = AppUpdater::class.java.getDeclaredField("_offer").apply { isAccessible = true }.get(this) as MutableStateFlow<UpdateOffer?>
    offer.value = offer.value!!.copy(step = step)
}
