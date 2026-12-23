package club.touchtech.openmemeband.data

/**
 * The widgets of a made-up Band 10: the screens beside its watch face. What it has, takes and turns down was read in the
 * program of firmware 3.2.7 (docs/protocol/spec-widgets.md). No real band has been seen doing it yet.
 */
class BandWidgets {
    class App(val number: Int, val name: String, vararg screens: String) {
        /** A widget's number is its app's and its own, 16 bits each. */
        val widgets: Map<Int, String> = screens.associate { (number shl 16) + it.substringBefore(' ').toInt(16) to it.substringAfter(' ') }
    }

    /** Everything it can show. */
    val apps = listOf(
        App(0x13, "Estatísticas", "1 Estatísticas de hoje", "7 Passos hoje", "4 Calorias hoje", "d Movimento", "a Em pé hoje"),
        App(0x05, "Frequência cardíaca", "1 Frequência cardíaca", "2 Frequência cardíaca atual"),
        App(0x03, "Estresse", "1 Estresse", "2 Emojis de estresse"),
        App(0x0c, "Sono", "1 Sono", "2 Sono (dia inteiro)"),
        App(0x0e, "SpO₂", "1 SpO₂"),
        App(0x04, "Respiração", "1 Respiração"),
        App(0x0f, "Treino", "1 Treino", "2 Iniciar treino"),
        App(0x1d, "Atividade", "1 Atividade", "2 Resumo do treino"),
        App(0x2f, "Curso de corrida", "1 Curso de corrida"),
        App(0x21, "Clima", "2 Esta semana", "3 Detalhes", "4 Nascer e pôr do sol"),
        App(0x15, "Música", "1 Música"),
        App(0x28, "Alarme", "1 Alarme"),
        App(0x26, "Timer", "1 Recente", "2 Timer"),
        App(0x20, "Cronômetro", "1 Cronômetro"),
        App(0x18, "Bússola", "1 Bússola"),
        App(0x1b, "Eventos", "1 Eventos"),
        App(0x45, "Agenda", "1 Agenda"),
        App(0x3b, "Relógio mundial", "1 Relógio mundial"),
        App(0x1f, "Ciclos", "1 Ciclos"),
    )

    /** Those beside its watch face, in order: to begin with, the four it leaves the factory with. */
    @Volatile var shown = listOf(0x130001, 0x50001, 0x210002, 0xc0001)

    /** The names of [shown]. */
    val names: List<String> get() = shown.map(::name)

    /** How few it takes. A Band 10 can go without any. */
    @Volatile var min = 0

    /** The answer to 2/83. */
    fun list() = Fields().apply { shown.forEach { message(1, widget(it)) } }.int(2, min).int(3, ROOM)

    /** The answer to 2/85. */
    fun all() = Fields().apply {
        apps.forEach { app -> message(1, Fields().int(1, app.number).text(2, app.name).apply { app.widgets.keys.forEach { message(3, widget(it)) } }) }
    }

    /** Takes a 2/84, to which it says yes in any case. With more than fit, the old ones stay. It keeps a number it doesn't know. */
    fun take(system: Message?) {
        val asked = system?.message(53)?.all(1)?.map { Message(it).int(1) ?: 0 } ?: return
        if (asked.size <= ROOM) shown = asked
    }

    private fun widget(id: Int) = Fields().int(1, id).text(2, name(id))
    private fun name(id: Int) = apps.firstNotNullOfOrNull { it.widgets[id] }.orEmpty()

    companion object {
        const val ROOM = 8
    }
}
