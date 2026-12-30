package personal.cartalk.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import personal.cartalk.core.SimulatedPhone.Screen
import personal.cartalk.core.Talk.Phase

class TalkTest {
    // ---- starting ----

    @Test fun `music on, Claude opens paused, banner gets pressed once`() = drive {
        phone.music = true
        startTalking()
        assertTrue(talking)
        assertEquals(1, phone.taps)
        assertEquals(1, phone.voicePresses)
        assertFalse(phone.music)
        assertTrue(phone.keptAwake)
    }

    @Test fun `slow phone, Claude takes 6 seconds to load`() = drive {
        phone.loadTime = 6000
        talk.start(fresh = true)
        pass(12000)
        assertTrue(talking)
        assertEquals(0, phone.openedAssistant)
    }

    @Test fun `an old chat is open and the new one loads slowly, voice still starts in the new one`() = drive {
        phone.show(Screen.CHAT)
        phone.loadTime = 7500
        talk.start(fresh = true)
        pass(7700)
        assertEquals(0, phone.voicePresses)
        pass(8300)
        assertTrue(talking)
        assertEquals(1, phone.voicePresses)
    }

    @Test fun `neither button nor assistant starts in an old chat that never reloads`() = drive {
        phone.show(Screen.CHAT)
        phone.loadTime = 30000
        phone.claudeIsAssistant = true
        talk.start(fresh = true)
        pass(20000)
        assertEquals(Phase.PROBLEM, phase)
        assertEquals(0, phone.voicePresses)
        assertEquals(0, phone.openedAssistant)
    }

    @Test fun `a deliberate hang-up soon after launch stays hung up`() = drive {
        phone.androidAutoGrabsFirst = false
        talk.start(fresh = true)
        pass(5000)
        assertTrue(talking)
        phone.hangUp()
        pass(10000)
        assertFalse(phone.microphoneOpen)
        assertEquals(1, phone.voicePresses)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `an unresponsive voice button still times out`() = drive {
        phone.rejectVoicePress = true
        talk.start(fresh = true)
        pass(17000)
        assertTrue(phone.voicePresses > 0)
        assertEquals(Phase.PROBLEM, phase)
        val attempts = phone.voicePresses
        pass(43000)
        assertFalse(phone.keptAwake)
        assertEquals(attempts, phone.voicePresses)
    }

    @Test fun `retry a delivered click that Claude ignored`() = drive {
        phone.ignoredVoicePresses = 1
        talk.start(fresh = true)
        pass(5500)
        assertEquals(1, phone.voicePresses)
        pass(4500)
        assertEquals(2, phone.voicePresses)
        assertTrue(talking)
    }

    @Test fun `ignored clicks time out without taking music or invoking the assistant`() = drive {
        phone.ignoredVoicePresses = 10
        phone.claudeIsAssistant = true
        phone.music = true
        talk.start(fresh = true)
        pass(30000)
        assertEquals(3, phone.voicePresses)
        assertEquals(0, phone.openedAssistant)
        assertEquals(0, phone.interruptions)
        assertTrue(phone.music)
        assertEquals(Phase.IDLE, phase)
        assertEquals("Sprachmodus ließ sich nicht bestätigen", detail)
        assertFalse(phone.keptAwake)
    }

    @Test fun `a late launch after the startup deadline still gets closed`() = drive {
        phone.ignoredVoicePresses = 2
        phone.voiceStartTime = 8500
        phone.androidAutoGrabsFirst = false
        talk.start(fresh = true)
        pass(17000)
        assertEquals(Phase.STOPPING, phase)
        pass(13000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
        assertEquals(0, phone.interruptions)
    }

    @Test fun `stop catches a second late launch when both clicks eventually take effect`() = drive {
        phone.voiceStartTime = 5000
        phone.androidAutoGrabsFirst = false
        startTalking()
        assertTrue(talking)
        assertEquals(2, phone.voicePresses)
        talk.stop()
        pass(15000)
        assertFalse(phone.microphoneOpen)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.interruptions)
    }

    @Test fun `never retry a new chat click on an old chat`() = drive {
        phone.ignoredVoicePresses = 1
        talk.start(fresh = true)
        pass(3000)
        phone.show(Screen.CHAT)
        pass(10000)
        assertEquals(1, phone.voicePresses)
    }

    @Test fun `unplugging during startup cancels voice and assistant launches`() = drive {
        phone.loadTime = 5000
        phone.claudeIsAssistant = true
        talk.start(fresh = true)
        pass(1000)
        phone.inCar = false
        pass(10000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.voicePresses)
        assertEquals(0, phone.openedAssistant)
        assertFalse(phone.keptAwake)
    }

    @Test fun `an old chat is open and loads quickly, one press`() = drive {
        phone.show(Screen.CHAT)
        phone.loadTime = 1000
        talk.start(fresh = true)
        pass(9000)
        assertTrue(talking)
        assertEquals(1, phone.voicePresses)
    }

    @Test fun `start pressed twice opens once`() = drive {
        talk.start(fresh = true)
        talk.start(fresh = true)
        pass(8000)
        assertEquals(1, phone.openedNew)
    }

    @Test fun `keep talking while voice mode is already open`() = drive {
        startTalking()
        pass(3000)
        restartApp()
        talk.start(fresh = false)
        pass(9000)
        assertTrue(talking)
        assertEquals(1, phone.voicePresses)
    }

    @Test fun `locked phone, waits for it and starts once it is unlocked`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(20000)
        assertEquals(Phase.STARTING, phase)
        assertTrue(detail, "entsperrt" in detail)
        assertEquals(0, phone.openedNew)
        phone.locked = false
        pass(8000)
        assertTrue(talking)
        assertEquals(1, phone.voicePresses)
    }

    @Test fun `locked phone that nobody unlocks, says so and opens nothing`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(26000)
        assertEquals(Phase.PROBLEM, phase)
        assertTrue(detail, "entsperren" in detail)
        assertEquals(0, phone.openedNew)
        assertTrue("until the message is gone", phone.keptAwake)
        pass(7000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.keptAwake)
        assertEquals(0, phone.locks)
        phone.locked = false
        startTalking()
        talk.stop()
        pass(4000)
        assertEquals("this time it wasn't locked", 0, phone.locks)
    }

    @Test fun `stop while waiting for the unlock, unlocking later opens nothing`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(5000)
        talk.stop()
        pass(3000)
        assertEquals(Phase.IDLE, phase)
        phone.locked = false
        pass(10000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.openedNew)
        assertFalse(phone.alive)
    }

    @Test fun `stop while waiting for the unlock, then the other tile, opens what was chosen last`() = drive {
        phone.openVoice()
        phone.hangUp()
        phone.locked = true
        talk.start(fresh = true)
        pass(5000)
        talk.stop()
        assertFalse("ending never unlocks", talk.mayUnlock())
        pass(1000)
        assertFalse(talk.mayOpen())
        talk.start(fresh = false)
        assertTrue(talk.mayUnlock())
        pass(20000)
        assertEquals("the new one has its own time", Phase.STARTING, phase)
        phone.locked = false
        pass(8000)
        assertTrue(talking)
        assertEquals(0, phone.openedNew)
    }

    @Test fun `the car goes off while waiting for the unlock, nothing may unlock or open any more`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(3000)
        assertTrue(talk.mayUnlock())
        phone.inCar = false
        pass(1500)
        assertFalse(talk.mayUnlock())
        assertFalse(talk.mayOpen())
        phone.locked = false
        pass(10000)
        assertEquals(0, phone.openedNew)
        assertFalse(phone.alive)
        assertFalse(phone.keptAwake)
    }

    @Test fun `a problem clears by itself, so the tile can be pressed again`() = drive {
        phone.helperOn = false
        talk.start(fresh = true)
        assertEquals(Phase.PROBLEM, phase)
        pass(7000)
        assertEquals(Phase.IDLE, phase)
        assertTrue(detail, "Helfer" in detail)
        phone.helperOn = true
        talk.helperChanged()
        assertEquals("nothing left to do about it", "", detail)
        startTalking()
        assertTrue(talking)
    }

    @Test fun `trying again at once is not undone by the earlier problem clearing`() = drive {
        phone.helperOn = false
        talk.start(fresh = true)
        pass(5000)
        phone.helperOn = true
        talk.start(fresh = true)
        pass(1500)
        assertEquals("the old problem has just run out", Phase.STARTING, phase)
        pass(6500)
        assertTrue(talking)
    }

    @Test fun `helper off or Claude missing, says so and opens nothing`() = drive {
        phone.helperOn = false
        talk.start(fresh = true)
        assertEquals(Phase.PROBLEM, phase)
        assertTrue(detail, "Helfer" in detail)
        phone.claudeInstalled = false
        talk.start(fresh = true)
        assertTrue(detail, "installiert" in detail)
        pass(5000)
        assertEquals(0, phone.openedNew)
    }

    @Test fun `Claude renamed its voice button and is the assistant, uses that`() = drive {
        phone.voiceButtonHasName = false
        phone.claudeIsAssistant = true
        talk.start(fresh = true)
        pass(15000)
        assertEquals(1, phone.openedAssistant)
        assertTrue(talking)
    }

    @Test fun `Claude renamed its voice button and isn't the assistant, says it failed`() = drive {
        phone.voiceButtonHasName = false
        talk.start(fresh = true)
        pass(18000)
        assertEquals(Phase.PROBLEM, phase)
        val message = detail
        pass(12000)
        assertEquals(Phase.IDLE, phase)
        assertEquals("the reason stays readable", message, detail)
    }

    // ---- goodbye ----

    @Test fun `saying goodbye ends the conversation and gives the music back`() = drive {
        phone.music = true
        startTalking()
        phone.said += "Wie wird das Wetter?"
        pass(5000)
        assertTrue(talking)
        phone.said += "Danke, tschüss Claudia!"
        pass(3500)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
        assertTrue(phone.music)
    }

    @Test fun `the goodbye of last time doesn't end the next conversation, a new one does`() = drive {
        phone.openVoice()
        phone.hangUp()
        phone.said += "Tschüss Claudia"
        talk.start(fresh = false)
        pass(20000)
        assertTrue(talking)
        phone.said += "Tschüss Claudia"
        pass(3500)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
    }

    @Test fun `an old goodbye that scrolls away or flickers doesn't end it`() = drive {
        phone.openVoice()
        phone.hangUp()
        phone.said += "Tschüss Claudia"
        talk.start(fresh = false)
        pass(12000)
        phone.said.clear()
        pass(700)
        phone.said += "Tschüss Claudia"
        pass(5000)
        assertTrue("it was gone only for a moment", talking)
        phone.said.clear()
        pass(5000)
        phone.said += "Tschüss Claudia"
        pass(3500)
        assertEquals("the old one was gone for good, this is a new one", Phase.IDLE, phase)
    }

    @Test fun `coming back from another app doesn't make an old goodbye new`() = drive {
        phone.openVoice()
        phone.hangUp()
        phone.said += "Tschüss Claudia"
        talk.start(fresh = false)
        pass(12000)
        phone.hidden = true
        pass(5000)
        phone.hidden = false
        pass(5000)
        assertTrue(talking)
    }

    @Test fun `changing your mind while still speaking keeps Claude`() = drive {
        startTalking()
        pass(5000)
        phone.said += "Tschüss Claudia"
        pass(600)
        phone.said[0] = "Tschüss Claudia, nein warte, eine Frage noch"
        pass(5000)
        assertTrue(talking)
    }

    @Test fun `in a new chat a goodbye counts from the first moment`() = drive {
        talk.start(fresh = true)
        while (!talking) pass(100)
        phone.said += "Tschüss Claudia"
        pass(3000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
    }

    // ---- locking again ----

    private fun Drive.startLocked() {
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        phone.locked = false
        pass(8000)
        assertTrue(talking)
    }

    @Test fun `a phone that was locked is locked again, after saying goodbye and after pause`() = drive {
        startLocked()
        phone.said += "Tschüss Claudia"
        pass(4000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(1, phone.locks)
        phone.said.clear()
        startLocked()
        talk.stop()
        pass(4000)
        assertEquals(2, phone.locks)
    }

    @Test fun `the phone is locked with its home screen open, not with Claude`() = drive {
        startLocked()
        talk.stop()
        pass(4000)
        assertEquals(1, phone.locks)
        assertFalse(phone.lockedWithClaude)
        assertFalse(phone.lockedTooLate)
        assertFalse(phone.letGoTooEarly)
        assertFalse("and then the screen may stay off", phone.keptAwake)
    }

    @Test fun `starting again right away is not cut off by locking`() = drive {
        startLocked()
        talk.stop()
        while (phase != Phase.IDLE) pass(50)
        talk.start(fresh = true)
        pass(10000)
        assertTrue(talking)
        assertEquals(0, phone.locks)
        assertTrue("the old lock must not take this from the new conversation", phone.keptAwake)
        talk.stop()
        pass(4000)
        assertEquals("it was locked before the first one", 1, phone.locks)
        phone.locked = false
        startTalking()
        talk.stop()
        pass(4000)
        assertEquals("and that is settled now", 1, phone.locks)
    }

    @Test fun `starting again while the first one is still closing, the phone is locked after the second`() = drive {
        startLocked()
        talk.stop()
        pass(100)
        assertEquals(Phase.STOPPING, phase)
        talk.start(fresh = true)
        pass(10000)
        assertTrue(talking)
        assertEquals(0, phone.locks)
        talk.stop()
        pass(4000)
        assertEquals(1, phone.locks)
    }

    @Test fun `starting again just after the phone was locked`() = drive {
        startLocked()
        talk.stop()
        while (phone.locks == 0) pass(50)
        pass(400)
        talk.start(fresh = true)
        assertTrue("asks for the unlock", talk.mayUnlock())
        pass(2000)
        assertTrue(phone.keptAwake)
        phone.locked = false
        pass(8000)
        assertTrue(talking)
        talk.stop()
        pass(4000)
        assertEquals(2, phone.locks)
        assertFalse(phone.letGoTooEarly)
    }

    @Test fun `ended right after the unlock, waits for Claude to show and then locks`() = drive {
        for (moment in listOf(100L, 400L, 700L, 1200L)) {
            val before = phone.locks
            phone.locked = true
            talk.start(fresh = true)
            pass(2000)
            phone.locked = false
            pass(moment)
            talk.stop()
            pass(9000)
            assertEquals(Phase.IDLE, phase)
            assertEquals("after $moment ms", before + 1, phone.locks)
            assertFalse("after $moment ms", phone.lockedWithClaude)
            assertFalse(phone.alive)
            assertFalse(phone.keptAwake)
        }
    }

    @Test fun `voice mode doesn't start after the unlock, the phone isn't left open`() = drive {
        phone.voiceButtonHasName = false
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        phone.locked = false
        pass(19000)
        assertEquals(Phase.PROBLEM, phase)
        pass(9000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(1, phone.locks)
        assertFalse(phone.lockedWithClaude)
        assertFalse(phone.letGoTooEarly)
        assertFalse(phone.keptAwake)
    }

    @Test fun `without the car a phone in somebody's hand isn't locked when voice mode doesn't start`() = drive {
        phone.inCar = false
        phone.voiceButtonHasName = false
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        phone.locked = false
        pass(28000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.locks)
        phone.voiceButtonHasName = true
        startTalking()
        talk.stop()
        pass(4000)
        assertEquals("nor after trying again", 0, phone.locks)
    }

    @Test fun `without the car, saying goodbye locks the phone too`() = drive {
        phone.inCar = false
        startLocked()
        phone.said += "Tschüss Claudia"
        pass(4000)
        assertEquals(1, phone.locks)
        assertFalse(phone.keptAwake)
    }

    @Test fun `ended between the last digit of the PIN and the unlock, the phone doesn't stay open`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        talk.pinTyped()
        pass(100)
        talk.stop()
        pass(800)
        assertEquals("Android is still checking the PIN", Phase.STOPPING, phase)
        phone.locked = false
        pass(9000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(1, phone.locks)
        assertFalse(phone.lockedWithClaude)
        assertFalse(phone.alive)
    }

    @Test fun `ended after the last digit and the PIN was wrong, nothing is left hanging`() = drive {
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        talk.pinTyped()
        talk.stop()
        pass(4500)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.locks)
        assertEquals(0, phone.openedNew)
        assertFalse(phone.keptAwake)
    }

    @Test fun `a video started without the car, Claude closes and doesn't stay in front of it`() = drive {
        phone.inCar = false
        startTalking()
        pass(3000)
        phone.hidden = true
        phone.startMusic()
        pass(15000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
        assertTrue("the video is back in front", phone.hidden)
        assertEquals("just once", 1, phone.backs)
    }

    @Test fun `voice mode can't be confirmed closed, the phone isn't left open`() = drive {
        phone.voiceStartTime = 60000
        phone.locked = true
        talk.start(fresh = true)
        pass(2000)
        phone.locked = false
        pass(4500)
        assertEquals(1, phone.voicePresses)
        talk.stop()
        pass(16000)
        assertEquals(Phase.IDLE, phase)
        assertTrue(detail, "hört möglicherweise noch zu" in detail)
        assertEquals(1, phone.locks)
        assertFalse(phone.keptAwake)
    }

    @Test fun `a phone that wasn't locked, or is in use, stays open`() = drive {
        startTalking()
        talk.stop()
        pass(4000)
        assertEquals("wasn't locked", 0, phone.locks)
        startLocked()
        phone.hidden = true
        talk.stop()
        pass(12000)
        assertFalse(phone.alive)
        assertEquals("another app is on the screen", 0, phone.locks)
        startLocked()
        phone.hangUp()
        pass(6000)
        assertEquals(Phase.IDLE, phase)
        assertEquals("ended on the phone itself", 0, phone.locks)
    }

    @Test fun `locking again can be switched off`() = drive {
        phone.lockAgain = false
        startLocked()
        talk.stop()
        pass(4000)
        assertEquals(0, phone.locks)
    }

    @Test fun `goodbye is only a word when that is switched off`() = drive {
        phone.endByVoice = false
        startTalking()
        pass(5000)
        phone.said += "Tschüss Claudia"
        pass(5000)
        assertTrue(talking)
    }

    // ---- interruptions ----

    @Test fun `a spoken direction interrupts, Claude comes back after it`() = drive {
        startTalking()
        phone.say(3000)
        pass(2500)
        assertEquals("waits for the voice to finish", 1, phone.taps)
        pass(4000)
        assertTrue(talking)
        assertEquals(2, phone.taps)
    }

    @Test fun `40 minutes of directions every 45 seconds`() = drive {
        startTalking()
        repeat(53) {
            phone.say(4000)
            pass(45000)
            assertTrue("lost Claude at direction $it", talking)
        }
        assertEquals(54, phone.taps)
    }

    @Test fun `three directions in quick succession`() = drive {
        startTalking()
        repeat(3) {
            phone.say(2500)
            pass(5000)
        }
        pass(6000)
        assertTrue(talking)
    }

    @Test fun `something keeps taking the audio, gives up after 6 presses`() = drive {
        phone.music = true
        phone.alwaysGrabbed = true
        talk.start(fresh = true)
        pass(120_000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(6, phone.taps)
        assertEquals("Etwas anderes nimmt immer wieder den Ton", detail)
        assertFalse(phone.alive)
        assertTrue(phone.music)
    }

    @Test fun `phone call, hands off until it ends`() = drive {
        startTalking()
        phone.inPhoneCall = true
        phone.show(Screen.PAUSED)
        pass(60000)
        assertEquals(1, phone.taps)
        phone.inPhoneCall = false
        pass(5000)
        assertTrue(talking)
    }

    @Test fun `banner isn't marked as a button, touches its text instead of the whole sheet`() = drive {
        phone.bannerIsButton = false
        startTalking()
        assertTrue(talking)
        assertEquals(1, phone.touches)
    }

    @Test fun `play on our tile while Claude is paused resumes it`() = drive {
        startTalking()
        pass(9000)
        phone.hidden = true
        phone.show(Screen.PAUSED)
        pass(3000)
        talk.resumeNow()
        pass(5000)
        assertTrue(talking)
    }

    @Test fun `auto-resume switched off, never pressed`() = drive {
        phone.autoResume = false
        startTalking()
        assertEquals(0, phone.taps)
    }

    // ---- music ----

    @Test fun `you put music on, Claude stays away and the music keeps playing`() = drive {
        startTalking()
        pass(20000)
        phone.startMusic()
        pass(120_000)
        assertEquals(Phase.IDLE, phase)
        assertTrue(phone.music)
        assertFalse(phone.alive)
        assertEquals(1, phone.taps)
        assertFalse(phone.keptAwake)
    }

    @Test fun `music is cut off again after 100 ms, too fast for the regular check`() = drive {
        phone.musicDiesAfter = 100
        startTalking()
        pass(20000)
        phone.startMusic()
        pass(60000)
        assertTrue(phone.music)
        assertFalse(phone.alive)
        assertEquals("didn't fight you for the audio", 1, phone.taps)
    }

    @Test fun `music put on, then Claude again, music pauses and comes back after stopping`() = drive {
        startTalking()
        pass(20000)
        phone.startMusic()
        pass(20000)
        startTalking()
        assertTrue(talking)
        assertFalse(phone.music)
        talk.stop()
        pass(10000)
        assertTrue(phone.music)
    }

    @Test fun `you pause the music yourself a minute later, it stays paused`() = drive {
        startTalking()
        pass(20000)
        phone.startMusic()
        pass(60000)
        phone.music = false
        pass(60000)
        assertFalse(phone.music)
    }

    @Test fun `music only 3 seconds into the chat still wins`() = drive {
        phone.music = true
        talk.start(fresh = true)
        pass(3500)
        while (!talking) pass(100)
        pass(3000)
        val taps = phone.taps
        phone.startMusic()
        pass(60000)
        assertTrue(phone.music)
        assertEquals(taps, phone.taps)
        assertFalse(phone.alive)
    }

    @Test fun `no music, 12 seconds of chat, then Spotify`() = drive {
        phone.androidAutoGrabsFirst = false
        talk.start(fresh = true)
        pass(16000)
        assertTrue(talking)
        assertEquals(0, phone.taps)
        phone.startMusic()
        pass(30000)
        assertTrue(phone.music)
        assertFalse(phone.alive)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `Claude behind another app and taking the audio back, Spotify wins`() = drive {
        phone.claudeTakesBack = true
        startTalking()
        phone.hidden = true
        pass(6000)
        phone.startMusic()
        pass(20000)
        assertTrue(phone.music)
        assertFalse(phone.alive)
        assertTrue("cut off ${phone.cutOffs} times", phone.cutOffs <= 1)
    }

    @Test fun `the car jumping back to our tile, Spotify wins`() = drive {
        phone.carTakesBack = true
        phone.musicDiesAfter = 99_999_999
        startTalking()
        phone.hidden = true
        pass(6000)
        phone.startMusic()
        pass(20000)
        assertTrue(phone.music)
        assertFalse(phone.alive)
        assertEquals(0, phone.cutOffs)
    }

    @Test fun `the car pauses our tile first and starts Spotify second`() = drive {
        phone.claudeTakesBack = true
        startTalking()
        phone.hidden = true
        pass(6000)
        talk.stop()
        pass(150)
        phone.startMusic()
        pass(20000)
        assertTrue(phone.music)
        assertFalse(phone.alive)
    }

    @Test fun `you click Spotify seven times in ten seconds`() = drive {
        phone.claudeTakesBack = true
        phone.carTakesBack = true
        startTalking()
        phone.hidden = true
        pass(6000)
        repeat(7) {
            if (!phone.music) phone.startMusic()
            pass(1500)
        }
        pass(20000)
        assertTrue(phone.music)
        assertTrue("cut off ${phone.cutOffs} times", phone.cutOffs <= 1)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `the car sends play by itself right after you picked Spotify, Claude stays away`() = drive {
        startTalking()
        pass(6000)
        phone.startMusic()
        pass(500)
        assertFalse("blocked while closing", talk.plainPlayAllowed)
        pass(1500)
        assertFalse("blocked just after", talk.plainPlayAllowed)
        pass(10000)
        assertTrue("works again later", talk.plainPlayAllowed)
    }

    @Test fun `Claude and Spotify ten times back and forth`() = drive {
        phone.claudeTakesBack = true
        repeat(10) {
            talk.start(fresh = true)
            pass(12000)
            assertTrue("Claude, round $it", talking)
            phone.hidden = it % 2 == 0
            phone.startMusic()
            pass(15000)
            assertTrue("Spotify, round $it", phone.music)
        }
    }

    @Test fun `play on our tile while Spotify is on starts Claude`() = drive {
        startTalking()
        pass(6000)
        phone.startMusic()
        pass(12000)
        assertTrue(phone.music)
        assertTrue(talk.plainPlayAllowed)
        talk.start(fresh = true)
        pass(9000)
        assertTrue(talking)
        assertFalse(phone.music)
    }

    // ---- stopping ----

    @Test fun `pause on the car, Claude stops, music returns, Claude stays stopped`() = drive {
        phone.music = true
        startTalking()
        pass(10000)
        talk.stop()
        pass(120_000)
        assertFalse(phone.alive)
        assertTrue(phone.music)
        assertEquals(Phase.IDLE, phase)
        assertEquals(1, phone.taps)
    }

    @Test fun `stop, then start again`() = drive {
        startTalking()
        talk.stop()
        pass(5000)
        startTalking()
        assertTrue(talking)
    }

    @Test fun `start again while it is still closing`() = drive {
        startTalking()
        talk.stop()
        pass(400)
        assertEquals(Phase.STOPPING, phase)
        talk.start(fresh = true)
        pass(1000)
        assertEquals("the closing doesn't get in the way", Phase.STARTING, phase)
        pass(7000)
        assertTrue(talking)
    }

    @Test fun `stop while Claude is still opening, voice mode never starts`() = drive {
        talk.start(fresh = true)
        pass(1500)
        talk.stop()
        pass(20000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.voicePresses)
        assertFalse(phone.keptAwake)
    }

    @Test fun `stop after clicking voice waits for the late launch and closes it`() = drive {
        phone.androidAutoGrabsFirst = false
        phone.voiceStartTime = 3000
        talk.start(fresh = true)
        pass(2500)
        assertEquals(1, phone.voicePresses)
        talk.stop()
        pass(1000)
        assertEquals(Phase.STOPPING, phase)
        pass(15000)
        assertEquals(Phase.IDLE, phase)
        assertEquals("", detail)
        assertFalse(phone.alive)
        assertFalse(phone.keptAwake)
    }

    @Test fun `a late assistant launch after stop is closed`() = drive {
        phone.voiceButtonHasName = false
        phone.claudeIsAssistant = true
        phone.androidAutoGrabsFirst = false
        talk.start(fresh = true)
        pass(8500)
        assertEquals(1, phone.openedAssistant)
        talk.stop()
        pass(5000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
    }

    @Test fun `the car disconnects between handing off and invoking the assistant`() = drive {
        phone.voiceButtonHasName = false
        phone.claudeIsAssistant = true
        talk.start(fresh = true)
        pass(8200)
        phone.inCar = false
        pass(5000)
        assertEquals(Phase.IDLE, phase)
        assertEquals(0, phone.openedAssistant)
        assertFalse(phone.alive)
    }

    @Test fun `an unconfirmed launch cannot report a successful stop`() = drive {
        phone.voiceStartTime = 30000
        talk.start(fresh = true)
        pass(2500)
        talk.stop()
        pass(15000)
        assertEquals(Phase.IDLE, phase)
        assertTrue(detail.contains("hört möglicherweise noch zu"))
        assertFalse(phone.keptAwake)
    }

    @Test fun `stop closes an already listening Keep talking session behind another app`() = drive {
        phone.androidAutoGrabsFirst = false
        phone.openVoice()
        pass(3000)
        talk.start(fresh = false)
        pass(8000)
        assertTrue(talking)
        phone.hidden = true
        talk.stop()
        pass(20000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
    }

    @Test fun `disconnect closes an already listening Keep talking session behind another app`() = drive {
        phone.androidAutoGrabsFirst = false
        phone.openVoice()
        talk.start(fresh = false)
        pass(8000)
        phone.hidden = true
        phone.inCar = false
        pass(20000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
    }

    @Test fun `stop during directions without hands-free still closes paused voice and restores music`() = drive {
        phone.inCar = false
        phone.handsFree = false
        phone.music = true
        phone.androidAutoGrabsFirst = false
        startTalking()
        assertTrue(phone.microphoneOpen)
        phone.say(3000)
        pass(500)
        assertFalse(phone.microphoneOpen)
        talk.stop()
        pass(6000)
        assertEquals(Phase.IDLE, phase)
        assertFalse(phone.alive)
        assertTrue(phone.music)
    }

    @Test fun `stop while Claude is behind another app really stops it`() = drive {
        startTalking()
        phone.hidden = true
        pass(6000)
        talk.stop()
        pass(20000)
        assertFalse(phone.alive)
    }

    @Test fun `stop when Claude's stop button has an unknown name goes back`() = drive {
        phone.endButtonHasName = false
        startTalking()
        pass(10000)
        talk.stop()
        pass(60000)
        assertEquals(1, phone.backs)
        assertEquals(Screen.CHAT, phone.screen)
    }

    @Test fun `stop when going back doesn't work either leaves Claude paused`() = drive {
        phone.endButtonHasName = false
        phone.closesOnBack = false
        phone.music = true
        startTalking()
        pass(10000)
        talk.stop()
        pass(120_000)
        assertEquals(Screen.PAUSED, phone.screen)
        assertEquals(1, phone.taps)
        assertTrue("says so", detail.isNotEmpty())
    }

    @Test fun `you hang up on the phone itself, the tile goes back to ready`() = drive {
        startTalking()
        pass(9000)
        phone.hangUp()
        pass(6000)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `you hang up 8 seconds in, it isn't started again`() = drive {
        startTalking()
        pass(3000)
        phone.hangUp()
        pass(20000)
        assertFalse(phone.alive)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `the helper is switched off mid-chat, says so`() = drive {
        startTalking()
        phone.helperOn = false
        talk.helperChanged()
        pass(5000)
        assertEquals(Phase.PROBLEM, phase)
    }

    // ---- the car, and Claude without this app ----

    @Test fun `the car goes off mid-chat, Claude stops listening`() = drive {
        startTalking()
        pass(9000)
        val taps = phone.taps
        phone.inCar = false
        phone.show(Screen.PAUSED)
        pass(5000)
        assertFalse(phone.alive)
        assertEquals(Phase.IDLE, phase)
        assertEquals("never resumed", taps, phone.taps)
    }

    @Test fun `the car goes off and Claude doesn't notice, it stops listening anyway`() = drive {
        startTalking()
        pass(9000)
        phone.inCar = false
        pass(5000)
        assertFalse(phone.alive)
        assertEquals(Phase.IDLE, phase)
    }

    @Test fun `started on the phone without a car, keeps going`() = drive {
        phone.inCar = false
        startTalking()
        pass(60000)
        assertTrue(talking)
    }

    @Test fun `power button in the car with music on, banner handled too`() = drive {
        phone.music = true
        phone.openVoice()
        pass(10000)
        assertEquals(Screen.VOICE, phone.screen)
        assertEquals(1, phone.taps)
    }

    @Test fun `a power-button session after a tile stop resumes after directions`() = drive {
        startTalking()
        talk.stop()
        pass(8000)
        assertFalse(phone.alive)
        phone.openVoice()
        pass(10000)
        assertEquals(Screen.VOICE, phone.screen)
        phone.say(3000)
        pass(10000)
        assertEquals(Screen.VOICE, phone.screen)
    }

    @Test fun `the passive watcher exits on disconnect even when the banner persists`() = drive {
        phone.openVoice()
        pass(500)
        assertTrue(phone.screenReads > 0)
        phone.inCar = false
        pass(5000)
        val reads = phone.screenReads
        pass(60000)
        assertEquals(reads, phone.screenReads)
        assertEquals(0, phone.taps)
    }

    @Test fun `the passive watcher exits after exhausting resume attempts`() = drive {
        phone.rejectResume = true
        phone.openVoice()
        pass(60000)
        assertEquals(Screen.PAUSED, phone.screen)
        val reads = phone.screenReads
        pass(60000)
        assertEquals(reads, phone.screenReads)
    }

    @Test fun `the car goes off with Claude opened by the power button, left paused`() = drive {
        phone.openVoice()
        pass(10000)
        val taps = phone.taps
        phone.inCar = false
        phone.show(Screen.PAUSED)
        pass(20000)
        assertEquals(taps, phone.taps)
    }

    @Test fun `Claude used at home is never touched`() = drive {
        phone.inCar = false
        phone.openVoice()
        pass(60000)
        assertEquals(0, phone.taps)
        assertEquals(Screen.PAUSED, phone.screen)
    }
}
