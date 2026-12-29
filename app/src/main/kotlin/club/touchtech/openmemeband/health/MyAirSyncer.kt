package club.touchtech.openmemeband.health

import android.content.Context
import androidx.core.content.edit
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.protocol.cpap.BreathingEvent
import club.touchtech.openmemeband.protocol.cpap.CpapMachine
import club.touchtech.openmemeband.protocol.cpap.fits
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What came of an email and a password, or of a code. */
internal sealed interface MyAirEntry {
    /** In: the nights are on their way. */
    data object In : MyAirEntry

    /** The email and the password are right, and a code went to that email. All of it waits here, in memory only, for [MyAirSyncer.confirm]. */
    class Code(val email: String, val password: String, val step: SignIn.Code) : MyAirEntry

    class No(val trouble: MyAirTrouble, val until: Long? = null) : MyAirEntry
}

/**
 * Reads the nights of the CPAP out of the person's myAir account, once they sign in here. With nobody signed in it never asks anything of
 * anyone, and what goes wrong stays here, for its own page to tell: the band, the history and the reminders wait for none of it.
 */
internal class MyAirSyncer(
    private val context: Context,
    private val store: HealthStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Instant = Instant::now,
    private val client: (handset: String) -> MyAirClient = { MyAirClient(it) },
) {
    data class State(
        val signedIn: Boolean = false,
        /** Null also until the vault is open. */
        val email: String? = null,
        val running: Boolean = false,
        /** What stood in the way of the last reading. */
        val trouble: MyAirTrouble? = null,
        /** When a maintenance ends, Unix seconds. */
        val until: Long? = null,
        /** When the last nights were last read, Unix seconds. */
        val readAt: Long? = null,
        val machine: CpapMachine? = null,
        /** There are nights from before the last ones still to read. */
        val older: Boolean = false,
    )

    private val prefs = context.getSharedPreferences("myair", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(if (MyAirVault.holds(context)) remembered() else State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Told when a night of the CPAP goes with a sleep that the band recorded. Given by the feature hub, which remembers what has shown to work. */
    var onProof: () -> Unit = {}

    @Volatile private var account: MyAirVault.Account? = null

    /** The sign-in in use. It holds for an hour or so, and is never written down. */
    @Volatile private var session: MyAirSession? = null
    private var reading: Job? = null

    /** Somebody opened the app before the vault was open. */
    @Volatile private var opened = false

    private fun remembered() = State(
        signedIn = true,
        trouble = prefs.getString(TROUBLE, null)?.let { name -> MyAirTrouble.entries.firstOrNull { it.name == name } },
        until = long(UNTIL),
        readAt = long(READ_AT),
        machine = if (prefs.contains(MACHINE) || prefs.contains(SENT)) CpapMachine(prefs.getString(MACHINE, null), long(SENT)) else null,
        older = prefs.contains(OLDER_TO),
    )

    private fun long(key: String): Long? = if (prefs.contains(key)) prefs.getLong(key, 0) else null

    // --- the account ---

    /** Opens the vault, if there is an account in it, and reads if it's time to. */
    fun start() {
        if (!_state.value.signedIn) return
        scope.launch {
            val kept = withContext(io) { MyAirVault.open(context) }
            synchronized(this@MyAirSyncer) {
                if (!_state.value.signedIn || account != null) return@launch
                account = kept
                _state.update { if (kept != null) it.copy(email = kept.email) else it.copy(trouble = MyAirTrouble.NOT_KEPT) }
            }
            readIfDue(opened)
        }
    }

    /** With an [email] and a [password] as the person typed them. If the account wants a code, it is on its way when this returns. */
    suspend fun signIn(email: String, password: String): MyAirEntry = entering {
        val who = email.trim()
        val before = account?.takeIf { mark(it.email) == mark(who) }
        val another = prefs.getString(OWNER, null).let { it != null && it != mark(who) } && store.newestCpap() != null
        if (another) throw MyAirError(MyAirTrouble.ANOTHER)
        when (val answer = client().signIn(who, password, before?.device)) {
            is SignIn.Done -> take(who, password, answer.session)
            is SignIn.Code -> {
                client().sendCode(answer)
                MyAirEntry.Code(who, password, answer)
            }
        }
    }

    /** With the account that is here, for when myAir wants a code that only the person can read. */
    suspend fun signInAgain(): MyAirEntry = account?.let { signIn(it.email, it.password) } ?: MyAirEntry.No(MyAirTrouble.NOT_KEPT)

    /** Has another code sent. The one before is no good any more. */
    suspend fun another(code: MyAirEntry.Code): MyAirEntry = signIn(code.email, code.password)

    suspend fun confirm(code: MyAirEntry.Code, typed: String): MyAirEntry = entering { take(code.email, code.password, client().confirm(code.step, typed)) }

    private suspend fun entering(step: suspend () -> MyAirEntry): MyAirEntry = withContext(io) {
        try {
            step()
        } catch (e: CancellationException) {
            throw e
        } catch (e: MyAirError) {
            LogBook.w("myAir: not signed in (${e.message})")
            MyAirEntry.No(e.trouble, e.until)
        } catch (e: Exception) {
            // It is a page that waits for this, and with nobody to take the error the whole app would close.
            LogBook.w("myAir: ${e.javaClass.simpleName} while signing in")
            MyAirEntry.No(MyAirTrouble.NOT_STORED)
        }
    }

    private suspend fun take(email: String, password: String, session: MyAirSession): MyAirEntry {
        // Whoever left the page in the middle of it isn't signed in behind their back.
        currentCoroutineContext().ensureActive()
        val account = MyAirVault.Account(email, password, session.device)
        try {
            MyAirVault.keep(context, account)
        } catch (e: Exception) {
            LogBook.w("myAir: the phone couldn't seal the account (${e.javaClass.simpleName})")
            throw MyAirError(MyAirTrouble.NOT_KEPT)
        }
        synchronized(this) {
            reading?.cancel()
            reading = null
            this.account = account
            this.session = session
            prefs.edit {
                putString(OWNER, mark(email))
                listOf(TROUBLE, UNTIL, TRIED_AT).forEach(::remove)
            }
            _state.value = remembered().copy(email = email)
        }
        LogBook.i("myAir: signed in")
        readNow()
        return MyAirEntry.In
    }

    /** Takes the account off this phone. The nights stay. */
    suspend fun signOut() = withContext(io) { dropAccount() }

    @Synchronized
    internal fun dropAccount() {
        reading?.cancel()
        reading = null
        account = null
        session = null
        MyAirVault.clear(context)
        prefs.edit { ACCOUNTS_OWN.forEach(::remove) }
        _state.value = State()
        LogBook.i("myAir: signed out")
    }

    /** Deletes every night of the CPAP that is here, with nobody signed in: they would come back otherwise. */
    suspend fun eraseNights(): Int = withContext(io) {
        prefs.edit { remove(OWNER) }
        store.forgetCpap().also { DriveBackup.get(context).onErased() }
    }

    /** Tells one account from another, without the email itself. */
    private fun mark(email: String): String =
        Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest((handset() + email.trim().lowercase()).encodeToByteArray()))

    /** Made up once for this installation. */
    @Synchronized
    private fun handset(): String = prefs.getString(HANDSET, null) ?: UUID.randomUUID().toString().also { prefs.edit { putString(HANDSET, it) } }

    private fun client() = client(handset())

    // --- the readings ---

    /** Reads now, because the person asked. What only a sign-in gets past isn't tried again. */
    fun readNow() {
        if (_state.value.trouble?.stops != true) read()
    }

    /** Reads if it is time to: [opened] says that somebody just opened the app, and may be waiting for last night. */
    fun readIfDue(opened: Boolean = false) {
        if (account == null) {
            if (opened) this.opened = true
            return
        }
        scope.launch(io) { if (due(opened)) read() }
    }

    /** Nights that were here are gone, and nobody asked for that: all that myAir still has is read again. */
    @Synchronized
    fun lost() {
        if (!_state.value.signedIn) return
        reading?.cancel()
        reading = null
        historyReplaced(context)
        _state.update { it.copy(running = false) }
        readIfDue()
    }

    private fun due(opened: Boolean): Boolean {
        val state = _state.value
        val time = now()
        val since = time.epochSecond - prefs.getLong(TRIED_AT, 0)
        if (state.trouble?.stops == true) return false
        if (state.until != null && state.until > time.epochSecond && since in 0..LONGEST_OUTAGE_S) return false
        val gap = when {
            state.trouble == MyAirTrouble.OFFLINE -> if (opened) Duration.ofMinutes(5) else Duration.ofHours(1)
            state.trouble == MyAirTrouble.UNFINISHED || state.trouble == MyAirTrouble.UNREADABLE || settled(time) -> Duration.ofHours(12)
            opened -> Duration.ofMinutes(30)
            else -> Duration.ofHours(3)
        }
        return since !in 0 until gap.seconds
    }

    /** Whether last night is here for good: read after the noon that ends it, as until then the CPAP can be put on again. */
    private fun settled(time: Instant): Boolean {
        val here = time.atZone(ZoneId.systemDefault())
        val night = lastNight(here)
        val over = night.plusDays(1).atTime(12, 0).atZone(here.zone).toEpochSecond()
        return !_state.value.older && (_state.value.readAt ?: 0) >= over && store.newestCpap()?.let { it >= night } == true
    }

    /** One at a time: whoever asks during one gets that one. */
    @Synchronized
    private fun read() {
        val account = account ?: return
        if (reading?.isActive == true) return
        _state.update { it.copy(running = true) }
        val job = scope.launch(start = CoroutineStart.LAZY) { read(account) }
        reading = job
        job.start()
    }

    private suspend fun read(account: MyAirVault.Account) {
        val me = currentCoroutineContext().job
        val time = now().atZone(ZoneId.systemDefault())
        prefs.edit { putLong(TRIED_AT, time.toEpochSecond()) }
        try {
            last(me, account, time)
            before(me, account)
        } catch (e: CancellationException) {
            throw e
        } catch (e: MyAirError) {
            LogBook.w("myAir: not read (${e.message})")
            fail(me, e.trouble, e.until)
        } catch (e: Exception) {
            // The message of a database's error can have what was being stored in it.
            LogBook.w("myAir: ${e.javaClass.simpleName} while storing")
            fail(me, MyAirTrouble.NOT_STORED)
        } finally {
            synchronized(this) { if (reading === me) _state.update { it.copy(running = false) } }
        }
    }

    /** The last nights, which myAir still goes over, and what has to be read from before them. */
    private suspend fun last(me: Job, account: MyAirVault.Account, time: ZonedDateTime) {
        val today = time.toLocalDate()
        val from = today.minusDays(REVISED_DAYS)
        val nights = asking(me, account) { nights(it, from, today) }
        val machine = try {
            asking(me, account) { machine(it) }
        } catch (e: MyAirError) {
            LogBook.w("myAir: nothing about the machine (${e.message})")
            _state.value.machine
        }
        keep(me) {
            val changed = store.putCpap(nights)
            val read = long(READ_DAY)?.let(LocalDate::ofEpochDay)
            val since = when {
                read == null -> today.minusDays(KEPT_DAYS)
                read >= from -> null
                else -> maxOf(today.minusDays(KEPT_DAYS), read.minusDays(REVISED_DAYS))
            }
            prefs.edit {
                putLong(READ_AT, time.toEpochSecond())
                putLong(READ_DAY, today.toEpochDay())
                if (since != null) {
                    putLong(OLDER_FROM, minOf(since.toEpochDay(), long(OLDER_FROM) ?: Long.MAX_VALUE))
                    putLong(OLDER_TO, maxOf(from.toEpochDay() - 1, long(OLDER_TO) ?: Long.MIN_VALUE))
                }
                listOf(TROUBLE, UNTIL, MACHINE, SENT).forEach(::remove)
                machine?.name?.let { putString(MACHINE, it) }
                machine?.sent?.let { putLong(SENT, it) }
            }
            _state.update { remembered().copy(email = account.email, running = true) }
            LogBook.i("myAir: read, $changed nights new or different")
        }
        val sleeps = withContext(io) { store.sleeps(from.atStartOfDay(time.zone).toEpochSecond(), Long.MAX_VALUE) }
        if (nights.any { night -> night.timed && sleeps.any { night.fits(it.start, it.end) } }) onProof()
    }

    /** Whatever is left to read from before the last nights, the newest first. Once those are here, what goes wrong with these isn't a trouble. */
    private suspend fun before(me: Job, account: MyAirVault.Account) {
        val first = LocalDate.ofEpochDay(long(OLDER_FROM) ?: return)
        var to = LocalDate.ofEpochDay(long(OLDER_TO) ?: return)
        try {
            while (to >= first) {
                val from = maxOf(first, to.minusDays(AT_A_TIME - 1))
                val nights = asking(me, account) { nights(it, from, to) }
                to = from.minusDays(1)
                keep(me) {
                    store.putCpap(nights)
                    prefs.edit { putLong(OLDER_TO, to.toEpochDay()) }
                }
            }
        } catch (e: MyAirError) {
            LogBook.w("myAir: not the nights up to $to (${e.message})")
            // It answers for the last nights and not for these: it no longer has them.
            if (e.trouble != MyAirTrouble.UNREADABLE) return
        }
        keep(me) {
            prefs.edit { remove(OLDER_FROM); remove(OLDER_TO) }
            _state.update { it.copy(older = false) }
        }
    }

    /** With the sign-in there is, or with a new one when that no longer holds. */
    private suspend fun <T> asking(me: Job, account: MyAirVault.Account, ask: MyAirClient.(MyAirSession) -> T): T {
        session?.takeIf { it.until > now().epochSecond + SPARE_S }?.let { held ->
            try {
                return withContext(io) { client().ask(held) }
            } catch (e: MyAirError) {
                if (e.trouble != MyAirTrouble.STALE) throw e
            }
        }
        val answer = withContext(io) { client().signIn(account.email, account.password, this@MyAirSyncer.account?.device) }
        val entered = (answer as? SignIn.Done)?.session ?: throw MyAirError(MyAirTrouble.CODE)
        keep(me) {
            session = entered
            if (entered.device != this.account?.device) {
                val marked = MyAirVault.Account(account.email, account.password, entered.device)
                runCatching { MyAirVault.keep(context, marked) }.onSuccess { this.account = marked }
            }
        }
        return withContext(io) { client().ask(entered) }
    }

    /** Writes down what [me] brought, unless the account went away meanwhile. */
    private suspend fun keep(me: Job, write: () -> Unit) = withContext(io) {
        synchronized(this@MyAirSyncer) {
            me.ensureActive()
            write()
        }
    }

    private suspend fun fail(me: Job, trouble: MyAirTrouble, until: Long? = null) = keep(me) {
        prefs.edit {
            putString(TROUBLE, trouble.name)
            if (until != null) putLong(UNTIL, until) else remove(UNTIL)
        }
        _state.update { it.copy(trouble = trouble, until = until) }
    }

    /** Enough to tell from a diagnostic whether it is read right, and nothing of how the person slept. */
    fun report(): List<String> {
        val state = _state.value
        val time = now().atZone(ZoneId.systemDefault())
        val today = time.toLocalDate()
        val nights = store.cpapNights(today.minusDays(30), today)
        val sleeps = store.sleeps(today.minusDays(31).atStartOfDay(time.zone).toEpochSecond(), Long.MAX_VALUE)
        val offs = nights.mapNotNull { night ->
            val on = night.mask.firstOrNull()?.start ?: return@mapNotNull null
            sleeps.filter { abs(it.start - on) < SAME_NIGHT_S }.minByOrNull { abs(it.start - on) }?.let { (on - it.start) / 60 }
        }.sorted()
        val words = nights.flatMap { it.events }.filter { it.kind == BreathingEvent.Kind.OTHER }.map { it.name }.distinct().sorted()
        val account = if (!state.signedIn) "nobody signed in" else "signed in, read " +
            (state.readAt?.let { "${(time.toEpochSecond() - it) / 60} min ago" } ?: "never") + ", " + (state.trouble?.let { "trouble ${it.name.lowercase()}" } ?: "no trouble") +
            if (state.older) ", older nights to come" else ""
        val kept = if (nights.isEmpty()) "" else "; last 30 evenings: ${nights.size} nights, ${nights.count { it.timed }} with their events" +
            (if (words.isEmpty()) "" else ", unknown words: ${words.joinToString()}") +
            (offs.getOrNull(offs.size / 2)?.let { "; mask on $it min from the band's sleep" } ?: "")
        return listOf("myAir: $account$kept")
    }

    companion object {
        /** Among [club.touchtech.openmemeband.features.SettingRecords.proven]: a night of the CPAP went with one that the band recorded. */
        const val PROOF = "cpap_night"

        /** The evening of the last night that can be over at [time]. */
        fun lastNight(time: ZonedDateTime): LocalDate = time.minusHours(UP_BY).toLocalDate().minusDays(1)

        /** Whether all that myAir has was read, so that an evening without a night here is one without the CPAP. */
        fun readWhole(context: Context): Boolean = context.getSharedPreferences("myair", Context.MODE_PRIVATE).let { it.contains(READ_DAY) && !it.contains(OLDER_TO) }

        /** Another history took the place of the one here, which may lack nights from any time. */
        fun historyReplaced(context: Context) = context.getSharedPreferences("myair", Context.MODE_PRIVATE).edit { remove(READ_DAY); remove(TRIED_AT) }

        private const val HANDSET = "handset"
        private const val OWNER = "owner"
        private const val TRIED_AT = "tried_at"
        private const val READ_AT = "read_at"
        private const val READ_DAY = "read_day"
        private const val TROUBLE = "trouble"
        private const val UNTIL = "until"
        private const val MACHINE = "machine"
        private const val SENT = "sent"
        private const val OLDER_FROM = "older_from"
        private const val OLDER_TO = "older_to"
        private val ACCOUNTS_OWN = listOf(TRIED_AT, READ_AT, READ_DAY, TROUBLE, UNTIL, MACHINE, SENT, OLDER_FROM, OLDER_TO)

        /** myAir still changes a night days after it. */
        private const val REVISED_DAYS = 14L

        /** It keeps about a year. */
        private const val KEPT_DAYS = 400L

        /** The most nights it answers for in one question. */
        private const val AT_A_TIME = 90L

        /** A sign-in with less than this left isn't worth using. */
        private const val SPARE_S = 60L

        /** By this hour of the morning the last night can be over. */
        private const val UP_BY = 5L

        /** Whatever a maintenance says of its end, after this long it is asked again. */
        private const val LONGEST_OUTAGE_S = 3 * 86_400L

        /** The mask goes on this close to the band's sleep, or it is of another one. */
        private const val SAME_NIGHT_S = 6 * 3_600L
    }
}
