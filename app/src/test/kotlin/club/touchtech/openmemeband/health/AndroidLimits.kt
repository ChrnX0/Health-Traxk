package club.touchtech.openmemeband.health

import android.os.Parcel
import androidx.health.connect.client.records.Record
import java.lang.reflect.InvocationTargetException

/**
 * What Health Connect refuses: a record of over 1 MB, a call of over 5 MB, and more than so many calls in a quarter of an hour. Google's made-up one
 * takes anything, so this weighs records, counts calls and says no with Android's own classes, and fails as the library does. For tests on Android 17.
 */
internal object AndroidLimits {
    private const val HEALTH = "android.health.connect"
    private const val LIBRARY = "androidx.health.connect.client.impl.platform"

    // As android.health.connect.ratelimiter.RateLimiter.QuotaCategory has them.
    private const val READ = 2
    private const val WRITE = 3

    /** Any number: Android counts for each app apart. */
    private const val APP = 10_001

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

    /** Fails when Android would refuse a record of so many [bytes]. */
    fun checkRecord(bytes: Long) = ask("checkMaxRecordMemoryUsage", bytes)

    /** Fails when Android would refuse [records] in one call. */
    fun check(records: List<Record>) {
        val sizes = records.map(::weigh)
        sizes.forEach(::checkRecord)
        ask("checkMaxChunkMemoryUsage", sizes.sum())
    }

    /** Counts one more call, and fails when Android would refuse it for coming too soon. By [android.os.SystemClock] it gives them back little by little. */
    fun count(writes: Boolean, inFront: Boolean = true) = ask("tryAcquireApiCallQuota", APP, if (writes) WRITE else READ, inFront)

    /** Forgets the calls counted so far. */
    fun forget() = ask("clearCache")

    private fun ask(question: String, vararg with: Any) {
        val types = with.map { it::class.javaPrimitiveType }.toTypedArray()
        try {
            limiter.javaClass.getMethod(question, *types)(limiter, *with)
        } catch (refused: InvocationTargetException) {
            val cause = refused.targetException
            throw Class.forName("$LIBRARY.ExceptionConverterKt").methods.single { it.name == "toKtException" }(null, cause) as Exception
        }
    }
}
