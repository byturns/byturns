package io.github.byturns.app.focus

import io.github.byturns.app.data.Hold
import io.github.byturns.app.data.RowState
import io.github.byturns.app.data.Setting
import io.github.byturns.app.ui.readHold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class HoldTimerTest {
    /** Every signal, with how many seconds after the start it came. */
    private fun cues(hold: Hold, settings: FocusSettings): List<Pair<Int, Cue>> {
        var timer = HoldTimer.of("a", "Calves", hold, settings)!!
        val cues = mutableListOf<Pair<Int, Cue>>()
        var second = 0
        while (timer.isRunning) {
            val (next, cue) = timer.tick(settings)
            timer = next
            second++
            if (cue != null) cues += second to cue
            check(second < 10_000)
        }
        assertEquals(HoldPhase.END, timer.phase)
        return cues
    }

    @Test fun countsEachSideWithTimeToGetReady() = assertEquals(
        listOf(10 to Cue.Start, 20 to Cue.Mark(10), 30 to Cue.Mark(20), 40 to Cue.End, 50 to Cue.Start, 60 to Cue.Mark(10), 70 to Cue.Mark(20), 80 to Cue.End),
        cues(Hold(30, 2), FocusSettings()),
    )

    @Test fun signalsFollowTheSettings() {
        assertEquals(listOf(5 to Cue.Start, 25 to Cue.End), cues(Hold(20), FocusSettings(ready = 5, every = 0)))
        // A length that isn't a round number still ends on time.
        assertEquals(listOf(5 to Cue.Start, 20 to Cue.Mark(15), 30 to Cue.End), cues(Hold(25), FocusSettings(ready = 5, every = 15)))
    }

    @Test fun withNoTimeToGetReadyTheHoldStartsAtOnce() {
        val settings = FocusSettings(ready = 0)
        assertEquals(HoldPhase.HOLD, HoldTimer.of("a", "Calves", Hold(10, 2), settings)!!.phase)
        assertEquals(listOf(10 to Cue.End, 20 to Cue.End), cues(Hold(10, 2), settings))
    }

    @Test fun pausedKeepsItsPlace() {
        val timer = HoldTimer.of("a", "Calves", Hold(30), FocusSettings())!!.tick(FocusSettings()).first.copy(isRunning = false)
        assertEquals(timer to null, timer.tick(FocusSettings()))
    }

    @Test fun aStepWithNoLengthHasNoTimer() = assertNull(HoldTimer.of("a", "Calves", Hold(), FocusSettings()))

    @Test fun settingsThatMakeNoSenseAreLeftOut() {
        fun setting(name: String, value: String) = Setting(name, value, RowState(Instant.EPOCH))
        assertEquals(FocusSettings(), FocusSettings.of(listOf(setting(FocusSettings.READY, "soon"), setting(FocusSettings.SOUND, "GONG"))))
        val read = FocusSettings.of(listOf(setting(FocusSettings.READY, "0"), setting(FocusSettings.EVERY, "30"), setting(FocusSettings.SOUND, "BUZZ"), setting(FocusSettings.STARTS_NEXT, "false")))
        assertEquals(FocusSettings(0, 30, HoldSound.BUZZ, false), read)
        assertFalse(read.startsNext)
    }

    @Test fun whatIsTypedForAStep() {
        assertEquals(Hold(), readHold("", "2"))
        assertEquals(Hold(60), readHold("60", ""))
        assertEquals(Hold(60), readHold("60", "1"))
        assertEquals(Hold(60, 2), readHold("60", "2"))
        for ((seconds, times) in listOf("0" to "", "3601" to "", "60" to "0", "60" to "21")) assertNull("$seconds $times", readHold(seconds, times))
    }
}
