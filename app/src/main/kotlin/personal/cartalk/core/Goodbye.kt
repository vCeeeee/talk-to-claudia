package personal.cartalk.core

import java.util.Locale

/** Recognises "Tschüss Claudia" in what Claude wrote down of the driver's words. */
object Goodbye {
    /** What Claude puts in front of the driver's own messages, for people who have the screen read out. */
    private val YOURS = listOf("du hast gesagt:", "you said:")

    private const val NAME = "(claudia|klaudia|claude|klaude)"
    private const val BYE =
        "(tschüss?|tschüssi|tschau|ciao|stopp?|ende|schluss|auf wiedersehen|gute nacht|bis (dann|später|bald)|bye|goodbye)"

    /** The whole message is a goodbye, with at most a few polite words before it. */
    private val WHOLE = Regex(
        "((hey|ok|okay|gut|ja|so|danke|vielen dank|alles klar|super) )*" +
            "($BYE $NAME|$NAME ($BYE|beenden)|(das )?(gespräch|unterhaltung) (beenden|ende))",
    )

    /** A longer message that ends with one. */
    private val AT_THE_END = Regex(".* $BYE $NAME")

    fun isYours(node: UiNode) = words(node.label) != null || words(node.text) != null

    fun isIn(node: UiNode): Boolean {
        val yours = words(node.label) ?: words(node.text)
        if (yours != null) return clean(yours).let { WHOLE.matches(it) || AT_THE_END.matches(it) }
        // While the driver speaks, Claude shows the words without saying whose they are. Claude itself says goodbye to
        // the driver, not to Claudia, but a long answer may explain how it's done.
        return node.text.length in 1..120 && clean(node.text).let { WHOLE.matches(it) || AT_THE_END.matches(it) }
    }

    private fun words(s: String): String? {
        val start = s.trimStart()
        return YOURS.firstOrNull { start.startsWith(it, ignoreCase = true) }?.let { start.substring(it.length) }
    }

    private val notALetter = Regex("[^\\p{L}]+")
    private fun clean(s: String) = s.lowercase(Locale.ROOT).replace("ß", "ss").replace(notALetter, " ").trim()
}
