package club.touchtech.openmemeband.backup

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import org.robolectric.Robolectric

/** Whoever holds the files that are chosen in Android's own window, at content://files. It notes which of them the app took away. */
class ChosenDocuments : ContentProvider() {
    val deleted = mutableListOf<Uri>()

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == "android:deleteDocument") deleted += extras!!.getParcelable("uri", Uri::class.java)!!
        return null
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?) = null
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        fun begin(): ChosenDocuments = Robolectric.buildContentProvider(ChosenDocuments::class.java).create("files").get()
    }
}
