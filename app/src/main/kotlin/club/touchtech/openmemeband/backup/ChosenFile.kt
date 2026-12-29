package club.touchtech.openmemeband.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.OutputStream

/**
 * Runs [write], which opens the file that was chosen in Android's own window once it has something to put there. If it fails, the file goes: cut
 * short it can't be restored, and it would lie there with the name and the day of a good backup. One that was there before and wasn't opened yet
 * stays, because it is still whole.
 */
internal inline fun <T> Context.writingTo(uri: Uri, write: (open: () -> OutputStream) -> T): T {
    var opened = false
    var done = false
    try {
        return write { (contentResolver.openOutputStream(uri, "wt") ?: throw IOException("can't write")).also { opened = true } }.also { done = true }
    } finally {
        if (!done && (opened || isEmpty(uri))) runCatching { DocumentsContract.deleteDocument(contentResolver, uri) }
    }
}

internal fun Context.isEmpty(uri: Uri): Boolean = runCatching { contentResolver.openInputStream(uri)?.use { it.read() < 0 } }.getOrNull() == true
