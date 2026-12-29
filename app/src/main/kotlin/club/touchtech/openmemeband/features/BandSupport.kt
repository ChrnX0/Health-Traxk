package club.touchtech.openmemeband.features

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.features.SettingKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * What the saved band has answered before, kept per band (by Bluetooth address) so a feature it
 * doesn't offer stays hidden from the first frame, even before it's connected. A feature counts as
 * offered once the band has answered its read, and as not offered once it said no, or stayed
 * silent without ever having answered. Silence never undoes an earlier answer: a busy band can stay
 * quiet for a while after login. Every connection still asks once, so a band that answers later
 * shows the feature from then on.
 */
class BandSupport(
    context: Context,
    scope: CoroutineScope,
    address: Flow<String?>,
    model: Flow<String?>,
    /** Told about every answer, repeated or not. */
    private val onAnswer: (key: String, offered: Boolean) -> Unit = { _, _ -> },
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val _known = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    @Volatile private var band: String? = null

    @Volatile private var bandModel: String? = null

    /** Features this band's model never offers: hidden, and never asked for. */
    fun never(key: String): Boolean = neverFor(bandModel).contains(key)

    /** Feature key → true (offered) or false (refused) for the saved band; missing means never answered. */
    val known: StateFlow<Map<String, Boolean>> = _known.asStateFlow()

    private val read = CompletableDeferred<Unit>()

    /** Returns once [known] tells of the saved band, or never will. When the app has just started it is empty, as for a band that never answered. */
    suspend fun bandRead() = read.await()

    init {
        scope.launch {
            try {
                // Together, so what one model never offers isn't left behind when another band takes its place.
                combine(address, model, ::Pair).distinctUntilChanged().collect { (a, m) ->
                    band = a
                    bandModel = m
                    _known.value = (if (a == null) emptyMap() else load(a)) + neverFor(m).associateWith { false } + UNTOLD.of(m).associateWith { true }
                    read.complete(Unit)
                }
            } finally {
                read.complete(Unit) // the settings can't be read
            }
        }
    }

    /** Stores what the band just said about [key]. Logs the feature and the answer only. */
    fun record(key: String, offered: Boolean) {
        onAnswer(key, offered)
        if (never(key)) return
        val a = band ?: return
        if (_known.value[key] == offered) return
        _known.value = _known.value + (key to offered)
        prefs.edit { putBoolean(prefix(a) + key, offered) }
        LogBook.i("Remembered for this band: $key ${if (offered) "offered" else "refused"}")
    }

    private fun load(a: String): Map<String, Boolean> {
        val p = prefix(a)
        return prefs.all.entries.mapNotNull { (k, v) -> if (k.startsWith(p) && v is Boolean) k.removePrefix(p) to v else null }.toMap()
    }

    private fun prefix(a: String) = "${a.uppercase()}|"

    fun report(): List<String> = listOf(
        "Remembered for this band: " + _known.value.entries.sortedBy { it.key }
            .joinToString { "${it.key} ${if (it.value) "yes" else "no"}" }.ifEmpty { "nothing yet" },
    )

    companion object {
        private const val PREFS = "band_support"
        const val SOS = "sos"
        const val CAMERA_REMOTE = "camera_remote"

        /** Showing the night the phone sends back to it. */
        const val SLEEP_BACK = "sleep_back"

        /** Saying on the wrist that it noticed an irregular rhythm. */
        const val RHYTHM_NOTICE = "rhythm_notice"

        /** Telling the phone that it came off the wrist. */
        const val OFF_WRIST = "off_wrist"

        /** Having the phone's starred contacts as its favourites. */
        const val FAVOURITES = "favourite_contacts"

        /** Taking pictures of its own screen, for the phone to fetch. */
        const val SCREENSHOTS = "screenshots"

        /** Having the Settings menu that the app knows, line by line (docs/protocol/spec-band-menu.md). */
        const val OWN_MENU = "own_menu"

        /** Locking by having a PIN, which the phone may give it, change and take away ([BandPins]). Any other band has a switch for that. */
        const val PIN = "pin"

        /** Having cards for the phone's notices that change in place, each renewed without vibrating ([LiveNotices]). On any other band a renewal could be one more notice. */
        const val LIVE_NOTICES = "live_notices"

        fun setting(kind: SettingKind): String = "setting_" + kind.name.lowercase()

        /** False for what a change to [key] did to a band, as far as it is [known], and nothing sent to it would undo: a switch can take a [PIN] away and has none to give back. */
        fun putsBack(key: String, known: Map<String, Boolean>): Boolean = known[PIN] != true || key != setting(SettingKind.OFF_WRIST_LOCK)

        /**
         * Per model, what the band refuses or never answers (Band 10, fw 3.2.7, tested 2026-11-28):
         * always-on display is refused, raise to wake and sleep mode go unanswered, and there's no
         * SOS. Set AOD on the band itself. Its Camera app is there, but has no setting to ask about. By its program, it shows nothing of a night the phone sends it, nor of
         * an irregular rhythm it noticed, and never tells that it came off the wrist. It also has no favourite contacts and no pictures of
         * its screen, and always lists the same 160 workouts, whatever list it is sent.
         */
        private val NEVER: Map<String, Set<String>> = mapOf(
            "M2459" to setOf(
                setting(SettingKind.ALWAYS_ON_DISPLAY),
                setting(SettingKind.RAISE_TO_WAKE),
                setting(SettingKind.SLEEP_MODE),
                setting(SettingKind.WORKOUT_LIST),
                SOS,
                CAMERA_REMOTE,
                SLEEP_BACK,
                RHYTHM_NOTICE,
                OFF_WRIST,
                FAVOURITES,
                SCREENSHOTS,
            ),
        )

        /** Per model, what the band has and no answer of its will ever tell. By the program of a Band 10, fw 3.2.7: not yet seen on one. */
        private val UNTOLD: Map<String, Set<String>> = mapOf("M2459" to setOf(BandSettingsSync.IRREGULAR_RHYTHM, OWN_MENU, PIN, LIVE_NOTICES))

        /** A Band 10 is "Xiaomi Smart Band 10 1A2B"; Pro and other names say nothing we know. */
        private val BAND_10 = Regex("Xiaomi Smart Band 10( [0-9A-Fa-f]{4})?")

        /** The model behind a paired name. With no band yet, the one this app is made for. */
        fun modelFromName(name: String?, noBand: Boolean): String? = when {
            noBand -> "M2459"
            name != null && BAND_10.matches(name.trim()) -> "M2459"
            else -> null
        }

        fun neverFor(model: String?): Set<String> = NEVER.of(model)

        private fun Map<String, Set<String>>.of(model: String?): Set<String> {
            val m = model?.trim().orEmpty()
            return entries.firstOrNull { m.startsWith(it.key) }?.value.orEmpty()
        }
    }
}
