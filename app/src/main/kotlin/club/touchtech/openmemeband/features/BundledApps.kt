package club.touchtech.openmemeband.features

import android.content.Context
import club.touchtech.openmemeband.data.orNothing
import club.touchtech.openmemeband.data.withFolder
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.AppFile
import club.touchtech.openmemeband.protocol.features.BandFilesFormat
import java.io.File
import java.io.FileNotFoundException

/** A band app shipped inside the APK, ready to install. */
class BundledApp(val asset: String, val manifest: AppFile)

/**
 * Band apps that come inside the APK. The build-band-apps script copies the signed .rpk files
 * into the app's generated assets. A local build without that step has none.
 */
object BundledApps {
    /** Navigate (bandapp/nav). */
    const val NAV_ASSET = "bandapps/omb-nav.rpk"

    /** QR codes (bandapp/qr). */
    const val QR_ASSET = "bandapps/omb-qr.rpk"

    /** Traxk (bandapp/traxk). */
    const val TRAXK_ASSET = "bandapps/omb-traxk.rpk"

    /** TV (bandapp/tv). */
    const val TV_ASSET = "bandapps/omb-tv.rpk"

    private val loaded = java.util.concurrent.ConcurrentHashMap<String, Result<BundledApp?>>()

    /** The bundled Navigate, or null when this build has none. Reads the asset once; call off the main thread. */
    fun nav(context: Context): BundledApp? = get(context, NAV_ASSET)

    /** The bundled QR codes app, or null when this build has none. Call off the main thread. */
    fun qr(context: Context): BundledApp? = get(context, QR_ASSET)

    /** The bundled Traxk app, or null when this build has none. Call off the main thread. */
    fun traxk(context: Context): BundledApp? = get(context, TRAXK_ASSET)

    /** The bundled TV remote, or null when this build has none. Call off the main thread. */
    fun tv(context: Context): BundledApp? = get(context, TV_ASSET)

    private fun get(context: Context, asset: String): BundledApp? =
        loaded.getOrPut(asset) { runCatching { load(context, asset) } }.getOrNull()

    private fun load(context: Context, asset: String): BundledApp? {
        val data = try {
            context.assets.open(asset).use { it.readBytes() }
        } catch (_: FileNotFoundException) {
            return null
        }
        val manifest = BandFilesFormat.app(data)
        if (manifest == null) {
            LogBook.w("Bundled band app $asset isn't a readable .rpk")
            return null
        }
        LogBook.i("Bundled band app: ${manifest.packageName} version code ${manifest.versionCode}")
        return BundledApp(asset, manifest)
    }

    /** Copies [app] to the cache, for the install path that reads from a file. */
    fun toCacheFile(context: Context, app: BundledApp): File {
        val file = File(context.cacheDir, "bandapps/${app.asset.substringAfterLast('/')}").withFolder()
        return file.orNothing { out -> context.assets.open(app.asset).use { input -> out.outputStream().use { input.copyTo(it) } } }
    }
}
