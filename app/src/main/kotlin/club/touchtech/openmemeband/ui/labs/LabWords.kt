package club.touchtech.openmemeband.ui.labs

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.protocol.labs.LabMarker
import club.touchtech.openmemeband.protocol.labs.LabPlace
import club.touchtech.openmemeband.protocol.labs.LabResult
import club.touchtech.openmemeband.protocol.labs.LabSign
import club.touchtech.openmemeband.ui.trends.uiLocale
import java.text.NumberFormat
import java.util.Locale

internal val LabMarker.title: Int
    @StringRes get() = when (this) {
        LabMarker.HEMOGLOBIN -> R.string.lab_hemoglobin
        LabMarker.HEMATOCRIT -> R.string.lab_hematocrit
        LabMarker.ERYTHROCYTES -> R.string.lab_erythrocytes
        LabMarker.LEUKOCYTES -> R.string.lab_leukocytes
        LabMarker.PLATELETS -> R.string.lab_platelets
        LabMarker.GLUCOSE -> R.string.lab_glucose
        LabMarker.HBA1C -> R.string.lab_hba1c
        LabMarker.INSULIN -> R.string.lab_insulin
        LabMarker.CHOLESTEROL -> R.string.lab_cholesterol
        LabMarker.HDL -> R.string.lab_hdl
        LabMarker.LDL -> R.string.lab_ldl
        LabMarker.NON_HDL -> R.string.lab_non_hdl
        LabMarker.TRIGLYCERIDES -> R.string.lab_triglycerides
        LabMarker.UREA -> R.string.lab_urea
        LabMarker.CREATININE -> R.string.lab_creatinine
        LabMarker.EGFR -> R.string.lab_egfr
        LabMarker.URIC_ACID -> R.string.lab_uric_acid
        LabMarker.AST -> R.string.lab_ast
        LabMarker.ALT -> R.string.lab_alt
        LabMarker.GGT -> R.string.lab_ggt
        LabMarker.ALKALINE_PHOSPHATASE -> R.string.lab_alkaline_phosphatase
        LabMarker.BILIRUBIN -> R.string.lab_bilirubin
        LabMarker.TSH -> R.string.lab_tsh
        LabMarker.FREE_T4 -> R.string.lab_free_t4
        LabMarker.VITAMIN_D -> R.string.lab_vitamin_d
        LabMarker.VITAMIN_B12 -> R.string.lab_vitamin_b12
        LabMarker.FERRITIN -> R.string.lab_ferritin
        LabMarker.IRON -> R.string.lab_iron
        LabMarker.CRP -> R.string.lab_crp
        LabMarker.SODIUM -> R.string.lab_sodium
        LabMarker.POTASSIUM -> R.string.lab_potassium
        LabMarker.CALCIUM -> R.string.lab_calcium
        LabMarker.MAGNESIUM -> R.string.lab_magnesium
        LabMarker.CPK -> R.string.lab_cpk
        LabMarker.TESTOSTERONE -> R.string.lab_testosterone
        LabMarker.PSA -> R.string.lab_psa
    }

/** The name of the test: the app's for those it knows, the person's for the others. */
internal fun Resources.labName(marker: String, name: String): String = LabMarker.of(marker)?.let { getString(it.title) } ?: name.ifEmpty { marker }

@Composable
internal fun labName(result: LabResult): String = LabMarker.of(result.marker)?.let { stringResource(it.title) } ?: result.name.ifEmpty { result.marker }

/** Every decimal a report has (four at most would show 0.00001 as 0), with thousands parted. */
internal fun labNumber(value: Double, locale: Locale): String = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 10 }.format(value)

/** "< 0,3", without the unit: the number never stands apart from its sign. */
internal fun labValue(result: LabResult, locale: Locale): String =
    (if (result.sign == LabSign.EXACT) "" else result.sign.key + "\u00A0") + labNumber(result.value, locale)

/** "92 mg/dL". */
@Composable
internal fun labMeasure(result: LabResult): String = listOf(labValue(result, uiLocale()), result.unit).filter { it.isNotEmpty() }.joinToString("\u00A0")

/** The reference of the report as it is printed there, or null without one. */
@Composable
internal fun labRange(result: LabResult): String? {
    val locale = uiLocale()
    val low = result.low?.let { labNumber(it, locale) }
    val high = result.high?.let { labNumber(it, locale) }
    return when {
        low != null && high != null -> stringResource(R.string.labs_range_between, low, high)
        low != null -> stringResource(R.string.labs_range_from, low)
        high != null -> stringResource(R.string.labs_range_to, high)
        else -> null
    }
}

/** Where it stands in its own report's range, in words, or null where nothing can be said. */
@Composable
internal fun labPlace(result: LabResult): String? = when (result.place) {
    LabPlace.BELOW -> stringResource(R.string.labs_below)
    LabPlace.ABOVE -> stringResource(R.string.labs_above)
    LabPlace.WITHIN -> stringResource(R.string.labs_within)
    LabPlace.UNKNOWN -> null
}

internal val LabPlace.outside: Boolean get() = this == LabPlace.BELOW || this == LabPlace.ABOVE
