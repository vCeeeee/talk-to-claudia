package personal.cartalk.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PresenceTest {
    private var now = 1_000L
    private val presence = Presence { now }

    @Test fun `nothing is going on, not needed`() {
        assertFalse(presence.needed(false))
        now += 10 * Presence.LINGER
        assertFalse(presence.needed(false))
    }

    @Test fun `Android Auto drops out for a minute, stays`() {
        assertTrue(presence.needed(true))
        now += 60_000
        assertTrue(presence.needed(false))
        assertTrue(presence.needed(true))
        now += Presence.LINGER - 1
        assertTrue("counted from the last time it was needed", presence.needed(false))
    }

    @Test fun `the drive is over, goes away after a while and stays away`() {
        assertTrue(presence.needed(true))
        now += Presence.LINGER
        assertFalse(presence.needed(false))
        now += 5_000
        assertFalse(presence.needed(false))
    }

    @Test fun `Android Auto calls before it counts as connected`() {
        presence.touch()
        now += 5_000
        assertTrue(presence.needed(false))
    }
}
