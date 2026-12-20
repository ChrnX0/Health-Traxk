package club.touchtech.openmemeband.health

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Renders the exact text reviewed in the app; sharing always requires the Android chooser. */
internal object HealthReportPdf {
    suspend fun share(context: Context, text: String) {
        val file = withContext(Dispatchers.IO) {
            // Other exports clear files directly under shared; keep reports available to the
            // chosen recipient in their own cache subdirectory while Android grants URI access.
            val dir = File(context.cacheDir, "shared/health-reports").apply {
                check(isDirectory || mkdirs()) { "Unable to create report cache directory" }
            }
            val output = File.createTempFile("health-traxk-report-", ".pdf", dir)
            try {
                val document = PdfDocument()
                try {
                    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; textSize = 11f }
                    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, 507)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).build()
                    var firstLine = 0
                    var pageNumber = 0
                    while (firstLine < layout.lineCount) {
                        val page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, ++pageNumber).create())
                        val top = layout.getLineTop(firstLine)
                        var next = firstLine + 1
                        while (next < layout.lineCount && layout.getLineBottom(next) - top <= 754) next++
                        val bottom = layout.getLineBottom(next - 1)
                        page.canvas.save()
                        page.canvas.clipRect(44, 44, 551, 44 + bottom - top)
                        page.canvas.translate(44f, (44 - top).toFloat())
                        layout.draw(page.canvas)
                        page.canvas.restore()
                        document.finishPage(page)
                        firstLine = next
                    }
                    output.outputStream().buffered().use(document::writeTo)
                } finally { document.close() }
                output
            } catch (failure: Exception) { output.delete(); throw failure }
        }
        RouteExport.shareFile(context, file, "application/pdf")
    }
}
