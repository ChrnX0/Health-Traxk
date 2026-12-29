package club.touchtech.openmemeband.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.data.isNoRoom
import club.touchtech.openmemeband.health.HealthReportPdf
import club.touchtech.openmemeband.health.Report
import club.touchtech.openmemeband.ui.components.SheetFoot
import club.touchtech.openmemeband.ui.components.WayOut
import club.touchtech.openmemeband.ui.components.rememberSensitiveExport
import club.touchtech.openmemeband.ui.components.retainScope
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.settings.BodyNote
import club.touchtech.openmemeband.ui.settings.SettingsCard
import club.touchtech.openmemeband.ui.theme.Omb
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The end of every sheet that writes a [report]: its words are read here, the same that its pages have, before any of them leaves the app. [onEdit] goes back to the choices. */
@Composable
internal fun ColumnScope.ReviewedReport(report: Report, onEdit: () -> Unit) {
    val context = LocalContext.current
    val scope = retainScope()
    var sharing by retain { mutableStateOf(false) }
    @StringRes var error by retain { mutableStateOf<Int?>(null) }
    Text(stringResource(R.string.phase9_report_preview), style = Omb.text.cardTitle, color = Omb.colors.text)
    SettingsCard(null) { ReportText(report) }
    if (report.parts.any { part -> part.lines.any { it.drawing != null } }) BodyNote(stringResource(R.string.ov_rep_drawn))
    error?.let { BodyNote(stringResource(it), error = true) }
    val guardExport = rememberSensitiveExport()
    SheetFoot(stringResource(R.string.phase9_report_share), {
        guardExport {
            sharing = true
            error = null
            scope.launch {
                try {
                    HealthReportPdf.share(context.applicationContext, report)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    error = if (failure.isNoRoom()) R.string.no_room_to_export else R.string.phase9_report_error
                } finally {
                    sharing = false
                }
            }
        }
    }, enabled = !sharing) {
        WayOut(stringResource(R.string.phase9_report_edit), enabled = !sharing, onClick = onEdit)
    }
}

/** What will be shared, a line at a time: a screen reader stops at each, and can go from title to title. */
@Composable
private fun ReportText(report: Report) {
    val c = Omb.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(report.title, Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = c.text)
        (listOf(report.period) + report.about).forEach { Text(it, style = Omb.text.body, color = c.text) }
        report.parts.forEach { part ->
            Text(part.title, Modifier.padding(top = 12.dp).semantics { heading() }, style = Omb.text.cardTitle, color = c.text)
            part.lines.forEach { line ->
                val of = line.of
                val said = if (of == null) AnnotatedString(line.text)
                else AnnotatedString(stringResource(R.string.phase9_report_day, of, line.text), listOf(AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold), 0, of.length)))
                val under = listOfNotNull(line.note, line.more)
                if (under.isEmpty()) {
                    Text(said, style = if (part.fine) Omb.text.rowSub else Omb.text.body, color = if (part.fine) c.textSecondary else c.text)
                } else {
                    Column(Modifier.padding(top = 4.dp).saidAsOne()) {
                        Text(said, style = Omb.text.body, color = c.text)
                        under.forEach { Text(it, style = Omb.text.rowSub, color = c.textSecondary) }
                    }
                }
            }
        }
    }
}
