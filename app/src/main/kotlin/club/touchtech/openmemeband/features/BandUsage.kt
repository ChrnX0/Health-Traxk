package club.touchtech.openmemeband.features

import club.touchtech.openmemeband.data.BandLink
import club.touchtech.openmemeband.diagnostics.LogBook
import club.touchtech.openmemeband.health.HealthStore
import club.touchtech.openmemeband.health.bandNumber
import club.touchtech.openmemeband.health.putUsage
import club.touchtech.openmemeband.health.whenRoom
import club.touchtech.openmemeband.protocol.activity.BandUse
import club.touchtech.openmemeband.protocol.features.BandCapabilities
import club.touchtech.openmemeband.protocol.features.BulkFile
import club.touchtech.openmemeband.protocol.features.BulkFileAssembler
import club.touchtech.openmemeband.protocol.features.UsageRecord
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Asks the band for the record of its own use ([UsageRecord]) and keeps what it tells in the [store]. The band throws a file away
 * as soon as the phone has it, so everything in it is kept, also what this version can't read.
 */
class BandUsage(
    private val link: BandLink,
    private val store: HealthStore,
    private val scope: CoroutineScope,
    private val capabilities: () -> BandCapabilities?,
    /** A file is on its way to the band. */
    private val uploading: () -> Boolean,
    /** A band has told something that could be read. */
    private val proved: () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val assembler = UsageRecord.assembler()

    /** The band asked last: a band only tells when asked. */
    @Volatile private var band: String? = null

    /** When that was; null while it owes the rest of a file. */
    @Volatile private var askedAt: Long? = null

    /** It has told something since then. */
    @Volatile private var told = false

    /** A file has begun to come and hasn't ended. */
    @Volatile private var halfway = false

    /** When the last piece of one came. */
    @Volatile private var pieceAt: Long? = null

    /** Since the app started, for the report. */
    private data class Seen(
        val files: Int = 0,
        val new: Int = 0,
        val kinds: Map<String, Int> = emptyMap(),
        val unread: Int = 0,
        val shapes: List<String> = emptyList(),
        val damaged: List<String> = emptyList(),
    )

    @Volatile private var seen = Seen()
    private val _version = MutableStateFlow(0)

    /** Changes when the band tells something new. */
    val version: StateFlow<Int> = _version.asStateFlow()

    fun start() {
        scope.launch { link.bulk.collect(::onPiece) }
    }

    /**
     * The band has just been read: what it did since the last time goes along, if that is a while ago. It only gives a file that it had
     * begun when it was asked before. So after it has told something it is asked once more, and whoever looks next finds a file ready.
     */
    fun onSynced() = ask(if (told) LOOK_MS else EVERY_MS)

    /** Someone is looking. */
    fun refresh() = ask(LOOK_MS)

    private fun ask(gap: Long) {
        scope.launch {
            // The band drops System requests that arrive together, and the end of a sync brings others.
            delay(SPACING_MS)
            val here = link.readyAddress ?: return@launch
            if (here == band && askedAt.isWithin(gap)) return@launch
            if (uploading() || pieceAt.isWithin(COMING_MS) || capabilities()?.usageRecord == false) return@launch
            if (!link.send(UsageRecord.request(), "usage record request")) return@launch
            band = here
            askedAt = now()
            told = false
        }
    }

    private fun Long?.isWithin(ms: Long) = this != null && now() - this in 0 until ms

    private suspend fun onPiece(piece: ByteArray) {
        val r = assembler.feed(piece)
        when (r) {
            BulkFileAssembler.Result.NotThisKind -> return
            is BulkFileAssembler.Result.Progress -> Unit
            is BulkFileAssembler.Result.Complete -> runCatching { keep(r.file) }.onFailure { LogBook.w("Usage record not kept", it) }
            is BulkFileAssembler.Result.Error -> {
                LogBook.w("Usage record lost: ${r.reason}")
                seen = seen.copy(damaged = (seen.damaged + r.reason).takeLast(SHOWN))
            }
        }
        halfway = r is BulkFileAssembler.Result.Progress
        pieceAt = now()
    }

    private suspend fun keep(file: BulkFile) {
        // The link may have fallen since the file arrived.
        val band = band ?: link.readyAddress ?: return
        val read = UsageRecord.read(file.content)
        // The band has deleted it by now, so on a full phone it waits here.
        var new = 0
        withContext(io) {
            store.whenRoom {
                new = putUsage(read.lines + read.unread.map(UsageRecord::asItCame), bandNumber(band))
                if (new > 0) _version.update { it + 1 }
                // When it wasn't worn explains what the days and the nights lack, on every page of them.
                if (new > 0 && read.lines.any(BandUse::isChange)) notifyChanged()
            }
        }
        seen = seen.copy(
            files = seen.files + 1,
            new = seen.new + new,
            // Which apps someone opens on the wrist is nobody else's business.
            kinds = read.lines.map { if (it.type == UsageRecord.APP) "${it.type}" else "${it.type}/${it.code}" }.groupingBy { it }.eachCountTo(seen.kinds.toSortedMap()),
            unread = seen.unread + read.unread.size,
            shapes = UsageRecord.shapes(seen.shapes + read.unread),
        )
        LogBook.i("Usage record: ${read.lines.size} lines, ${read.unread.size} unread, $new new")
        told = true
        if (read.lines.isNotEmpty()) proved()
    }

    fun onDisconnected() {
        // The band still has the file that it was sending, and will begin it again.
        if (halfway) askedAt = null
        pieceAt = null
    }

    fun report(): List<String> = seen.run {
        listOfNotNull(
            "Usage record: $files files, $new new lines; ${kinds.entries.joinToString { (kind, n) -> "$kind ×$n" }.ifEmpty { "nothing read" }}",
            if (unread > 0) "Usage record not read: $unread lines $shapes" else null,
            if (damaged.isNotEmpty()) "Usage record damaged: $damaged" else null,
        )
    }

    private companion object {
        const val EVERY_MS = 60 * 60_000L
        const val LOOK_MS = 5 * 60_000L
        const val SPACING_MS = 1_800L

        /** Between two pieces, or two files: longer is a file that got stuck. */
        const val COMING_MS = 10_000L
        const val SHOWN = 5
    }
}
