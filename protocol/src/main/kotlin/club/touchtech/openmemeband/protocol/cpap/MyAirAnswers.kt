package club.touchtech.openmemeband.protocol.cpap

import club.touchtech.openmemeband.protocol.mifitness.Json
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

/** Why an answer of myAir has no nights in it. */
public enum class MyAirFault {
    /** The sign-in no longer holds. */
    STALE,

    /** The account isn't ready: no CPAP in it, or something myAir still waits for the person to do there. */
    UNFINISHED,

    /** myAir is down, for maintenance most of the time. */
    DOWN,

    /** This server doesn't know the two newest fields of a night's record, and refuses the whole question for them. */
    NEW_FIELDS,

    /** Not an answer this version can read. */
    UNREADABLE,
}

/**
 * [until]: when myAir says that it will be back, Unix seconds. [word]: what myAir calls what went wrong, such as "badRequest invalidHeaders", for
 * whoever has to repair this. Holds nothing else of the answer, which can be about the person.
 */
public class MyAirException(public val fault: MyAirFault, public val until: Long? = null, public val word: String? = null) : Exception("myAir: $fault")

/**
 * Reads what myAir's server answers. The shape of the answers comes from resmed_myair_sensors (MIT, see NOTICE), which asks the same
 * questions; ResMed publishes none of it.
 */
public object MyAirAnswers {
    /** The two fields that not every server knows. */
    public val NEW_FIELDS: List<String> = listOf("apneaIndex", "hypopneaIndex")

    /** An event takes at least 10 s, so more than this in an hour is no count of them. */
    private const val MOST_AN_HOUR = 360.0
    private const val MOST_MINUTES = 25 * 60.0
    private const val DAY_S = 86_400.0

    private val WORD = Regex("[A-Za-z0-9_]{1,40}")
    private val UNKNOWN_FIELD = Regex("^Validation error of type FieldUndefined: Field '(\\w+)' in type ")

    /** The nights in the answer to the question for the sleep records: the summary of each, without its events. */
    public fun records(text: String): List<CpapNight> {
        val records = patient(text)["sleepRecords"] ?: throw MyAirException(MyAirFault.STALE)
        val items = (records as? Map<*, *> ?: unreadable())["items"] ?: throw MyAirException(MyAirFault.STALE)
        return nights(items, "startDate") { evening, it ->
            CpapNight(
                evening,
                usageMinutes = number(it["totalUsage"], MOST_MINUTES)?.toInt(),
                ahi = number(it["ahi"], MOST_AN_HOUR),
                apneas = number(it["apneaIndex"], MOST_AN_HOUR),
                hypopneas = number(it["hypopneaIndex"], MOST_AN_HOUR),
                leak = number(it["leakPercentile"], 500.0),
                maskTimes = whole(it["maskPairCount"], 1_000.0),
                score = whole(it["sleepScore"], 100.0),
                usageScore = whole(it["usageScore"], 100.0),
                leakScore = whole(it["leakScore"], 100.0),
                ahiScore = whole(it["ahiScore"], 100.0),
                maskScore = whole(it["maskScore"], 100.0),
            )
        }
    }

    /** The nights in the answer to the question for the timelines: every event of each. */
    public fun timelines(text: String): List<CpapNight> = nights(patient(text)["dailyTherapyData"] ?: return emptyList(), "date") { evening, it ->
        CpapNight(
            evening,
            usageMinutes = number(it["totalUsageHours"], MOST_MINUTES / 60)?.let { hours -> (hours * 60).roundToInt() },
            ahi = number(it["ahi"], MOST_AN_HOUR),
            apneaSeconds = whole(it["totalSecondsInApnea"], DAY_S),
            breathing = (it["respiratoryEvents"] as? List<*>)?.mapNotNull { event -> (event as? Map<*, *>)?.let(::breathing) }?.sortedBy { it.time ?: Long.MAX_VALUE },
            machine = (it["therapyStatusEvents"] as? List<*>)?.mapNotNull { event -> (event as? Map<*, *>)?.let(::moment) }?.sortedBy { it.time },
        )
    }

    /** The first CPAP of the account. Null when it has none. */
    public fun machine(text: String): CpapMachine? = ((patient(text)["fgDevices"] as? List<*>)?.firstOrNull() as? Map<*, *>)
        ?.let { CpapMachine(it["localizedName"] as? String, time(it["lastSleepDataReportTime"])) }

    private fun nights(items: Any, date: String, read: (LocalDate, Map<*, *>) -> CpapNight): List<CpapNight> =
        (items as? List<*> ?: unreadable()).filterIsInstance<Map<*, *>>().mapNotNull { item ->
            val evening = (item[date] as? String)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            evening?.let { read(it, item) }
        }

    /** [raw], if it is a name that a programmer gave to something. Of an answer, only this may go to a log: a text, an address or a token isn't one. */
    public fun word(raw: Any?): String? = (raw as? String)?.takeIf { it.matches(WORD) }

    /** The part of the answer about the person, when there is one and nothing went wrong. */
    private fun patient(text: String): Map<*, *> {
        val answer = Json.obj(text) ?: unreadable()
        (answer["errors"] as? List<*>)?.takeIf { it.isNotEmpty() }?.let { throw fault(it) }
        if ("data" !in answer) unreadable()
        return (answer["data"] as? Map<*, *>)?.get("getPatientWrapper") as? Map<*, *> ?: throw MyAirException(MyAirFault.STALE)
    }

    private fun fault(errors: List<*>): MyAirException {
        val all = errors.filterIsInstance<Map<*, *>>()
        if (all.size == errors.size && all.all { unknownField(it) in NEW_FIELDS }) return MyAirException(MyAirFault.NEW_FIELDS)
        val first = all.firstOrNull()
        val info = first?.get("errorInfo") as? Map<*, *>
        val type = info?.get("errorType") ?: first?.get("errorType")
        val code = info?.get("errorCode")
        val outage = (info?.get("additionalInfo") as? Map<*, *>)?.get("serverOutage") as? Map<*, *>
        val fault = when (type) {
            "unauthorized", "UnauthorizedException" -> MyAirFault.STALE
            "badRequest" -> if (code == "onboardingFlowInProgress" || code == "equipmentNotAssigned") MyAirFault.UNFINISHED else MyAirFault.UNREADABLE
            "serviceUnavailable" -> MyAirFault.DOWN
            else -> MyAirFault.UNREADABLE
        }
        val words = listOf(type, code, all.firstNotNullOfOrNull(::unknownField)).mapNotNull(::word)
        return MyAirException(fault, (outage?.get("endTime") as? Double)?.toLong().takeIf { fault == MyAirFault.DOWN }, words.joinToString(" ").ifEmpty { null })
    }

    /** The field that was asked for and that this server doesn't know, when this is what the error is about. */
    private fun unknownField(error: Map<*, *>): String? =
        (error["message"] as? String)?.takeIf { error["errorType"] == "ValidationError" }?.let(UNKNOWN_FIELD::find)?.groupValues?.get(1)

    /** Of the start, the end and the length, two give the third. An end before its start isn't one. */
    private fun breathing(event: Map<*, *>): BreathingEvent {
        val said = whole(event["durationSeconds"], DAY_S)
        val began = time(event["startDate"])
        val ended = time(event["endDate"])?.takeIf { began == null || it >= began }
        return BreathingEvent(
            name = event["eventType"] as? String ?: "",
            start = began ?: if (ended != null && said != null) ended - said else null,
            end = ended ?: if (began != null && said != null) began + said else null,
            seconds = said ?: if (began != null && ended != null) (ended - began).toInt() else null,
        )
    }

    private fun moment(event: Map<*, *>): MachineEvent? = time(event["date"])?.let { MachineEvent(event["eventType"] as? String ?: "", it) }

    private fun time(raw: Any?): Long? = try {
        (raw as? String)?.let { OffsetDateTime.parse(it).toEpochSecond() }
    } catch (_: DateTimeParseException) {
        null
    }

    private fun number(raw: Any?, most: Double): Double? = (raw as? Double ?: (raw as? String)?.toDoubleOrNull())?.takeIf { it in 0.0..most }

    private fun whole(raw: Any?, most: Double): Int? = number(raw, most)?.takeIf { it % 1 == 0.0 }?.toInt()

    private fun unreadable(): Nothing = throw MyAirException(MyAirFault.UNREADABLE)
}
