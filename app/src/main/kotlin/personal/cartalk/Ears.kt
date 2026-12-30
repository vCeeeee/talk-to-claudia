package personal.cartalk

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.sun.jna.NativeLibrary
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import personal.cartalk.core.Presence
import personal.cartalk.core.Talk.Phase
import personal.cartalk.core.WakeDetector

/**
 * Off unless the owner turns it on: listens for "Hey Claudia", and then does what a press on the tile does. The owner can
 * limit it to while Android Auto is running. Everything happens on the phone. The sound stays in memory for three seconds and is never stored,
 * and nothing that was understood is ever logged.
 */
class Ears(private val app: App) {
    enum class Status { OFF, NOT_ALLOWED, NO_HELPER, NO_CAR, BUSY, LISTENING, SILENCED, RETRYING, BROKEN }

    private val prefs = app.getSharedPreferences("ears", Context.MODE_PRIVATE)
    private val scope = MainScope()
    private var begun = false
    private var listening: Listening? = null
    private var broken = false
    private val presence = Presence(SystemClock::elapsedRealtime)
    private var present = false

    /** Recording keeps the phone from sleeping. This does the same while the microphone is off for a call or a mistake. */
    private val awake by lazy {
        app.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "talktoclaude:ears").apply { setReferenceCounted(false) }
    }
    private var inCar = false

    /** The microphone can fail for a moment, after a call for example. Every drive and every success start at 0 again. */
    private var failures = 0
    private var retryAt = 0L

    var status = Status.OFF
        private set

    val allowed get() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    var on: Boolean
        get() = prefs.getBoolean("on", false)
        set(on) {
            prefs.edit().putBoolean("on", on).apply()
            broken = false
            failures = 0
            retryAt = 0
            refresh()
        }

    /** Listen without Android Auto too, wherever the phone is. */
    var anywhere: Boolean
        get() = prefs.getBoolean("anywhere", true)
        set(anywhere) {
            prefs.edit().putBoolean("anywhere", anywhere).apply()
            refresh()
        }

    /** The helper calls this. Only while it runs may the app listen with its screen closed. */
    fun begin() {
        if (!begun) {
            begun = true
            val changed = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    app.car.connectedNow()
                    refresh()
                }
            }
            val filter = IntentFilter("androidx.car.app.connection.action.CAR_CONNECTION_UPDATED")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                app.registerReceiver(changed, filter, Context.RECEIVER_EXPORTED)
            } else {
                @SuppressLint("UnspecifiedRegisterReceiverFlag")
                app.registerReceiver(changed, filter)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                // A call began or ended.
                app.getSystemService(AudioManager::class.java).addOnModeChangedListener(app.mainExecutor) { refresh() }
            }
            scope.launch { app.talk.state.collect { refresh() } }
            scope.launch {
                while (true) {
                    delay(5000)
                    if (on || present) refresh()
                }
            }
        }
        refresh()
    }

    /** Android Auto is starting up. If the phone had frozen this app, this is what wakes it. */
    fun carCalled() {
        presence.touch()
        scope.launch { // Android Auto is waiting for an answer, don't ask it something in return
            app.car.connectedNow()
            refresh()
        }
    }

    @SuppressLint("WakelockTimeout") // it lasts as long as the owner wants the phone to listen
    fun refresh() {
        val phase = app.talk.state.value.phase
        val connected = app.car.connected()
        if (connected != inCar) {
            inCar = connected
            failures = 0
            retryAt = 0
        }
        val now = when {
            !on -> Status.OFF
            !allowed -> Status.NOT_ALLOWED
            !app.phone.helperOn -> Status.NO_HELPER
            !connected && !anywhere -> Status.NO_CAR
            broken -> Status.BROKEN
            app.talk.busy || phase == Phase.STOPPING || app.audio.inPhoneCall -> Status.BUSY
            SystemClock.elapsedRealtime() < retryAt -> Status.RETRYING
            else -> if (listening?.silenced == true) Status.SILENCED else Status.LISTENING
        }
        if (now != status) Report.add("Listening for the wake word: $now")
        status = now
        // The vocabulary is back within a quarter of a second, and while Claude talks the phone needs the memory more.
        keep = now == Status.LISTENING || now == Status.SILENCED
        present = presence.needed(connected || phase != Phase.IDLE || now in WANTS_TO_LISTEN)
        HelperService.instance?.stayPresent(present)
        if (now in WANTS_TO_LISTEN) awake.acquire() else if (awake.isHeld) awake.release()
        if (now == Status.LISTENING || now == Status.SILENCED) {
            if (listening == null) listening = Listening().also { it.start() }
        } else {
            listening?.stopped = true
            listening = null
        }
        if (!keep && loaded != null) thread(name = "ears-free") { freeIfUnused() }
    }

    private fun heard(by: Listening) {
        if (by !== listening) return
        Report.add("Heard the wake word")
        by.stopped = true
        listening = null
        app.talk.start(fresh = true)
        refresh()
    }

    private fun failed(by: Listening, why: Throwable) {
        Report.add("Can't listen: ${why.javaClass.simpleName} ${why.message}")
        if (by !== listening) return
        listening = null
        // If the recogniser itself is missing or doesn't fit this phone, trying again changes nothing.
        broken = why is LinkageError
        retryAt = SystemClock.elapsedRealtime() + (RETRY_AFTER.getOrNull(failures) ?: RETRY_AFTER.last())
        failures++
        refresh()
    }

    private fun works(by: Listening) {
        if (by === listening) failures = 0
    }

    private inner class Listening : Thread("ears") {
        @Volatile var stopped = false
        @Volatile var silenced = false

        @SuppressLint("MissingPermission") // refresh() checks it
        override fun run() {
            var record: AudioRecord? = null
            synchronized(Ears) { users++ }
            try {
                val began = SystemClock.elapsedRealtime()
                val model = model()
                if (stopped) return
                val size = AudioRecord.getMinBufferSize(WakeDetector.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                record = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, WakeDetector.RATE, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(size, 4 * WakeDetector.RATE),
                )
                check(record.state == AudioRecord.STATE_INITIALIZED) { "no microphone" }
                session = record.audioSessionId
                record.startRecording()
                check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "microphone didn't start" }
                say("Microphone is on after ${SystemClock.elapsedRealtime() - began} ms")
                listen(record, model)
            } catch (e: Throwable) { // whatever it is, the tile has to keep working without ears
                if (!stopped) scope.launch { failed(this@Listening, e) }
            } finally {
                record?.release()
                synchronized(Ears) { users-- }
                freeIfUnused()
            }
        }

        private fun listen(record: AudioRecord, model: Model) {
            val words = JSONArray(WakeDetector.WORDS).toString()
            // The recogniser remembers everything it ever considered, and grows by 40 MB in ten minutes. So it is
            // replaced every two minutes, when nobody is speaking.
            while (!stopped) {
                val woken = Recognizer(model, WakeDetector.RATE.toFloat(), words).use { listen(record, detector(model, it)) }
                giveMemoryBack()
                if (woken && !stopped) {
                    scope.launch { heard(this@Listening) }
                    return
                }
            }
        }

        private fun detector(model: Model, quick: Recognizer) =
            WakeDetector(
                listen = { sound, length ->
                    if (quick.acceptWaveForm(sound, length)) JSONObject(quick.result).optString("text")
                    else JSONObject(quick.partialResult).optString("partial")
                },
                restart = quick::reset,
                readAgain = { sound ->
                    Recognizer(model, WakeDetector.RATE.toFloat()).use { full ->
                        full.acceptWaveForm(sound, sound.size)
                        JSONObject(full.finalResult).optString("text")
                    }
                },
            )

        /** True if it heard the wake word, false if it's time for a new recogniser. */
        private fun listen(record: AudioRecord, detector: WakeDetector): Boolean {
            val sound = ShortArray(WakeDetector.RATE / 5)
            var rounds = 0
            var nothing = 0
            while (!stopped && (rounds < 600 || !detector.idle)) {
                val length = record.read(sound, 0, sound.size)
                if (length < 0 || nothing > 20) throw IOException("microphone error $length")
                if (length == 0) {
                    nothing++
                    sleep(50)
                    continue
                }
                nothing = 0
                if (rounds++ % 25 == 0) {
                    silenced = record.activeRecordingConfiguration?.isClientSilenced == true
                    if (rounds > 1) scope.launch { works(this@Listening) }
                }
                if (detector.feed(sound, length)) return true
            }
            return false
        }

        private fun say(what: String) {
            scope.launch { Report.add(what) }
        }
    }

    // ---- the vocabulary ----

    /** The recogniser needs real files, so they are copied out of the app the first time. */
    private fun model(): Model = synchronized(Ears) {
        loaded?.let { return it }
        val folder = File(app.noBackupFilesDir, MODEL)
        val ready = File(folder, "ready")
        if (!ready.exists()) {
            app.noBackupFilesDir.listFiles { file -> file.name.startsWith("model-de-") }?.forEach { it.deleteRecursively() }
            copy("model-de", folder)
            ready.createNewFile()
        }
        Model(folder.path).also { loaded = it }
    }

    private fun freeIfUnused() = synchronized(Ears) {
        if (keep || users > 0 || loaded == null) return@synchronized
        loaded?.close()
        loaded = null
        giveMemoryBack()
    }

    /** Android holds on to freed native memory in case it's needed again soon. */
    private fun giveMemoryBack() {
        try {
            val purge = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) -104 else -101
            NativeLibrary.getInstance("c").getFunction("mallopt").invokeInt(arrayOf<Any>(purge, 0))
        } catch (e: Throwable) { // only a favour to the other apps
            Report.add("Couldn't give memory back: ${e.javaClass.simpleName}")
        }
    }

    private fun copy(asset: String, to: File) {
        val inside = app.assets.list(asset).orEmpty()
        if (inside.isEmpty()) {
            app.assets.open(asset).use { from -> to.outputStream().use { from.copyTo(it) } }
        } else {
            to.mkdirs()
            for (name in inside) copy("$asset/$name", File(to, name))
        }
    }

    companion object {
        /** Our own recording, so it isn't taken for Claude's. */
        @Volatile var session = -1
            private set

        /** Change the number whenever the files in assets/model-de change. */
        private const val MODEL = "model-de-2"

        private val WANTS_TO_LISTEN = setOf(Status.LISTENING, Status.SILENCED, Status.BUSY, Status.RETRYING)

        private val RETRY_AFTER = listOf(5_000L, 30_000L, 60_000L, 600_000L)

        @Volatile private var loaded: Model? = null
        @Volatile private var keep = false
        private var users = 0
    }
}
