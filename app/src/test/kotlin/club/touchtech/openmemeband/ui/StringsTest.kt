package club.touchtech.openmemeband.ui

import club.touchtech.openmemeband.protocol.discovery.PersonalRange
import club.touchtech.openmemeband.ui.components.holding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Rules every written string follows, checked on the resource files themselves. */
class StringsTest {
    private val res = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }

    /** Beginnings of the names of texts whose words aren't the app's to choose: see [found]. */
    private val notOurWords = listOf("control_words", "traxk_ai_told", "wrist_menu_")

    private fun strings(folder: String): Map<String, String> = File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
        Regex("<string name=\"([^\"]+)\"[^>]*>(.*?)</string>", RegexOption.DOT_MATCHES_ALL).findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }
    }.toMap()

    @Test
    fun `the app calls itself by one name`() {
        assertEquals(emptyList<String>(), listOf("values", "values-pt-rBR").flatMap { f -> strings(f).filterValues { "OpenMemeBand" in it }.keys })
    }

    /** "1 noites": a number next to a noun needs a plural, unless the number is one the code fixes above one. */
    @Test
    fun `a counted noun can be singular`() {
        val fixed = setOf(
            "disc_alike_missing", "disc_sentinel_missing", "explore_too_few_why", "jetlag_not_enough", "trends_days_back", "traxk_alert_resting_body",
            "traxk_alert_hrv_body", "traxk_alert_sleep_body", "traxk_alert_days_n", "traxk_sleep_pattern_building", "disc_change_missing",
            "disc_change_intro", "disc_change_none", "disc_alike_intro", "disc_alike_no_tags", "disc_alike_tag", "disc_trial_length",
            "disc_trial_wait", "rules_minutes", "rules_heart_body", "rules_heart_breathe_body", "explore_days", "ux_symptom_why_sub",
            "phase9_report_days", "traxk_suggest_why_steps", "traxk_symptom_few", "traxk_symptom_compare_note", "traxk_keep_days",
            "traxk_keep_confirm_body", "traxk_patterns_against", "traxk_patterns_steady", "traxk_patterns_thin", "need_debt_unknown",
            "need_debt_sentence", "need_debt_none_sentence", "low_learning", "cycle_lengths_value",
            "wstory_too_few_why", "effort_bars_spoken", "light_evening", "light_rhythm_hours", "light_rhythm_few", "light_how_names", "cpap_points",
            // Of the five that are needed.
            "movers_days_of",
            // A number with decimals: "1.0 days".
            "traxk_band_state_rate_sub", "traxk_band_state_left_sub",
            // The most that a goal can be.
            "prof_invalid",
        )
        val nouns = "noites|dias|horas|leituras|treinos|medições|registros|minutos|sessões|pontos|nights|days|hours|readings|workouts|records|minutes|sessions|points"
        val found = listOf("values", "values-pt-rBR").flatMap { f ->
            strings(f).filter { (name, text) -> name !in fixed && Regex("%\\d\\\$[ds]( |\\\\u00A0)($nouns)\\b").containsMatchIn(text) }.map { "$f ${it.key}: ${it.value}" }
        }
        assertEquals(emptyList<String>(), found)
    }

    /** Every page, score and notice holds a night against [PersonalRange]. A text with another stretch of time, a median or an average would tell of another calculation. */
    @Test
    fun `what is usual for a night is told as the one range it is`() {
        val weeks = "${PersonalRange.WINDOW_DAYS / 7}\\\\u00A0(weeks|semanas)"
        val timed = listOf(
            "low_within", "low_above", "low_below", "low_how_usual", "move_within", "move_above", "move_below",
            "truth_breathing_within", "truth_breathing_above", "truth_breathing_below", "truth_breathing_how_usual",
            "trends_hrv_range", "ux_vital_reference", "bed_usual", "bed_slept_usual", "bed_how_usual",
            "traxk_pattern_sleep_reference", "traxk_pattern_rest_reference", "traxk_pattern_hrv_reference", "traxk_pattern_method",
        )
        val short = listOf(
            "disc_usual_intro", "ready_measured", "readiness_reason_hrv", "readiness_reason_resting_hr", "readiness_reason_none",
            "readiness_reason_sleep", "readiness_reason_sleep_work", "readiness_reason_sleep_off",
            "trends_readiness_note", "info_readiness_what", "traxk_pattern_sleep_short", "traxk_pattern_rest_high", "traxk_pattern_hrv_low",
            "traxk_sleep_pattern_short", "traxk_sleep_pattern_long", "traxk_sleep_pattern_similar", "traxk_sleep_briefing_reference",
            "traxk_morning_sleep_short", "traxk_morning_sleep_long", "traxk_morning_sleep_on_target", "traxk_morning_evidence_sleep",
            "traxk_alert_resting", "traxk_alert_hrv", "traxk_alert_resting_body", "traxk_alert_hrv_body", "traxk_learned_range",
        )
        val another = Regex("\\d(\\\\u00A0| )(days|dias|nights|noites)|median|averag|média|baseline|padrão recente|referência", RegexOption.IGNORE_CASE)
        val wrong = listOf("values", "values-pt-rBR").flatMap { folder ->
            val all = strings(folder)
            (timed.filter { !Regex(weeks).containsMatchIn(all[it].orEmpty()) } + (timed + short).filter { name -> all[name]?.let(another::containsMatchIn) ?: true })
                .distinct().map { "$folder $it: ${all[it]}" }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** Only the words to search a setting by have it as people type it. */
    @Test
    fun `an oxygen measure has its small 2`() {
        val found = listOf("values", "values-pt-rBR").flatMap { f ->
            strings(f).filter { (name, text) -> !name.startsWith("control_words") && Regex("(VO|SpO)2").containsMatchIn(text) }.map { "$f ${it.key}: ${it.value}" }
        }
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun `durations are written in one way`() {
        val found = listOf("values", "values-pt-rBR").flatMap { f ->
            strings(f).filterValues { Regex("%\\d\\\$d ?h[ \\\\u0A]*%\\d\\\$(02)?d ?(m|min)\\b").containsMatchIn(it) }.map { "$f ${it.key}: ${it.value}" }
        }
        assertEquals(listOf("values", "values-pt-rBR").map { "$it trends_dur_hm: %1\$dh\\u00A0%2\$02dm" }, found)
    }

    /** "131" at the end of a line and "bpm" on the next, "6:10" and "PM", or "6" and "weeks": the space between them is one that doesn't break. */
    @Test
    fun `a number keeps its unit`() {
        val loose = Regex("(%(\\d\\\$)?[\\d.,]*[dsf]|\\d)\\+? (${RealApp.UNITS}|${RealApp.TIMES}|metros|metres)(?![\\p{L}\\d/])")
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { ("<string " in it || "<item " in it) && loose.containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        assertEquals("write \\u00A0 before the unit in", "", found.joinToString("\n"))
    }

    private val written = Regex("\"(?:[^\"\\\\]|\\\\.)*\"")

    /** The lines of code of the screens, each with the name of its file. */
    private fun code(folder: String = "ui"): List<Pair<String, String>> = File(res.parentFile, "kotlin/club/touchtech/openmemeband/$folder").walk().filter { it.extension == "kt" }
        .flatMap { file -> file.readLines().map { file.name to it.trim() } }.filterNot { (_, line) -> line.startsWith("/*") || line.startsWith("*") || line.startsWith("//") }.toList()

    /** The same for what the screens put together themselves: "$metres m", or the pattern "h:mm a". */
    @Test
    fun `a number keeps its unit in the code of the screens`() {
        val loose = Regex("(\\}|\\$\\w+|%[\\d.,]*[dsf]|\\d|h:mm)\\+? (${RealApp.UNITS}|a)(?![\\p{L}\\d/])")
        // A unit can come from the texts as well: "$value ${stringResource(R.string.unit)}", or the same with a plus.
        val units = Regex("<string name=\"(\\w+)\">(${RealApp.UNITS})</string>")
        val names = File(res, "values").listFiles { f -> f.name.startsWith("strings") }!!.flatMap { f -> units.findAll(f.readText()).map { it.groupValues[1] } }.joinToString("|")
        val joined = Regex(" (\\$\\{|\" \\+ )[\\w.]*\\(R\\.string\\.($names)\\)")
        val found = code().filter { (_, line) -> joined.containsMatchIn(line) || written.findAll(line.substringBefore(" // ")).any { loose.containsMatchIn(it.value) } }
        assertEquals("write \\u00A0 before the unit in", "", found.joinToString("\n") { (file, line) -> "$file: $line" })
    }

    /** Dots stand where someone's words are missing. Only a meeting on the ribbon ends in them: the calendar takes a title of any length. */
    @Test
    fun `no text ends in dots`() {
        val found = code().filter { (file, line) -> "TextOverflow." in line && file != "LivingRibbon.kt" }
        assertEquals("let the text go on in the next line in", "", found.joinToString("\n") { (file, line) -> "$file: $line" })
    }

    /** "…" at the end of a line and "7K2F" on the next: there the text would look cut. */
    @Test
    fun `dots stay with the code after them`() {
        val loose = Regex("…(\" \\+|[\\p{L}\\d%\$])")
        val texts = listOf("values", "values-pt-rBR").flatMap { f -> strings(f).filterValues(loose::containsMatchIn).map { "$f ${it.key}: ${it.value}" } }
        val found = texts + code().filter { (_, line) -> loose.containsMatchIn(line) }.map { (file, line) -> "$file: $line" }
        assertEquals("write \\uFEFF after the dots in", "", found.joinToString("\n"))
    }

    /**
     * "168 passos/" at the end of a line and "min" on the next: Android may begin a line after a slash. "km/h" goes without the mark, because the voice of
     * a screen reader may know it only as it is always written; the check at the end of each test sees it if it is ever parted.
     */
    @Test
    fun `a unit stays whole at its slash`() {
        val loose = Regex("(?:kcal|m[lL]|L|mg|kg|[Pp]assos|[Ss]teps)/(?:min|h|kg|dL)\\b")
        val texts = listOf("values", "values-pt-rBR").flatMap { f -> strings(f).filterValues(loose::containsMatchIn).map { "$f ${it.key}: ${it.value}" } }
        val found = texts + code().filter { (_, line) -> written.findAll(line.substringBefore(" // ")).any { loose.containsMatchIn(it.value) } }.map { (file, line) -> "$file: $line" }
        assertEquals("write \\uFEFF after the slash in", "", found.joinToString("\n"))
    }

    /** "28:00" at the end of a line and "· 140 bpm" on the next: the mark between two facts, or between the ends of a range, belongs to the words before it. */
    @Test
    fun `a mark between two facts stays with the first`() {
        val (inTexts, inCode) = listOf("${RealApp.MARKS}/", RealApp.MARKS).map { Regex(" [$it]( |\"|\$)") }
        val texts = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { ("<string " in it || "<item " in it) && inTexts.containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        val found = texts + code().filter { (_, line) -> inCode.containsMatchIn(line.substringBefore(" // ")) }.map { (file, line) -> "$file: $line" }
        assertEquals("write \\u00A0 before the mark in", "", found.joinToString("\n"))
    }

    /** "de 241" at the end of a line and "a 844 pontos" on the next: a range is read in one breath. */
    @Test
    fun `a range of numbers is held whole`() {
        val number = "(?:%\\d\\$[\\d.,]*[df]|\\d[\\d.,]*)(?:%%?)?"
        val loose = Regex("(?<![\\d:.,/\$])$number(?: (?:a|to|–)(?: |\\\\u00A0)|\\\\u00A0(?:a|to|–) )(?=$number)")
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { ("<string " in it || "<item " in it) && loose.containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        assertEquals("write \\u00A0 at both sides of what joins the two in", "", found.joinToString("\n"))
    }

    /** "Resting 54 · average" at the end of a line and "81" alone on the next: a word stays with the number that it speaks of. */
    @Test
    fun `a word between two marks stays with its number`() {
        val loose = Regex("(>|· )[\\p{L}-]+[:.]? %(\\d\\\$)?d(?:\\\\u00A0(?:de|of)\\\\u00A0%(\\d\\\$)?d)?(?=\\\\u00A0·|<)")
        // "%1$s: %2$d" and nothing more is a part of a list, put together with marks in the code.
        val part = Regex(">%\\d\\\$s: %\\d\\\$d<")
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { "\\u00A0·" in it && loose.containsMatchIn(it) || part.containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        assertEquals("write \\u00A0 before the number in", "", found.joinToString("\n"))
    }

    /** "REM 1h 59m · 5" at the end of a line and "nights" on the next. */
    @Test
    fun `a counted noun stays with its number`() {
        val loose = Regex(">%(\\d\\\$)?[ds] [\\p{L}-]+</item>")
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { loose.containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        assertEquals("write \\u00A0 after the number in", "", found.joinToString("\n"))
    }

    /**
     * "Seu normal: 115 bpm (treinos comparados: 4)" is a form filled in. In the middle of a text a count is said as one, "em 4 treinos". What begins with its name is
     * a label, "Treinos importados: 12", also with a comma in it.
     */
    @Test
    fun `a count in the middle of a text is said as one`() {
        val filledIn = Regex("(?:[(·]|%\\d\\$[^<]*,)(?: |\\\\u00A0)*(?:\\p{L}+ ){0,2}\\p{L}+:(?: |\\\\u00A0)%\\d\\$,?d(?!%%|(?: |\\\\u00A0)\\p{L}| de | of )")
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { ("<string " in it || "<item " in it) && filledIn.containsMatchIn(it.substringAfter('>')) }.map { "$folder/${file.name}: ${it.trim()}" }
            }
        }
        assertEquals("give it a plural of its own in", "", found.joinToString("\n"))
    }

    /** With "Mais" held to the 3 and not the 3 to "treinos", the number was alone at the end of its line. */
    @Test
    fun `a count inside a sentence is held to its noun and to nothing else`() {
        assertEquals("Mais 3\u00A0treinos", "Mais 3 treinos".holding(3))
        assertEquals("+5\u00A0pontos", "+5 pontos".holding(5))
        assertEquals("7\u00A0noites conferidas", "7\u00A0noites conferidas".holding(7))
        assertEquals("Falta 1\u00A0min para o recomendado.", "Falta 1\u00A0min para o recomendado.".holding(1))
    }

    /** Android's own dates with an hour have a space that breaks before AM or PM. */
    @Test
    fun `an hour that Android writes keeps its AM or PM`() {
        val android = Regex("DateUtils\\.formatDateTime\\(|getTimeFormat\\(|getDateTimeInstance\\(|ofLocalizedDateTime\\(|\"hm\"")
        val files = code().groupBy({ it.first }, { it.second }).filterValues { lines -> lines.any(android::containsMatchIn) && lines.none { "wholeHours()" in it } }.keys
        assertEquals("write it with dateTimeText or timeFormat, or end it with wholeHours() in", emptySet<String>(), files)
    }

    /**
     * Android's share sheet has one line of some 88 dp for the name of what takes the file, in letters of 12 sp: about 14 of them. The rest is cut,
     * and nothing there shows it whole.
     */
    @Test
    fun `the name on Android's share sheet is short enough for it`() {
        val takes = Regex("android:label=\"@string/(\\w+)\"[^<]*<intent-filter>\\s*<action android:name=\"android.intent.action.SEND\"")
        val name = takes.findAll(File(res.parentFile, "AndroidManifest.xml").readText()).map { it.groupValues[1] }.toList()
        assertEquals("what takes a file from other apps", listOf("qrc_share_label"), name)
        val said = listOf("values", "values-pt-rBR").map { folder ->
            File(res, folder).listFiles()!!.firstNotNullOf { Regex("<string name=\"${name.single()}\">([^<]*)<").find(it.readText())?.groupValues?.get(1) }
        }
        assertEquals("longer than 14 letters", emptyList<String>(), said.filter { it.length > 14 })
    }

    /**
     * "Ant. 28d", "Lotes pendentes p/ Conexão Saúde", "cobertura esparsa": cut to fit, or words of those who made the app. Not asked of the words to search
     * a setting by, which are as people type them, nor of what is told to an assistant.
     */
    @Test
    fun `no text needs a dictionary`() {
        val hard = mapOf(
            "values-pt-rBR" to "\\d+d\\b| p/|\\bAnt\\.|\\blotes?\\b|espars[ao]|majoritariamente|localmente|(registros?|histórico|arquivos?|dados|resumo|comparação) loca(l|is)\\b|" +
                "auditoria|auditando|\\bFC\\b|\\blog\\b|\\w\\(s\\)|\\bmedian[ao]s?\\b|\\bamostra(s|gem|gens)?\\b|metadado|sess(ão|ões) (principa|de sono)|\\blacunas?\\b|" +
                "\\bcobertura\\b|evidência|keystore|\\bcache\\b|OAuth|\\bdespertares\\b|cifrad|\\bfases? d[eo] sono|\\bresp\\.|\\bppm\\b|VFC \\(RMSSD\\)|janela d[eo] sono",
            "values" to "\\d+d\\b|\\bPrev\\b|\\bmedian|\\bsampl|\\bvs\\b|\\bdeltas?\\b|\\w\\(s\\)|\\bbatch|unparsed|\\baudit|metadata|payload|\\blocally\\b|" +
                "\\blocal (record|history|summary|comparison|file|send|request|sleep|night|category|data|health)|keystore|\\bcache\\b|\\bcoverage\\b|\\bsparse|\\bHR\\b|\\bsleep sessions?\\b|" +
                "\\bdefer|OAuth|evidence|awakening|\\bspm\\b|HRV \\(RMSSD\\)|\\bsleep window",
        )
        assertEquals("say it as you would to a friend in", "", found(hard).joinToString("\n"))
    }

    /** The app compares a person with their own days. With two names for that, one of them reads as something else. */
    @Test
    fun `what is usual for a person has one name`() {
        val other = mapOf("values-pt-rBR" to "\\bhabitua(l|is)\\b", "values" to "\\byour normal\\b")
        assertEquals("say \"seu normal\" and \"your usual\" in", "", found(other).joinToString("\n"))
    }

    /** "Meta concluída" on the page of a week and "Meta atingida" on its chart were the same goal. */
    @Test
    fun `a goal that was met is said in one word`() =
        assertEquals("say \"meta atingida\" in", "", found(mapOf("values-pt-rBR" to "\\bmetas?\\b.*\\bconclu")).joinToString("\n"))

    /** "Enviar" on one page and "mandar" on the next, "escolher" here and "selecionar" there: a second verb looks like a second thing to do. */
    @Test
    fun `what a person does has one verb`() {
        val other = mapOf("values-pt-rBR" to "\\bmand(?:a|e|ar|ou|am|aram|em|ando|ad[oa]s?)\\b|\\bselecion\\p{L}*")
        assertEquals("say \"enviar\" and \"escolher\" in", "", found(other).joinToString("\n"))
    }

    /** "Coração em repouso" in Hoje, "Frequência em repouso" in Histórico and "Repouso" in Descobertas were one number, and whoever read them looked for three. */
    @Test
    fun `a measure has one name`() {
        val other = mapOf(
            "values-pt-rBR" to "SpO₂|oxigenação|saturação|\\boxigênio dormindo|^Oxigênio<|coração em repouso|batimentos? em repouso|coração alto|batimento máximo|" +
                "zonas? de batimentos|alertas cardíacos|^(?:Batimentos|Coração)<|variação do coração|variação \\(VFC\\)|variabilidade cardíaca|" +
                "VFC (?:normal )?da noite|^VFC<|respiração (?:dormindo|durante)|^Respiração<|monitoramento (?:cardíaco|de estresse|de oxigênio)|(?:subida|elevação) acumulada",
            "values" to "SpO₂|\\boxygen asleep|^Oxygen<|\\bresting heart\\b(?! rate)|\\bheart zones|\\bnight HRV|variability of the night|heart-rate variability|" +
                "^(?:Variability|HRV)<|\\breadiness\\b|\\bbreathing asleep|^Breathing<|^Ascent<",
        )
        // Under its name, the page of the oxygen says what doctors and other apps call it. An area of the tab Saúde, "Coração", is no measure.
        val found = found(other).filterNot { "name=\"today_spo2\"" in it || "name=\"ov_area_" in it }
        assertEquals("say \"frequência em repouso\", \"VFC noturna\", \"oxigênio no sangue\" and \"respiração no sono\" in", "", found.joinToString("\n"))
    }

    /**
     * The lines of each folder's texts that hold one of its [words]. Left out: what people type in the search, what the assistant is told, and
     * the names of the band's own menu, which stay as the wrist shows them ("Compartilhar FC").
     */
    private fun found(words: Map<String, String>): List<String> {
        // What stands for a number, "%2$02d", is no word.
        val filled = Regex("%\\d\\$[\\d.]*[a-z]")
        return words.flatMap { (folder, those) ->
            val one = Regex(those, RegexOption.IGNORE_CASE)
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file ->
                file.readLines().filter { ("<string " in it || "<item " in it) && notOurWords.none { name -> "name=\"$name" in it } }
                    .mapNotNull { line -> one.find(line.substringAfter('>').replace(filled, ""))?.let { "$folder/${file.name} [${it.value.trim()}]: ${line.trim()}" } }
            }
        }
    }

    /** What no screen shows any more would go on being translated, checked and shipped. */
    @Test
    fun `every text is shown somewhere`() {
        val used = Regex("(?:\\bR\\.(?:string|plurals)\\.|@(?:string|plurals)/)(\\w+)")
        val shown = listOf("main", "debug", "published").map { File(res.parentFile.parentFile, it) }.flatMap { it.walk() }
            .filter { it.extension in setOf("kt", "java", "xml") }.flatMapTo(mutableSetOf()) { file -> used.findAll(file.readText()).map { it.groupValues[1] } }
        val texts = File(res, "values").listFiles { f -> f.name.startsWith("strings") }!!
            .flatMap { file -> Regex("<(?:string|plurals) name=\"(\\w+)\"").findAll(file.readText()).map { it.groupValues[1] } }
        // Material's own, said in the words of the app.
        val material = { name: String -> name == "close_sheet" || name.startsWith("m3c_") }
        assertEquals("take out, in both languages,", "", (texts - shown).filterNot(material).sorted().joinToString("\n"))
    }

    /** Every date goes through Format.kt, which keeps the day and the month on one line, and puts the month first where the language does. */
    @Test
    fun `a date is written in one place`() {
        val byHand = Regex("ofLocalizedDate\\(|ofLocalizedDateTime\\(|getDate(?:Time)?Instance\\((?:\\w+\\.)*(?:MEDIUM|LONG|FULL)|getBestDateTimePattern\\(|formatDateRange\\(|formatDateTime\\(|\"[^\"]*(?:d[^\"A-Za-z]+MMM|MMM[^\"A-Za-z]+d)[^\"]*\"")
        val found = code("").filter { (file, line) -> file != "Format.kt" && byHand.containsMatchIn(line) }.map { (file, line) -> "$file: $line" }
        assertEquals("write it with fullDate, ShortDate, datePattern or dateTimeText", "", found.joinToString("\n"))
    }

    /** The same moment was "28 de dez. de 2026, 20:43" on one page and "Hoje, 20:43" on the next. */
    @Test
    fun `a day with its hour is written in one way`() {
        // A widget isn't drawn again at midnight, so there a day has its date and not the name "today".
        val byAndroid = code("").filter { (file, line) -> file !in setOf("Format.kt", "HomeWidgets.kt") && "dateTimeText(" in line }.map { (file, line) -> "$file: $line" }
        assertEquals("take whenText, or momentText inside a sentence", "", byAndroid.joinToString("\n"))
    }

    /** Seven texts had the straight marks of a keyboard, where all others have “ ”. */
    @Test
    fun `a text quotes as a book does`() {
        val straight = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file -> file.readLines().filter { "\\\"" in it || "&quot;" in it }.map { "$folder/${file.name}: ${it.trim()}" } }
        }
        assertEquals("", straight.joinToString("\n"))
    }

    /** A screen reader has no word for a dash. FigureText draws it where there is no figure, and says that there is no data. */
    @Test
    fun `a missing figure is drawn in one place`() {
        val code = code("").filter { (file, line) -> file != "FigureText.kt" && Regex("\"[—–](?:(?:\\\\u00A0| )[—–])?°?\"").containsMatchIn(line) }.map { (file, line) -> "$file: $line" }
        val texts = listOf("values", "values-pt-rBR").flatMap { folder ->
            File(res, folder).listFiles { f -> f.name.startsWith("strings") }!!.flatMap { file -> file.readLines().filter { Regex(">[—–]°?</").containsMatchIn(it) }.map { "$folder/${file.name}: ${it.trim()}" } }
        }
        assertEquals("give FigureText a null in", "", (code + texts).joinToString("\n"))
    }

    /** "44 – 156" in Portuguese, "44–156" in English, where only whole dates have the spaces: what joins the two ends is a text, and none of the code writes it. */
    @Test
    fun `a range is written the way its language writes it`() {
        val code = code("").filter { (_, line) -> Regex("(?:\\}|\\$\\w+)(?:\\\\u00A0| )?–(?:\\\\u00A0| )?\\$").containsMatchIn(line) }.map { (file, line) -> "$file: $line" }
        val end = "%\\d\\$[\\d.,]*[ds](?:%%)?"
        val texts = mapOf("values" to Regex("$end\\\\u00A0–(?: |\\\\u00A0)$end"), "values-pt-rBR" to Regex("$end–$end")).flatMap { (folder, wrong) ->
            (strings(folder) - "today_date_range").filterValues(wrong::containsMatchIn).map { (name, text) -> "$folder $name: $text" }
        }
        assertEquals("shortRange() or a text joins the two ends in", "", (code + texts).joinToString("\n"))
    }

    /** The same day was "21 de dez. de 2026" in Descobertas and "Seg. 21 dez." on the other pages. */
    @Test
    fun `a day has its long form only where it stands for itself`() {
        // The calendar, a birthday, and what is printed.
        val alone = setOf("Format.kt", "ListsUi.kt", "ProfilePage.kt", "HealthReportSheet.kt", "PressureReport.kt", "SleepPdfReport.kt", "OverviewText.kt")
        assertEquals("dayName() or dateRange() writes it in", "", code("").filter { (file, line) -> "fullDate(" in line && file !in alone }.joinToString("\n") { (file, line) -> "$file: $line" })
    }

    /** "Apagar esta regra?" over a button that says "Excluir": whoever reads only the button has to know what was asked. */
    @Test
    fun `the button of a question says what was asked`() {
        fun String.inside(): String {
            var open = 1
            return takeWhile { open += if (it == '(') 1 else if (it == ')') -1 else 0; open > 0 }
        }
        fun String.text(part: String) = Regex("\\b(?:$part) = [^=]*?R\\.string\\.(\\w+)").find(this)?.groupValues?.get(1)
        val asked = File(res.parentFile, "kotlin").walk().filter { it.extension == "kt" }
            .flatMap { it.readText().split(Regex("\\b(?:ConfirmDialog|ConfirmSheet|OmbDialog)\\(")).drop(1) }.map { it.inside() }
            .mapNotNull { window -> window.text("question|title")?.let { it to (window.text("confirm|action|confirmButton") ?: return@mapNotNull null) } }.toList()
        assertTrue("${asked.size} windows", asked.size > 15)
        val found = listOf("values", "values-pt-rBR").flatMap { folder ->
            val texts = strings(folder)
            asked.map { (question, button) -> texts.getValue(question) to texts.getValue(button) }
                .filter { (question, button) -> "?" in question && !question.contains(button.substringBefore(' '), ignoreCase = true) }.map { (question, button) -> "$folder: $question [$button]" }
        }
        assertEquals("", found.joinToString("\n"))
    }
}
