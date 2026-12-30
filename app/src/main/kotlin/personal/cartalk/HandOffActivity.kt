package personal.cartalk

import android.app.Activity
import android.app.KeyguardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import personal.cartalk.AndroidPhone.Companion.CLAUDE
import personal.cartalk.core.Opening

/** Invisible. Wakes the phone's screen, opens Claude and closes itself. Android does the unlocking, see [AutoUnlock]. */
class HandOffActivity : Activity() {
    private val scope = MainScope()
    private val keyguard by lazy { getSystemService(KeyguardManager::class.java) }
    private val how get() = Opening.entries.find { it.name == intent.action } ?: Opening.NEW_CHAT
    private var timeout: Job? = null
    private var opening: Job? = null
    private var done = false

    // ---- only while the phone is locked ----

    /** The phone was locked when the tile was pressed. */
    private var waited = false
    private var asking = false
    private var asks = 0
    private var typing: Job? = null

    /** When the last key of the PIN was pressed. That happens only once, whatever comes of it. */
    private var typedAt: Long? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        waited = keyguard.isDeviceLocked
        limitTime()
        if (waited) scope.launch {
            while (!done) {
                delay(300)
                when {
                    // It was ended, or the car is gone. This also takes back the request to unlock.
                    !app.talk.mayOpen() -> finishWith(false, "no longer wanted")
                    // A fingerprint can unlock the phone without our request, and then nobody calls back.
                    !keyguard.isKeyguardLocked -> open()
                }
            }
        }
    }

    /** Pressed again while the phone is still locked. There is only one of this screen, so it has to change its mind. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        limitTime()
        if (asking && keyguard.isDeviceLocked) typePin()
    }

    override fun onResume() {
        super.onResume()
        scope.launch { unlockThenOpen() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun limitTime() {
        timeout?.cancel()
        timeout = scope.launch {
            delay(if (waited) 25_000 else 5_000)
            finishWith(false, LOCKED)
        }
    }

    private fun unlockThenOpen() {
        if (done) return
        if (!keyguard.isKeyguardLocked) return open()
        // Android asks for the fingerprint, face or PIN, or just slides the lock screen away while Extend Unlock keeps
        // the phone unlocked. Asking twice would cancel the first request.
        if (asking) return
        asking = true
        asks++
        scope.launch {
            // Android closes its unlock screen again when our own window finishes appearing after it, so let that settle.
            if (waited) delay(if (asks == 1) 1000 else 600)
            if (done) return@launch
            if (!keyguard.isKeyguardLocked) return@launch open()
            val askedAt = SystemClock.elapsedRealtime()
            Report.add(
                if (keyguard.isDeviceLocked) "Asking Android to unlock the phone ($asks)" else "Sliding the lock screen away",
            )
            if (keyguard.isDeviceLocked) typePin()
            keyguard.requestDismissKeyguard(
                this@HandOffActivity,
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() = open()
                    override fun onDismissError() = refused("error", askedAt)
                    override fun onDismissCancelled() = refused("cancelled", askedAt)
                },
            )
        }
    }

    /** Nobody can cancel within a moment. That was Android itself, so ask again. */
    private fun refused(how: String, askedAt: Long) {
        if (done) return
        val after = SystemClock.elapsedRealtime() - askedAt
        Report.add("Unlock request $how after $after ms")
        typing?.cancel()
        asking = false
        if (waited && after < 1500 && asks < 5) unlockThenOpen() else finishWith(false, LOCKED)
    }

    /** Types the PIN once if the owner allowed it. The fingerprint works at the same time, whichever is first. */
    private fun typePin() {
        val unlock = app.unlock
        if (!unlock.on || typedAt != null || typing?.isActive == true) return
        whyNotType()?.let { return Report.add("Not typing the PIN: $it") }
        val helper = HelperService.instance ?: return
        typing = scope.launch {
            // The keys have to be there twice in a row, so the unlock screen has stopped moving.
            var ready = 0
            repeat(20) {
                if (ready < 2) {
                    delay(250)
                    ready = if (helper.pinPad() != null) ready + 1 else 0
                }
            }
            val keys = unlock.pin()?.let { helper.pinPad()?.keysFor(it) }
                ?: return@launch Report.add("Not typing the PIN: no digit keys found")
            for ((i, key) in keys.withIndex()) {
                if (!keyguard.isDeviceLocked) return@launch
                whyNotType()?.let { return@launch Report.add("Stopped typing the PIN: $it") }
                if (i == keys.lastIndex) {
                    // From here on Android counts it. It's taken for wrong until it turns out to unlock the phone.
                    unlock.doubt()
                    typedAt = SystemClock.elapsedRealtime()
                    app.talk.pinTyped()
                }
                if (!helper.press(key)) return@launch Report.add("Stopped typing the PIN: a key was gone")
                if (i == keys.lastIndex) Report.add("Typed the PIN") // now, the phone can be open before the next line
                delay(100)
            }
            delay(700)
            // Many phones take the PIN by themselves after the last digit, others want their enter key.
            val enter = if (keyguard.isDeviceLocked) helper.pinPad()?.enter else null
            if (enter != null) {
                // Ended in the meantime. The PIN was never handed in, so nothing is known against it.
                if (!app.talk.mayUnlock()) return@launch unlock.trust()
                typedAt = SystemClock.elapsedRealtime()
                app.talk.pinTyped()
                helper.press(enter)
            }
            delay(2500)
            if (!keyguard.isDeviceLocked) return@launch
            Report.add("Android did not take the PIN, not trying again")
            finishWith(false, "Im Stand die PIN in Talk to Claudia neu eingeben")
        }
    }

    /** Only for somebody who still wants to start talking, asked again before every key. */
    private fun whyNotType() = if (app.talk.mayUnlock()) app.unlock.whyNot() else "no longer wanted"

    private fun open() {
        // If it took longer than this it was a finger, and that says nothing about the PIN.
        typedAt?.let { if (SystemClock.elapsedRealtime() - it < 2000) app.unlock.trust() }
        if (done || opening?.isActive == true) return
        typing?.cancel()
        // It was ended while the phone was still locked. Don't open Claude for nobody.
        if (waited && !app.talk.mayOpen()) return finishWith(false, "no longer wanted")
        opening = scope.launch {
            try {
                if (how == Opening.ASSISTANT) openAssistant() else openClaude()
            } catch (e: CancellationException) {
                throw e // this screen is closing
            } catch (e: RuntimeException) {
                Report.add("Hand-off failed: $e")
                finishWith(false, "Android wollte Claude nicht öffnen")
            }
        }
    }

    private fun openClaude() {
        val current = if (how == Opening.CURRENT_CHAT) packageManager.getLaunchIntentForPackage(CLAUDE) else null
        val intent = current ?: Intent(Intent.ACTION_VIEW, Uri.parse("https://claude.ai/new")).setPackage(CLAUDE)
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finishWith(true, "opened Claude")
    }

    private suspend fun openAssistant() {
        repeat(6) {
            if (!app.talk.mayInvokeAssistant()) return finishWith(false, "Assistenten-Start abgebrochen")
            val args = Bundle()
            args.putInt("invocation_type", 6) // the value Android sends for a held power button
            args.putLong("android.intent.extra.TIME", SystemClock.uptimeMillis())
            if (showAssist(args)) return finishWith(true, "asked Android for the assistant")
            delay(250)
        }
        finishWith(false, "Claude ist offen, aber der Sprachmodus startete nicht")
    }

    private fun finishWith(ok: Boolean, why: String) {
        if (done) return
        done = true
        app.talk.handedOff(ok, why)
        if (how != Opening.ASSISTANT) return finish()
        // The assistant belongs to this screen for a moment, so don't vanish from under it.
        scope.launch {
            delay(600)
            finish()
        }
    }

    private companion object {
        const val LOCKED = "Im Stand das Telefon entsperren, dann noch einmal versuchen"
    }
}
