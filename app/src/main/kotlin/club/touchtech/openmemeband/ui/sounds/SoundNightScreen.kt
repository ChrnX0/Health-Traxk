package club.touchtech.openmemeband.ui.sounds

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.health.ListeningEnd
import club.touchtech.openmemeband.health.SoundsWithSleep
import club.touchtech.openmemeband.protocol.sound.NoiseSource
import club.touchtech.openmemeband.protocol.sound.SoundKind
import club.touchtech.openmemeband.protocol.sound.SoundSlot
import club.touchtech.openmemeband.ui.components.ChartScrub
import club.touchtech.openmemeband.ui.components.Explain
import club.touchtech.openmemeband.ui.components.Footnote
import club.touchtech.openmemeband.ui.components.ListRow
import club.touchtech.openmemeband.ui.components.OmbShapes
import club.touchtech.openmemeband.ui.components.PushedScreen
import club.touchtech.openmemeband.ui.components.card
import club.touchtech.openmemeband.ui.components.dimmedUnless
import club.touchtech.openmemeband.ui.components.labelWidth
import club.touchtech.openmemeband.ui.components.onPage
import club.touchtech.openmemeband.ui.components.saidAsOne
import club.touchtech.openmemeband.ui.cpap.LaneNames
import club.touchtech.openmemeband.ui.control.TestingSeal
import club.touchtech.openmemeband.ui.nav.nav
import club.touchtech.openmemeband.ui.theme.Omb
import club.touchtech.openmemeband.ui.today.DetailCard
import club.touchtech.openmemeband.ui.today.HeroStats
import club.touchtech.openmemeband.ui.today.currentZone
import club.touchtech.openmemeband.ui.today.rememberClock
import club.touchtech.openmemeband.ui.today.timeFormat
import club.touchtech.openmemeband.ui.trends.TimeAxis
import club.touchtech.openmemeband.ui.trends.stageLaneHeight
import java.time.ZoneOffset

/** What the page shows: [page] is null when the night isn't on the phone. */
private class Read(val page: SoundPage?)

/** One night that the phone listened to, by when it began. */
@Composable
internal fun SoundNightScreen(start: Long, vm: SoundsViewModel = viewModel()) {
    val navigator = nav
    val here = currentZone()
    val changes by vm.changes.collectAsStateWithLifecycle()
    val read by produceState<Read?>(null, start, here, changes) { value = Read(vm.night(start, here)) }

    val proven by vm.proven.collectAsStateWithLifecycle()
    PushedScreen(stringResource(R.string.sounds_title), onBack = { navigator.back() }, actions = { if (!proven) TestingSeal() }) {
        val page = read?.page
        if (read != null && page == null) card("gone") { Footnote(stringResource(R.string.sounds_gone)) }
        if (page == null) return@PushedScreen
        val both = page.both
        val zone = ZoneOffset.ofTotalSeconds(both.night.tz)
        card("hero") { Hero(both) }
        if (both.besideCpap && cpapMayFool(both)) card("cpap") {
            DetailCard {
                Heading(stringResource(R.string.sounds_cpap_title))
                Text(stringResource(R.string.sounds_cpap_body), style = Omb.text.body, color = Omb.colors.text)
            }
        }
        card("chart") {
            DetailCard {
                Heading(stringResource(R.string.sounds_chart))
                SoundsChart(page, zone)
            }
        }
        both.oxygenSnoring?.let { oxygen ->
            card("oxygen") { Footnote(stringResource(R.string.sounds_oxygen, oxygen.snoring.toInt().toString(), oxygen.rest.toInt().toString())) }
        }
        both.wakings?.takeIf { it.times > 0 }?.let { woke ->
            card("woke") { Footnote(stringResource(R.string.sounds_woke, woke.times, woke.after.size)) }
        }
        val loudest = both.sounds.sounds.filter { it.kind != SoundKind.SNORE && (it.kind != SoundKind.NOISE || it.source != null) }
            .sortedByDescending { it.over }.take(LOUDEST).sortedBy { it.start }
        if (loudest.isNotEmpty()) {
            card("loudest") { DetailCard {
                Heading(stringResource(R.string.sounds_loudest))
                val clock = rememberClock(zone)
                loudest.forEach { ListRow(stringResource(it.label), clock.at(it.start / 1000) + "\u00A0· " + stringResource(R.string.sounds_over_quiet, it.over), margin = 0.dp) }
            } }
        }
        card("notes") {
            Explain(
                *listOf(R.string.sounds_note_three, R.string.sounds_note_db, R.string.sounds_note_laugh, R.string.sounds_note_study, R.string.sounds_note_doctor)
                    .map { stringResource(it) }.toTypedArray(),
                modifier = Modifier.onPage(), label = stringResource(R.string.ux_how_it_works),
            )
        }
    }
}

private const val LOUDEST = 8

/** Whether there was something that air getting out of a mask is taken for. */
private fun cpapMayFool(both: SoundsWithSleep) = both.sounds.snores.isNotEmpty() ||
    both.sounds.noises.any { it.source in setOf(NoiseSource.RING, NoiseSource.TRAFFIC, NoiseSource.WATER, NoiseSource.RAIN) }

@Composable
private fun Heading(text: String) = Text(text, Modifier.semantics { heading() }, style = Omb.text.cardTitle, color = Omb.colors.text)

@Composable
private fun Hero(both: SoundsWithSleep) {
    val on = Omb.colors.onSleepContainer
    val night = both.night
    val resources = LocalContext.current.resources
    Column(
        Modifier.fillMaxWidth().clip(OmbShapes.hero).background(Omb.colors.sleepContainer).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.saidAsOne(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sounds_kind_snore), style = Omb.text.chip, color = on)
            Text(resources.snoringLength(night.snored) ?: stringResource(R.string.sounds_none_snored), style = Omb.text.figureHero, color = on)
        }
        if (night.snored > 0 && night.heard > 0) Text(stringResource(R.string.sounds_share, night.snored * 100 / night.heard), style = Omb.text.body, color = on)
        HeroStats(
            on,
            stringResource(R.string.sounds_heard) to resources.snoringLength(night.heard),
            stringResource(R.string.sounds_coughs) to both.sounds.coughs.size.toString(),
            stringResource(R.string.sounds_voices) to both.sounds.voices.size.toString(),
            stringResource(R.string.sounds_noises) to both.sounds.noises.size.toString(),
        )
        val cut = when (night.ended) {
            ListeningEnd.CUT -> R.string.sounds_over_cut
            ListeningEnd.MICROPHONE -> R.string.sounds_over_microphone
            ListeningEnd.LONG -> R.string.sounds_over_long
            else -> null
        }
        cut?.let { Text(stringResource(R.string.sounds_cut, stringResource(it)), style = Omb.text.rowSub, color = on) }
    }
}

/** One row of the chart: what it is called, and what it draws in a slot, from its left [at] for its [wide], in a lane [tall]. */
private class Lane(val name: String, val draw: androidx.compose.ui.graphics.drawscope.DrawScope.(slot: SoundSlot, at: Float, wide: Float, top: Float, tall: Float, dim: (Color) -> Color) -> Unit)

/** The night on one time line: what was heard, and beside it the oxygen, the pauses in the breathing, the mask of the CPAP and the sleep. */
@Composable
private fun SoundsChart(page: SoundPage, zone: ZoneOffset) {
    val both = page.both
    val c = Omb.colors
    val slots = both.slots
    val clock = rememberClock(zone)
    val oxygen = both.oxygen?.samples.orEmpty().filter { it.time in both.hours.start until both.hours.end }
    val pauses = page.pauses?.stretches.orEmpty()
    val mask = both.cpap?.mask.orEmpty()
    val stages = both.stages

    fun span(slot: SoundSlot) = slot.start until (slot.start + if (slots.size > 1) slots[1].start - slots[0].start else 60L)
    val lanes = buildList {
        add(Lane(stringResource(R.string.sounds_kind_snore)) { slot, x, w, top, tall, dim ->
            val part = if (slot.heard > 0) (slot.snored.toFloat() / slot.heard).coerceIn(0f, 1f) else 0f
            if (part > 0f) drawRect(dim(c.sleep), Offset(x, top + tall * (1 - maxOf(part, 0.15f))), Size(w, tall * maxOf(part, 0.15f)))
        })
        listOf(SoundKind.COUGH, SoundKind.VOICE, SoundKind.NOISE).forEach { kind ->
            add(Lane(stringResource(kind.label)) { slot, x, w, top, tall, dim ->
                if (slot.others.any { it.kind == kind }) drawRect(dim(c.text), Offset(x, top + tall * 0.25f), Size(maxOf(w, 3.dp.toPx()), tall * 0.5f))
            })
        }
        if (both.sounds.noises.any { it.source == NoiseSource.LAUGH }) add(Lane(stringResource(R.string.sounds_laugh)) { slot, x, w, top, tall, dim ->
            if (slot.others.any { it.source == NoiseSource.LAUGH }) drawRect(dim(c.sleep), Offset(x, top + tall * 0.25f), Size(maxOf(w, 3.dp.toPx()), tall * 0.5f))
        })
        if (oxygen.isNotEmpty()) add(Lane(stringResource(R.string.sounds_lane_oxygen)) { slot, x, w, top, tall, dim ->
            val here = oxygen.filter { it.time in span(slot) }
            // From 80 % at the foot of the lane to 100 % at its head.
            if (here.isNotEmpty()) drawRect(dim(c.sleep), Offset(x, top + tall * (1 - ((here.map { it.value }.average().toFloat() - 80f) / 20f).coerceIn(0f, 1f))), Size(w, 3.dp.toPx()))
        })
        if (pauses.isNotEmpty()) add(Lane(stringResource(R.string.sounds_lane_pauses)) { slot, x, w, top, tall, dim ->
            val here = pauses.filter { it.start < span(slot).last && it.end > slot.start }
            if (here.isNotEmpty()) {
                val part = if (here.any { it.sign }) 0.8f else 0.2f
                drawRect(dim(if (part > 0.5f) c.sleep else c.textSecondary), Offset(x, top + tall * (1 - part)), Size(w, tall * part))
            }
        })
        if (mask.isNotEmpty()) add(Lane(stringResource(R.string.sounds_lane_mask)) { slot, x, w, top, tall, dim ->
            if (mask.any { on -> on.start < span(slot).last && (on.end ?: both.hours.end) > slot.start }) drawRect(dim(c.textSecondary), Offset(x, top + tall * 0.35f), Size(w, tall * 0.3f))
        })
        if (stages.isNotEmpty()) add(Lane(stringResource(R.string.sounds_lane_sleep)) { slot, x, w, top, tall, dim ->
            val here = stages.firstOrNull { slot.start >= it.start && slot.start < it.end } ?: return@Lane
            // Awake at the head of the lane, deep sleep at its foot.
            val level = when (here.stage.name) { "AWAKE", "OUT_OF_BED" -> 0f; "REM" -> 0.3f; "LIGHT" -> 0.55f; "DEEP" -> 0.8f; else -> 0.55f }
            drawRect(dim(c.sleep), Offset(x, top + tall * level), Size(w, tall * 0.2f))
        })
    }

    val names = labelWidth(lanes.map { it.name }, Omb.text.meta).coerceIn(48.dp, 120.dp) + 4.dp
    val lane: Dp = stageLaneHeight()
    val ground = c.textSecondary.copy(alpha = 0.2f)
    val unheard = stringResource(R.string.sounds_unheard)
    val nothing = stringResource(R.string.sounds_quiet_slot)
    val snore = stringResource(R.string.sounds_kind_snore)
    val spoken = SoundKind.entries.associateWith { stringResource(it.label) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row {
            LaneNames(lanes.map { it.name }, lane, names)
            ChartScrub(
                slots = slots.size,
                name = stringResource(R.string.sounds_chart),
                tip = { i ->
                    slots.getOrNull(i)?.let { slot ->
                        val said = listOfNotNull(snore.takeIf { slot.snored > 0 }) + slot.others.map { spoken.getValue(it.kind) }.distinct()
                        clock.at(slot.start) + "\u00A0· " + if (slot.heard == 0L) unheard else said.joinToString().ifEmpty { nothing }
                    }
                },
                modifier = Modifier.weight(1f),
                lead = names,
            ) { picked ->
                Canvas(Modifier.fillMaxWidth().height(lane * lanes.size)) {
                    val row = size.height / lanes.size
                    val wide = size.width / slots.size
                    lanes.forEachIndexed { n, it ->
                        drawRect(ground, Offset(0f, (n + 1) * row - 1.dp.toPx()), Size(size.width, 1.dp.toPx()))
                        slots.forEachIndexed { i, slot -> it.draw(this, slot, i * wide, wide, n * row + 2.dp.toPx(), row - 4.dp.toPx()) { color -> color.dimmedUnless(i == picked, picked != null) } }
                    }
                }
            }
        }
        TimeAxis(both.hours.start, both.hours.end, zone, timeFormat().withZone(zone), Modifier.fillMaxWidth().padding(start = names))
    }
}
