package club.touchtech.openmemeband.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import club.touchtech.openmemeband.bandManager
import club.touchtech.openmemeband.data.LinkState
import club.touchtech.openmemeband.installed
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Builds one text file with everything needed to debug a test run and opens the share sheet.
 * Contains no auth key and no notification contents.
 */
object LogExport {

    /** The parts of a report; each can be left out before sharing (087). */
    enum class Part { PHONE, LINK, FEATURES, MESSAGES, LOG, SYSTEM, CONNECTIONS }

    /** What a report holds unless the user picks: everything but the connection history. */
    val DEFAULT: Set<Part> = Part.entries.toSet() - Part.CONNECTIONS

    /** Each part as it would be shared, to look at first. */
    suspend fun collect(context: Context): Map<Part, String> = withContext(Dispatchers.IO) {
        val manager = context.bandManager
        Part.entries.associateWith { part ->
            when (part) {
                Part.PHONE -> "Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
                Part.LINK -> "Link: ${describe(manager.link.value)}"
                Part.FEATURES -> manager.featureReport().joinToString("\n", "== Feature status ==\n")
                Part.MESSAGES -> manager.connection.inbox.value.joinToString(
                    "\n", "== Band messages not handled yet (newest first; text replaced by its length) ==\n",
                ) { "${it.time}  ${it.type}/${it.subtype}\n${it.redactedDump.prependIndent("    ")}" }
                Part.LOG -> "== Log ==\n" + LogBook.fileContents()
                Part.SYSTEM -> "== logcat warnings and errors (this process) ==\n" + ownLogcat()
                Part.CONNECTIONS -> ConnectionHistoryStore.list(context).joinToString("\n", "== Connection history (newest first) ==\n") {
                    "${Instant.ofEpochMilli(it.timestampMillis)}  ${if (it.connected) "connected" else "disconnected"}  ${it.note}"
                }
            }
        }
    }

    /** The usual report, without looking at it first. */
    suspend fun share(context: Context) = share(context, collect(context).filterKeys { it in DEFAULT }.values.toList())

    /** Shares exactly the text of [parts], in order, under the app version and the time. */
    suspend fun share(context: Context, parts: List<String>) {
        val file = withContext(Dispatchers.IO) {
            val stamp = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT).format(LocalDateTime.now())
            val dir = File(context.cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
            val info = context.installed
            File(dir, "health-traxk-log-$stamp.txt").apply {
                writeText(
                    "Health-Traxk ${info.versionName} (${info.longVersionCode})\nExported: $stamp\n\n" + parts.joinToString("\n\n") + "\n",
                )
            }
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, file.name)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun describe(state: LinkState): String = when (state) {
        is LinkState.Connected -> "connected; ${state.info?.model} fw ${state.info?.firmware}; battery ${state.battery?.levelPercent}%"
        else -> state.toString()
    }

    private fun ownLogcat(): String = runCatching {
        // Warnings and errors only (crashes, system complaints); our own lines are already in the log above.
        val process = ProcessBuilder("logcat", "-d", "-t", "2000", "--pid=${android.os.Process.myPid()}", "*:W")
            .redirectErrorStream(true)
            .start()
        process.inputStream.bufferedReader().use { it.readText() }
    }.getOrElse { "logcat unavailable: ${it.message}" }
}
