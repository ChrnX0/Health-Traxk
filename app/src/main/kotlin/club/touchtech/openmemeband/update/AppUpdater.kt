package club.touchtech.openmemeband.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import androidx.core.content.edit
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.installed
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** A newer version, and how far it has come. */
data class UpdateOffer(val info: UpdateInfo, val step: UpdateStep = UpdateStep.Offered)

sealed interface UpdateStep {
    /** Waits for a tap. */
    data object Offered : UpdateStep

    /** Wanted, but it would cut something short. */
    data class Held(val by: UpdateHold) : UpdateStep
    data class Downloading(val percent: Int) : UpdateStep

    /** Handed to Android, which closes the app to put the new version in its place. */
    data object Installing : UpdateStep
    data class Failed(val why: UpdateFailure) : UpdateStep
}

enum class UpdateFailure {
    /** No internet, or nobody answers there. What came of the file is kept for the next try. */
    NO_ANSWER,
    NO_ROOM,

    /** Another file than the one published. It was deleted. */
    WRONG_FILE,
    REFUSED,

    /** Android wants to know who makes the app before it installs it, and doesn't. */
    UNVERIFIED,
}

/** When GitHub last said which version is the newest. */
data class UpdateLook(val at: Long?, val running: Boolean = false, val failed: Boolean = false)

/**
 * Brings the app up to date out of its own releases on GitHub: looks once a day for a newer version ([UpdateCheck]) and, on a tap, downloads it, makes
 * sure that it is ours and hands it to Android. All that it holds changes on the main thread.
 */
class AppUpdater(private val context: Context, private val held: () -> UpdateHold? = { context.features.holdsUpdate() }) {
    private val installed = context.installed

    /** The one installed. */
    val version = installed.longVersionCode

    /** Only what is published has a number this high. A version built for anything else is never told of another. */
    val enabled = version > PUBLISHED_FROM

    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "updates")
    private val installer = Installer(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val known = runCatching { prefs.getString(OFFER, null)?.let { UpdateInfo.of(JSONObject(it)) } }.getOrNull()

    private val _offer = MutableStateFlow(known?.takeIf { enabled && it.versionCode > version }?.let { UpdateOffer(it) })
    val offer: StateFlow<UpdateOffer?> = _offer.asStateFlow()

    /** What came with the version that is installed, if it was offered here. */
    val arrived: List<String> = known?.takeIf { it.versionCode == version }?.changes.orEmpty()

    private val _look = MutableStateFlow(UpdateLook(prefs.getLong(LOOKED_AT, 0L).takeIf { it > 0 }))
    val look: StateFlow<UpdateLook> = _look.asStateFlow()

    private val _daily = MutableStateFlow(prefs.getBoolean(DAILY, true))
    val daily: StateFlow<Boolean> = _daily.asStateFlow()

    private val _showsCard = MutableStateFlow(false)

    /** Whether Today tells of the [offer]. It only begins to as the app comes to the front, never under the eyes of who is reading. */
    val showsCard: StateFlow<Boolean> = _showsCard.asStateFlow()

    private val _question = MutableStateFlow<Intent?>(null)

    /** A window of Android's installer that has to be opened: see [questionShown]. */
    val question: StateFlow<Intent?> = _question.asStateFlow()

    private val words = MutableStateFlow<InstallerWord?>(null)
    private val uncovered = MutableStateFlow(false)
    private var asking = false
    private var looking: Deferred<Boolean>? = null
    private var going: Job? = null

    /** What is left of a version that nobody wants any more, before anything new comes there. */
    private val swept = scope.launch(Dispatchers.IO) { if (enabled) sweep(_offer.value?.info) }

    fun setDaily(on: Boolean) {
        prefs.edit { putBoolean(DAILY, on) }
        _daily.value = on
        UpdateCheck.schedule(context, on)
    }

    /** Whether the app is on the screen. */
    var inFront = false
        private set

    fun cameToFront() {
        inFront = true
        noteWhoLooks()
        AfterUpdate.takeBack(context)
        // That was the internet of another moment, and whoever saw that there is no room may have made some.
        val why = (_offer.value?.step as? UpdateStep.Failed)?.why
        if (why == UpdateFailure.NO_ANSWER || why == UpdateFailure.NO_ROOM) step(UpdateStep.Offered)
        _showsCard.value = isWorthTelling()
    }

    /** Whether there is a newer version that nobody put away. */
    private fun isWorthTelling() = _offer.value.let { it != null && it.info.versionCode != prefs.getLong(DISMISSED, 0L) }

    fun leftFront() {
        // What Android asks may fill the screen, and whoever answers it is still here.
        if (asking) return
        inFront = false
        noteWhoLooks()
    }

    /** Whether nothing stands over the app, as what Android asks does. */
    fun uncovered(now: Boolean) {
        uncovered.value = now
        if (now) asking = false
    }

    /** Today doesn't tell of this version any more. The page still does. */
    fun dismiss() {
        val put = _offer.value ?: return
        if (put.step is UpdateStep.Held) cancel()
        prefs.edit { putLong(DISMISSED, put.info.versionCode) }
        _showsCard.value = false
    }

    /** Asks GitHub which version is the newest. The answer is false when it didn't say. */
    fun look(): Deferred<Boolean> = looking?.takeIf { it.isActive } ?: scope.async { lookNow() }.also { looking = it }

    /** The same, for whoever asks for it: what it finds is there on Today too as they go back. */
    fun lookAsked() {
        scope.launch { if (look().await()) _showsCard.value = isWorthTelling() }
    }

    private suspend fun lookNow(): Boolean {
        _look.update { it.copy(running = true, failed = false) }
        val answer = newest()
        if (answer == null) {
            _look.update { it.copy(running = false, failed = true) }
            return false
        }
        // The one that is on its way stays.
        if (going?.isActive != true && answer.info != _offer.value?.info) offer(answer.info)
        return true
    }

    /** What GitHub says: a newer version, or that there is none. */
    private class Answer(val info: UpdateInfo?)

    /** Null when GitHub didn't say. */
    private suspend fun newest(): Answer? {
        val answer = try {
            val text = Releases.newest()
            withContext(Dispatchers.Default) { Answer(newerVersion(text, version, installed.versionName.orEmpty())) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogBook.w("Update: no word on the newest version", e)
            return null
        }
        LogBook.i("Update: ${answer.info?.versionCode ?: "nothing newer"} is there, $version is installed")
        val now = System.currentTimeMillis()
        prefs.edit { putLong(LOOKED_AT, now) }
        _look.value = UpdateLook(now)
        return answer
    }

    private fun offer(info: UpdateInfo?) {
        prefs.edit { if (info == null) remove(OFFER) else putString(OFFER, info.toJson().toString()) }
        _offer.value = info?.let { UpdateOffer(it) }
        if (info == null) _showsCard.value = false
    }

    private fun step(to: UpdateStep) = _offer.update { it?.copy(step = to) }

    /** Goes all the way, from where the last try stopped. In the end Android closes the app. Needs its permission to install apps. */
    fun update() {
        val wanted = _offer.value?.info ?: return
        val before = going
        if (before?.isActive == true) return
        _showsCard.value = true
        going = scope.launch {
            // One that was given up may still have to let go of the file.
            before?.join()
            var end: UpdateStep = UpdateStep.Offered
            try {
                end = goThrough(wanted)
            } finally {
                step(end)
                noteWhoLooks()
            }
        }
    }

    /** Gives up the wait, or the download: the next one goes on from there. */
    fun cancel() {
        if (_offer.value?.step.let { it is UpdateStep.Downloading || it is UpdateStep.Held }) going?.cancel()
    }

    private suspend fun goThrough(wanted: UpdateInfo): UpdateStep {
        if (waitedForOthers()) return UpdateStep.Offered
        step(UpdateStep.Downloading(0))
        // On a busy day ten versions come out: the one that was offered may be an old one by now, or was even taken back.
        val answer = withTimeoutOrNull(ASK_MS) { newest() }
        val info = if (answer == null) wanted else answer.info
        if (info != wanted) offer(info)
        if (info == null) return UpdateStep.Offered
        step(UpdateStep.Downloading(0))
        return try {
            val file = bring(info)
            if (waitedForOthers()) return UpdateStep.Offered
            step(UpdateStep.Installing)
            install(file)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LogBook.w("Update to ${info.versionCode} failed", e)
            UpdateStep.Failed(why(e, info))
        }
    }

    /** Whether there was something to wait for. After it the update doesn't begin by itself: nobody may be thinking of it any more. */
    private suspend fun waitedForOthers(): Boolean {
        var by = held() ?: return false
        while (true) {
            step(UpdateStep.Held(by))
            delay(HELD_LOOK_MS)
            uncovered.first { it }
            by = held() ?: return true
        }
    }

    private suspend fun bring(info: UpdateInfo): File {
        swept.join()
        val file = withContext(Dispatchers.IO) {
            sweep(info)
            dir.mkdirs()
            fileOf(info)
        }
        Releases.bring(info.url, file, info.size) { there -> step(UpdateStep.Downloading((there * 100 / info.size).toInt())) }
        withContext(Dispatchers.IO) { makeSure(file, info) }
        LogBook.i("Update: ${info.versionCode} is here, ${info.size} bytes")
        return file
    }

    private fun fileOf(info: UpdateInfo) = File(dir, "${info.versionCode}.apk")

    private fun sweep(but: UpdateInfo?) {
        dir.listFiles().orEmpty().filter { but == null || it != fileOf(but) }.forEach(File::delete)
    }

    /** It is whole, and is this app in the version promised, signed by who signed the one installed. */
    private fun makeSure(file: File, info: UpdateInfo) {
        fun wrong(what: String): Nothing {
            file.delete()
            throw Releases.AnotherFile(what)
        }
        val sum = MessageDigest.getInstance("SHA-256")
        file.forEachBlock { bytes, count -> sum.update(bytes, 0, count) }
        if (sum.digest().toHexString() != info.sha256) wrong("another sum")
        val packages = context.packageManager
        val inside = packages.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: wrong("not an app")
        if (inside.packageName != context.packageName) wrong("another app")
        if (inside.longVersionCode != info.versionCode) wrong("version ${inside.longVersionCode}")
        // Android looks at the signature by itself too, and all it says then is no. Android 10 doesn't tell that of a file.
        val signers = inside.signers ?: return
        if (signers != packages.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES).signers) wrong("another signature")
    }

    private val PackageInfo.signers get() = signingInfo?.apkContentsSigners?.toSet()

    private suspend fun install(file: File): UpdateStep {
        val session = withContext(Dispatchers.IO) { installer.write(file) }
        noteWhoLooks()
        withContext(Dispatchers.IO) { installer.commit(session) }
        LogBook.i("Update: Android has it, in session $session")
        var last: InstallerWord? = null
        while (true) {
            val word = nextWord(session, last, if (last == null) SILENT_S else UNANSWERED_S)
                // Android may still go on with it. All that is known is that nothing is seen of it.
                ?: return if (last == null) UpdateStep.Failed(UpdateFailure.REFUSED) else UpdateStep.Offered
            _question.value = word.question
            if (word.status != PackageInstaller.STATUS_PENDING_USER_ACTION) return word.step
            last = word
        }
    }

    /** What the installer says of [session] after its [last] word, or null after so many [seconds] of nothing with the app before one's eyes. */
    private suspend fun nextWord(session: Int, last: InstallerWord?, seconds: Int): InstallerWord? = merge(
        words.filter { it?.session == session && it != last },
        flow {
            repeat(seconds) {
                uncovered.first { it }
                delay(1_000)
            }
            emit(null)
        },
    ).first()

    private val InstallerWord.step: UpdateStep
        get() = when {
            // Nobody gets to read this: the app ends here.
            status == PackageInstaller.STATUS_SUCCESS -> UpdateStep.Installing
            unverified == PackageInstaller.DEVELOPER_VERIFICATION_FAILED_REASON_NETWORK_UNAVAILABLE -> UpdateStep.Failed(UpdateFailure.NO_ANSWER)
            unverified != null -> UpdateStep.Failed(UpdateFailure.UNVERIFIED)
            // The person said no.
            status == PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateStep.Offered
            status == PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateStep.Failed(UpdateFailure.NO_ROOM)
            else -> UpdateStep.Failed(UpdateFailure.REFUSED)
        }

    internal fun onInstallerSays(word: InstallerWord) {
        words.value = word
        if (going?.isActive == true || _offer.value == null) return
        // It comes late, or to a process that wasn't there yet when the update began.
        _question.value = word.question
        if (word.status != PackageInstaller.STATUS_PENDING_USER_ACTION) step(word.step)
    }

    fun questionShown() {
        _question.value = null
        asking = true
    }

    private fun why(e: Exception, info: UpdateInfo) = when {
        e is Releases.AnotherFile -> UpdateFailure.WRONG_FILE
        // Android takes no session that it has no room for.
        e is IOException && (_offer.value?.step == UpdateStep.Installing || dir.usableSpace < info.size) -> UpdateFailure.NO_ROOM
        e is IOException -> UpdateFailure.NO_ANSWER
        else -> UpdateFailure.REFUSED
    }

    /** Written down while Android may close the app at any moment: who was looking at it gets it back ([AfterUpdate]). */
    private fun noteWhoLooks() {
        val closing = _offer.value?.takeIf { it.step == UpdateStep.Installing && inFront }?.info?.versionCode ?: 0L
        if (prefs.getLong(SEEN_CLOSING, 0L) != closing) prefs.edit(commit = true) { putLong(SEEN_CLOSING, closing) }
    }

    /** Whether someone was looking as the app closed for the version now installed. True only once. */
    internal fun wasSeenClosing(): Boolean {
        val seen = prefs.getLong(SEEN_CLOSING, 0L) == version
        prefs.edit { remove(SEEN_CLOSING) }
        return seen
    }

    private companion object {
        /** The number of the first version that is published is this and the count of publications (publish-apk.yml). */
        const val PUBLISHED_FROM = 100_000L
        const val ASK_MS = 5_000L
        const val HELD_LOOK_MS = 2_000L

        /** On a slow phone the whole of it takes some ten seconds. */
        const val SILENT_S = 120
        const val UNANSWERED_S = 60

        const val OFFER = "offer"
        const val LOOKED_AT = "looked_at"
        const val DAILY = "auto_check"
        const val DISMISSED = "dismissed_version"
        const val SEEN_CLOSING = "seen_closing"
    }
}
