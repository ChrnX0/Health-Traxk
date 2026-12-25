package club.touchtech.openmemeband.health

import android.os.Parcel
import androidx.health.connect.client.records.Record
import java.lang.reflect.InvocationTargetException

/**
 * What Health Connect refuses for its size: a record of over 1 MB, and a call of over 5 MB. Google's made-up one takes anything, so this weighs
 * records and says no with Android's own classes, and fails as the library does. For tests on Android 17.
 */
internal object AndroidLimits {
    private const val HEALTH = "android.health.connect"
    private const val LIBRARY = "androidx.health.connect.client.impl.platform"

    private val limiter = Class.forName("$HEALTH.ratelimiter.RateLimiter").getConstructor().newInstance()

    /** How many bytes [record] is when an app hands it to Health Connect. */
    fun weigh(record: Record): Long {
        val platform = Class.forName("$LIBRARY.records.RecordConvertersKt").getMethod("toPlatformRecord", Record::class.java)(null, record)
        val internal = platform.javaClass.getMethod("toRecordInternal")(platform)
        val type = Class.forName("$HEALTH.internal.datatypes.RecordInternal")
        val parcel = Parcel.obtain()
        try {
            parcel.writeInt(type.getMethod("getRecordType")(internal) as Int)
            type.getMethod("writeToParcel", Parcel::class.java)(internal, parcel)
            return parcel.dataSize().toLong()
        } finally {
            parcel.recycle()
        }
    }

    /** Fails when Android would refuse [records] in one call. */
    fun check(records: List<Record>) {
        val sizes = records.map(::weigh)
        sizes.forEach { ask("checkMaxRecordMemoryUsage", it) }
        ask("checkMaxChunkMemoryUsage", sizes.sum())
    }

    private fun ask(question: String, bytes: Long) {
        try {
            limiter.javaClass.getMethod(question, Long::class.java)(limiter, bytes)
        } catch (refused: InvocationTargetException) {
            val cause = refused.targetException
            throw Class.forName("$LIBRARY.ExceptionConverterKt").methods.single { it.name == "toKtException" }(null, cause) as Exception
        }
    }
}
