package club.touchtech.openmemeband.health

import android.content.Context
import android.content.res.Configuration
import club.touchtech.openmemeband.health.SleepDiaryStore.Entry
import club.touchtech.openmemeband.health.SleepDiaryStore.isAtypicalContext
import club.touchtech.openmemeband.ui.trends.diaryFactorLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

/** What was said of a morning is in one place, and only what was in sight was said of. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SleepDiaryTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** The keys of all the diary has a name for, and those of them that the quick card always shows. */
    private val every = SleepDiaryStore.Factor.entries.map { it.key }.toSet()
    private val common = setOf("caffeine", "late_workout", "travel", "shift_work", "atypical")

    private fun entry(day: Long) = SleepDiaryStore.get(context, day)

    @Before
    fun empty() {
        context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE).edit().clear().commit()
        File(context.filesDir, "sleep_diary.json").delete()
    }

    @Test
    fun `the diary keeps only the answers given`() {
        SleepDiaryStore.save(context, 20_000, Entry(factors = setOf("alcohol")))
        val entry = SleepDiaryStore.get(context, 20_000)!!
        assertNull(entry.quality)
        assertNull(entry.energy)
        SleepDiaryStore.update(context, 20_000) { it.copy(factors = emptySet()) }
        assertNull(SleepDiaryStore.get(context, 20_000))
    }

    @Test
    fun `quick answers from before are part of the diary, once`() {
        val notes = context.getSharedPreferences("sleep_notes", Context.MODE_PRIVATE)
        SleepDiaryStore.save(context, 20_001, Entry(quality = 5))
        SleepDiaryStore.save(context, 20_003, Entry(energy = 1))
        notes.edit().putBoolean("atypical_20000", true).putString("quality_20000", "GOOD").putString("quality_20001", "POOR")
            .putStringSet("tags_20001", setOf("Cafeína tarde", "vinho")).putString("rating_20001", "TIRED")
            .putString("rating_20002", "RESTED").putString("rating_20003", "OKAY").putLong("no_beats_dismissed_at", 7)
            // As the quick card wrote its own in either language.
            .putStringSet("tags_20004", setOf("Late caffeine", "Evening workout", "Travel", "Shift change"))
            .putStringSet("tags_20005", setOf("Cafeína tarde", "Treino à noite", "Viagem", "Mudança de turno"))
            .putStringSet("tags_20006", setOf("VINHO")).putBoolean("atypical_20007", false)
            .putString("quality_20008", "FAIR").putBoolean("atypical_20009", true).commit()
        val all = SleepDiaryStore.all(context)
        assertTrue(all.getValue(20_000).isAtypicalContext())
        assertEquals(4, all.getValue(20_000).quality)
        assertEquals("the diary's own answer wins", listOf(5, 2, setOf("caffeine", "own:vinho")), all.getValue(20_001).run { listOf(quality, energy, factors) })
        assertEquals("how one woke up says nothing of the rest", 4 to emptyMap<String, Boolean>(), all.getValue(20_002).let { it.energy to it.told })
        assertEquals("the diary's own answer wins", 1, all.getValue(20_003).energy)
        for (day in 20_004L..20_005) assertEquals(common.associateWith { it != "atypical" }, all.getValue(day).told)
        assertEquals("a word is spelled in one way", common.associateWith { false } + ("own:vinho" to true), all.getValue(20_006).told)
        assertFalse("nothing was said of it", 20_007L in all)
        assertEquals(3 to common.associateWith { false }, all.getValue(20_008).let { it.quality to it.told })
        assertEquals(common.associateWith { it == "atypical" }, all.getValue(20_009).told)
        assertEquals("what was said of a morning is in one place", setOf("no_beats_dismissed_at"), notes.all.keys)
        SleepDiaryStore.update(context, 20_000) { it.copy(factors = emptySet()) }
        assertFalse(entry(20_000)!!.isAtypicalContext())
    }

    /** The factors are out of sight while only how one woke up is answered, and the quick card doesn't show all of them. */
    @Test
    fun `a morning tells only of what was in sight`() {
        SleepDiaryStore.update(context, 20_000) { it.copy(energy = 4) }
        assertEquals(emptyMap<String, Boolean>(), entry(20_000)!!.told)
        SleepDiaryStore.answer(context, 20_000) { it.copy(quality = 4) }
        assertEquals(common.associateWith { false }, entry(20_000)!!.told)
        SleepDiaryStore.tag(context, 20_000, "alcohol")
        assertEquals(common.associateWith { false } + ("alcohol" to true), entry(20_000)!!.told)
        SleepDiaryStore.save(context, 20_100, Entry(quality = 3))
        assertEquals("the longer diary shows them all", every.associateWith { false }, entry(20_100)!!.told)
        assertNull("a night that nobody wrote of", entry(20_101))
        // What one answer had in sight stays told when the next one shows less.
        SleepDiaryStore.answer(context, 20_100) { it.copy(factors = setOf("travel")) }
        assertEquals(every.associateWith { it == "travel" }, entry(20_100)!!.told)
    }

    /** Earlier versions didn't write it down. The quick card had only the common factors, and neither asked the energy nor took a note. */
    @Test
    fun `an answer from before tells of what must have been in sight`() {
        File(context.filesDir, "sleep_diary.json").writeText(
            """{"20000":{"quality":4,"factors":["caffeine"],"note":""},"20001":{"energy":2,"factors":["caffeine"],"note":""},"20002":{"factors":["travel"],"note":"vizinho"},"20003":{"quality":3,"factors":["alcohol"],"note":""}}""",
        )
        assertEquals(common.associateWith { it == "caffeine" }, entry(20_000)!!.told)
        assertEquals(every.associateWith { it == "caffeine" }, entry(20_001)!!.told)
        assertEquals(every.associateWith { it == "travel" }, entry(20_002)!!.told)
        assertEquals("the quick card had no alcohol", every.associateWith { it == "alcohol" }, entry(20_003)!!.told)
        SleepDiaryStore.update(context, 20_000) { it.copy(energy = 3) }
        assertEquals("how one woke up was asked now, and the rest then", common.associateWith { it == "caffeine" }, entry(20_000)!!.told)
    }

    @Test
    fun `what was told of lately is asked of the mornings around it`() {
        SleepDiaryStore.save(context, 20_000, Entry(factors = setOf("alcohol", "own:Vinho", "own:chá", "noise")))
        val asked = listOf("caffeine", "late_workout", "travel", "shift_work", "atypical", "alcohol", "noise", "own:chá", "own:Vinho")
        for (day in listOf(20_000L, 20_001L, 20_042L, 19_958L)) assertEquals("$day", asked, SleepDiaryStore.offered(context, day).toList())
        for (day in listOf(20_043L, 19_957L)) assertEquals("$day", common, SleepDiaryStore.offered(context, day))
        SleepDiaryStore.answer(context, 20_001) { it.copy(quality = 4) }
        assertEquals(asked.associateWith { false }, entry(20_001)!!.told)
        SleepDiaryStore.save(context, 20_002, Entry(quality = 4))
        assertEquals("the longer diary shows one's own words too", (every + "own:chá" + "own:Vinho").associateWith { false }, entry(20_002)!!.told)
    }

    /** There is room for eight. The others are there when the morning has them, and can be typed again. */
    @Test
    fun `of many words of one's own the most used are asked`() {
        for (day in 1..9) SleepDiaryStore.update(context, 20_000L + day) { it.copy(factors = (day..9).map { n -> "own:w$n" }.toSet()) }
        fun words(day: Long) = SleepDiaryStore.offered(context, day).filter { it !in every }
        assertEquals((2..9).map { "own:w$it" }, words(20_020))
        assertEquals((1..9).map { "own:w$it" }, words(20_001))
    }

    @Test
    fun `a word that was mistyped and taken off leaves nothing`() {
        SleepDiaryStore.update(context, 20_000) { it.copy(energy = 4) }
        SleepDiaryStore.tag(context, 20_000, "xa")
        assertEquals(listOf("xa"), entry(20_000)!!.words)
        SleepDiaryStore.answer(context, 20_000) { it.copy(factors = it.factors - "own:xa") }
        assertEquals(common.associateWith { false }, entry(20_000)!!.told)
        assertFalse("xa" in File(context.filesDir, "sleep_diary.json").readText())
    }

    @Test
    fun `how one woke up is the energy of the diary, in three answers`() {
        assertEquals(listOf(null, "TIRED", "TIRED", "OKAY", "RESTED", "RESTED"), listOf(null, 1, 2, 3, 4, 5).map { SleepDiaryStore.Waking.of(it)?.name })
        SleepDiaryStore.Waking.entries.forEach { assertEquals(it, SleepDiaryStore.Waking.of(it.energy)) }
    }

    @Test
    fun `a word of one's own is there once however it is written, and one that the diary has a name for is that`() {
        fun typed(vararg words: String) = words.fold(Entry()) { entry, word -> entry.tagged(word) }.factors
        assertEquals(setOf("own:chá", "own:banho"), typed(" chá ", "banho", "CHÁ"))
        assertEquals(setOf("alcohol"), typed("Álcool", "álcool"))
        assertEquals("what doesn't fit is cut", setOf("own:" + "a".repeat(32)), typed("a".repeat(40)))
        assertEquals("one more than there is room for", (1..8).map { "own:w$it" }.toSet(), typed(*(1..9).map { "w$it" }.toTypedArray()))
        assertEquals("what the diary has a name for takes no room", (1..8).map { "own:w$it" }.toSet() + "alcohol", typed(*(1..8).map { "w$it" }.toTypedArray(), "álcool"))
        assertEquals(emptySet<String>(), typed("", "  ", "a\nb"))
        // As it was spelled on another morning.
        SleepDiaryStore.tag(context, 20_000, "Chá verde")
        SleepDiaryStore.tag(context, 20_300, "chá VERDE")
        assertEquals(listOf("Chá verde"), entry(20_300)!!.words)
    }

    @Test
    fun `what the diary calls each factor is that factor, in both languages`() {
        for (language in listOf("en", "pt-BR")) {
            val resources = context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }).resources
            for (factor in SleepDiaryStore.Factor.entries) {
                val name = resources.getString(diaryFactorLabel(factor))
                assertEquals("$language: $name", setOf(factor.key), Entry().tagged(name).factors)
            }
        }
    }

    @Test
    fun `a morning is read back as it was told`() {
        val told = Entry(3, 4, setOf("alcohol", "own:chá", "own:banho"), "vizinho", asked = setOf("alcohol", "travel", "own:chá"))
        SleepDiaryStore.update(context, 20_000) { told }
        SleepDiaryStore.update(context, 20_001) { it.copy(energy = 2) }
        val all = SleepDiaryStore.all(context).mapValues { it.value.copy(updatedAt = told.updatedAt) }
        assertEquals(mapOf(20_000L to told, 20_001L to Entry(energy = 2, asked = emptySet(), updatedAt = told.updatedAt)), all)
        assertEquals(listOf("banho", "chá"), told.words)
        SleepDiaryStore.update(context, 20_000) { Entry(factors = setOf("own:chá")) }
        assertEquals("a word is an answer too", listOf("chá"), entry(20_000)?.words)
        SleepDiaryStore.update(context, 20_000) { it.copy(factors = emptySet()) }
        assertNull(entry(20_000))
    }
}
