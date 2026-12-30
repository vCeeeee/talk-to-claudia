package personal.cartalk

import android.util.Log

/** What the app did, for `adb logcat -s TalkToClaude`. Never anything that was said, and it can't leave the phone. */
object Report {
    fun add(line: String) {
        Log.i("TalkToClaude", line)
    }
}
