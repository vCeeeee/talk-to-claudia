package personal.cartalk.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoodbyeTest {
    private fun yours(words: String) = Goodbye.isIn(UiNode(label = "Du hast gesagt: $words"))
    private fun unknown(words: String) = Goodbye.isIn(UiNode(text = words))

    @Test fun `the ways to say it`() {
        val ways = listOf(
            "Tschüss Claudia", "Tschüss, Claudia!", "Tschüß Claudia.", "tschüs claudia", "Tschüss, Claude.", "Ciao Claudia",
            "Claudia, stopp!", "Stop, Claudia", "Claudia Ende", "Okay, danke, tschüss Claudia", "Auf Wiedersehen, Claudia.",
            "Bis später, Claudia", "Hey Claudia, stopp.", "Gespräch beenden", "Das Gespräch beenden.", "Claudia beenden",
        )
        for (way in ways) {
            assertTrue(way, yours(way))
            assertTrue("without a label: $way", unknown(way))
        }
        assertTrue(Goodbye.isIn(UiNode(text = "Du hast gesagt: Tschüss Claudia")))
        assertTrue(Goodbye.isIn(UiNode(label = "You said: Goodbye Claude")))
    }

    @Test fun `a longer sentence counts only if it ends with it`() {
        for (said in listOf(::yours, ::unknown)) {
            assertTrue(said("Das war alles für heute, tschüss Claudia."))
            assertTrue(said("Danke, das war's, tschüss Claudia!"))
            assertFalse(said("Tschüss Claudia, nein warte, eine Frage habe ich noch."))
        }
    }

    @Test fun `a long answer of Claude that explains it is not a goodbye`() {
        val answer = "Du kannst ein Gespräch jederzeit beenden. Tippe dafür auf den Knopf unten rechts, oder sag einfach laut und " +
            "deutlich in Richtung deines Handys: Tschüss, Claudia!"
        assertFalse(unknown(answer))
    }

    @Test fun `ordinary talk is not a goodbye`() {
        val talk = listOf(
            "Tschüss", "Claudia", "Hey Claudia", "Stopp", "Wie beende ich ein Gespräch höflich?", "Claudia kommt am Ende der Woche",
            "Was heißt tschüss auf Italienisch?", "Wer hat gestern gesagt, dass Schluss ist?", "Die Claudia sagt immer ciao Bella", "",
        )
        for (words in talk) {
            assertFalse(words, yours(words))
            assertFalse(words, unknown(words))
        }
    }

    @Test fun `knows whose words they are`() {
        assertTrue(Goodbye.isYours(UiNode(label = "Du hast gesagt: Hallo")))
        assertFalse(Goodbye.isYours(UiNode(label = "Claude hat geantwortet: Hallo")))
        assertFalse(Goodbye.isYours(UiNode(text = "Tschüss Claudia")))
    }
}
