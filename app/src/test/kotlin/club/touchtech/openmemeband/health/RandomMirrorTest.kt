package club.touchtech.openmemeband.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import java.time.Instant
import java.time.ZoneOffset
import java.util.TreeMap
import kotlin.random.Random
import kotlin.reflect.KClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Other apps write, change and delete in Health Connect in any order, while permissions come and go, tokens die, reads fail halfway and the phone
 * changes. After each read that went through, the copy here must be what is there.
 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [34])
class RandomMirrorTest {
    private enum class Act(val weight: Int) {
        WRITES(14), DELETES(4), WRITES_AGAIN(3), EMPTIES(1), MOVES(1), OURS(1), READS(6), MEANWHILE(3), FAILS(4), CLOSES(2), DAYS(3), TOKEN_DIES(1), CLEARED(1),
        TAKES_AWAY(1), ALLOWS(2), HISTORY(1), NEW_PHONE(1), ERASES(1),
    }

    private data class Step(val act: Act, val kind: Int, val slot: Int, val app: Int, val way: Int) {
        override fun toString() = "$act kind $kind slot $slot app $app way $way"
    }

    private inner class World {
        private var phone = 1
        private var connect = connect(1)
        private val store: HealthStore
        private var now = Instant.parse("2025-01-10T12:00:00Z").epochSecond
        private var mirror: HealthConnectMirror
        private var version = 0L
        private val allowed = KINDS.toMutableSet()
        private var history = false

        /** What was read whole on this phone, when a read of it last began and when the one before did, and the time before which a deletion may have gone by unheard. */
        private val read = HashSet<KClass<out Record>>()
        private val begun = HashMap<KClass<out Record>, Long>()
        private var earlier = emptyMap<KClass<out Record>, Long>()
        private val blind = HashMap<KClass<out Record>, Long>()
        private val dead = HashSet<KClass<out Record>>()

        /** How many changes there had been by each moment. */
        private val log = TreeMap<Long, Int>()

        init {
            RuntimeEnvironment.getApplication().deleteDatabase("health.db")
            store = HealthStore(RuntimeEnvironment.getApplication())
            mirror = mirror()
            allow()
        }

        fun close() = store.close()

        /** Two changes to a page, so that a read can stop between them. */
        private fun connect(phone: Int) = FakeHealthConnect("phone $phone").apply { fake.pageSizeGetChanges = 2 }

        private fun mirror() = HealthConnectMirror(RuntimeEnvironment.getApplication(), store, connect) { now }

        private fun allow() = connect.allow(
            *allowed.toTypedArray(), more = if (history) setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY) else emptySet(),
        )

        private fun kind(type: KClass<out Record>) = ExternalKinds.ALL.single { it.type == type }

        /** From an hour ago to four months back; the steps are of an hour, so none ends on another side of a limit than it began. */
        private fun at(step: Step) = now - 3_600 - when (step.way) {
            0, 1, 2, 3 -> step.way * 7_200L
            4 -> 20 * DAY
            5 -> 45 * DAY
            6 -> 85 * DAY
            else -> 120 * DAY
        }

        private fun name(step: Step) = "${step.kind}-${step.slot}"

        private fun record(step: Step, at: Long = at(step), empty: Boolean = false): Record {
            val about = Metadata.manualEntry(name(step), version)
            val start = Instant.ofEpochSecond(at)
            val value = version % 1_000 + 1
            return when (KINDS[step.kind]) {
                WeightRecord::class -> WeightRecord(start, ZoneOffset.UTC, Mass.kilograms(value / 10.0), about)
                StepsRecord::class -> StepsRecord(start, ZoneOffset.UTC, start.plusSeconds(60), ZoneOffset.UTC, value, about)
                else -> NutritionRecord(
                    start, ZoneOffset.UTC, start.plusSeconds(60), ZoneOffset.UTC, about, energy = if (empty) null else Energy.kilocalories(value.toDouble()),
                )
            }
        }

        private suspend fun delete(step: Step) = connect.from(APPS[step.app]) { deleteRecords(KINDS[step.kind], emptyList(), listOf(name(step))) }

        private suspend fun write(step: Step, record: Record = record(step)) = connect.from(APPS[step.app]) { insertRecords(listOf(record)) }

        suspend fun take(step: Step): String? {
            version++
            log[now] = connect.changes()
            when (step.act) {
                Act.WRITES -> write(step)
                Act.DELETES -> delete(step)
                Act.WRITES_AGAIN -> {
                    delete(step)
                    write(step)
                }
                Act.EMPTIES -> write(step, record(step, empty = true))
                Act.MOVES -> write(step, record(step, at = now - 100 * DAY))
                Act.OURS -> connect.fake.insertRecords(listOf(record(step)))
                Act.READS -> return readsWell()
                Act.MEANWHILE -> return reads(null, step.way) { write(step) }
                Act.FAILS -> return reads(IllegalStateException("busy"), step.way % 5)
                Act.CLOSES -> return reads(CancellationException("closed"), step.way % 5).also { mirror = mirror() }
                Act.DAYS -> now += (step.way * 3 + 1) * DAY
                Act.TOKEN_DIES -> KINDS.forEach(::expire)
                Act.CLEARED -> {
                    connect.clear(*KINDS.toTypedArray())
                    dead += KINDS
                }
                Act.TAKES_AWAY -> allowed -= KINDS[step.kind]
                Act.ALLOWS -> allowed += KINDS[step.kind]
                Act.HISTORY -> history = !history
                Act.NEW_PHONE -> {
                    phone++
                    log.clear()
                    connect = connect(phone)
                    mirror = mirror()
                    dead += KINDS
                    read.clear()
                    begun.clear()
                }
                Act.ERASES -> {
                    mirror.forget()
                    read.clear()
                    begun.clear()
                    dead.clear()
                    blind.clear()
                    if (copy().isNotEmpty()) return "something is left of what was erased"
                }
            }
            allow()
            return null
        }

        private fun expire(type: KClass<out Record>) {
            store.externalRead(kind(type).key)?.takeIf { it.install == connect.installation }?.let { connect.fake.expireToken(it.token) }
            dead += type
        }

        /** What is kept of all kinds, whole. */
        private fun copy() = KINDS.flatMap { store.external(kind(it).key, 0, Long.MAX_VALUE) }.toSet()

        /** Whatever became of a read, the pages must hear of what it changed. */
        private suspend fun reads(failure: Exception?, call: Int, meanwhile: suspend () -> Unit = {}): String? {
            // Android's log of changes goes back 32 days, and it says nothing to who asks for more. After a month without a read all is read again.
            connect.forgetChanges(log.floorEntry(now - 32 * DAY)?.value ?: 0)
            dead += KINDS.filter { now - (store.externalRead(kind(it).key)?.at ?: now) > 30 * DAY }
            earlier = begun.toMap()
            for (type in KINDS) if (type in allowed) begun[type] = now
            // What was read then is seen again, though a month or more has gone by.
            for (type in dead) blind[type] = maxOf(blind[type] ?: 0L, minOf(now - 30 * DAY, earlier[type]?.minus(DAY) ?: Long.MAX_VALUE))
            val before = copy()
            val told = mirror.state.value.version
            var calls = 0
            connect.onCall = {
                if (calls++ == call) {
                    failure?.let { throw it }
                    connect.onCall = {}
                    runBlocking { meanwhile() }
                }
            }
            try {
                mirror.pull()
            } catch (_: CancellationException) {
                return null
            } finally {
                connect.onCall = {}
            }
            return if (copy() != before && mirror.state.value.version == told) "what is here changed, and no page hears of it" else null
        }

        private suspend fun readsWell(): String? {
            reads(null, 0)?.let { return it }
            if (mirror.state.value.failed.isNotEmpty()) return "didn't read ${mirror.state.value.failed}"
            for (type in KINDS) {
                val kind = kind(type)
                val here = store.external(kind.key, 0, Long.MAX_VALUE).associateBy { it.uid }
                if (type !in allowed) {
                    if (type in read && here.isNotEmpty()) return "${kind.key} may not be read any more, and is still here"
                    read -= type
                    continue
                }
                val month = now - 30 * DAY
                // Without access to older data, what came since the last read is still seen.
                val from = if (history) 0L else minOf(month, earlier[type] ?: month)
                read += type
                dead -= type
                if (history) blind -= type
                val kept = kind.keepDays?.let { now - it * DAY } ?: 0L
                val there = APPS.flatMap { app -> connect.there(type, app) }.mapNotNull(kind::row).filter { it.end >= kept }.associateBy { it.uid }
                for (row in there.values) if (row.start >= from && here[row.uid] != row) return "${kind.key} of ${row.app}: ${row.value} there, ${here[row.uid]?.value} here"
                for (row in here.values) {
                    if (row.uid !in there && row.start >= (blind[type] ?: 0L)) return "${kind.key} of ${row.app}: ${row.value} here, and no longer there"
                    if (row.uid in there && there[row.uid] != row && row.start >= (blind[type] ?: 0L)) return "${kind.key} of ${row.app}: ${there[row.uid]?.value} there, ${row.value} here"
                }
            }
            return null
        }
    }

    private fun play(steps: List<Step>): Pair<Int, String>? = runBlocking {
        val world = World()
        try {
            steps.forEachIndexed { i, step -> world.take(step)?.let { return@runBlocking i to it } }
            null
        } finally {
            world.close()
        }
    }

    /** The same failure with as few steps as it takes. */
    private fun shortest(steps: List<Step>): List<Step> {
        var few = steps
        var i = 0
        while (i < few.size) {
            val without = few.filterIndexed { at, _ -> at != i }
            if (play(without) != null) few = without else i++
        }
        return few
    }

    private fun live(vararg seeds: Int) {
        val stories = LinkedHashSet<String>()
        var failed = 0
        for (seed in seeds) {
            val random = Random(seed)
            val steps = List(STEPS) {
                var at = random.nextInt(Act.entries.sumOf { it.weight })
                val act = Act.entries.first { a -> (at < a.weight).also { at -= a.weight } }
                Step(act, random.nextInt(KINDS.size), random.nextInt(4), random.nextInt(APPS.size), random.nextInt(8))
            }
            val (at, _) = play(steps) ?: continue
            failed++
            if (stories.size >= 6) continue
            val few = shortest(steps.take(at + 1))
            val (last, what) = play(few) ?: error("seed $seed doesn't go wrong every time")
            stories += few.take(last + 1).joinToString("\n  ", "seed $seed\n  ") + "\n  => $what"
        }
        if (failed > 0) fail(stories.joinToString("\n", "$failed of ${seeds.size}\n"))
    }

    // Of 600 lives, those that noticed most of the errors put into the code on purpose. Four of these no other test sees: a record that an edit left
    // empty and that stays, old rows that go without a screen being told, a dead token that is followed further, and one asked for only after the read.
    @Test
    fun `the copy is what is there after every read that went through`() =
        live(6, 9, 10, 12, 36, 54, 55, 58, 66, 83, 96, 108, 147, 153, 156, 174, 182, 183, 204, 225, 238, 267, 322, 333, 335, 393, 440, 487, 576)

    private companion object {
        const val DAY = 86_400L
        const val STEPS = 30
        val APPS = listOf("com.scale", "com.other")
        val KINDS = listOf(WeightRecord::class, StepsRecord::class, NutritionRecord::class)
    }
}
