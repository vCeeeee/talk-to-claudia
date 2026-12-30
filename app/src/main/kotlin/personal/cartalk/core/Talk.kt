package personal.cartalk.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Runs one conversation: opens Claude, starts voice mode, presses "Tap to resume", and stops.
 *
 * It never pauses or plays music. Android pauses the music when Claude takes the audio and hands the audio back when
 * Claude closes, and the music app then carries on by itself, but only if nobody else pressed pause.
 *
 * Call it from one thread only, the one [scope] runs on. [now] is in milliseconds and never goes back.
 */
class Talk(
    private val phone: Phone,
    private val audio: Audio,
    private val car: Car,
    private val options: Options,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val log: (String) -> Unit,
) {
    enum class Phase { IDLE, STARTING, TALKING, STOPPING, PROBLEM }

    data class State(val phase: Phase, val detail: String = "", val fresh: Boolean = true) {
        val busy get() = phase == Phase.STARTING || phase == Phase.TALKING
    }

    private val _state = MutableStateFlow(State(Phase.IDLE))
    val state: StateFlow<State> = _state.asStateFlow()
    val busy get() = state.value.busy
    private val phase get() = state.value.phase

    private val policy = ResumePolicy()
    private var touchedBanner = false
    private var chat: Chat? = null

    /** The running conversation, or the closing of it. A new one always replaces it. */
    private var job: Job? = null

    /** Looks after a Claude that was opened without this app. */
    private var watch: Job? = null

    /** The driver ended it. Don't bring Claude back until voice mode is opened again. */
    private var stopped = false
    private var microphoneClosedSinceStop = false
    private var noPlainPlayUntil = Long.MIN_VALUE

    /**
     * The phone was locked when somebody wanted to talk, so it has to be locked again when that is over. This outlives a
     * conversation that is replaced by the next one, because by then the phone is open and doesn't look locked.
     */
    private var owesLock = false

    /** The car may send "play" by itself just after audio changes hands. That must not bring Claude straight back. */
    val plainPlayAllowed get() = !busy && phase != Phase.STOPPING && now() >= noPlainPlayUntil

    init {
        audio.onMusicStarted = ::musicStarted
    }

    /** A click or assistant request can still open voice mode after our startup job is cancelled. */
    private enum class Voice {
        NONE, BUTTON, ASSISTANT, OPEN;

        val pending get() = this == BUTTON || this == ASSISTANT
    }

    /** What is known about one conversation. */
    private inner class Chat(val fresh: Boolean, val waitsForUnlock: Boolean) {
        val startedAt = now()

        /** When Claude had its first chance to start. Waiting for the phone to be unlocked doesn't count. */
        var began = startedAt

        /** When Claude was opened, or null while that is still going on. */
        var openedAt: Long? = null
        var voice = Voice.NONE
        var lastRetryAt: Long? = null
        var talkingSince = startedAt

        /** Claude has been heard, so from then on silence means it's gone. */
        var heard = false

        /** Claude has been on the screen since it was opened. */
        var seen = false

        /** When the app finished typing the phone's PIN. Android takes a moment to unlock after that. */
        var pinTypedAt: Long? = null

        /** The car was connected at some point, so the conversation ends with the drive. */
        var inCar = car.connectedNow()
        private var callBefore = audio.callSound
        private var microphoneBefore = audio.microphoneOpen

        /** Audio is anonymous. Only adopt pre-existing audio when Keep talking finds Claude in voice mode. */
        fun alive(screen: ClaudeScreen): Boolean {
            val call = audio.callSound
            val microphone = audio.microphoneOpen
            val adopt = !fresh && voice == Voice.NONE && screen.voiceOpen && !audio.inPhoneCall
            callBefore = callBefore && call && !adopt
            microphoneBefore = microphoneBefore && microphone && !adopt
            return (call && !callBefore) || (microphone && !microphoneBefore)
        }

        fun look(): ClaudeScreen {
            val screen = phone.claudeScreen()
            if (openedAt != null && !screen.isEmpty) seen = true
            return screen
        }

        fun disconnected(refresh: Boolean = false): Boolean {
            val connected = if (refresh) car.connectedNow() else car.connected()
            if (connected) inCar = true
            return inCar && !connected
        }

        fun target(screen: ClaudeScreen) = if (fresh) screen.newChat else screen
    }

    // ---- what the car, the phone's screen and the helper ask for ----

    /** Starts a conversation in a new chat, or in the one that was open last. */
    fun start(fresh: Boolean) {
        if (busy) return
        log("Start, " + if (fresh) "new chat" else "current chat")
        val trouble = when {
            !phone.claudeInstalled -> "Die Claude-App ist nicht installiert"
            !phone.helperOn -> "Im Stand den Helfer in Talk to Claudia einschalten"
            else -> null
        }
        if (trouble != null) return problem(trouble)

        // Claude can't show itself on the lock screen. The hand-off asks Android to unlock and goes on from there.
        val chat = Chat(fresh, waitsForUnlock = phone.locked).also { this.chat = it }
        if (chat.waitsForUnlock) owesLock = true
        stopped = false
        touchedBanner = false
        policy.reset(now())
        set(Phase.STARTING, if (chat.waitsForUnlock) "Handy wird entsperrt" else OPENING)
        phone.keepAwake(true)
        if (!phone.open(if (fresh) Opening.NEW_CHAT else Opening.CURRENT_CHAT)) return problem(CANT_OPEN)
        replaceJob { converse(chat) }
    }

    /** Ends the conversation. */
    fun stop() {
        if (!busy) return
        log("Stop")
        close("Claude wird beendet")
    }

    /** Play was pressed on the tile during a conversation: get a paused Claude going again. */
    fun resumeNow() {
        if (phase != Phase.TALKING) return
        policy.reset(now())
        if (phone.claudeScreen().isEmpty) phone.open(Opening.CURRENT_CHAT)
    }

    /** Whether [Phone.open] got as far as opening Claude. */
    fun handedOff(ok: Boolean, why: String) {
        log("Hand-off: $why")
        // Ended at the very moment the phone got unlocked. Claude comes up anyway, and closing has to know that.
        if (phase == Phase.STOPPING) chat?.let {
            if (ok && it.openedAt == null) it.openedAt = now()
            it.pinTypedAt = null
        }
        if (phase != Phase.STARTING) return
        if (!ok) return problem(why)
        val chat = chat ?: return
        if (chat.waitsForUnlock && chat.openedAt == null) {
            chat.began = now()
            set(Phase.STARTING, OPENING)
        }
        chat.openedAt = now()
    }

    /** The PIN is complete, so the phone is about to open and nothing can take that back. */
    fun pinTyped() {
        chat?.pinTypedAt = now()
    }

    /** Whether Claude should still come up. The hand-off can wait a long time for the phone to be unlocked. */
    fun mayOpen() = busy || phase == Phase.STOPPING

    /** Unlocking is for somebody who wants to talk. Ending a conversation, or music doing that, must not unlock. */
    fun mayUnlock() = phase == Phase.STARTING

    /** Android can defer the assistant hand-off, or require several attempts. Check each one. */
    fun mayInvokeAssistant(): Boolean {
        val chat = chat ?: return false
        if (chat.voice != Voice.ASSISTANT) return false
        if (phase == Phase.STARTING && !chat.disconnected(refresh = true)) return true
        chat.voice = Voice.NONE
        if (phase == Phase.STARTING) carLeft()
        return false
    }

    fun helperChanged() {
        if (phone.helperOn) solved() else if (busy) problem("Der Helfer wurde ausgeschaltet")
    }

    /** What the last message asked for has been done, so it has to go. */
    fun solved() {
        if (phase == Phase.IDLE) set(Phase.IDLE)
    }

    /** Claude's screen changed. Outside a conversation this matters only in the car. */
    fun claudeChanged() {
        if (busy || phase == Phase.STOPPING || watch?.isActive == true) return
        if (!options.autoResume || !car.connected()) return
        watch = scope.launch {
            delay(250)
            watchClaude()
        }
    }

    /** Music came on. During a conversation that means you're done with Claude, wherever Claude is on the phone. */
    private fun musicStarted() {
        if (phase != Phase.TALKING || audio.inPhoneCall) return
        if (now() - (chat?.talkingSince ?: return) <= 1500) return
        log("You started music, closing Claude's voice mode")
        close("Zurück zur Musik")
    }

    // ---- a conversation ----

    private suspend fun converse(chat: Chat) {
        if (!startVoice(chat)) return
        policy.reset(now())
        chat.talkingSince = now()
        set(Phase.TALKING)
        follow(chat)
    }

    /** Gets voice mode going. False if it didn't start. */
    private suspend fun startVoice(chat: Chat): Boolean {
        var attempts = 0
        var nextAttempt = chat.startedAt
        while (true) {
            delay(TICK)
            if (chat.disconnected()) {
                carLeft()
                return false
            }
            val screen = chat.look()
            val alive = chat.alive(screen)
            val openFor = chat.openedAt?.let { now() - it }
            // For a new chat, voice mode left over from the previous one doesn't count.
            val ours = chat.voice.pending || !chat.fresh
            if (openFor != null && ours && (alive || screen.voiceOpen)) {
                log("Voice mode is open, " + if (screen.banner != null) "paused" else "microphone ${microphone()}")
                chat.heard = alive
                chat.voice = Voice.OPEN
                return true
            }

            val age = now() - chat.began
            // The hand-off reports by itself that nobody unlocked the phone. This is only in case it was killed.
            if (openFor == null && chat.waitsForUnlock) {
                if (age < UNLOCK_WAIT) continue
                problem(CANT_OPEN)
                return false
            }
            if (age >= GIVE_UP_AFTER) {
                log("Gave up starting. Buttons:\n" + screen.describeButtons())
                if (chat.voice.pending) close("Claude wird beendet", "Sprachmodus ließ sich nicht bestätigen")
                else problem("Claude ist offen, aber der Sprachmodus startete nicht")
                return false
            }
            if (openFor == null || openFor <= LET_CHAT_LOAD || chat.voice == Voice.ASSISTANT || screen.voiceOpen) continue
            val target = chat.target(screen) ?: continue

            // Android can accept a click that Claude ignores. Retry only while the requested composer
            // still shows its voice button, before we've ever seen or heard voice mode.
            val button = if (attempts < 3 && now() >= nextAttempt) target.voiceButton else null
            val tryAssistant = chat.voice == Voice.NONE && age >= TRY_ASSISTANT_AFTER && phone.claudeIsAssistant
            if (button == null && !tryAssistant) continue
            if (chat.disconnected(refresh = true)) {
                carLeft()
                return false
            }
            if (button != null) {
                attempts++
                nextAttempt = now() + RETRY_VOICE_AFTER
                if (phone.press(button)) {
                    if (chat.voice == Voice.BUTTON) chat.lastRetryAt = now()
                    chat.voice = Voice.BUTTON
                    log("Pressed Claude's voice button (attempt $attempts)")
                    continue
                }
            }
            if (tryAssistant) {
                log("Couldn't press the voice button, trying the assistant. Buttons:\n" + screen.describeButtons())
                chat.voice = Voice.ASSISTANT
                if (!phone.open(Opening.ASSISTANT)) {
                    problem(CANT_OPEN)
                    return false
                }
            }
        }
    }

    /** A hang-up always ends this session, even when it happens shortly after launch. */
    private suspend fun follow(chat: Chat) {
        var lastActive = now()
        var goneSince: Long? = null
        var onScreen = true
        var described = false
        val farewell = Farewell(chat.fresh)
        while (true) {
            delay(TICK)
            val screen = chat.look()
            handleBanner(screen.banner)
            if (phase != Phase.TALKING) return

            if (options.endByVoice && farewell.said(screen)) {
                log("You said goodbye")
                close("Claude wird beendet")
                return
            }

            if (chat.disconnected()) {
                carLeft()
                return
            }
            if (onScreen == screen.isEmpty) {
                onScreen = !onScreen
                log(
                    if (onScreen) "Claude is on the phone's screen"
                    else "Claude left the phone's screen (screen ${if (phone.screenOn) "on" else "off"})",
                )
            }

            val alive = chat.alive(screen)
            chat.heard = chat.heard || alive
            val open = alive || screen.voiceOpen
            if (open) lastActive = now()
            // Never heard it at all: fall back to what the screen says.
            val gone = !open && (chat.heard || screen.voiceButton != null)
            val since = if (gone) goneSince ?: now() else null
            goneSince = since
            val goneFor = since?.let { now() - it } ?: 0
            if (goneFor > 2500 || now() - lastActive > QUIET_END) {
                ended()
                return
            }
            if (!described && screen.banner == null && !screen.isEmpty && now() - chat.startedAt > 6000) {
                described = true
                log("Voice mode buttons:\n" + screen.describeButtons())
            }
            if (now() - chat.startedAt > MAX_LENGTH) {
                stop()
                return
            }
        }
    }

    /** Finds a goodbye that is new. The last chat usually ends with one, and "Keep talking" shows it again. */
    private inner class Farewell(fresh: Boolean) {
        /** A new chat has no old goodbye in it. */
        private val oldUntil = if (fresh) 0 else now() + LET_HISTORY_LOAD
        private var known = 0
        private var fewer = 0
        private var more = 0
        private var yours = 0

        fun said(screen: ClaudeScreen): Boolean {
            if (screen.isEmpty) return false // hidden, not gone
            if (screen.yours > yours && now() > oldUntil && yours >= 0) {
                log("Claude shows what you say")
                yours = -1 // said once is enough
            } else if (yours >= 0) yours = maxOf(yours, screen.yours)

            val count = screen.goodbyes
            if (now() <= oldUntil) {
                known = maxOf(known, count)
                return false
            }
            // An old one can scroll away for good, or be missing for a moment while Claude redraws.
            fewer = if (count < known) fewer + 1 else 0
            if (fewer >= 4) {
                known = count
                fewer = 0
            }
            // Wait for a second look, the driver may still be speaking.
            more = if (count > known) more + 1 else 0
            return more >= 3
        }
    }

    private fun handleBanner(banner: UiNode?) {
        if (banner == null) touchedBanner = false
        if (!options.autoResume) return
        val action = policy.next(
            now(), banner != null, audio.musicPlaying, audio.musicJustStarted, audio.promptPlaying, audio.inPhoneCall,
        )
        when (action) {
            ResumePolicy.Action.TAP -> if (banner != null) resume(banner)
            ResumePolicy.Action.LET_MUSIC_WIN -> if (phase == Phase.TALKING) close("Zurück zur Musik")
            ResumePolicy.Action.GIVE_UP -> {
                log("Claude keeps getting paused, giving up")
                if (phase == Phase.TALKING) close("Claude wird beendet", "Etwas anderes nimmt immer wieder den Ton")
            }
            ResumePolicy.Action.NONE -> {}
        }
    }

    private fun resume(banner: UiNode) {
        val talking = phase == Phase.TALKING
        // Without the car, only a conversation that never was in the car is resumed.
        if ((!talking || chat?.inCar == true) && !car.connectedNow()) {
            if (talking) carLeft()
            return
        }
        val button = ClaudeScreen.bannerButton(banner)
        // A gesture can land on a different control while Android is still showing us the old banner.
        // Wait until it has disappeared before allowing another coordinate tap.
        if (button == null && touchedBanner) return
        val ok = if (button != null) phone.press(button) else phone.touch(banner).also { touchedBanner = it }
        log("Pressed \"Tap to resume\" (${if (button != null) "button" else "touch"}): $ok")
    }

    /**
     * Android Auto pauses Claude when the car goes off. Pressing "Tap to resume" then would leave the phone listening
     * after the driver has walked away.
     */
    private fun carLeft() {
        log("The car disconnected, closing Claude's voice mode")
        close("Claude wird beendet")
    }

    // ---- the end of it ----

    private fun close(why: String, detail: String = "") {
        val chat = chat ?: return
        markStopped()
        set(Phase.STOPPING, why)
        replaceJob { closeVoice(chat, detail) }
    }

    /**
     * Leaves Claude's voice mode, which hands the audio back to the music. A voice mode that is only paused, or that
     * sits behind another app, keeps hold of the audio and cuts the music off again.
     */
    private suspend fun closeVoice(chat: Chat, detail: String) {
        val since = now()
        var askedAt = since
        var stopPresses = 0
        var quiet = 0
        var broughtForward = false
        var openedNewChat = false
        var acceptedStop = false
        while (true) {
            val screen = chat.look()
            val alive = chat.alive(screen)
            if (alive || screen.voiceOpen) chat.voice = Voice.OPEN
            val hidden = screen.isEmpty && chat.voice == Voice.OPEN && !acceptedStop
            // After an accepted stop, controls can linger in Android's cache. A pause banner still needs closing.
            val staleControls = acceptedStop && chat.heard && screen.banner == null
            val silent = !chat.voice.pending && !alive && !hidden && (!screen.voiceOpen || staleControls)
            quiet = if (silent) quiet + 1 else 0
            // If Android delivered more than one click, the second launch may outlive the first.
            val retryPending = chat.lastRetryAt?.let { now() - it < CLOSE_TIMEOUT } ?: false
            // If Claude had to be brought up first, somebody is using the phone for something else.
            val inUse = broughtForward || openedNewChat
            if (quiet >= 2 && !retryPending) {
                // Ended before Claude was on the screen. It would still come up, on a phone that has just been locked.
                val onItsWay = !chat.seen && chat.openedAt?.let { now() - it < CLAUDE_SHOWS_WITHIN } ?: false
                val unlocking = chat.openedAt == null && chat.pinTypedAt?.let { now() - it < UNLOCKS_WITHIN } ?: false
                if (unlocking || (onItsWay && owesLock && options.lockAgain)) {
                    delay(300)
                    continue
                }
                // In the car the phone lies there. Otherwise somebody was watching something, and Claude is in front of it.
                if (broughtForward && !chat.inCar) for (i in 1..3) {
                    if (phone.claudeScreen().isEmpty) break
                    phone.goBack()
                    delay(400)
                }
                return closed(true, detail, mustLock(screen, inUse))
            }

            if (!phone.helperOn || now() - since > CLOSE_TIMEOUT) {
                // A full startup timeout plus the late-launch wait, still on the idle composer.
                // Leave any existing music alone. A user cancellation can arrive much earlier.
                if (chat.voice == Voice.BUTTON && chat.target(screen)?.voiceButton != null) {
                    return closed(since - chat.began >= GIVE_UP_AFTER, detail, mustLock(screen, inUse))
                }
                log("Couldn't close voice mode" + if (screen.isEmpty) "" else ". Buttons:\n" + screen.describeButtons())
                log("Taking the audio instead: " + audio.interrupt())
                return closed(false, detail, mustLock(screen, inUse))
            }
            var wait = 300L
            if (!silent && !chat.voice.pending) {
                when {
                    screen.voiceOpen && stopPresses < 4 -> {
                        if (pressStop(screen)) acceptedStop = true
                        stopPresses++
                        wait = 600
                    }
                    screen.isEmpty && !broughtForward -> {
                        log("Claude isn't on the phone's screen, bringing it up to close it")
                        broughtForward = true
                        askedAt = now()
                        phone.open(Opening.CURRENT_CHAT)
                    }
                    !screen.voiceOpen && !openedNewChat && now() - askedAt > 4000 -> {
                        log("Claude's controls don't show up, opening a new chat to end the old one")
                        openedNewChat = true
                        phone.open(Opening.NEW_CHAT)
                        wait = 1000
                    }
                }
            }
            delay(wait)
        }
    }

    private fun pressStop(screen: ClaudeScreen): Boolean {
        val button = screen.endButton
        if (button != null) {
            val ok = phone.press(button)
            log("Pressed Claude's stop button" + if (ok) "" else ", but it was already gone")
            return ok
        }
        log("No stop button recognised, going back. Buttons:\n" + screen.describeButtons())
        phone.goBack()
        return false
    }

    private suspend fun closed(ok: Boolean, detail: String, lock: Boolean) {
        log(if (ok) "Voice mode is closed" else "Voice mode may still be open")
        // The watcher ignores screen events during STOPPING. This may be its only chance to observe silence.
        microphoneClosedSinceStop = ok && !audio.microphoneOpen
        noPlainPlayUntil = now() + 2500
        if (!lock) phone.keepAwake(false)
        set(Phase.IDLE, if (ok) detail else "Claude hört möglicherweise noch zu")
        if (!lock) return
        lockAgain()
        phone.keepAwake(false)
    }

    /** The phone goes back to how it was, unless it's in use for something else by now. */
    private fun mustLock(screen: ClaudeScreen, inUse: Boolean): Boolean {
        val leftClaude = chat?.seen == true && screen.isEmpty
        owesLock = owesLock && options.lockAgain && phone.helperOn && !phone.locked && !inUse && !leftClaude
        return owesLock
    }

    /** Goes with [mustLock]. Whoever calls this keeps the phone awake until it returns. */
    private suspend fun lockAgain() {
        log("Locking the phone again")
        // If the phone is locked with Claude open, Claude shows as soon as it's unlocked. When it's then opened once more,
        // Android can leave Claude's logo on top of it. So lock it with the home screen open.
        phone.goHome()
        for (i in 1..4) {
            delay(250)
            if (phone.claudeScreen().isEmpty) break
        }
        phone.lock()
        // Some phones freeze an app the moment it neither shows nor records anything, even in the middle of this. What
        // keeps the screen on also counts as showing something, so it has to outlast the locking. A new conversation
        // cancels this, and then still owes the lock.
        delay(1500)
        owesLock = false
    }

    /** It ended without us closing it. */
    private fun ended() {
        log("Conversation over")
        markStopped()
        microphoneClosedSinceStop = !audio.microphoneOpen
        owesLock = false // somebody ended it on the phone, so it's in use
        phone.keepAwake(false)
        set(Phase.IDLE)
    }

    private fun problem(what: String) {
        log("Problem: $what")
        job?.cancel()
        val until = now() + PROBLEM_SHOWN_FOR
        // Without the car somebody unlocked the phone by hand, and may be doing something in Claude about the problem.
        val lock = mustLock(phone.claudeScreen(), inUse = chat?.inCar == false)
        // Not only for the screen: a phone that freezes this app now would leave the message on the tile for good.
        phone.keepAwake(true)
        set(Phase.PROBLEM, what)
        // Android Auto covers the tile's choices with the message for as long as the problem lasts, so nothing could
        // be pressed to try again. Go back to idle by ourselves and keep the message as the subtitle.
        replaceJob {
            if (lock) lockAgain()
            delay(until - now())
            if (phase == Phase.PROBLEM) set(Phase.IDLE, what)
            phone.keepAwake(false)
        }
    }

    private fun markStopped() {
        stopped = true
        microphoneClosedSinceStop = false
    }

    // ---- Claude opened without this app ----

    /**
     * Claude can also be opened with the power button. In the car its banner is handled the same way, unless the
     * driver just ended the conversation.
     */
    private suspend fun watchClaude() {
        while (!busy && phase != Phase.STOPPING && phone.helperOn && options.autoResume && car.connected()) {
            val screen = phone.claudeScreen()
            if (driverIsDone(screen)) return
            val banner = screen.banner
            if (banner == null && !audio.microphoneOpen) policy.reset(now())
            handleBanner(banner)
            if (banner == null || policy.done) return
            delay(TICK)
        }
    }

    /** True from the moment the driver ends a conversation until voice mode is opened again. */
    private fun driverIsDone(screen: ClaudeScreen): Boolean {
        if (!stopped) return false
        if (!audio.microphoneOpen) microphoneClosedSinceStop = true
        else if (microphoneClosedSinceStop && screen.voiceOpen && screen.banner == null) {
            stopped = false
            policy.reset(now())
        }
        return stopped
    }

    // ---- helpers ----

    private fun replaceJob(block: suspend () -> Unit) {
        job?.cancel()
        job = scope.launch { block() }
    }

    private fun set(phase: Phase, detail: String = "") {
        _state.value = State(phase, detail, fresh = chat?.fresh ?: true)
        audio.claudeIsOn(phase == Phase.TALKING)
    }

    private fun microphone() = if (audio.microphoneOpen) "open" else "closed"

    private companion object {
        const val TICK = 350L

        /** After this long without a voice button, try the assistant route once. */
        const val TRY_ASSISTANT_AFTER = 8000L
        const val RETRY_VOICE_AFTER = 3500L
        const val GIVE_UP_AFTER = 16000L
        const val CLOSE_TIMEOUT = 11000L

        /** Claude may still show the previous chat for a moment. Don't press the voice button in that one. */
        const val LET_CHAT_LOAD = 1800L

        /** Claude is on the screen by then, or something else is. */
        const val CLAUDE_SHOWS_WITHIN = 4000L

        /** Android has checked the PIN by then. */
        const val UNLOCKS_WITHIN = 3000L

        /** Nothing listening, playing or paused for this long: the conversation is over. */
        const val QUIET_END = 25000L
        const val MAX_LENGTH = 2 * 60 * 60 * 1000L

        /** Nobody says hello and goodbye within this time, so a goodbye that is there by then is an old one. */
        const val LET_HISTORY_LOAD = 3000L

        /** Long enough to read the message, short enough to try again right after fixing it. */
        const val PROBLEM_SHOWN_FOR = 6000L

        /** A little longer than the hand-off waits for the phone to be unlocked. */
        const val UNLOCK_WAIT = 30000L

        const val OPENING = "Claude wird geöffnet"
        const val CANT_OPEN = "Android wollte Claude nicht öffnen"
    }
}
