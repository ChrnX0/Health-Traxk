package club.touchtech.openmemeband.ui.band

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.PhotoFaces
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.WatchFace

/** Face id → what the app calls a face that comes with the band. Its file only has a Chinese name, and the band tells what is in the file. */
private val OWN = mapOf(
    "120917353403" to R.string.own_face_mirrored_data,
    "120917353507" to R.string.own_face_porcelain,
    "120917353510" to R.string.own_face_multifunction,
    "120917355454" to R.string.own_face_dream_park,
    "120917355543" to R.string.own_face_engraved,
    "120917355544" to R.string.own_face_birch,
    "120917355545" to R.string.own_face_knit,
    "120917355829" to R.string.own_face_leather,
    "120917367690" to R.string.own_face_sparkle,
)

/** Whether the band came with [face]. The plain clock that the app sends to have one of those back goes by the same id. */
internal fun cameWithTheBand(face: WatchFace): Boolean = FaceStyles.isBuiltIn(face.id) && !PhotoFaces.isStandIn(face)

/** The name of [face], or "Face 2F1A" when the band has none for it. */
internal fun Resources.faceName(face: WatchFace): String =
    OWN[face.id]?.takeIf { FaceStyles.isOriginal(face) }?.let(::getString)
        ?: face.name.trim().ifEmpty { getString(R.string.band_face_unnamed, face.id.takeLast(4).uppercase()) }

@Composable
internal fun faceName(face: WatchFace): String = LocalResources.current.faceName(face)
