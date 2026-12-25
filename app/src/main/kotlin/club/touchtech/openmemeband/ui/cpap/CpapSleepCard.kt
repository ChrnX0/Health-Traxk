package club.touchtech.openmemeband.ui.cpap

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.CpapWithSleep
import club.touchtech.openmemeband.ui.components.CARD_GAP
import club.touchtech.openmemeband.ui.components.NavRow
import club.touchtech.openmemeband.ui.components.RowGroup
import club.touchtech.openmemeband.ui.components.TextWithSide
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.trends.TileTitle
import club.touchtech.openmemeband.ui.trends.hm
import club.touchtech.openmemeband.ui.workouts.oneDecimal
import java.time.ZoneId

/** The night of the CPAP on the page of the sleep that it goes with. [proven]: whether such nights are known to be read right. */
@Composable
internal fun CpapSleepCard(both: CpapWithSleep, proven: Boolean, zone: ZoneId, onOpen: () -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(CARD_GAP)) {
    val c = Omb.colors
    DetailCard {
        TextWithSide(Modifier.fillMaxWidth(), gap = 8.dp, oneLine = true, under = Alignment.Start, side = { if (!proven) TestingSeal() }) {
            TileTitle(R.drawable.ic_air, stringResource(R.string.cpap_machine), c.sleep, c.text)
        }
        val told = listOfNotNull(
            both.night.ahi?.let { stringResource(R.string.cpap_events_hour) to oneDecimal(it) },
            both.night.usageMinutes?.let { stringResource(R.string.cpap_use) to hm(it) },
        )
        // The chart just below has the mask already.
        val figures = told.ifEmpty { listOfNotNull(both.mask.text(zone)?.let { stringResource(R.string.cpap_mask) to it }) }
        if (figures.isNotEmpty()) HeroStats(c.text, *figures.toTypedArray(), container = c.surface)
        CpapHours(both, zone)
    }
    RowGroup { row { NavRow(stringResource(R.string.cpap_see_night), icon = R.drawable.ic_air, iconContainer = c.sleepContainer, iconContent = c.onSleepContainer, onClick = onOpen) } }
}
