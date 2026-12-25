package club.touchtech.openmemeband.protocol.rules

/**
 * The calls that ring at one time, and which of them the wrist shows: it has room for one.
 *
 * The phone's own is told in two steps, first without its number and then with it. The call of another app comes with that app's
 * notice, known by its key. An app may also have Android know that it rings, and then the phone tells of the same call once more,
 * without a number and without saying whose it is.
 *
 * The hours are of a clock that never goes back, in milliseconds. [A] is what can be done with the call of an app.
 */
public class RingingCalls<A : Any> {
    /** One call, the same object from its first ring to the last. */
    public class Call<A : Any> internal constructor(
        /** The key of the notice it came with, null for the phone's own. */
        public val key: String?,
        internal var from: Long,
        internal val until: Long,
    ) {
        /** Null for the phone's own. */
        public var app: A? = null
            internal set

        /** Who calls, where that is known. */
        public var name: String? = null
            internal set

        /** Only the phone's own has one, and not when the caller hides it. */
        public var number: String? = null
            internal set

        /** The phone rings, without a number, along with an app: it is that app's call, told twice. */
        public var ofAnApp: Boolean = false
            internal set

        internal var passes: Boolean? = null

        internal fun rings(now: Long) = now in from until until

        internal fun isFrom(who: String?) {
            // Held back by the rules without a name, it may pass with it.
            if (who != name && passes == false) passes = null
            name = who
        }
    }

    private var own: Call<A>? = null

    /** By key, the one that began last at the end. */
    private val apps = LinkedHashMap<String, Call<A>>()

    /** The keys of the notices that said they ring. */
    public val keys: Set<String> get() = apps.keys.toSet()

    /** The phone says that it rings. It says so again when it may tell the [number], and [name] is whose number that is. */
    public fun phoneRings(number: String?, name: String?, now: Long) {
        val known = own
        if (known != null && (number == null || number == known.number)) return
        val call = known?.takeIf { it.number == null } ?: Call<A>(null, now + HOLD_MS, Long.MAX_VALUE).also { own = it }
        if (number == null) {
            call.ofAnApp = apps.values.any { now < it.until }
        } else {
            call.number = number
            call.from = now
            call.isFrom(name)
        }
    }

    /** The phone's own was answered, or is over. */
    public fun phoneStops(now: Long) {
        // An app that only tells who is calling keeps its notice a moment longer than the call it was about.
        if (own?.number != null) apps.values.forEach { it.from = maxOf(it.from, now + HOLD_MS) }
        own = null
    }

    /** The notice [key] of an app says that [name] calls, and was posted at [since]. */
    public fun appRings(key: String, app: A, name: String?, since: Long) {
        // The next call of an app comes under the same key.
        val call = apps[key]?.takeIf { since < it.until } ?: Call<A>(key, since, since + LONGEST_MS).also { apps.remove(key); apps[key] = it }
        call.app = app
        call.isFrom(name)
        own?.let { if (it.number == null && since < call.until) it.ofAnApp = true }
    }

    /** The notice [key] is gone, or no longer says that it rings. */
    public fun appStops(key: String) {
        apps.remove(key)
    }

    /**
     * The call that the wrist shows by now: the phone's own first, then the app's that began last, if it is to show those too. Whether
     * the user's rules let it through, [passes], is asked once for each, when its turn comes.
     */
    public fun front(now: Long, withApps: Boolean, passes: (Call<A>) -> Boolean): Call<A>? {
        fun shows(call: Call<A>) = call.rings(now) && (call.passes ?: passes(call).also { call.passes = it })
        val phone = own
        if (phone?.number != null && shows(phone)) return phone
        if (withApps) apps.values.toList().asReversed().firstOrNull(::shows)?.let { return it }
        return phone?.takeIf { it.number == null && !it.ofAnApp && shows(it) }
    }

    /** When [front] may say something else with nothing new told, or null. */
    public fun changesAt(now: Long): Long? =
        (apps.values + listOfNotNull(own)).flatMap { listOf(it.from, it.until) }.filter { it > now && it != Long.MAX_VALUE }.minOrNull()

    public companion object {
        /** The phone's number, or the app that has it ring, come well within this time. */
        public const val HOLD_MS: Long = 1_000

        /** No phone rings for longer. The notice of an app that died may stay. */
        public const val LONGEST_MS: Long = 120_000
    }
}
