package club.touchtech.openmemeband.protocol.activity

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter
import java.time.ZonedDateTime

/** Messages about a workout running on the band, for phone-assisted GPS (spec-activity-sleep-workouts.md §7). */
public sealed interface WorkoutMessage {
    /** 8/30: the band wants the phone's location for an outdoor workout. */
    public data class Open(val sport: Int, val versions: List<Int>, val mainSport: Int?) : WorkoutMessage

    /** 8/26: 0 started, 1 paused, 2 resumed, 3 finished. [fileIds] are meant for "finished", and firmware 3.2.7 leaves them out there too. */
    public data class Status(val time: Long?, val sport: Int?, val status: Int?, val fileIds: List<ActivityFileId>) : WorkoutMessage {
        val started: Boolean get() = status == 0
        val finished: Boolean get() = status == 3
    }

    /** 8/50: live stats, about once a second while a workout runs. */
    public data class Stats(
        val heartRate: Int?,
        val calories: Int?,
        val steps: Int?,
        val distanceM: Int?,
        val raw: LiveRaw = LiveRaw(),
    ) : WorkoutMessage

    /** 8/26 the other way: what the band makes of an order of the phone, one of the `ORDER_` codes of [LiveWorkout]. */
    public data class Answer(
        val code: Int,
        /** The numbers of the fields with results of its own that the band sent along, for the diagnostic report. */
        val results: Set<Int> = emptySet(),
    ) : WorkoutMessage

    /** 8/29: what the band says is running. [sport] is null when nothing is. */
    public data class Running(val sport: Int?, val paused: Boolean, val usesGps: Boolean?, val byPhone: Boolean) : WorkoutMessage
}

/** What the phone can order in 8/26. The band obeys the last three only in a workout the phone started. */
public enum class WorkoutOrder(internal val code: Int) { START(0), PAUSE(1), RESUME(2), FINISH(3) }

/** What 8/49 tells the wrist. In a workout the phone started the band shows these, not its own readings. */
public data class PhoneNumbers(
    val seconds: Int,
    val heartRate: Int? = null,
    val calories: Int? = null,
    val distanceM: Int? = null,
    val paceSeconds: Int? = null,
    val averagePaceSeconds: Int? = null,
    val steps: Int? = null,
    val strideCm: Int? = null,
    val cadence: Int? = null,
    /** How long the kilometre just finished took: the band announces it. Only in the first message after it. */
    val kilometreSeconds: Int? = null,
)

/**
 * The rest of 8/50, exactly as sent: no Band 10 has been seen sending it, and the units are guesses. Show one
 * only once [LiveSession] has checked it against what the distance and the steps say.
 */
public data class LiveRaw(
    val stride: Int? = null,
    val revolutions: Int? = null,
    val cadence: Int? = null,
    val runningStyle: Int? = null,
    val impact: Int? = null,
    val groundContact: Int? = null,
    val airTime: Int? = null,
    val contactAirRatio: Int? = null,
    val pace: Int? = null,
    val speed: Float? = null,
    /** The numbers of all the other fields in the message, unknown ones too, for the diagnostic report. */
    val fields: Set<Int> = emptySet(),
)

/** One phone fix for 8/48. Leave out what the phone doesn't know. */
public data class PhoneFix(
    val time: Long,
    val lat: Double,
    val lon: Double,
    val altitudeM: Double? = null,
    val speedMs: Float? = null,
    val bearing: Float? = null,
    val accuracyM: Float? = null,
    val verticalAccuracyM: Float? = null,
)

public object LiveWorkout {
    public const val SUB_STATUS: Int = 26
    public const val SUB_ASK: Int = 29
    public const val SUB_OPEN: Int = 30
    public const val SUB_LOCATION: Int = 48
    public const val SUB_NUMBERS: Int = 49
    public const val SUB_STATS: Int = 50

    /** The version Mi Fitness writes in its orders. */
    private const val ORDER_VERSION = 3
    private const val QUARTER_HOUR = 15 * 60
    private const val U8 = 0xFF
    private const val U16 = 0xFFFF

    /** The fields of 8/50 seen on a real band. */
    private val CONFIRMED = setOf(1, 2, 3, 4)

    public const val ORDER_DONE: Int = 0

    /** A workout runs, but it wasn't the phone that started it. */
    public const val ORDER_NOT_FROM_PHONE: Int = 1
    public const val ORDER_NONE_RUNNING: Int = 2
    public const val ORDER_NO_SUCH_SPORT: Int = 4

    /** The sports it begins when told to; read in the program of 3.2.7. For any other it says [ORDER_NO_SUCH_SPORT]. */
    public val SPORTS: Set<Int> = listOf(
        1..9, 11..16, 100..115, 200..207, 300..333, 399..399, 400..412, 499..499, 500..511, 600..627, 700..710, 800..812, 900..904, 10_000..10_002,
    ).flatten().toSet()

    public const val CODE_OK: Int = 0
    public const val CODE_BUSY: Int = 1
    public const val CODE_NO_PERMISSION: Int = 3
    public const val CODE_LOW_ACCURACY: Int = 5

    public const val ACCURACY_LOW: Int = 0
    public const val ACCURACY_MEDIUM: Int = 1
    public const val ACCURACY_HIGH: Int = 2
    public const val ACCURACY_UNKNOWN: Int = 10

    /** The protocol version we pick from the band's offer: 2 when offered, else the highest. */
    public fun pickVersion(offered: List<Int>): Int = if (offered.isEmpty() || 2 in offered) 2 else offered.max()

    /** 8/30 answer. */
    public fun openReply(code: Int, version: Int, accuracy: Int): ByteArray = health(
        SUB_OPEN,
        ProtoWriter().message(26, ProtoWriter().uint(1, code).uint(2, version).uint(3, accuracy)),
    )

    /** 8/48: one location fix. */
    public fun location(fix: PhoneFix, accuracyLevel: Int = ACCURACY_HIGH): ByteArray {
        val w = ProtoWriter().uint(1, accuracyLevel).uint(2, fix.time).double(3, fix.lon).double(4, fix.lat)
        fix.altitudeM?.let { w.double(5, it) }
        fix.speedMs?.let { w.float(6, it) }
        fix.bearing?.let { w.float(7, it) }
        fix.accuracyM?.let { w.float(8, it) }
        fix.verticalAccuracyM?.let { w.float(9, it) }
        return health(SUB_LOCATION, ProtoWriter().message(40, w))
    }

    /** 8/26: [order] for [sport], given [at] this moment. The same fields as Mi Fitness sends. */
    public fun order(order: WorkoutOrder, sport: Int, at: ZonedDateTime): ByteArray {
        val zone = ProtoWriter().sint(1, at.offset.totalSeconds / QUARTER_HOUR)
        val request = ProtoWriter().uint(1, at.toEpochSecond()).message(2, zone).uint(3, sport).uint(4, order.code).uint(6, ORDER_VERSION)
        return health(SUB_STATUS, ProtoWriter().message(20, request))
    }

    /** 8/29: asks what is running. */
    public fun ask(): ByteArray = ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, SUB_ASK).toByteArray()

    /**
     * 8/49: what the wrist is to show. The band refuses a message without the first three, and one with a number that
     * doesn't fit its field; it draws a nought as "--".
     */
    public fun numbers(n: PhoneNumbers): ByteArray {
        val w = ProtoWriter().uint(1, n.seconds).uint(2, (n.heartRate ?: 0).coerceIn(0, U8)).uint(3, (n.calories ?: 0).coerceIn(0, U16))
        val rest = listOf(4 to n.distanceM, 5 to n.paceSeconds, 6 to n.averagePaceSeconds, 7 to n.steps, 8 to n.strideCm, 9 to n.cadence)
        // Distance and steps have a whole number to themselves; the band keeps the others in two bytes.
        rest.forEach { (field, value) -> if (value != null) w.uint(field, value.coerceIn(0, if (field == 4 || field == 7) Int.MAX_VALUE else U16)) }
        // The time it took and its pace, which are the same for exactly one kilometre.
        n.kilometreSeconds?.let { w.uint(12, it).uint(13, it) }
        return health(SUB_NUMBERS, ProtoWriter().message(41, w))
    }

    private fun health(subtype: Int, body: ProtoWriter) =
        ProtoWriter().uint(1, ActivitySync.TYPE).uint(2, subtype).message(ActivitySync.F_HEALTH, body).toByteArray()

    internal fun parse(subtype: Int, cmd: ProtoMessage): WorkoutMessage? {
        val h = cmd.message(ActivitySync.F_HEALTH) ?: return null
        return when (subtype) {
            SUB_OPEN -> h.message(25)?.let { WorkoutMessage.Open(sport = it.int(1) ?: 0, versions = it.ints(2), mainSport = it.int(3)) }
            SUB_STATUS -> h.message(20)?.let { s ->
                val ids = s.bytes(5)?.takeIf { it.size % ActivityFileId.SIZE == 0 }?.let(ActivityFileId::parseList).orEmpty()
                WorkoutMessage.Status(time = s.uint(1), sport = s.int(3), status = s.int(4), fileIds = ids)
            } ?: h.message(21)?.let { a ->
                a.int(1)?.let { WorkoutMessage.Answer(code = it, results = a.message(7)?.fieldNumbers.orEmpty()) }
            }
            SUB_ASK -> h.message(24)?.let {
                WorkoutMessage.Running(
                    sport = it.int(1)?.takeIf { sport -> sport != 0 }, paused = it.bool(5) ?: false,
                    usesGps = it.bool(6)?.not(), byPhone = it.bool(8) ?: false,
                )
            }
            SUB_STATS -> h.message(42)?.let {
                WorkoutMessage.Stats(
                    heartRate = it.int(1)?.takeIf { hr -> hr in 25..250 }, calories = it.int(2), steps = it.int(3), distanceM = it.int(4),
                    raw = LiveRaw(
                        stride = it.int(6), revolutions = it.int(7), cadence = it.int(8), runningStyle = it.int(9), impact = it.int(10),
                        groundContact = it.int(11), airTime = it.int(12), contactAirRatio = it.int(13), pace = it.int(14),
                        speed = it.float(15)?.takeIf { v -> v.isFinite() }, fields = it.fieldNumbers - CONFIRMED,
                    ),
                )
            }
            else -> null
        }
    }
}
