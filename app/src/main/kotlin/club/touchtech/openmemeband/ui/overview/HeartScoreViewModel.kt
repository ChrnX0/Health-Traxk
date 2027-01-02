package club.touchtech.openmemeband.ui.overview

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import club.touchtech.openmemeband.protocol.activity.Weighing
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.HeartAnswers
import club.touchtech.openmemeband.health.HeartAnswersStore
import club.touchtech.openmemeband.health.LabStore
import club.touchtech.openmemeband.protocol.features.UserProfile
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.protocol.overview.HeartScore
import club.touchtech.openmemeband.protocol.overview.Known
import club.touchtech.openmemeband.protocol.overview.Overview
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Days back that the sleep, the movement and the pressure are averaged over. */
internal const val SCORE_DAYS = 28

/** Days with a number that an average needs. */
private const val MIN_DAYS = 7

/** A blood test older than this says nothing of today. */
private const val LAB_YEARS = 5L

/** The score of heart health and what each of its parts came from. */
internal data class HeartScoreState(
    val answers: HeartAnswers,
    val inputs: HeartScore.Inputs,
    val points: Map<HeartScore.Part, Int>,
    /** The collection that the cholesterol, or the sugar, was taken from. */
    val cholesterolDay: Long?,
    val glucoseDay: Long?,
    val male: Boolean,
    /** Under [HeartScore.ADULT]: the table is another one. */
    val child: Boolean,
)

/** Gathers what the score takes from where each thing is kept: the answers, the band, the monitor, the blood tests and the profile. */
class HeartScoreViewModel(application: Application) : AndroidViewModel(application) {
    private val hub = application.features
    private val store = hub.health.store

    private val person = hub.store.state.map { it.weights.now to it.profile }.distinctUntilChanged()

    /** Null until it has been worked out once. */
    internal val state: StateFlow<HeartScoreState?> = combine(
        store.changes, store.copied, combine(OverviewChanges.flow, HeartAnswersStore.changes, LabStore.changes) { _, _, _ -> }, person,
    ) { _, _, _, person -> person }
        .conflate()
        .map { (weight, profile) -> read(getApplication(), store, weight, profile, ZoneId.systemDefault()) }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    internal fun save(answers: HeartAnswers) {
        viewModelScope.launch(Dispatchers.IO) { HeartAnswersStore.save(getApplication(), answers) }
    }

    private fun read(context: Context, store: HealthStore, weight: Weighing?, profile: UserProfile?, zone: ZoneId): HeartScoreState {
        val today = LocalDate.now(zone)
        val facts = FactsReader(context, store, weight, profile?.maxHeartRate, today, zone, back = SCORE_DAYS)
        fun List<Known?>.average(key: String, atLeast: Int): Double? {
            val days = Overview.lead(filterNotNull().filter { it.kind.key == key }, today.toEpochDay())?.days.orEmpty()
            return if (days.size < atLeast) null else days.sumOf { it.value } / days.size
        }

        val answers = HeartAnswersStore.read(context)
        val pressure = facts.pressure()
        val oldest = today.minusYears(LAB_YEARS).toEpochDay()
        val labs = LabStore.all(context).filter { it.day >= oldest && it.day <= today.toEpochDay() }
        val cholesterol = nonHdl(labs)
        // With diabetes only the HbA1c counts: a newer fasting glucose alone mustn't take its place.
        val sugar = labs.lastOrNull { it.hba1c() != null || (!answers.diabetes && it.glucose() != null) }?.day
        val height = profile?.heightCm?.takeIf { it > 0 }
        val kg = weight?.kg?.toDouble() ?: profile?.weightKg?.toDouble()?.takeIf { it > 0 }
        val inputs = HeartScore.Inputs(
            diet = answers.diet?.size,
            // The points of a day already count a vigorous minute twice; a week is seven of the average day.
            activity = facts.active().average("active", 2 * MIN_DAYS)?.let { (it * 7).toInt() },
            nicotine = answers.nicotine,
            smokerAtHome = answers.smokerAtHome,
            sleep = facts.nights().average("sleep", MIN_DAYS)?.let { it / 60 },
            bmi = if (height == null || kg == null) null else kg / (height / 100.0 * (height / 100.0)),
            nonHdl = cholesterol?.second,
            cholesterolMedicine = answers.cholesterolMedicine,
            glucose = labs.filter { it.day == sugar }.firstNotNullOfOrNull { it.glucose() },
            hba1c = labs.filter { it.day == sugar }.firstNotNullOfOrNull { it.hba1c() },
            diabetes = answers.diabetes,
            systolic = pressure.average("systolic", 1),
            diastolic = pressure.average("diastolic", 1),
            pressureMedicine = answers.pressureMedicine,
        )
        val age = profile?.let { Period.between(it.birthday, today).years }
        return HeartScoreState(
            answers, inputs, HeartScore.parts(inputs), cholesterol?.first, sugar, male = profile?.sex != 2, child = age != null && age < HeartScore.ADULT,
        )
    }

    // "Under 126" is not 126: a limit doesn't score.
    private fun LabResult.of(marker: LabMarker, unit: String): Double? =
        value.takeIf { sign == LabSign.EXACT && this.marker == marker.key && this.unit.contains(unit, ignoreCase = true) }
    private fun LabResult.glucose() = of(LabMarker.GLUCOSE, "mg/dl")
    private fun LabResult.hba1c() = of(LabMarker.HBA1C, "%")

    /** The last collection that tells it, as the laboratory wrote it or as the total less the HDL. */
    private fun nonHdl(labs: List<LabResult>): Pair<Long, Double>? = labs.groupBy { it.day }.entries.sortedByDescending { it.key }.firstNotNullOfOrNull { (day, its) ->
        val told = its.firstNotNullOfOrNull { it.of(LabMarker.NON_HDL, "mg/dl") }
        val total = its.firstNotNullOfOrNull { it.of(LabMarker.CHOLESTEROL, "mg/dl") }
        val hdl = its.firstNotNullOfOrNull { it.of(LabMarker.HDL, "mg/dl") }
        (told ?: if (total != null && hdl != null) total - hdl else null)?.let { day to it }
    }
}
