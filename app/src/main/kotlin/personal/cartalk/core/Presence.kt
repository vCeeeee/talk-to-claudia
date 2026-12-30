package personal.cartalk.core

/**
 * Decides when the app has to be visible, with one pixel that nobody sees. Xiaomi's system freezes apps that neither show
 * nor record anything, and a frozen app doesn't notice that a call is over, that the car is back, or that the tile should
 * change. [now] is in milliseconds and never goes back.
 */
class Presence(private val now: () -> Long) {
    private var neededAt: Long? = null

    /** Android Auto asked for something. The connection itself shows a little later. */
    fun touch() {
        neededAt = now()
    }

    /** [wanted] is whether anything is going on: the car is connected, a conversation runs, or the app should listen. */
    fun needed(wanted: Boolean): Boolean {
        if (wanted) touch()
        return neededAt?.let { now() - it < LINGER } ?: false
    }

    companion object {
        /** Android Auto drops out for a moment now and then, and the drive goes on. */
        const val LINGER = 5 * 60 * 1000L
    }
}
