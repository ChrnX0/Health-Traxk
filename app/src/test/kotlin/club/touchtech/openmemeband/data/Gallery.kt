package club.touchtech.openmemeband.data

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.net.Uri
import java.io.ByteArrayOutputStream
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private var pictures = 0

/** A file that the person can choose on the phone, with [bytes] in it. */
internal fun inGallery(bytes: ByteArray): Uri = Uri.parse("content://pictures/${pictures++}").also {
    shadowOf(RuntimeEnvironment.getApplication().contentResolver).registerInputStreamSupplier(it) { bytes.inputStream() }
}

/** A photo with its left half in one colour and the right half in another, which can both be seen through. */
internal fun halves(left: Int, right: Int = left, width: Int = 1200, height: Int = 900, kind: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): ByteArray {
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    Canvas(bitmap).apply {
        drawColor(left, PorterDuff.Mode.SRC)
        drawRect(width / 2f, 0f, width.toFloat(), height.toFloat(), Paint().apply { color = right; xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) })
    }
    return ByteArrayOutputStream().also { bitmap.compress(kind, 95, it) }.toByteArray()
}
