package club.touchtech.openmemeband.protocol.features

import java.text.Normalizer
import java.util.Locale

/**
 * Texts as the band can show them (docs/protocol/spec-notifications-calls-find.md §1.3). Its letters draw few emojis, and each one
 * they lack shows as an empty rectangle. In a notification a character of its own shows one of the band's 100 drawings of emojis.
 * Any other emoji goes as a sign that looks like it or, in brackets, by the short name that [nameOf] has for it in the language of
 * [locale]. [nameOf] takes the emoji without the marks on how to draw it and without the colour of the skin.
 */
public class WristText(private val locale: Locale, private val nameOf: (emoji: String) -> String?) {
    /** Which emojis go by their names. */
    private enum class Names { NONE, KNOWN, ALL }

    /** The text of a notification, with or without the [names]. In a group it begins with who wrote it, [from], and ": ". */
    public fun message(text: String, from: String? = null, names: Boolean = true): String {
        val start = "$from: "
        if (from != null && text.startsWith(start)) return title(from) + ": " + message(text.removePrefix(start), names = names)
        return show(clean(text).replace(CHAT_ICON, ""), drawings = true, if (names) Names.KNOWN else Names.NONE)
    }

    /** The title of a notification, short: an emoji without a drawing is left out, unless the title has nothing else. */
    public fun title(text: String): String = show(clean(text), drawings = true, Names.NONE)

    /** The same for a name shown outside notifications, where the drawings may not show. */
    public fun name(text: String): String = show(clean(text), drawings = false, Names.NONE)

    /** A text shown outside notifications whose emojis can matter, such as an event. */
    public fun note(text: String, names: Boolean = true): String = if (names) show(clean(text), drawings = false, Names.KNOWN) else name(text)

    /** [text] with its emojis shown as [names] says or, if that says nothing, with more of their names. */
    private fun show(text: String, drawings: Boolean, names: Names): String {
        val signs = if (drawings) SIGNS else SIGNS_ONLY
        val signed = EMOJI.replace(text) { emoji -> signs[emoji.value]?.let { apart(it, text, emoji.range) } ?: emoji.value }
        val ways = Names.entries.drop(names.ordinal).map { write(signed, drawings, it) }
        return ways.firstOrNull(::says) ?: ways.last()
    }

    private fun write(text: String, drawings: Boolean, names: Names): String {
        val marked = EMOJI.replace(text) { look(it.value, drawings, names) }.replace(EMPTY_BRACKETS, GONE)
        val closed = LEFT_OUT.replace(marked) { closed(marked, it.range) }
        return ROW.replace(closed) { inBrackets(closed, it) }.trim()
    }

    /** What goes in the place of [emoji]. */
    private fun look(emoji: String, drawings: Boolean, names: Names): String {
        if (emoji.last() == KEY) return key(emoji.first())
        val letters = emoji.codePoints().toArray().filter { it in FLAG_LETTERS }.joinToString("") { ('A' + (it - FLAG_LETTERS.first)).toString() }
        if (letters.length == 1) return letters
        if (letters.length == 2) return named(Locale.Builder().setRegion(letters).build().getDisplayCountry(locale), names)
        for (part in readings(emoji)) {
            if (drawings) DRAWN[part]?.let { return it }
            if (part.matches(LETTERS)) return part
            nameOf(part)?.let { return named(it, names) }
        }
        return if (emoji.codePointAt(0) in SYMBOLS) emoji else if (names == Names.ALL) named(NO_NAME, names) else GONE
    }

    private fun named(name: String, names: Names): String = if (names == Names.NONE) GONE else "$OPEN$name$CLOSE"

    private fun key(of: Char): String = when (of) {
        '0' -> "⓪"
        in '1'..'9' -> ('①' + (of - '1')).toString()
        else -> of.toString()
    }

    /** What to look for, from the whole to its first part. The side it faces is the first thing to go. */
    private fun readings(emoji: String): List<String> = buildList {
        add(emoji)
        add(emoji.removeSuffix("$JOINER➡"))
        val parts = emoji.split(JOINER).filter { it.isNotEmpty() }
        if (parts.size > 1) {
            when {
                "💋" in parts -> add("💏")
                "❤" in parts -> add("💑")
                "🤝" in parts -> add("👫")
                parts.all { it in PEOPLE } -> add("👪")
            }
        }
        add(parts.first().replace(TAGS, ""))
    }

    /** The names in a row share their brackets, which don't touch the words beside them. */
    private fun inBrackets(text: String, row: MatchResult): String {
        val names = mutableListOf<Pair<String, Int>>()
        for (name in row.value.split(OPEN).drop(1).map { it.substringBefore(CLOSE) }) {
            val last = names.lastOrNull()
            if (last?.first == name) names[names.lastIndex] = name to last.second + 1 else names += name to 1
        }
        val before = text.getOrNull(row.range.first - 1)
        val after = text.getOrNull(row.range.last + 1)
        val said = names.joinToString(", ", "[", "]") { (name, times) -> if (times > 1) "$name ×$times" else name }
        return (if (before == null || before in OPENS || isDrawing(before)) "" else " ") + said +
            (if (after == null || after in CLOSES || isDrawing(after)) "" else " ")
    }

    /** What stays between the two sides of what was left out [at] a place of [text]. */
    private fun closed(text: String, at: IntRange): String {
        val before = text.getOrNull(at.first - 1) ?: return ""
        val after = text.getOrNull(at.last + 1) ?: return ""
        return when {
            before in OPENS || after in CLOSES -> ""
            text.substring(at).any { it in SPACES } || isWord(before) && isWord(after) -> " "
            else -> ""
        }
    }

    /** A [sign] made of letters, in the place of the emoji [at] a place of [text], doesn't touch the words beside it. */
    private fun apart(sign: String, text: String, at: IntRange): String {
        val before = sign.first().isLetterOrDigit() && text.getOrNull(at.first - 1)?.isLetterOrDigit() == true
        val after = sign.last().isLetterOrDigit() && text.getOrNull(at.last + 1)?.isLetterOrDigit() == true
        return (if (before) " " else "") + sign + (if (after) " " else "")
    }

    /** Whether [text] has a word or a picture, not only points and spaces. */
    private fun says(text: String) =
        text.codePoints().anyMatch { Character.isLetterOrDigit(it) || Character.getType(it) == Character.OTHER_SYMBOL.toInt() }

    private fun isDrawing(char: Char) = char.code - FIRST_DRAWING in DRAWINGS.indices

    private fun isWord(char: Char) = char.isLetterOrDigit() && !isDrawing(char)

    /** [text] with plain letters where it has fancy ones, and without the marks that show nothing. */
    private fun clean(text: String): String {
        val plain = FANCY.replace(text) { Normalizer.normalize(it.value, Normalizer.Form.NFKC) }
        return Normalizer.normalize(plain, Normalizer.Form.NFC).replace(LINE_END, "\n").replace(SHOWS_NOTHING, "")
    }

    private companion object {
        const val JOINER = "\u200D"
        const val KEY = '\u20E3'
        const val FIRST_DRAWING = 0xA001
        const val NO_NAME = "emoji"

        /** Around a name, and in the place of what is left out, while a text is written. [clean] takes these out of the text itself. */
        const val OPEN = "\uE000"
        const val CLOSE = "\uE001"
        const val GONE = "\uE002"

        const val SPACES = " \t\u00A0"
        const val OPENS = " \t\u00A0\n([{“‘«¿¡/-—–'\"*_~`"
        const val CLOSES = " \t\u00A0\n)]}”’»,.;:!?…%/-—–'\"*_~`"
        const val PEOPLE = "👨👩🧑👦👧🧒👶"

        val FLAG_LETTERS = 0x1F1E6..0x1F1FF

        /** Arrows, mathematics, boxes: not emojis, so one the letters lack stays, and its rectangle says that there is something there. */
        val SYMBOLS = 0x2190..0x25FF

        /** The band's drawings, in their order: the first goes as U+A001. */
        val DRAWINGS = (
            "❤ 😍 😘 😂 😊 😎 😉 💋 👍 🤣 💕 😀 😄 😭 🥺 ✨ 🙏 🥰 🤔 🔥 ✔ ♻ 😩 😔 😁 👌 😏 😅 🤍 💔 😌 😢 💙 💜 ⬅ 🎶 😳 💖 🙌 💯 " +
                "🙈 ✌ 😋 😑 😴 😪 😜 😛 😝 😞 😕 💗 👏 😐 👉 💛 💞 💪 🌹 💀 😱 💘 🤟 😡 📷 🌸 😈 👈 🎉 💁 🙊 💚 😫 😤 ✋ ✅ 💓 🌚 👇 ☀ " +
                "➡ 😇 👊 👑 😓 😻 🔴 😥 🤩 😚 ⚡ 😷 👋 💥 ⭐ 🤭 🌟 🥱 💩 🚀"
            ).split(' ')

        val DRAWN = DRAWINGS.withIndex().associate { (i, emoji) -> emoji to (FIRST_DRAWING + i).toChar().toString() }

        /**
         * What goes, then what it stands for: emojis and marks that the band has no drawing or letter for and that look like something it
         * has. The drawing of ✔ is dark grey, unseen on the band's black, so its letter goes.
         */
        val SIGNS = table(
            """
            😀 😃 😺
            😄 😆 😸
            😊 🙂 ☺ ☻
            😚 😗 😙 😽
            😂 😹
            😏 😼
            😱 😨 🙀
            😢 😿
            😡 😠 🤬 😾
            😜 🤪
            😈 👿
            😞 ☹
            😕 🙁 😟
            😫 😣 😖
            😥 😰
            😐 😶
            💀 ☠
            🎉 🥳 🎊
            ❤ ♥ ❣ 🧡 💟 ❥ ❦ ❧
            ❤🔥 ❤$JOINER🔥
            💗 🩷
            💙 🩵
            💖 💝
            ✨ 💫 ❇
            🌟 🌠
            🌸 🌺 💮 🏵 🌼
            ☀ 🌞 🔆 🔅 ☼
            ✋ 🤚 🖐 🫷 🫸
            👊 ✊ 🤛 🤜
            👉 🫱 🫺 ☛
            👈 🫲 🫹 ☚
            🤟 🤘
            💪 🦾
            🎶 🎵 🎼
            📷 📸
            ✅ ☑
            ✓ ✔
            ⬅ ↩ 🔙
            ➡ ↪
            ☝ 👆
            ☂ ☔ 🌂
            ☃ ⛄
            ☎ 📞 ✆
            🌙 ☾ ☽
            ✏ ✎ ✐
            🔄 ↻ ↺ ⟳ ⟲
            ❄ ❅ ❆
            ✝ ✞ ✟
            zzz 💤
            18+ 🔞
            × ✖ ❌ ❎ ✗ ✘ ✕ ☒
            ! ❗ ❕
            ? ❓ ❔
            + ➕ ✛ ✜
            − ➖
            ÷ ➗
            = 🟰
            ∞ ♾
            $ 💲
            * ✳ ✴ ✱ ✲ ✵ ✶ ✷ ✸ ✹ ✺ ✻ ✼ ❃ ❉ ❊ ❋
            ● ⚫ ⏺ ⬤
            ○ ⚪ ⭕ ❍ ⭘
            ◉ 🔘
            ■ ⬛ ◼ ◾ ⏹ 🔲 ▰ ▮
            □ ⬜ ◻ ◽ 🔳 ☐ ❏ ❐ ❑ ❒ ▯ ▭
            ◆ 🔶 🔷 🔸 🔹 💠 ⬥ ⬧
            ◇ ⬦ ⬨
            ▲ 🔺 🔼 ⏫ ▴
            △ ▵
            ▼ 🔻 🔽 ⏬ ▾
            ▽ ▿
            ▶ ⏯ ▸ ► ➤ ➢ ➣
            ▷ ▹ ▻
            ◀ ◂ ◄
            ◁ ◃ ◅
            ▶▶ ⏩ ⏭
            ◀◀ ⏪ ⏮
            || ⏸
            ⑩ 🔟
            → ➔ ➘ ➙ ➚ ➛ ➜ ➝ ➞ ➟ ➠ ➥ ➦ ➧ ➨ ➩ ➪ ➫ ➬ ➭ ➮ ➯ ➱ ➲ ➳ ➴ ➵ ➶ ➷ ➸ ➹ ➺ ➻ ➼ ➽ ➾ ⟶ ↳
            ← ⟵
            ⇒ ⟹
            ↑ ⇑
            ↓ ⇓
            ⏎ ↵
            ★ ✦ ✧ ✩ ✪ ✫ ✬ ✭ ✮ ✯ ✰ ⋆ ⭑ ⭒
            — ▬ ⎯ ⏤
            · ∙ ⋅
            “ ❝
            ” ❞
            ‘ ❛
            ’ ❜
            ‹ ❮
            › ❯
            « ❰
            » ❱
            """,
        )

        /** The same where the drawings may not show: the letters that look like some of them. */
        val SIGNS_ONLY = table(
            """
            ♥ ❤ ❤$JOINER🔥 💕 🤍 💙 💜 💖 💗 💛 💞 💘 💚 💓
            ✓ ✅
            ★ ⭐ 🌟
            ♫ 🎶
            ● 🔴
            100 💯
            ☞ 👉
            ☜ 👈
            ☟ 👇
            ✿ 🌸
            """,
        ).let { letters -> SIGNS.mapValues { (_, sign) -> letters[sign] ?: sign } + letters }

        fun table(lines: String): Map<String, String> = buildMap {
            for (line in lines.trim().lines()) {
                val emojis = line.trim().split(' ')
                emojis.drop(1).forEach { put(it, emojis.first()) }
            }
        }

        const val TAG = "[\\x{E0020}-\\x{E007F}]"
        const val PICTURE = "[\\x{2190}-\\x{2BFF}\\x{1F000}-\\x{1FBFF}]$TAG*"

        /** A flag, a key such as 1️⃣, or a picture, which can be several in one. */
        val EMOJI = Regex("[\\x{1F1E6}-\\x{1F1FF}]{2}|[0-9#*]$KEY|$PICTURE(?:$JOINER$PICTURE)*$JOINER?")
        val TAGS = Regex(TAG)

        /** What the band's letters draw, from the block of ☀ on. */
        val LETTERS = Regex(
            "[\\x{2600}-\\x{2603}\\x{2605}\\x{2606}\\x{2609}\\x{260E}\\x{260F}\\x{2616}\\x{2617}\\x{261C}-\\x{261F}\\x{262F}\\x{2640}-\\x{2642}" +
                "\\x{2660}-\\x{266F}\\x{2672}-\\x{267D}\\x{26A0}\\x{26BD}\\x{26BE}\\x{2702}\\x{2713}\\x{271A}\\x{273D}\\x{273F}\\x{2740}\\x{2756}" +
                "\\x{2776}-\\x{2793}\\x{27A1}\\x{2934}\\x{2935}\\x{29BF}\\x{29FA}\\x{29FB}\\x{2B05}-\\x{2B07}\\x{2B1A}\\x{2B95}\\x{1F100}-\\x{1F10C}" +
                "\\x{1F110}-\\x{1F16C}\\x{1F170}-\\x{1F1AC}\\x{1F200}-\\x{1F202}\\x{1F210}-\\x{1F23B}\\x{1F240}-\\x{1F248}\\x{1F250}\\x{1F251}]",
        )

        /** What chats put in front of their own words, as in "🎥 Vídeo". */
        val CHAT_ICON = Regex("^\\s*[🎥📹🎤🎙📄📎📍💟🎞📊📲🔔🔗📅📌🎬🖼🎧📆📝📁📂🗓🎫] +(?=\\p{L})")

        val FANCY = Regex("[\\x{1D400}-\\x{1D7FF}]+")
        val LINE_END = Regex("[\\x{2028}\\x{2029}]")

        /** Marks on how to draw or to order what is around them, the colours of the skin, halves of characters and codes without a meaning. */
        val SHOWS_NOTHING = Regex(
            "[\\x{AD}\\x{61C}\\x{180E}\\x{200B}\\x{200E}\\x{200F}\\x{202A}-\\x{202E}\\x{2060}-\\x{206F}\\x{FE00}-\\x{FE0F}\\x{FEFF}\\x{FFFC}" +
                "\\x{1F3FB}-\\x{1F3FF}\\x{E0100}-\\x{E01EF}\\p{Cs}\\p{Co}]",
        )

        val EMPTY_BRACKETS = Regex("[(\\[{][$SPACES]*(?:$GONE[$SPACES]*)+[)\\]}]")
        val LEFT_OUT = Regex("[$SPACES]*(?:$GONE[$SPACES]*)+")
        val ROW = Regex("$OPEN[^$CLOSE]*$CLOSE(?:[$SPACES]*$OPEN[^$CLOSE]*$CLOSE)*")
    }
}
