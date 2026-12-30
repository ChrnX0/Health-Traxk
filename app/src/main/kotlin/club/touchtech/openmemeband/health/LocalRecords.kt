package club.touchtech.openmemeband.health

import android.content.Context
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import club.touchtech.openmemeband.backup.DriveBackup
import club.touchtech.openmemeband.diagnostics.ConnectionHistoryStore
import java.time.LocalDate

/**
 * A kind of record that can be deleted from this phone. [OMRON] is what the person's own scale and blood pressure monitor measured, and the weights and
 * heights typed. [LABS] are the blood tests that they noted. [MOMENTS] is what was noted of who wrote or called, what played, which apps were in front and where the phone stopped.
 */
internal enum class RecordKind { SLEEP, WORKOUTS, OMRON, LABS, DIARY, MOMENTS, CONNECTIONS }

/** The time whose records are deleted. The [RecordKind.CONNECTIONS] go all at once. */
internal enum class RecordTime {
    LAST_7D, LAST_30D, OLDER_90D, ALL;

    /** In Unix seconds. A day more than [now], for a band whose clock ran ahead. */
    fun seconds(now: Long): LongRange = when (this) {
        LAST_7D -> now - 7 * DAY..now + DAY
        LAST_30D -> now - 30 * DAY..now + DAY
        OLDER_90D -> 0..now - 90 * DAY
        ALL -> 0..now + DAY
    }

    /** In days since 1970. */
    fun days(today: Long): LongRange = when (this) {
        LAST_7D -> today - 7..today + 1
        LAST_30D -> today - 30..today + 1
        OLDER_90D -> Long.MIN_VALUE..today - 90
        ALL -> Long.MIN_VALUE..Long.MAX_VALUE
    }

    private companion object {
        const val DAY = 86_400L
    }
}

/**
 * How many records there are of a kind and of a time, and how many of them nobody looks for among their sleep: nights of the CPAP, and those in which
 * the phone listened.
 */
internal class RecordCount(val all: Int, val cpap: Int = 0, val listened: Int = 0)

/** The records of a kind and of a time that this phone keeps: how many there are, and their deletion, which can't be undone. */
internal class LocalRecords(private val context: Context, private val store: HealthStore) {
    fun count(kind: RecordKind, time: RecordTime): RecordCount = when (kind) {
        RecordKind.SLEEP -> time.now().let {
            val cpap = store.countCpapRange(it.first, it.last)
            val listened = store.countSoundRange(it.first, it.last)
            RecordCount(store.countSleepRange(it.first, it.last) + RecordingStore.countRange(context, it.first, it.last) + cpap + listened, cpap, listened)
        }
        RecordKind.WORKOUTS -> time.now().let { RecordCount(store.countWorkoutsRange(it.first, it.last)) }
        RecordKind.OMRON -> time.now().let { RecordCount(store.countOmronRange(it.first, it.last) + TypedBodyStore.countRange(context, it.first, it.last)) }
        RecordKind.LABS -> time.today().let { RecordCount(LabStore.countRange(context, it)) }
        RecordKind.DIARY -> time.today().let {
            RecordCount(SleepDiaryStore.countRange(context, it.first, it.last) + DiscoveryStore.countReasons(context, it.first, it.last) + IntakeStore.countRange(context, time.now()))
        }
        RecordKind.MOMENTS -> RecordCount(MomentLog.get(context).count(time.now()))
        RecordKind.CONNECTIONS -> RecordCount(ConnectionHistoryStore.list(context).size)
    }

    /**
     * Returns how many went. With [there], what was sent of the sleep and of the workouts goes from Health Connect too. Throws a [SQLiteException] where the
     * database refuses, as on a phone without room.
     */
    fun delete(kind: RecordKind, time: RecordTime, there: HealthConnectExport? = null): Int {
        // First what waits for room, or some of it would come back later. What still waits keeps the deletion from being made at all.
        if (!store.owed.makeAll() && kind in IN_THE_HISTORY) throw SQLiteFullException("Changes to the history still wait for room")
        return erase(kind, time, there).also { DriveBackup.get(context).onErased() }
    }

    private fun erase(kind: RecordKind, time: RecordTime, there: HealthConnectExport?): Int = when (kind) {
        RecordKind.SLEEP -> time.now().let {
            there.also(kind, it) {
                EveningsStore.deleteRange(context, it)
                store.deleteSleepRange(it.first, it.last) + store.deleteCpapRange(it.first, it.last) + RecordingStore.deleteRange(context, it.first, it.last) +
                    store.deleteSoundRange(it.first, it.last)
            }
        }
        RecordKind.WORKOUTS -> time.now().let {
            there.also(kind, it) {
                // First what a full phone may refuse: a workout that stays keeps its rating.
                store.deleteWorkoutsRange(it.first, it.last).also { _ -> FeltEffortStore.deleteRange(context, it.first, it.last) }
            }
        }
        RecordKind.OMRON -> time.now().let { store.deleteOmronRange(it.first, it.last) + TypedBodyStore.deleteRange(context, it.first, it.last) }
        RecordKind.LABS -> time.today().let { LabStore.deleteRange(context, it) }
        RecordKind.DIARY -> time.today().let {
            SleepDiaryStore.deleteRange(context, it.first, it.last) + DiscoveryStore.deleteReasons(context, it.first, it.last) + IntakeStore.deleteRange(context, time.now())
        }
        RecordKind.MOMENTS -> MomentLog.get(context).let { log ->
            val now = System.currentTimeMillis() / 1000
            if (time == RecordTime.ALL) log.noted().all.also { log.erase(now) } else log.erase(now, time.seconds(now))
        }
        RecordKind.CONNECTIONS -> ConnectionHistoryStore.list(context).size.also { ConnectionHistoryStore.clear(context) }
    }

    private fun HealthConnectExport?.also(kind: RecordKind, time: LongRange, delete: () -> Int) = if (this == null) delete() else eraseThere(kind, time, delete)

    private fun RecordTime.now() = seconds(System.currentTimeMillis() / 1000)

    private fun RecordTime.today() = days(LocalDate.now().toEpochDay())

    private companion object {
        /** The kinds kept in the history, which is what a full phone makes wait. */
        val IN_THE_HISTORY = setOf(RecordKind.SLEEP, RecordKind.WORKOUTS, RecordKind.OMRON)
    }
}
