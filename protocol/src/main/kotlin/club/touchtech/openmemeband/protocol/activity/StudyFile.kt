package club.touchtech.openmemeband.protocol.activity

/**
 * The 11-byte ID of a file the band makes for a study, like the recording of a night. Unix seconds (u32 LE), zone offset in
 * 15-minute units (i8), version, a byte with the [part] in bits 1..0 and the [type] of study above them, and the number the phone
 * gave the study (u32 LE). See docs/protocol/spec-night-recording.md §2.
 */
public data class StudyFileId(
    val timestamp: Long,
    val zoneQuarterHours: Int,
    val version: Int,
    val type: Int,
    val part: Int,
    val study: Long,
) {
    val zoneOffsetSeconds: Int get() = zoneQuarterHours * 900

    /** Whether [NightRecording] can read it. */
    val isNightRecording: Boolean get() = type == TYPE_NIGHT_RECORDING && part == PART_REPORT && version == VERSION_NIGHT_RECORDING

    public fun toBytes(): ByteArray = ByteArray(SIZE).also { b ->
        for (i in 0 until 4) b[i] = (timestamp shr (8 * i)).toByte()
        b[4] = zoneQuarterHours.toByte()
        b[5] = version.toByte()
        b[6] = ((type shl 2) or part).toByte()
        for (i in 0 until 4) b[7 + i] = (study shr (8 * i)).toByte()
    }

    /** Stable text form for storage and logs, as [ActivityFileId.key]: the files of any [band] but the first carry its number too. */
    public fun key(band: Int = 1): String = toBytes().joinToString("") { "%02x".format(it) } + if (band == 1) "" else "-$band"

    public companion object {
        public const val SIZE: Int = 11

        /** The study of a night's pulse waves, made to look for apnea. */
        public const val TYPE_NIGHT_RECORDING: Int = 4
        public const val PART_REPORT: Int = 1
        private const val VERSION_NIGHT_RECORDING = 1

        public fun parse(b: ByteArray, at: Int = 0): StudyFileId {
            require(b.size - at >= SIZE) { "Study file ID needs $SIZE bytes" }
            val flags = Bytes.u8(b, at + 6)
            return StudyFileId(
                timestamp = Bytes.u32(b, at),
                zoneQuarterHours = b[at + 4].toInt(), // signed
                version = Bytes.u8(b, at + 5),
                type = flags shr 2,
                part = flags and 3,
                study = Bytes.u32(b, at + 7),
            )
        }
    }
}

/** A whole study file as joined from the band's chunks: ID, content, CRC-32 (LE). [band] is the phone's number for the band that made it. */
public class StudyFile(public val id: StudyFileId, public val raw: ByteArray, public val band: Int = 1) {
    /** Tells this file from every other one the phone has, also from another band's with the same ID. */
    public val key: String get() = id.key(band)

    /** Everything between the ID and the CRC. */
    public val content: ByteArray get() = raw.copyOfRange(StudyFileId.SIZE, raw.size - 4)

    public val crcOk: Boolean get() = ActivityFile.checkCrc(raw)

    public companion object {
        /** An ID and a CRC with nothing in between. */
        public const val MIN_SIZE: Int = StudyFileId.SIZE + 4

        public fun parse(raw: ByteArray, band: Int = 1): StudyFile {
            require(raw.size >= MIN_SIZE) { "Study file too short (${raw.size} bytes)" }
            return StudyFile(StudyFileId.parse(raw), raw, band)
        }
    }
}
