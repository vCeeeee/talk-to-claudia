package personal.cartalk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeDetectorTest {
    private var quick = ""
    private var full = ""
    private var restarts = 0
    private val checked = mutableListOf<ShortArray>()
    private val detector = WakeDetector(
        listen = { _, _ -> quick },
        restart = { restarts++; quick = "" },
        readAgain = { checked += it; full },
    )
    private var level: Short = 0

    /** A fifth of a second. Every one has its own number, to recognise it later. */
    private fun feed(): Boolean {
        level++
        return detector.feed(ShortArray(3200) { level }, 3200)
    }

    @Test fun `wakes once, after the full vocabulary agrees`() {
        repeat(5) { assertFalse(feed()) }
        quick = "ja hey claudia"
        full = "hey claudia"
        assertEquals(listOf(false, false, true, false, false), List(5) { feed() })
        assertEquals(1, restarts)
        assertEquals(1, checked.size)
    }

    @Test fun `stays asleep if the full vocabulary hears something else, and can wake after that`() {
        quick = "hey claudia"
        full = "hey clara schau mal"
        assertFalse(List(3) { feed() }.any { it })
        assertEquals(1, restarts)
        quick = "hey claudia"
        full = "claudia"
        assertTrue(List(3) { feed() }.any { it })
    }

    @Test fun `parts of words don't count`() {
        quick = "hey claudia"
        full = "die claudias sind da"
        assertFalse(List(3) { feed() }.any { it })
    }

    @Test fun `checks the last three seconds, in the right order`() {
        repeat(20) { feed() }
        quick = "hey claudia"
        repeat(3) { feed() }
        val sound = checked.single()
        assertEquals(3 * WakeDetector.RATE, sound.size)
        assertEquals((9..23).map { it.toShort() }, sound.toList().chunked(3200).map { it.distinct().single() })
    }

    @Test fun `checks only what there is right after the start`() {
        quick = "hey claudia"
        repeat(3) { feed() }
        assertEquals(3 * 3200, checked.single().size)
    }

    @Test fun `is idle only while nothing is being said or checked`() {
        feed()
        assertTrue(detector.idle)
        quick = "hey"
        feed()
        assertFalse(detector.idle)
        quick = "hey claudia"
        feed()
        quick = ""
        feed()
        assertFalse("the check is still to come", detector.idle)
        feed()
        assertTrue(detector.idle)
    }

    @Test fun `the word list has the phrase and nothing twice`() {
        assertEquals(WakeDetector.WORDS.size, WakeDetector.WORDS.toSet().size)
        assertTrue(WakeDetector.PHRASE in WakeDetector.WORDS)
        assertTrue(WakeDetector.WORDS.all { word -> word.all { it.code < 128 } })
    }
}
