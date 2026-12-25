package club.touchtech.openmemeband.health

import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Renders what was reviewed in the app, word for word; sharing always requires the Android chooser. */
internal object HealthReportPdf {
    suspend fun share(context: Context, report: Report) {
        // Other exports clear files directly under shared; keep reports available to the
        // chosen recipient in their own cache subdirectory while Android grants URI access.
        val file = withContext(Dispatchers.IO) { report.pdf(context, File(context.cacheDir, "shared/health-reports"), "health-traxk-report-") }
        RouteExport.shareFile(context, file, "application/pdf")
    }
}
