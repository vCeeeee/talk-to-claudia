package personal.cartalk.core

/** The digit keys on Android's unlock screen. Found by their labels, so their order and position don't matter. */
class PinPad private constructor(private val keys: Map<Char, UiNode>, val enter: UiNode?) {
    /** The keys to press for [pin], or null if it isn't made of digits. */
    fun keysFor(pin: String): List<UiNode>? = pin.map { keys[it] ?: return null }

    companion object {
        private val ENTER = setOf("ok", "enter", "done", "eingabe", "eingabetaste", "fertig", "bestätigen")

        /** Null unless there is exactly one pressable key for each of the ten digits. */
        fun find(roots: List<UiNode>): PinPad? =
            roots.asSequence().flatMap { it.all() }.filter { it.digit == '0' }.firstNotNullOfOrNull(::around)

        /**
         * A clock or a badge can show a single digit too. The pad is the closest group around a 0 that has all ten, and
         * around a stray 0 that group has some of them twice.
         */
        private fun around(zero: UiNode): PinPad? {
            val pad = zero.andParents().firstOrNull { it.digits().size == 10 } ?: return null
            val keys = pad.digits().mapValues { (_, found) -> found.singleOrNull() ?: return null }
            if (keys.values.toSet().size != 10) return null
            val enter = pad.andParents().take(3).firstNotNullOfOrNull { group ->
                group.all().firstOrNull { it.name.lowercase() in ENTER }?.key
            }
            return PinPad(keys, enter)
        }

        private val UiNode.name get() = text.trim().ifEmpty { label.trim() }
        private val UiNode.digit get() = name.singleOrNull()?.takeIf { it in '0'..'9' }

        /** What to press for this element: itself, or the key it is written on. */
        private val UiNode.key get() = andParents().take(3).firstOrNull { it.clickable && it.enabled }

        private fun UiNode.digits(): Map<Char, Set<UiNode>> {
            val found = mutableMapOf<Char, MutableSet<UiNode>>()
            for (node in all()) {
                val digit = node.digit ?: continue
                node.key?.let { found.getOrPut(digit) { mutableSetOf() } += it }
            }
            return found
        }
    }
}
