package club.touchtech.openmemeband.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * An option to choose, a switch and a field to type in look the same on every page. Eight pages had Material's chips with square corners beside the app's round
 * ones, and as many had fields of another shape than the rest.
 */
class OneLookTest {
    private val code = listOf("src/main/kotlin", "app/src/main/kotlin").map(::File).first { it.isDirectory }

    @Test
    fun `what the app draws in its own way is drawn by Material nowhere else`() {
        val used = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            MATERIAL.findAll(file.readText()).map { it.groupValues[1] }.filter { it in OWN }.map { it to file.name }
        }.toList()
        assertTrue("the switch isn't found: $used", "Switch" to "Components.kt" in used)
        assertEquals(emptyList<String>(), used.filter { (part, file) -> OWN[part] != file }.map { (part, file) -> "$file draws Material's $part" })
    }

    /** The second button of a page had an outline on some and a veil on others, and here and there both, one under the other. */
    @Test
    fun `an outlined button lies on a card with a colour of its own and takes its ink`() {
        val outlined = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            text.split("PillButton(").drop(1).map { it.call() }.filter { "PillStyle.OUTLINED" in it && "PillStyle.TONAL ->" !in it }.map { file.name to it }
        }.toList()
        assertTrue("only $outlined", outlined.size >= 5)
        assertEquals("", outlined.filterNot { (_, call) -> INK.containsMatchIn(call) }.joinToString("\n") { (file, call) -> "$file: PillButton(${call.replace(Regex("\\s+"), " ")}" })
    }

    /** An icon in the middle of two lines stands beside neither. What has a height of its own, as a button or a chip, keeps it in the middle. */
    @Test
    fun `an icon beside a text stands on its first line`() {
        val loose = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            file.readText().split(" Row(").drop(1).mapNotNull { rest ->
                val row = rest.call()
                val first = ICON.find(rest.drop(row.length))
                val beside = first?.let { found -> rest.drop(row.length + found.range.last + 1).let { it.drop(it.call().length + 1).trimStart() } }
                file.name to beside?.lineSequence()?.first() to row
            }.filter { (at, row) -> at.second?.let(TEXT::containsMatchIn) == true && "height" !in row }.map { (at, _) -> "${at.first}: ${at.second}" }
        }.toList()
        assertEquals("take TextWithIcon", "", loose.joinToString("\n"))
    }

    /** The one that was on had a check of three sizes, or was a filled button among the others, and two lists told a screen reader nothing of it. */
    @Test
    fun `a list to pick one from is made of choice rows`() {
        val files = code.walk().filter { it.extension == "kt" && it.name != "Choices.kt" }.associate { it.name to it.readText() }
        assertEquals("take ChoiceRow, or OptionPill", OWN_CHOICES, files.filterValues { "Role.RadioButton" in it }.keys.sorted())
        assertEquals("take ChoiceRow", emptyList<String>(), files.filterValues { CHECKED.containsMatchIn(it) }.keys.sorted())
        // In these three a button gives way to another one that matters more by then.
        assertEquals("a button is no option", listOf("CpapSources.kt", "SourcePages.kt", "StrengthScreens.kt"), files.filterValues { FILLED_WHEN.containsMatchIn(it) }.keys.sorted())
    }

    /** The nights, the symptoms, the days of an exercise and the workouts of the calendar opened a page and looked like lines to read. The arrow had two sizes. */
    @Test
    fun `a row to press ends with an arrow or begins with the picture of what it does`() {
        val files = code.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        val mute = files.flatMap { (file, text) ->
            text.split(" ListRow(").drop(1).map { it.call() }.filter { row -> "onClick = " in row && AT_ITS_END.none { it in row } && !AT_ONCE.containsMatchIn(row) }
                .map { "$file: ListRow(${it.replace(Regex("\\s+"), " ").trim()})" }
        }
        assertEquals("take trailing = { Chevron() }", "", mute.joinToString("\n"))
        val beside = files.flatMap { (file, text) -> text.split(" ListRow(").drop(1).map { it.call() }.filter { "PillButton(" in it && "action = " !in it }.map { file } }
        assertEquals("a button is the row's action, and goes under its texts when they are large", emptyList<String>(), beside)
        assertEquals("take Chevron", listOf("Components.kt", "TodayTiles.kt"), files.filterValues { ARROW.containsMatchIn(it) }.keys.sorted())
    }

    /** With large text it stood in the middle of three lines, and left them half the row. [FigureRow] puts it on the title's line, or under it. */
    @Test
    fun `a figure at the end of a row is drawn by the row itself`() {
        val byHand = code.walk().filter { it.extension == "kt" && it.name != "Components.kt" && FIGURE_AT_END.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals("take FigureRow", emptyList<String>(), byHand)
    }

    /** Each drew its title, the text under it and its buttons by hand, and of those that save something only some said how to leave without saving it. */
    @Test
    fun `a sheet begins and ends as all of them do`() {
        val files = code.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        assertEquals("take SheetHead", OWN_TITLES, files.mapValues { (_, text) -> text.split(".sheetTitle").size - 1 }.filterValues { it > 0 }.toSortedMap().toString())
        val wide = files.flatMap { (file, text) ->
            text.split("PillButton(").drop(1).map { it.call() }.filter { "PillStyle.TEXT" in it && "PillStyle.TEXT ->" !in it && "fillMaxWidth()" in it }.map { file }
        }
        assertEquals("take SheetFoot, or Ways", emptyList<String>(), wide.sorted())
    }

    /** On four pages the button of a card went from edge to edge of it, and on three a second button of the page was as large as the first. */
    @Test
    fun `a button on a card is as wide as its words, and one as wide as the page is large when it is filled`() {
        val wide = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            BUTTON.findAll(text).map { it.range.last + 1 }.map { text.take(it).open() to text.drop(it).call() }.filter { (_, call) -> "fillMaxWidth()" in call }.map { file.name to it }
        }.toList()
        val (onCard, onPage) = wide.partition { (_, button) -> button.first.any { it.endsWith("Card") || it == "InnerGroup" } }
        // The band's own card has the one button that all else waits for.
        assertEquals("on a card a button is as wide as its words", listOf("BandScreen.kt"), onCard.map { it.first })
        assertTrue("only ${onPage.size}", onPage.size > 40)
        val unlike = onPage.filter { (_, button) -> !FILLED_WHEN.containsMatchIn(button.second) && ("large = true" in button.second) == ("PillStyle.TONAL" in button.second) }
        assertEquals("large = true for a filled one, and only for that", "", unlike.joinToString("\n") { (file, button) -> "$file: PillButton(${button.second.replace(Regex("\\s+"), " ").trim()})" })
    }

    /** "Sair da conta" and "Esquecer o aparelho" stood in the middle of a page where all else begins at its side, and the second line of a long one in the middle of the first. */
    @Test
    fun `a text button begins where the texts around it do, and stands in the middle only at the foot of a sheet or of a page`() {
        val files = code.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        val ways = files.flatMap { (file, text) -> WAYS.findAll(text).filter { "OmbSheet" !in text.take(it.range.first).open() }.map { file } }
        // The steps of the two pairings are drawn apart from their sheets, and at the foot of two pages these stand under a button as wide as the page.
        val apart = listOf("MachinePairing.kt", "MachinePairing.kt", "OmronPairing.kt", "SetupFlowScreen.kt", "Sheets.kt", "StrengthScreens.kt")
        assertEquals("take LineButton", apart, ways.sorted())
        val byHand = files.flatMap { (file, text) ->
            BUTTON.findAll(text).map { text.drop(it.range.last + 1).call() }.filter { "PillStyle.TEXT" in it && "inLine()" in it }.map { file }
        }
        assertEquals("take LineButton", listOf("Buttons.kt"), byHand)
    }

    /** The words of a row that can't be pressed for a while faded, and its arrow stayed as strong as ever. */
    @Test
    fun `the arrow of a row that can be off goes with it`() {
        val strong = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            file.readText().split(" ListRow(").drop(1).map { it.call() }
                .filter { row -> "enabled = " in row && row.split("Chevron(").drop(1).any { "on = " !in it.call() } }.map { "${file.name}: ListRow(${it.replace(Regex("\\s+"), " ").trim()})" }
        }.toList()
        assertEquals("take Chevron(on = …)", "", strong.joinToString("\n"))
    }

    /** Fat and lean mass, the zones, the light, the stress and the stages of a night: each page named the parts of its bar in letters of another size, with the colour on the first line or in the middle of two. */
    @Test
    fun `the parts of a whole are told by one part`() {
        val files = code.walk().filter { it.extension == "kt" }.associate { it.name to it.readText() }
        // The scale of the light has no names, but four strengths of one colour in a row.
        assertEquals("take PartLine, or LegendItem", listOf("DetailParts.kt", "LightWeeks.kt", "TodayCharts.kt"), files.filterValues { SWATCH.containsMatchIn(it) }.keys.sorted())
    }

    /** The hours and the share of the workouts among the calories were, and on a white card nobody saw them. */
    @Test
    fun `no chart is painted with a ground`() {
        val pale = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            PAINTED.findAll(text).map { text.drop(it.range.last + 1).callAndLambda() }.filter { GROUND.containsMatchIn(it) }.map { "${file.name}: ${it.replace(Regex("\\s+"), " ").trim()}" }
        }
        assertEquals("take a hue, as Omb.colors.energy", "", pale.joinToString("\n"))
    }

    /** The title of a card had five sizes and its figure ten, and the one number that a page is about was of 48, 56 or 64 as it came. */
    @Test
    fun `a text is written in a style of the app as it is`() {
        val byHand = code.walk().filter { it.extension == "kt" && it.parentFile.name != "theme" && it.name !in OWN_LETTERS }.flatMap { file ->
            file.readLines().filter { LETTERS.containsMatchIn(it) && "SpanStyle(" !in it }.map { "${file.name}: ${it.trim()}" }
        }.toList()
        assertEquals("take a style of OmbType, and change nothing but its colour", "", byHand.joinToString("\n"))
    }

    /** Words were lifted beside a figure by eye, 3, 4, 8 or 14 dp, and what filled up a tile brought a gap of its own. */
    @Test
    fun `nothing is put on a line or at the foot of a tile by hand`() {
        val files = code.walk().filter { it.extension == "kt" }.map { it.name to it.readText() }.toList()
        val lifted = files.flatMap { (file, text) ->
            LINE_OF.findAll(text).map { text.drop(it.range.last + 1) }.filter { "Alignment.Bottom" in it.call() }.flatMap { row ->
                val inside = row.callAndLambda()
                WRITTEN.findAll(inside).map { inside.drop(it.range.last + 1).call() }.filter { "padding(bottom = " in it }.map { "$file: ${it.replace(Regex("\\s+"), " ").trim()}" }
            }
        }
        assertEquals("words beside a figure take alignByBaseline(), and in a TextWithSide beside = null", "", lifted.joinToString("\n"))
        // The picture of the band's own screen has a height of its own.
        val pushed = files.filter { (file, text) -> file != "NavigationScreen.kt" && "Spacer(Modifier.weight(1f))" in text }.map { it.first }
        assertEquals("a tile has its last part at its foot by LastAtFoot", emptyList<String>(), pushed)
    }

    /** In the light theme the levels of stress and the range of the heart had colours mixed by hand, and in the dark one those of the words on a coloured card. */
    @Test
    fun `no page mixes a colour of its own`() {
        // The five zones have the colours of the band's own screen, and two parts of the ribbon a brown and a grey that nothing else has.
        val mixed = code.walk().filter { it.extension == "kt" && it.parentFile.name != "theme" && "Color(0x" in it.readText() }.map { it.name }.sorted().toList()
        assertEquals("take a hue, as Omb.colors.energy", listOf("HeartZones.kt", "Ribbon.kt"), mixed)
    }

    /** Hours under a bar were a runner, also when they were spent lifting weights. */
    @Test
    fun `a workout has the picture of its sport`() {
        val running = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            CALL.findAll(text).map { text.drop(it.range.last + 1).call() }.filter { "ic_directions_run" in it && SPORT.containsMatchIn(it) && it.length < 600 }.map { "${file.name}: ${it.replace(Regex("\\s+"), " ").trim()}" }
        }.distinct().toList()
        assertEquals("take sportIcon", "", running.joinToString("\n"))
    }

    /** Three lists said what the numbers of a night are called, and no two of them agreed. */
    @Test
    fun `a number of the night has its name and its picture in one place`() {
        val named = code.walk().filter { it.extension == "kt" }.filter { file -> file.readLines().any(OF_THE_NIGHT::containsMatchIn) }.map { it.name }.toList()
        assertEquals("take NightMetric.title, icon and tint()", listOf("NightMeasures.kt"), named)
    }

    /** "Excluir" of a trial was green, in its card as well as in the question, and so were "Limpar histórico" and "Apagar histórico". */
    @Test
    fun `what erases has the colour that says so`() {
        val words = Regex("""<string name="(\w+)"[^>]*>(?:Excluir|Apagar|Limpar)\b""")
        val erase = code.resolveSibling("res/values-pt-rBR").walk().filter { it.extension == "xml" }.flatMap { words.findAll(it.readText()) }.map { it.groupValues[1] }.toSet()
        assertTrue("only $erase", erase.size > 20)
        val green = code.walk().filter { it.extension == "kt" }.flatMap { file ->
            val text = file.readText()
            WORDED.findAll(text).map { text.drop(it.range.last + 1).call() }
                .filter { call -> "PillStyle.TONAL" !in call && ROSE.none { it in call } && NAME.findAll(call).any { it.groupValues[1] in erase } }
                .map { "${file.name}: ${it.replace(Regex("\\s+"), " ").trim()}" }
        }.toList()
        assertEquals("take erases = true, or content = Omb.colors.onRoseContainer", "", green.joinToString("\n"))
    }

    /** What this, the code before a place, has open there: the names of the functions between whose braces the place lies. */
    private fun String.open(): List<String> {
        val names = mutableListOf<String>()
        var depth = 0
        for (i in indices.reversed()) {
            if (this[i] in ")}") depth++
            if (this[i] !in "({") continue
            if (depth > 0) depth-- else names += take(i).trimEnd().let { if (it.endsWith(")")) it.beforeCall() else it }.takeLastWhile(Char::isLetter)
        }
        return names
    }

    /** Without the brackets at its end and what is in them. */
    private fun String.beforeCall(): String {
        var depth = 0
        return dropLastWhile { char ->
            if (char == ')') depth++
            if (char == '(') depth--
            depth > 0
        }.dropLast(1)
    }

    /** Up to the bracket that closes the one before. */
    private fun String.call(): String {
        var depth = 1
        return takeWhile { char ->
            if (char == '(') depth++
            if (char == ')') depth--
            depth > 0
        }
    }

    /** A call's arguments and, when one follows them, its lambda. */
    private fun String.callAndLambda(): String {
        val given = call()
        val rest = drop(given.length + 1).trimStart()
        if (!rest.startsWith("{")) return given
        var depth = 0
        return given + rest.takeWhile { char ->
            if (char == '{') depth++
            if (char == '}') depth--
            depth > 0
        }
    }

    private companion object {
        /** What has the size of a sheet's title and is none: the headline of a card, a code to type in elsewhere, a time that runs, what to do now on a screen of its own. */
        const val OWN_TITLES = "{BreathingScreen.kt=1, Cover.kt=1, NewTodayScreen.kt=1, SensitiveLockUi.kt=1, SharingPages.kt=1, Sheets.kt=1, SleepScreen.kt=1, StrengthScreens.kt=1}"

        /** What one picks here is a picture, a colour, an hour of the clock or a card of its own look, and not a line of a list. */
        val OWN_CHOICES = listOf("AppSettingRows.kt", "Dialogs.kt", "FacesAppsScreen.kt", "FeltEffortCard.kt", "PhotoFaceEditor.kt", "QrCodeTypes.kt")

        /** A row that ends in a check only when it is on. */
        val CHECKED = Regex("""trailing = (?:if|\{ (?:Box\([^{]*\{ )?if) \([^\n]*(?:\n[^\n]*)?ic_check\)""")
        val FILLED_WHEN = Regex("""if \([^\n]*\) PillStyle\.\w+ else PillStyle\.\w+""")

        /** What a row has at its end instead of an arrow: a figure, a switch, a mark, or a button that says what it does. */
        val AT_ITS_END = listOf("trailing = ", "markAtEnd", "action = ")

        /** What a row does at once, and opens nothing. */
        val AT_ONCE = Regex("""ic_(?:add|delete_outline|download|edit|ios_share|link_off|navigation|play_arrow|upload_file)\b""")

        /** An arrow that has no name of its own, as the ones between two periods have. */
        val ARROW = Regex("""Icon\(\s*painterResource\([^\n]*ic_chevron_right\),\s*null""")

        /** A text and nothing else at the end of a row that has more than one. */
        val FIGURE_AT_END = Regex("""trailing = \(?\{\s*(?:Whole|Figure)?Text\(""")

        /** What of a style belongs to the scale. */
        val LETTERS = Regex("""\b(?:fontSize|fontWeight|fontFamily|lineHeight|letterSpacing) = |\bTextStyle\(""")

        /** The names of the tabs, which grow less than the rest, a sentence whose words are pressed one by one, and what draws a word smaller where it is too wide. */
        val OWN_LETTERS = setOf("AppShell.kt", "AutomationsScreen.kt", "RoomForWords.kt")

        val LINE_OF = Regex("""(?<![\w.])(?:Flow)?Row\(|\bTextWithSide\(""")
        val WRITTEN = Regex("""\b(?:Figure|Whole)?Text\(""")

        val CALL = Regex("""\b[A-Z]\w+\(""")
        val SPORT = Regex("""\bSports\.of\(|\bsportName\(""")

        val OF_THE_NIGHT = Regex("""\bNightMetric\.\w+ -> R\.(?:string|drawable)\.""")

        val PAINTED = Regex("""\b(?:ShareBar|PartLine|PartName|\w*[bB]ars)\(""")
        val GROUND = Regex("""\bc(?:olors)?\.(?:primary|sun|mint|rose|sleep|water)Container\b""")

        /** A picture, or a mark drawn by hand. */
        val ICON = Regex("""^\) \{\s*(?:if \(.*?\) )?(?:Icon\(|Box\((?=Modifier\.(?:size|width)\())""")
        val TEXT = Regex("""^(?:Whole)?Text\(""")
        val BUTTON = Regex("""(?<!fun )PillButton\(""")
        val WORDED = Regex("""(?<!fun )\b(?:Pill|Line)Button\(|(?<!fun )\bWayOut\(""")
        val ROSE = listOf("erases = true", "onRoseContainer")
        val NAME = Regex("""R\.string\.(\w+)""")
        val WAYS = Regex("""(?<![\w.])(?<!fun )Ways(?= ?[({])""")
        val SWATCH = Regex("""\bSwatch\(""")
        val INK = Regex("""content = (?:fg|c\.on\w+)""")
        val MATERIAL = Regex("""import androidx\.compose\.(?:material3|foundation\.text)\.(\w+)""")

        /** Material's part, and the only file that may draw it: around it stands the app's own. */
        val OWN = mapOf(
            "FilterChip" to null, "ElevatedFilterChip" to null, "InputChip" to null, "AssistChip" to null, "SuggestionChip" to null,
            "Switch" to "Components.kt", "RadioButton" to null, "ElevatedButton" to null, "FilledTonalButton" to null, "OutlinedButton" to null,
            "TextField" to null, "OutlinedTextField" to null, "SecureTextField" to null, "OutlinedSecureTextField" to null,
            "BasicTextField" to "Fields.kt", "BasicSecureTextField" to "Fields.kt",
            "Checkbox" to "Choices.kt", "Button" to null, "TextButton" to "Buttons.kt",
        )
    }
}
