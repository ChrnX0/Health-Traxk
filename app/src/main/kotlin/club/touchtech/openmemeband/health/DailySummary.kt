package club.touchtech.openmemeband.health

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkerParameters
import club.touchtech.openmemeband.R
import club.touchtech.openmemeband.RouteRequest
import club.touchtech.openmemeband.data.plan
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.features
import club.touchtech.openmemeband.protocol.activity.AssistantCostEstimate
import club.touchtech.openmemeband.protocol.overview.DayNotes
import club.touchtech.openmemeband.protocol.overview.Judged
import club.touchtech.openmemeband.says
import club.touchtech.openmemeband.ui.overview.HealthFacts
import club.touchtech.openmemeband.ui.overview.Judge
import club.touchtech.openmemeband.ui.overview.portrait
import club.touchtech.openmemeband.ui.overview.readLinks
import club.touchtech.openmemeband.ui.overview.worded
import java.net.ConnectException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Sends the day's portrait to Claude once a day, on its own, with the user's key: what the user authorized when switching it on, and only
 * that. The words are those of the page. Everything that leaves is kept to be seen after. A day whose portrait is the same as the last one
 * sent sends nothing and costs nothing, and a day of which Claude finds nothing to say is silent.
 */
internal object DailySummary {
    val TIME: LocalTime = LocalTime.of(9, 0)
    private const val WORK = "daily_summary"
    private const val FIRST = "daily_summary_first"
    private const val PREFS = "daily_summary"
    private const val CHANNEL_ID = "daily_summary"
    private const val NOTIFICATION_ID = 41098

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean("enabled", false)

    fun model(context: Context): String = prefs(context).getString("model", null) ?: AskAiPrefs.model(context)

    /** [on] only after the user saw what leaves and said yes. */
    fun setEnabled(context: Context, on: Boolean, model: String = model(context)) {
        prefs(context).edit().putBoolean("enabled", on).putString("model", model).apply()
        schedule(context)
    }

    fun schedule(context: Context, change: DailyWork.Change = DailyWork.Change.KEEP) {
        if (!enabled(context)) {
            context.plan(WORK) { cancelUniqueWork(it) }
            context.plan(FIRST) { cancelUniqueWork(it) }
        } else DailyWork.schedule(context, WORK, DailySummaryWorker::class.java, TIME, change)
    }

    /** The first one, right after it was allowed, so that the user sees what it brings. Without a network it waits for one. */
    fun sendNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<DailySummaryWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        context.plan(FIRST) { enqueueUniqueWork(it, ExistingWorkPolicy.REPLACE, request) }
    }

    /** What last left, as a digest: kept apart from the history, so that erasing the history doesn't pay for the same sending again. */
    private fun digest(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private val turn = Mutex()

    /**
     * The [DailySummaryStore.Sent.at] of the one whose answer is still on its way. Kept in memory only: one that the app was closed on is not awaited any
     * more, and is then told as unanswered.
     */
    @Volatile
    var awaited: Long? = null
        private set

    /** False where the request never reached Claude and is worth trying again; in all other cases true, so that nothing is paid for twice. */
    suspend fun send(context: Context): Boolean = turn.withLock {
        if (!enabled(context)) return@withLock true
        val provider = SleepAssistantProvider.CLAUDE
        val key = runCatching { AssistantVault.load(context, provider) }.getOrNull() ?: return@withLock true
        val hub = (context.applicationContext as Application).features
        val state = hub.store.current()
        val zone = ZoneId.systemDefault()
        val maxHeartRate = state.profile?.maxHeartRate
        val overview = HealthFacts.read(context, hub.health.store, state.weights.now, maxHeartRate, LocalDate.now(zone), zone)
            .overview(System.currentTimeMillis() / 1000)
        val page = DayNotes.pick(overview, DayNoteStore.all(context))
        val links = readLinks(context, hub.health.store, maxHeartRate, zone)
        val items = worded(context) { portrait(overview, page, links) }
        val sent = items.mapIndexed { i, item -> "[${i + 1}] ${item.text}" }.joinToString("\n\n")
        // Nothing to say, or nothing new since the last one that left, answered or not.
        val mark = digest(sent)
        val before = prefs(context).getString("left", null)
        if (items.isEmpty() || mark == before) return@withLock true
        val words = context.resources
        val wording = AssistantWording(
            words.getString(R.string.notes_ai_instructions), "", words.getString(R.string.ask_ai_instructions_question),
            words.getString(R.string.notes_ai_data), "",
        )
        val model = model(context)
        val cost = AssistantCostEstimate.estimate(model, sent.length + wording.instructions.length, SleepAssistant.MAX_TOKENS)?.estimatedUsd ?: 0.0
        val entry = DailySummaryStore.Sent(
            overview.today, System.currentTimeMillis(), model, sent, items.map { it.area to it.text }, costUsd = cost,
        )
        // Kept before it leaves: nothing goes that can't be seen after, even where the app is closed in the middle.
        awaited = entry.at
        DailySummaryStore.put(context, entry)
        // Written at once, not later: the app may be ended while the answer is on its way.
        prefs(context).edit().putString("left", mark).commit()
        var left = true
        try {
            val said = Judge.read(Judge.ask(key, model, sent, wording, words.getString(R.string.notes_ai_task)))
            val kept = said?.let { Judged.check(items.map { it.text }, it) }
            awaited = null
            DailySummaryStore.answered(context, entry.copy(kept = kept))
            if (kept != null && kept.messages.isNotEmpty()) tell(context, kept.messages.first().text)
        } catch (failure: CancellationException) {
            // Switched off on the way: nobody awaits it any more, and a page that is waiting has to look again.
            awaited = null
            DailySummaryStore.answered(context, entry)
            throw failure
        } catch (failure: SleepAssistantHttpError) {
            awaited = null
            DailySummaryStore.answered(context, entry.copy(status = failure.status))
            // Claude refused it: once what was wrong is put right, the same day may go.
            prefs(context).edit().putString("left", before).apply()
        } catch (failure: Exception) {
            awaited = null
            if (failure is UnknownHostException || failure is ConnectException) {
                // Never left the phone, so it isn't among what left.
                left = false
                DailySummaryStore.remove(context, entry.at)
                prefs(context).edit().putString("left", before).apply()
            } else {
                // Nothing came to write down, but a page that is waiting has to look again.
                DailySummaryStore.answered(context, entry)
            }
            LogBook.w("Daily summary not answered (${failure.javaClass.simpleName})")
        }
        if (left) AssistantHistoryStore.record(context, provider, model, includedDates = false, category = AssistantHistoryStore.CATEGORY_DAILY)
        left
    }

    private fun tell(context: Context, text: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, context.getString(R.string.daily_channel), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val hidden = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.notes_notice_hidden))
            .build()
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_band)
            .setContentTitle(context.getString(R.string.daily_notice_title))
            .says(text)
            .setContentIntent(RouteRequest.onTap(context, NOTIFICATION_ID, RouteRequest.DAY_NOTES))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setAutoCancel(true)
            // The page shows the answer of the day: tomorrow the tap would not find it.
            .setTimeoutAfter(ZonedDateTime.now().let { Duration.between(it, it.toLocalDate().plusDays(1).atStartOfDay(it.zone)).toMillis() })
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
            // Without the permission the answer waits on the page.
        }
    }

    suspend fun run(context: Context): Boolean = withContext(Dispatchers.IO) {
        val done = runCatching { send(context) }.onFailure { LogBook.w("Daily summary not sent (${it.javaClass.simpleName})") }.getOrDefault(true)
        if (done && enabled(context)) DailyWork.schedule(context, WORK, DailySummaryWorker::class.java, TIME, DailyWork.Change.MOVE)
        done
    }
}

class DailySummaryWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    // A day with no network is tried a few times more; the next day has its own.
    override suspend fun doWork(): Result = if (DailySummary.run(applicationContext) || runAttemptCount >= 3) Result.success() else Result.retry()
}
