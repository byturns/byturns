package io.github.byturns.app.focus

import android.content.Context
import android.os.SystemClock
import io.github.byturns.app.data.Item
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Runs one timer at a time. It lives outside the screen, so turning the phone doesn't stop it. */
class HoldClock(private val context: Context, private val scope: CoroutineScope) {
    private val now = MutableStateFlow<HoldTimer?>(null)
    val timer: StateFlow<HoldTimer?> = now
    private var settings = FocusSettings()
    private var ticking: Job? = null
    private var sounds: HoldSounds? = null

    /** The phone's voice takes a moment to load, so this comes before the first timer. */
    fun prepare() { if (sounds == null) sounds = HoldSounds(context) }

    fun start(item: Item, settings: FocusSettings) {
        prepare()
        this.settings = settings
        now.value = HoldTimer.of(item.id, item.text, item.hold, settings)
        // With no time to get ready, the hold starts now.
        if (settings.ready == 0 && now.value != null) sounds?.play(Cue.Start, settings.sound)
        run()
    }

    fun pause() { ticking?.cancel(); now.value = now.value?.copy(isRunning = false) }

    fun carryOn() { now.value = now.value?.takeIf { it.phase != HoldPhase.END }?.copy(isRunning = true) ?: return; run() }

    fun stop() { ticking?.cancel(); now.value = null }

    fun close() { stop(); sounds?.close(); sounds = null }

    private fun run() {
        ticking?.cancel()
        ticking = scope.launch {
            var next = SystemClock.elapsedRealtime()
            while (true) {
                // From the clock, not a second after the last tick, or it would run slow.
                next += 1_000
                delay(next - SystemClock.elapsedRealtime())
                val (timer, cue) = now.value?.tick(settings) ?: return@launch
                now.value = timer
                if (cue != null) sounds?.play(cue, settings.sound)
                if (!timer.isRunning) return@launch
            }
        }
    }
}
