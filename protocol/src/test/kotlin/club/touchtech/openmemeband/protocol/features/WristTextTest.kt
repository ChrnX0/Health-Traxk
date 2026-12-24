package club.touchtech.openmemeband.protocol.features

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class WristTextTest {
    private val names = mapOf(
        "🎂" to "bolo", "🎈" to "balão", "🦋" to "borboleta", "🎥" to "câmera de vídeo", "🏖" to "praia", "🏠" to "casa", "👎" to "polegar para baixo",
        "❤" to "coração", "🎉" to "festa", "😀" to "sorrindo", "🤷" to "dando de ombros", "🏃" to "correndo", "👩‍⚕" to "médica", "👩" to "mulher",
        "👪" to "família", "💏" to "beijo", "💑" to "casal", "👫" to "mãos dadas", "👩‍🦽" to "cadeira de rodas", "🏳‍🌈" to "bandeira arco-íris", "🐻‍❄" to "urso polar", "🐻" to "urso",
        "🏴󠁧󠁢󠁥󠁮󠁧󠁿" to "Inglaterra", "🏴" to "bandeira preta", "🌙" to "lua", "✏" to "lápis",
    )
    private val band = WristText(Locale.forLanguageTag("pt-BR"), names::get)

    /** The drawing number [n] of the band, from 1. */
    private fun drawing(n: Int) = (0xA000 + n).toChar().toString()

    private fun message(text: String, says: String) = assertEquals(says, band.message(text))

    private fun title(text: String, says: String) = assertEquals(says, band.title(text))

    private fun name(text: String, says: String) = assertEquals(says, band.name(text))

    private fun note(text: String, says: String) = assertEquals(says, band.note(text))

    @Test
    fun `text without anything special goes as it is`() {
        message("", "")
        message("Reunião às 15:30 (sala 2): R$ 1.200,50 + 10% #3 *urgente*", "Reunião às 15:30 (sala 2): R$ 1.200,50 + 10% #3 *urgente*")
        message("linha 1\nlinha 2", "linha 1\nlinha 2")
        message(" oi \n", "oi")
        title("Ana Júlia", "Ana Júlia")
        name("Ana Júlia", "Ana Júlia")
        note("Reunião (sala 2)", "Reunião (sala 2)")
    }

    @Test
    fun `an emoji the band can draw goes as the number of its drawing`() {
        message("❤", drawing(1))
        message("😍", drawing(2))
        message("👍", drawing(9))
        message("🔥", drawing(20))
        message("⬅", drawing(35))
        message("😜", drawing(47))
        message("🎉", drawing(69))
        message("🤭", drawing(96))
        message("🚀", drawing(100))
        message("Parabéns 🎉🎉!", "Parabéns ${drawing(69)}${drawing(69)}!")
    }

    @Test
    fun `the colour of the skin and the marks on how to draw it are left out`() {
        message("❤️", drawing(1))
        message("👍🏽", drawing(9))
        message("✋🏿 oi", "${drawing(75)} oi")
        message("☎︎", "☎")
        message("🏽", "")
    }

    @Test
    fun `an emoji without a drawing goes by its name`() {
        message("🎂", "[bolo]")
        message("Não 👎🏼", "Não [polegar para baixo]")
        message("👩🏽‍⚕️", "[médica]")
        message("🐻‍❄️", "[urso polar]")
        message("🏳️‍🌈", "[bandeira arco-íris]")
    }

    @Test
    fun `a name doesn't touch the words beside it`() {
        message("Parabéns🎂!", "Parabéns [bolo]!")
        message("Parabéns!🎂hoje", "Parabéns! [bolo] hoje")
        message("(🎂)", "([bolo])")
        message("*🎂*", "*[bolo]*")
        message("🎂(hoje)", "[bolo] (hoje)")
        message("🎉🎂🚀", "${drawing(69)}[bolo]${drawing(100)}")
        message("🚀🎂🎉", "${drawing(100)}[bolo]${drawing(69)}")
        message("hoje\n🎂", "hoje\n[bolo]")
    }

    @Test
    fun `names in a row share their brackets`() {
        message("🎂🎈", "[bolo, balão]")
        message("🎂 🎈  🦋", "[bolo, balão, borboleta]")
        message("🎂🎂🎂", "[bolo ×3]")
        message("🎂🎂🎈", "[bolo ×2, balão]")
        message("🎂 e 🎈", "[bolo] e [balão]")
        message("🎂\n🎈", "[bolo]\n[balão]")
        message("🎂 🎈 hoje", "[bolo, balão] hoje")
    }

    @Test
    fun `one that has the same look as another takes its place`() {
        message("😃", drawing(12))
        message("❤️‍🔥", drawing(1) + drawing(20))
        message("♥", drawing(1))
        message("❌ Cancelado", "× Cancelado")
        message("Atenção❗", "Atenção!")
        message("⏩ 2➕2🟰4", "▶▶ 2+2=4")
        message("🔸 item", "◆ item")
        message("☾ noite ✎", "[lua] noite [lápis]")
    }

    @Test
    fun `the drawing that would not be seen on black isn't used`() {
        message("✔️ feito", "✓ feito")
    }

    @Test
    fun `a sign made of letters doesn't touch the words beside it`() {
        message("Boa noite💤", "Boa noite zzz")
        message("💤dormiu", "zzz dormiu")
        message("🔞", "18+")
    }

    @Test
    fun `numbers in a box`() {
        message("1️⃣ Abrir 2️⃣ Fechar 9⃣", "① Abrir ② Fechar ⑨")
        message("0️⃣🔟#️⃣*️⃣", "⓪⑩#*")
    }

    @Test
    fun `what the letters of the band draw stays`() {
        message("⚽ ⚠️ ☎ ♠ ★ → ✓ ½ € ™ 🆗 🅰️ ㊙️", "⚽ ⚠ ☎ ♠ ★ → ✓ ½ € ™ 🆗 🅰 ㊙")
    }

    @Test
    fun `a sign the letters of the band lack has another`() {
        message("► passo ➜ fim ✗", "▶ passo → fim ×")
        message("✦ destaque ✰", "★ destaque ★")
        message("❝oi❞", "“oi”")
        message("⬤ ligado", "● ligado")
    }

    @Test
    fun `a flag goes by the name of its country`() {
        message("🇧🇷", "[Brasil]")
        message("🇧🇷🇵🇹", "[Brasil, Portugal]")
        message("🏴󠁧󠁢󠁥󠁮󠁧󠁿 x 🇧🇷", "[Inglaterra] x [Brasil]")
        assertEquals("[Brazil]", WristText(Locale.ENGLISH, names::get).message("🇧🇷"))
        message("🇧", "B")
    }

    @Test
    fun `one made of several goes by the part that has a name`() {
        message("🤷‍♀️", "[dando de ombros]")
        message("🏃🏽‍♀️‍➡️", "[correndo]")
        message("👩‍🦽‍➡️", "[cadeira de rodas]")
        message("👩‍🦰", "[mulher]")
        message("⚽‍♀️", "⚽")
        message("🏴\uDB40\uDC62\uDB40\uDC72\uDB40\uDC7F", "[bandeira preta]")
        message("👨‍👩‍👧‍👦", "[família]")
        message("👩‍👦", "[família]")
        message("👩‍❤️‍💋‍👨", "[beijo]")
        message("👨‍❤️‍👨", "[casal]")
        message("🧑🏻‍🤝‍🧑🏿", "[mãos dadas]")
    }

    @Test
    fun `one that came out after this app is left out`() {
        message("Oi 🫿🫿", "Oi")
        message("🫿 oi", "oi")
        message("🫿", "[emoji]")
        title("🫿", "[emoji]")
    }

    @Test
    fun `fancy letters go as plain ones`() {
        message("𝓕𝓮𝓵𝓲𝔃 𝟐𝟎𝟐𝟔", "Feliz 2026")
        title("𝕵𝖔𝖆̃𝖔", "João")
        message("Joa\u0303o", "Jo\u00E3o")
    }

    @Test
    fun `marks that show nothing are left out`() {
        message("\u200E📷 Foto", "${drawing(65)} Foto")
        message("\u2068João\u2069: oi\uFEFF", "João: oi")
        message("com\u00ADputador\u200B", "computador")
        message("a\u2028b", "a\nb")
        message("ok \uFFFC\uD83D", "ok")
    }

    @Test
    fun `the picture a chat puts in front of its own words says nothing more`() {
        message("🎥 Vídeo", "Vídeo")
        message("🎥", "[câmera de vídeo]")
        message("🎥🎂 Vídeo", "[câmera de vídeo, bolo] Vídeo")
        message("🎂 Bolo", "[bolo] Bolo")
        message("Olha 🎥 aqui", "Olha [câmera de vídeo] aqui")
        message("🎥 (0:12)", "[câmera de vídeo] (0:12)")
        assertEquals("Ana: Vídeo", band.message("Ana: 🎥 Vídeo", from = "Ana"))
    }

    @Test
    fun `in a group who wrote goes as a title`() {
        assertEquals("Ana: oi [borboleta]", band.message("Ana 🦋: oi 🦋", from = "Ana 🦋"))
        assertEquals("Ana ${drawing(1)}: oi", band.message("Ana ❤️: oi", from = "Ana ❤️"))
        assertEquals("[borboleta]: oi", band.message("🦋: oi", from = "🦋"))
        assertEquals("Ana [borboleta]: oi", band.message("Ana 🦋: oi", from = "Bia"))
    }

    @Test
    fun `a title keeps its drawings and leaves out the names`() {
        title("João 🏖️", "João")
        title("Mãe ❤️", "Mãe ${drawing(1)}")
        title("🏠 Família ❤️🦋", "Família ${drawing(1)}")
        title("Ana 🦋 Silva", "Ana Silva")
        title("João (🏖️ férias)", "João (férias)")
        title("1️⃣ Turma 🎂", "① Turma")
        title("❤️🦋", drawing(1))
        title("Ana🦋Silva", "Ana Silva")
        title("João (🏖️)", "João")
        title("João (🏖️) Silva", "João Silva")
        title("Mãe🦋❤️", "Mãe${drawing(1)}")
        title("Ana 🦋, Bia 🎂", "Ana, Bia")
        title("❤️🦋❤️", "${drawing(1)}${drawing(1)}")
    }

    @Test
    fun `a title made only of what has no drawing says the names`() {
        title("🦋", "[borboleta]")
        title("🦋🎂", "[borboleta, bolo]")
        title("🦋 !", "[borboleta] !")
        title("~ 🦋", "~ [borboleta]")
        title("1️⃣ 🦋", "① [borboleta]")
        title("!!!", "!!!")
    }

    @Test
    fun `where the drawings may not show a name has none`() {
        name("Mãe ❤️", "Mãe ♥")
        name("Mãe 💙", "Mãe ♥")
        name("Ana 🎉", "Ana")
        name("🎉", "[festa]")
        name("⭐ Chefe ✅", "★ Chefe ✓")
        name("😃", "[sorrindo]")
        name("☀️ Praia 🏖️", "☀ Praia")
        name("❌ Aula", "× Aula")
        name("❤️🦋", "♥")
        name("Nota💯", "Nota 100")
    }

    @Test
    fun `where the drawings may not show an event says every name`() {
        note("🎂 Ana", "[bolo] Ana")
        note("Festa 🎉", "Festa [festa]")
        note("☀️ Praia 🏖️", "☀ Praia [praia]")
        note("🎥 Cinema", "[câmera de vídeo] Cinema")
        note("Oi 🫿", "Oi")
    }

    @Test
    fun `without the names an emoji that has no drawing is left out`() {
        fun message(text: String, from: String? = null) = band.message(text, from, names = false)
        assertEquals("Parabéns! ${drawing(1)}", message("Parabéns! 🎂🎈 ❤️"))
        assertEquals("Vamos ao?", message("Vamos ao 🇯🇵?"))
        assertEquals("Ana: cheguei", message("Ana 🦋: cheguei 🏠", from = "Ana 🦋"))
        assertEquals("Ana", band.note("🎂 Ana", names = false))
    }

    @Test
    fun `without the names a text that has nothing else still says them`() {
        assertEquals("[bolo]", band.message("🎂", names = false))
        assertEquals("Ana: [bolo, balão]", band.message("Ana 🦋: 🎂🎈", from = "Ana 🦋", names = false))
        assertEquals("[praia]", band.note("🏖", names = false))
    }
}
