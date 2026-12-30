package personal.cartalk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PinPadTest {
    private val root = UiNode()
    private val pad = UiNode()
    private val keys = mutableMapOf<Char, UiNode>()

    private fun addPad(digits: String = "1234567890") {
        root.add(pad)
        for (digit in digits) {
            val key = UiNode(clickable = true)
            key.add(UiNode(digit.toString()))
            key.add(UiNode("ABC"))
            pad.add(key)
            keys[digit] = key
        }
    }

    @Test fun `finds the keys in the order of the PIN, repeated digits included`() {
        addPad("7093158264") // shuffled
        val found = PinPad.find(listOf(root))!!.keysFor("2204")!!
        assertEquals(listOf(keys['2'], keys['2'], keys['0'], keys['4']), found)
    }

    @Test fun `keys that carry the digit as their label work too`() {
        root.add(pad)
        for (digit in "0123456789") pad.add(UiNode(label = "$digit", clickable = true).also { keys[digit] = it })
        assertEquals(listOf(keys['9'], keys['1']), PinPad.find(listOf(root))!!.keysFor("91"))
    }

    @Test fun `a digit elsewhere on the lock screen is not a key`() {
        root.add(UiNode("0", clickable = true))
        root.add(UiNode("4", clickable = true))
        addPad()
        assertSame(keys['4'], PinPad.find(listOf(root))!!.keysFor("4")!!.single())
    }

    @Test fun `no pad if a digit is missing or can't be pressed`() {
        addPad("123456789")
        assertNull(PinPad.find(listOf(root)))
        pad.add(UiNode("0"))
        assertNull(PinPad.find(listOf(root)))
    }

    @Test fun `no pad if a digit is there twice`() {
        addPad()
        pad.add(UiNode("5", clickable = true))
        assertNull(PinPad.find(listOf(root)))
    }

    @Test fun `finds the enter key if the phone has one`() {
        addPad()
        assertNull(PinPad.find(listOf(root))!!.enter)
        val enter = UiNode(label = "OK", clickable = true)
        pad.add(enter)
        assertSame(enter, PinPad.find(listOf(root))!!.enter)
    }

    @Test fun `a PIN with anything but digits is refused`() {
        addPad()
        assertNull(PinPad.find(listOf(root))!!.keysFor("12a4"))
        assertNotNull(PinPad.find(listOf(root))!!.keysFor("1234"))
    }
}
