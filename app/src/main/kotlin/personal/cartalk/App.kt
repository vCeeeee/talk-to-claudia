package personal.cartalk

import android.app.Application
import android.content.Context
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import personal.cartalk.core.Options
import personal.cartalk.core.Talk

/** Holds the one conversation that the tile, the setup screen and the helper share. Main thread only. */
class App : Application() {
    val phone by lazy { AndroidPhone(this) }
    val car by lazy { AndroidCar(this) }
    val options: Options by lazy { SavedOptions(this) }
    val unlock by lazy { AutoUnlock(this) }
    val audio by lazy { AndroidAudio(this) }
    val ears by lazy { Ears(this) }
    val talk by lazy {
        Talk(
            phone = phone,
            audio = audio,
            car = car,
            options = options,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
            now = SystemClock::elapsedRealtime,
            log = Report::add,
        )
    }
}

val Context.app get() = applicationContext as App

private class SavedOptions(context: Context) : Options {
    private val prefs = context.getSharedPreferences("options", Context.MODE_PRIVATE)

    override var autoResume: Boolean
        get() = prefs.getBoolean("autoResume", true)
        set(on) = prefs.edit().putBoolean("autoResume", on).apply()

    override var endByVoice: Boolean
        get() = prefs.getBoolean("endByVoice", true)
        set(on) = prefs.edit().putBoolean("endByVoice", on).apply()

    override var lockAgain: Boolean
        get() = prefs.getBoolean("lockAgain", true)
        set(on) = prefs.edit().putBoolean("lockAgain", on).apply()
}
