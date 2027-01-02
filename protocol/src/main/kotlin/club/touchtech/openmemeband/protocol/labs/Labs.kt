package club.touchtech.openmemeband.protocol.labs

/** Where a test belongs, in the order that the lists show them. */
public enum class LabGroup { BLOOD_COUNT, SUGAR, FATS, KIDNEYS, LIVER, THYROID, VITAMINS, OTHER }

/**
 * A test that the app knows by name. [unit] is what laboratories in Brazil print for it most often: only what the field starts with, for the person to
 * change. No reference range comes with it: ranges differ from one laboratory to another, by age and by method, so the only one that counts is the one
 * printed beside the person's own result.
 */
public enum class LabMarker(public val key: String, public val unit: String, public val group: LabGroup) {
    HEMOGLOBIN("hemoglobin", "g/dL", LabGroup.BLOOD_COUNT),
    HEMATOCRIT("hematocrit", "%", LabGroup.BLOOD_COUNT),
    ERYTHROCYTES("erythrocytes", "milhões/mm³", LabGroup.BLOOD_COUNT),
    LEUKOCYTES("leukocytes", "/mm³", LabGroup.BLOOD_COUNT),
    PLATELETS("platelets", "/mm³", LabGroup.BLOOD_COUNT),
    GLUCOSE("glucose", "mg/dL", LabGroup.SUGAR),
    HBA1C("hba1c", "%", LabGroup.SUGAR),
    INSULIN("insulin", "µUI/mL", LabGroup.SUGAR),
    CHOLESTEROL("cholesterol", "mg/dL", LabGroup.FATS),
    HDL("hdl", "mg/dL", LabGroup.FATS),
    LDL("ldl", "mg/dL", LabGroup.FATS),
    NON_HDL("non_hdl", "mg/dL", LabGroup.FATS),
    TRIGLYCERIDES("triglycerides", "mg/dL", LabGroup.FATS),
    UREA("urea", "mg/dL", LabGroup.KIDNEYS),
    CREATININE("creatinine", "mg/dL", LabGroup.KIDNEYS),
    EGFR("egfr", "mL/min/1,73m²", LabGroup.KIDNEYS),
    URIC_ACID("uric_acid", "mg/dL", LabGroup.KIDNEYS),
    AST("ast", "U/L", LabGroup.LIVER),
    ALT("alt", "U/L", LabGroup.LIVER),
    GGT("ggt", "U/L", LabGroup.LIVER),
    ALKALINE_PHOSPHATASE("alkaline_phosphatase", "U/L", LabGroup.LIVER),
    BILIRUBIN("bilirubin", "mg/dL", LabGroup.LIVER),
    TSH("tsh", "µUI/mL", LabGroup.THYROID),
    FREE_T4("free_t4", "ng/dL", LabGroup.THYROID),
    VITAMIN_D("vitamin_d", "ng/mL", LabGroup.VITAMINS),
    VITAMIN_B12("vitamin_b12", "pg/mL", LabGroup.VITAMINS),
    FERRITIN("ferritin", "ng/mL", LabGroup.VITAMINS),
    IRON("iron", "µg/dL", LabGroup.VITAMINS),
    CRP("crp", "mg/L", LabGroup.OTHER),
    SODIUM("sodium", "mmol/L", LabGroup.OTHER),
    POTASSIUM("potassium", "mmol/L", LabGroup.OTHER),
    CALCIUM("calcium", "mg/dL", LabGroup.OTHER),
    MAGNESIUM("magnesium", "mg/dL", LabGroup.OTHER),
    CPK("cpk", "U/L", LabGroup.OTHER),
    TESTOSTERONE("testosterone", "ng/dL", LabGroup.OTHER),
    PSA("psa", "ng/mL", LabGroup.OTHER),
    ;

    public companion object {
        private val byKey = entries.associateBy { it.key }

        public fun of(key: String): LabMarker? = byKey[key]
    }
}

/** A result is often not a number but a limit: "< 0,3". */
public enum class LabSign(public val key: String) {
    EXACT(""), UNDER("<"), OVER(">");

    public companion object {
        public fun of(key: String): LabSign = entries.firstOrNull { it.key == key } ?: EXACT
    }
}

/** Where a result stands in the range of its own report. */
public enum class LabPlace { BELOW, WITHIN, ABOVE, UNKNOWN }

/**
 * One result of one collection, [day] in days since 1970. [marker] is the key of a [LabMarker], or empty for a test that the person named in [name].
 * [low] and [high] are the reference of the report; either may be missing, as in "under 190".
 */
public data class LabResult(
    val id: Long,
    val day: Long,
    val marker: String,
    val name: String,
    val value: Double,
    val sign: LabSign = LabSign.EXACT,
    val unit: String = "",
    val low: Double? = null,
    val high: Double? = null,
) {
    /**
     * What results are compared by: the same test in the same unit. Units are never converted, for the factor depends on the substance, and a wrong one
     * would pass for a change in the person.
     */
    val series: String get() = marker.ifEmpty { "=" + name.trim().lowercase() } + "|" + unit.trim().lowercase().replace('μ', 'µ')

    /** The same test, in whatever unit. */
    val test: String get() = marker.ifEmpty { "=" + name.trim().lowercase() }

    /**
     * [LabPlace.UNKNOWN] without a reference, and for a limit that doesn't settle it: "under 5" against a range that ends at 3 may be within or above.
     */
    val place: LabPlace
        get() {
            val bottom = low
            val top = high
            if (bottom == null && top == null) return LabPlace.UNKNOWN
            return when (sign) {
                LabSign.EXACT -> when {
                    bottom != null && value < bottom -> LabPlace.BELOW
                    top != null && value > top -> LabPlace.ABOVE
                    else -> LabPlace.WITHIN
                }
                // Somewhere under the value.
                LabSign.UNDER -> when {
                    bottom != null && value <= bottom -> LabPlace.BELOW
                    // No result is below zero, so a range from zero has no floor to fall under.
                    (bottom == null || bottom <= 0.0) && (top == null || value <= top) -> LabPlace.WITHIN
                    else -> LabPlace.UNKNOWN
                }
                LabSign.OVER -> when {
                    top != null && value >= top -> LabPlace.ABOVE
                    top == null && value >= bottom!! -> LabPlace.WITHIN
                    else -> LabPlace.UNKNOWN
                }
            }
        }
}

public object Labs {
    /** No count of anything in the blood comes near it: more is a slip of the finger. */
    public const val MOST: Double = 1e9

    /**
     * The number that was typed, or null. With a [comma] for decimals, as in Portuguese, dots that part groups of three part thousands ("250.000"
     * platelets), and any other single dot is a decimal mark ("5.6", "0.500"). Where the dot is the mark, commas part thousands in the same way.
     */
    public fun number(text: String, comma: Boolean): Double? {
        val typed = text.trim()
        if (typed.isEmpty()) return null
        val mark = if (comma) ',' else '.'
        val group = if (comma) '.' else ','
        val grouped = Regex("[1-9]\\d{0,2}(\\$group\\d{3})+(\\$mark\\d+)?")
        val plain = Regex("\\d+([.,]\\d*)?|[.,]\\d+")
        val read = when {
            grouped.matches(typed) -> typed.replace(group.toString(), "").replace(mark, '.')
            plain.matches(typed) -> typed.replace(',', '.')
            else -> return null
        }
        return read.toDoubleOrNull()?.takeIf { it <= MOST }
    }

    /** A saved number as text for its field: every digit of it, no thousands mark, so that [number] reads the same one back. */
    public fun typed(value: Double, comma: Boolean): String =
        java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString().let { if (comma) it.replace('.', ',') else it }

    /** Each test in each unit, its results oldest first; the series with the newest result first. */
    public fun series(all: List<LabResult>): List<List<LabResult>> =
        all.sortedWith(compareBy({ it.day }, { it.id })).groupBy { it.series }.values.sortedByDescending { it.last().day }

    /** What the last result of the same test said of unit and reference, which the next one of it usually repeats. */
    public fun lastOf(all: List<LabResult>, marker: String, name: String): LabResult? {
        val test = marker.ifEmpty { "=" + name.trim().lowercase() }
        return all.filter { it.test == test }.maxWithOrNull(compareBy({ it.day }, { it.id }))
    }
}
