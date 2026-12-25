package club.touchtech.openmemeband.ui.band

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.features.CodeImages
import club.touchtech.openmemeband.protocol.features.BandCodes
import club.touchtech.openmemeband.protocol.features.clipWords
import club.touchtech.openmemeband.ui.components.OmbField
import club.touchtech.openmemeband.ui.components.OmbSheet
import club.touchtech.openmemeband.ui.components.PillButton
import club.touchtech.openmemeband.ui.components.PillStyle
import club.touchtech.openmemeband.ui.components.SecretField
import club.touchtech.openmemeband.ui.components.SectionTitle
import club.touchtech.openmemeband.ui.components.forTheEye
import club.touchtech.openmemeband.ui.components.rememberHoistedTextFieldState
import club.touchtech.openmemeband.ui.components.SheetButtons
import club.touchtech.openmemeband.ui.theme.Omb

internal val QR = com.google.zxing.BarcodeFormat.QR_CODE.name
private val CODE_128 = com.google.zxing.BarcodeFormat.CODE_128.name
private val EAN_13 = com.google.zxing.BarcodeFormat.EAN_13.name

/** What the web link's protocol menu offers; https first. */
private val PROTOCOLS = listOf("https://", "http://")

/** A typed number with a valid EAN-13 check digit is most likely a shop barcode; anything else is Code 128. */
internal fun barcodeFormat(text: String): String {
    if (text.length == 13 && text.all { it.isDigit() }) {
        val sum = text.take(12).mapIndexed { i, ch -> (ch - '0') * if (i % 2 == 0) 1 else 3 }.sum()
        if ((10 - sum % 10) % 10 == text[12] - '0') return EAN_13
    }
    return CODE_128
}

/** Splits "https://example.com" into the menu's protocol and the rest; null when it has neither. */
private fun splitProtocol(text: String): Pair<String, String>? {
    val t = text.trim()
    val p = PROTOCOLS.firstOrNull { t.startsWith(it, ignoreCase = true) } ?: return null
    return p to t.substring(p.length)
}

/**
 * Make a code: pick its kind (web link, text, Wi-Fi, barcode) and fill in just what that kind
 * needs, or scan one from a picture. [initial] is text shared from another app. The preview is
 * there on request.
 */
@Composable
internal fun AddCodeSheet(initial: String?, vm: QrCodesViewModel, onPicture: () -> Unit, onDone: () -> Unit) {
    val c = Omb.colors
    val start = remember {
        val t = initial?.trim().orEmpty()
        when {
            t.isEmpty() -> CodeType.LINK
            splitProtocol(t) != null -> CodeType.LINK
            else -> CodeType.TEXT
        }
    }
    var type by rememberSaveable { mutableStateOf(start) }
    var protocol by rememberSaveable { mutableStateOf(initial?.let(::splitProtocol)?.first ?: PROTOCOLS.first()) }
    var address by rememberSaveable { mutableStateOf(initial?.let(::splitProtocol)?.second.orEmpty()) }
    var text by rememberSaveable { mutableStateOf(if (start == CodeType.TEXT) initial.orEmpty() else "") }
    var number by rememberSaveable { mutableStateOf("") }
    var ssid by rememberSaveable { mutableStateOf("") }
    // Kept out of the saved state, which Android writes to disk.
    var password by retain { mutableStateOf("") }
    var name by rememberSaveable { mutableStateOf("") }
    var named by rememberSaveable { mutableStateOf(false) }

    val content = when (type) {
        CodeType.LINK -> address.trim().takeIf { it.isNotEmpty() }?.let { protocol + it }.orEmpty()
        CodeType.WIFI -> if (ssid.isBlank()) "" else BandCodes.wifi(ssid.trim(), password)
        CodeType.BARCODE -> number.trim()
        else -> text.trim()
    }
    val format = if (type == CodeType.BARCODE) barcodeFormat(content) else QR
    val linkBad = type == CodeType.LINK && address.trim().any { it.isWhitespace() }
    val ok = content.isNotEmpty() && !linkBad
    var showPreview by rememberSaveable { mutableStateOf(false) }
    val preview = remember(content, format, ok, showPreview) { if (ok && showPreview) CodeImages.encode(content, format).getOrNull() else null }
    val suggested = if (type == CodeType.WIFI) ssid.trim().clipWords(BandCodes.NAME_MAX) else if (ok) suggestedName(content, format) else ""
    val shownName = if (named) name else suggested

    OmbSheet(onDone) {
        Text(stringResource(R.string.qrc_new_title), style = BandType.sheetTitle, color = c.text)
        PillButton(
            stringResource(R.string.qrc_scan_picture),
            onPicture,
            Modifier.fillMaxWidth(),
            style = PillStyle.OUTLINED,
            large = true,
            icon = R.drawable.ic_image,
            content = c.primary,
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle(stringResource(R.string.qrc_or_make), Modifier.padding(top = 0.dp))
            // Wraps, so no kind waits unseen past the edge.
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CodeType.makeable.forEach { t -> TypeChoice(t, t == type) { type = t } }
            }
        }
        when (type) {
            CodeType.LINK -> OmbField(
                stringResource(R.string.qrc_field_address),
                address,
                { v ->
                    // A pasted full link sets the protocol too.
                    val split = splitProtocol(v)
                    if (split != null) {
                        protocol = split.first
                        address = split.second
                    } else {
                        address = v
                    }
                },
                placeholder = stringResource(R.string.qrc_address_hint),
                keyboardType = KeyboardType.Uri,
                capitalization = KeyboardCapitalization.None,
                error = if (linkBad) stringResource(R.string.qrc_address_bad) else null,
                leading = { ProtocolMenu(protocol) { protocol = it } },
            )
            CodeType.WIFI -> {
                OmbField(stringResource(R.string.qrc_field_ssid), ssid, { ssid = it }, capitalization = KeyboardCapitalization.None)
                SecretField(stringResource(R.string.qrc_field_password), rememberHoistedTextFieldState(password) { password = it }, hint = stringResource(R.string.qrc_password_hint))
            }
            CodeType.BARCODE -> OmbField(
                stringResource(R.string.qrc_field_number),
                number,
                { number = it },
                capitalization = KeyboardCapitalization.None,
                hint = stringResource(R.string.qrc_number_hint),
            )
            else -> OmbField(stringResource(R.string.qrc_field_text), text, { text = it }, breaks = true, lines = TextFieldLineLimits.MultiLine(minHeightInLines = 3))
        }
        if (ok) PreviewToggle(showPreview) { showPreview = it }
        preview?.let { PreviewPanel(it) }
        OmbField(
            stringResource(R.string.qrc_field_name),
            shownName,
            {
                named = true
                name = it
            },
            max = BandCodes.NAME_MAX,
        )
        SheetButtons {
            PillButton(stringResource(R.string.cancel), onDone, large = true, style = PillStyle.TEXT)
            PillButton(
                stringResource(R.string.qrc_save),
                { if (vm.save(CodeDraft(content, format, shownName))) onDone() },
                large = true,
                enabled = ok,
            )
        }
    }
}

/** "Show preview" / "Hide preview": the code is checked either way; this is only to look at it. */
@Composable
internal fun PreviewToggle(shown: Boolean, onChange: (Boolean) -> Unit) {
    PillButton(
        stringResource(if (shown) R.string.qrc_preview_hide else R.string.qrc_preview_show),
        { onChange(!shown) },
        style = PillStyle.TEXT,
        icon = if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility,
    )
}

/** "https:// ▾": the web link's protocol, with a menu for the others. */
@Composable
private fun ProtocolMenu(protocol: String, onPick: (String) -> Unit) {
    val c = Omb.colors
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.qrc_protocol)
    Box {
        Row(
            Modifier
                .heightIn(min = 32.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.surface)
                .clickable(role = Role.DropdownList) { open = true }
                .semantics { contentDescription = "$label $protocol" }
                .padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(protocol, Modifier.forTheEye(), style = Omb.text.body.copy(fontSize = 15.sp, fontWeight = Omb.text.rowTitle.fontWeight), color = c.text)
            Icon(painterResource(R.drawable.ic_expand_more), null, Modifier.size(18.dp), tint = c.textSecondary)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = c.surfaceContainer) {
            PROTOCOLS.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p, style = Omb.text.body, color = c.text) },
                    onClick = {
                        onPick(p)
                        open = false
                    },
                )
            }
        }
    }
}
