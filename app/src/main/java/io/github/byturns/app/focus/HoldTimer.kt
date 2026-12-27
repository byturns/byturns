package io.github.byturns.app.focus

import io.github.byturns.app.data.Hold
import io.github.byturns.app.data.Setting
import io.github.byturns.app.data.isSet
import io.github.byturns.app.data.times

enum class HoldSound { VOICE, BEEPS, BUZZ }

/**
 * Once for the whole app.
 *
 * @property ready seconds to get into place. 0 starts the hold at once.
 * @property every seconds between the signals during a hold. 0 is none.
 * @property startsNext whether marking a step starts the next one's timer.
 */
data class FocusSettings(val ready: Int = 10, val every: Int = 10, val sound: HoldSound = HoldSound.VOICE, val startsNext: Boolean = true) {
    companion object {
        const val READY = "focus_ready"
        const val EVERY = "focus_every"
        const val SOUND = "focus_sound"
        const val STARTS_NEXT = "focus_starts_next"

        fun of(settings: List<Setting>): FocusSettings {
            val byName = settings.associate { it.name to it.value }
            val usual = FocusSettings()
            return FocusSettings(
                byName[READY]?.toIntOrNull() ?: usual.ready, byName[EVERY]?.toIntOrNull() ?: usual.every,
                HoldSound.entries.find { it.name == byName[SOUND] } ?: usual.sound, byName[STARTS_NEXT]?.toBooleanStrictOrNull() ?: usual.startsNext,
            )
        }
    }
}

/** What to signal, for someone who can't see the screen. */
sealed interface Cue {
    data object Start : Cue
    data class Mark(val seconds: Int) : Cue
    data object End : Cue
}

enum class HoldPhase { READY, HOLD, END }

/**
 * The timer of one step: a countdown to get ready, then it counts up while the step is held, once for each side or
 * round. It never marks the step, as only the user knows whether it was done.
 *
 * @property seconds left while getting ready, and held so far after that.
 */
data class HoldTimer(val itemId: String, val name: String, val hold: Hold, val phase: HoldPhase, val seconds: Int, val round: Int = 1, val isRunning: Boolean = true) {

    /** One second later, with what to signal. */
    fun tick(settings: FocusSettings): Pair<HoldTimer, Cue?> {
        val length = hold.seconds ?: return this to null
        if (!isRunning) return this to null
        return when (phase) {
            HoldPhase.END -> this to null
            HoldPhase.READY -> if (seconds > 1) copy(seconds = seconds - 1) to null else copy(phase = HoldPhase.HOLD, seconds = 0) to Cue.Start
            HoldPhase.HOLD -> {
                val held = seconds + 1
                when {
                    held < length -> copy(seconds = held) to if (settings.every > 0 && held % settings.every == 0) Cue.Mark(held) else null
                    round < hold.times -> inPlace(settings, round + 1) to Cue.End
                    else -> copy(phase = HoldPhase.END, seconds = length, isRunning = false) to Cue.End
                }
            }
        }
    }

    private fun inPlace(settings: FocusSettings, round: Int) =
        copy(phase = if (settings.ready > 0) HoldPhase.READY else HoldPhase.HOLD, seconds = settings.ready, round = round, isRunning = true)

    companion object {
        /** Null for a step with no length. */
        fun of(itemId: String, name: String, hold: Hold, settings: FocusSettings): HoldTimer? =
            if (!hold.isSet) null else HoldTimer(itemId, name, hold, HoldPhase.READY, 0).inPlace(settings, 1)
    }
}
