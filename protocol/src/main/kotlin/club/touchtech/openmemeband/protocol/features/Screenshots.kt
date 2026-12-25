package club.touchtech.openmemeband.protocol.features

import club.touchtech.openmemeband.protocol.wire.ProtoMessage
import club.touchtech.openmemeband.protocol.wire.ProtoWriter

/** A picture of the band's screen, as the band sent it. [name] is the band's own text: don't trust it as a path. */
public class BandScreenshot(public val name: String, public val png: ByteArray)

/**
 * Screenshots taken on the band. 2/108 asks for them; they arrive on the bulk channel, not as a
 * command answer. The layout comes from the official app and hasn't been confirmed on a Band 10;
 * see docs/protocol/spec-screenshots.md.
 */
public object Screenshots {
    /** The login capability bit that tells the band this phone takes screenshots. */
    public const val CAPABILITY: Long = 0x1000000

    /** 2/108, no body. */
    public fun request(): ByteArray = ProtoWriter().uint(1, Alerts.TYPE_SYSTEM).uint(2, SUB_REQUEST).toByteArray()

    /** 2/113: the answer to the band's 2/112, "this phone can save pictures". */
    public fun permissionGranted(): ByteArray {
        // In field 2, 0 means granted. It goes out even though it is zero.
        val media = ProtoWriter().uint(1, PERMISSION_MEDIA).uint(2, 0)
        return ProtoWriter()
            .uint(1, Alerts.TYPE_SYSTEM)
            .uint(2, SUB_PERMISSION_ANSWER)
            .message(Alerts.F_COMMAND_SYSTEM, ProtoWriter().message(F_PERMISSIONS, ProtoWriter().message(1, media)))
            .toByteArray()
    }

    /** Whether a 2/112 body asks about saving pictures; the other known code is Do Not Disturb. */
    internal fun asksToSave(system: ProtoMessage?): Boolean = system?.message(F_PERMISSION_QUERY)?.int(1) == PERMISSION_MEDIA

    internal const val SUB_PERMISSION_QUERY = 112
    private const val SUB_REQUEST = 108
    private const val SUB_PERMISSION_ANSWER = 113
    private const val F_PERMISSION_QUERY = 45
    private const val F_PERMISSIONS = 74
    private const val PERMISSION_MEDIA = 2
}

/** Puts one screenshot together from its bulk segments ([BulkFileAssembler]). */
public class ScreenshotAssembler {
    private val files = BulkFileAssembler(KIND, MAX_BYTES)

    public sealed interface Result {
        /** Bulk data of another kind. */
        public data object NotScreenshot : Result
        public data class Progress(val number: Int, val total: Int) : Result
        public class Complete(public val screenshot: BandScreenshot) : Result
        public data class Error(val reason: String) : Result
    }

    public fun feed(segment: ByteArray): Result = when (val r = files.feed(segment)) {
        BulkFileAssembler.Result.NotThisKind -> Result.NotScreenshot
        is BulkFileAssembler.Result.Progress -> Result.Progress(r.number, r.total)
        is BulkFileAssembler.Result.Error -> Result.Error(r.reason)
        is BulkFileAssembler.Result.Complete -> picture(r.file)
    }

    public fun reset(): Unit = files.reset()

    private fun picture(file: BulkFile): Result {
        val starts = file.content.copyOf(minOf(PNG.size, file.content.size))
        return if (starts.contentEquals(PNG)) Result.Complete(BandScreenshot(file.name, file.content)) else Result.Error("not a PNG")
    }

    private companion object {
        const val KIND = 0x85.toByte()
        const val MAX_BYTES = 8 * 1024 * 1024
        val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
