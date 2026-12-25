package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.features.FaceStyles
import club.touchtech.openmemeband.protocol.features.WatchFace
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.FoldGroup
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.components.WholeText
import club.touchtech.openmemeband.ui.components.largeText
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.theme.Omb

/** The faces that came with the band and that it doesn't show, each with its way back. [proven] once a band has taken one back. */
@Composable
internal fun HiddenFaces(faces: List<WatchFace>, proven: Boolean, enabled: Boolean, onBack: (WatchFace) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    FoldGroup(stringResource(R.string.own_faces_hidden), faces.map { faceName(it) }.joinToString(), R.drawable.ic_visibility_off, open, { open = !open }) {
        if (!proven) TestingSeal()
        RowGroup { faces.forEach { face -> row { HiddenFace(face, enabled) { onBack(face) } } } }
        Explain(stringResource(R.string.own_faces_how), modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works))
    }
}

@Composable
private fun HiddenFace(face: WatchFace, enabled: Boolean, onBack: () -> Unit) {
    val c = Omb.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FaceThumb(null, current = false, swatch = c.surface, tones = FaceStyles.tones(face))
        val back = @Composable { PillButton(stringResource(R.string.own_face_bring_back), onBack, style = PillStyle.OUTLINED, enabled = enabled, content = c.primary) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            TextWithSide(oneLine = largeText, side = back) { WholeText(faceName(face), style = Omb.text.rowTitle, color = c.text) }
            if (FaceStyles.hidesItself(face.id)) Text(stringResource(R.string.own_face_edition), style = Omb.text.rowSub, color = c.textSecondary)
        }
    }
}
