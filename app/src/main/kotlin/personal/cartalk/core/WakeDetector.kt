package personal.cartalk.core

/**
 * Finds "Hey Claudia" in a stream of sound. A small vocabulary listens all the time and is quick, but also hears it in
 * "Hey Clara". So whenever it does, the last seconds are read again with the full vocabulary, and only that decides.
 *
 * @param listen hands sound to the quick one and returns what it understood since [restart]
 * @param readAgain what the full vocabulary understands in a piece of sound
 */
class WakeDetector(
    private val listen: (ShortArray, Int) -> String,
    private val restart: () -> Unit,
    private val readAgain: (ShortArray) -> String,
) {
    private val recent = ShortArray(3 * RATE)
    private var next = 0
    private var filled = 0
    private var more = -1
    private var text = ""

    /** Nothing is being said right now that could become the wake word. */
    val idle get() = more < 0 && text.isBlank()

    /** True once for every "Hey Claudia". */
    fun feed(sound: ShortArray, length: Int): Boolean {
        for (i in 0 until length) {
            recent[next] = sound[i]
            next = (next + 1) % recent.size
        }
        filled = minOf(filled + length, recent.size)

        text = listen(sound, length)
        if (more < 0) {
            // It's understood before it has been said to the end. Take a little more, so the check gets all of it.
            if (PHRASE in text) more = 2
            return false
        }
        if (--more > 0) return false
        more = -1
        restart()
        val heard = NAME in readAgain(lastSeconds()).split(" ")
        if (heard) filled = 0
        return heard
    }

    private fun lastSeconds() = ShortArray(filled) { recent[(next - filled + it + recent.size) % recent.size] }

    companion object {
        const val RATE = 16000
        const val PHRASE = "hey claudia"
        private const val NAME = "claudia"

        /** What the quick one can understand. The more ordinary words it knows, the less it mistakes for [PHRASE]. */
        val WORDS: List<String> = listOf(PHRASE, NAME, "[unk]") + """
            der die das und ich du er sie es wir ihr ist sind war bin bist hat habe haben wird werden kann will soll muss
            nicht ein eine einen einem einer kein auf in an im am zu zum zur von vom mit bei nach aus unter vor hinter
            durch um wie was wer wo wann warum ja nein doch mal noch schon auch nur sehr so dann da hier jetzt heute
            morgen gestern immer wieder viel mehr alle alles etwas nichts man mich mir dich dir uns euch sich mein dein
            sein hallo danke bitte gut klein neu alt links rechts geradeaus abbiegen autobahn meter kilometer uhr tag
            woche jahr zeit haus auto kind frau mann kaffee musik licht wetter regen spiele mach mache schau komm kommt
            geh lauf laufen glaub glaube klar klara clara klaus klaut geklaut claude claudio klavier klasse laut laute
            hey hei alexa google siri laudatio sprache
        """.split(Regex("\\s+")).filter { it.isNotEmpty() }
    }
}
