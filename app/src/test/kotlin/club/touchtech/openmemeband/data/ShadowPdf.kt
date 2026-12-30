package club.touchtech.openmemeband.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfDocument
import java.io.IOException
import java.io.OutputStream
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.util.ReflectionHelpers.ClassParameter.from
import org.robolectric.util.ReflectionHelpers.callConstructor

/** Robolectric can't write a PDF. Here a page is drawn on a picture, and what is written is one picture with all of them, each under the one before. */
@Implements(PdfDocument::class)
class ShadowPdf {
    private val pages = mutableListOf<Bitmap>()

    @Implementation
    fun startPage(info: PdfDocument.PageInfo): PdfDocument.Page {
        val picture = Bitmap.createBitmap(info.pageWidth, info.pageHeight, Bitmap.Config.ARGB_8888).also(pages::add)
        val canvas = Canvas(picture).apply { drawColor(Color.WHITE) }
        return callConstructor(PdfDocument.Page::class.java, from(Canvas::class.java, canvas), from(PdfDocument.PageInfo::class.java, info))
    }

    @Implementation
    fun finishPage(page: PdfDocument.Page) = Unit

    @Implementation
    fun writeTo(out: OutputStream) {
        refusal?.let { throw it }
        val all = Bitmap.createBitmap(pages.maxOf { it.width }, pages.sumOf { it.height }, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(all)
        var top = 0
        pages.forEach { page ->
            canvas.drawBitmap(page, 0f, top.toFloat(), null)
            top += page.height
        }
        all.compress(Bitmap.CompressFormat.PNG, 100, out)
    }

    @Implementation
    fun close() = Unit

    companion object {
        /** Thrown as the PDF is written. Whoever sets it sets it back. */
        var refusal: IOException? = null
    }
}
