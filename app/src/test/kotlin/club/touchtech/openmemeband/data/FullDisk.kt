package club.touchtech.openmemeband.data

import android.util.AtomicFile
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.Path
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow

/**
 * A disk without room for one file: what is written under the name that its next copy goes by lands on a disk that is always full, and fails as
 * there. The one who writes takes the half copy away and with it this, so it holds for one try.
 */
internal fun noRoomFor(copy: File) {
    copy.parentFile!!.mkdirs()
    Files.deleteIfExists(copy.toPath())
    Files.createSymbolicLink(copy.toPath(), Path.of(FULL))
}

/** The file of the settings called [name]. All tests of a run share them, and it stays among the files of the first of these. */
internal fun settingsFile(name: String): File {
    val open = Class.forName("androidx.datastore.core.FileStorage").getDeclaredField("activeFiles").apply { isAccessible = true }.get(null) as Set<*>
    return File(open.single { "$it".endsWith("/$name.preferences_pb") } as String)
}

/** A phone that is full for as long as [full]: no file of the app's own finds room for its next copy. */
@Implements(AtomicFile::class)
class ShadowFullDisk {
    @RealObject
    private lateinit var file: AtomicFile

    @Implementation
    fun startWrite(): FileOutputStream = try {
        if (full) FileOutputStream(FULL) else Shadow.directlyOn(file, AtomicFile::class.java, "startWrite")
    } catch (e: RuntimeException) {
        // What Android itself throws comes wrapped from there.
        throw e.cause ?: e
    }

    companion object {
        var full = false
    }
}

private const val FULL = "/dev/full"
