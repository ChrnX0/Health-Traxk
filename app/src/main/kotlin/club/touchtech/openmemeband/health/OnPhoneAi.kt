package club.touchtech.openmemeband.health

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel

/** What the phone's own model can do right now. */
internal enum class OnPhone { NONE, TO_DOWNLOAD, DOWNLOADING, READY }

/** A model that runs on the phone: what is given to it doesn't leave. */
internal interface OnPhoneModel {
    suspend fun status(): OnPhone

    /** Returns when the model is on the phone, and throws where it couldn't come. */
    suspend fun download()

    suspend fun write(prompt: String): String
}

/**
 * Gemini Nano, through ML Kit, which Android keeps and shares between apps. It only answers while the app is on screen, and a phone that doesn't have it says
 * [OnPhone.NONE]. Google gets measures of how the library ran, never what was asked or answered (developers.google.com/ml-kit/terms).
 */
private object Nano : OnPhoneModel {
    private val client: GenerativeModel by lazy { Generation.getClient() }

    override suspend fun status(): OnPhone = when (client.checkStatus()) {
        FeatureStatus.AVAILABLE -> OnPhone.READY
        FeatureStatus.DOWNLOADABLE -> OnPhone.TO_DOWNLOAD
        FeatureStatus.DOWNLOADING -> OnPhone.DOWNLOADING
        else -> OnPhone.NONE
    }

    override suspend fun download() {
        client.download().collect { if (it is DownloadStatus.DownloadFailed) throw it.e }
    }

    override suspend fun write(prompt: String): String =
        client.generateContent(prompt).candidates.firstOrNull()?.text?.trim()?.takeIf { it.isNotEmpty() } ?: error("no text")
}

internal object OnPhoneAi {
    /** Both are replaced by the tests, which have no model and no network. */
    var model: OnPhoneModel = Nano
    var online: (Context) -> Boolean = { context ->
        val networks = context.getSystemService(ConnectivityManager::class.java)
        networks.getNetworkCapabilities(networks.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }
}
