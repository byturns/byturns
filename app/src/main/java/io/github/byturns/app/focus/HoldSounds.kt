package io.github.byturns.app.focus

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import io.github.byturns.app.R
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

/**
 * The timer's voice, beeps and buzzes. They count as media, so they follow the media volume and reach earphones, and
 * music gets quieter for a moment instead of stopping. The tones are made here, so the app carries no sound files.
 */
class HoldSounds(private val context: Context) {
    private class Tone(val hertz: Double, val seconds: Double, val at: Double = 0.0)

    private val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val audio = context.getSystemService(AudioManager::class.java)
    private val quieter = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(media).build()
    private val later = Handler(Looper.getMainLooper())
    private val giveBack = Runnable { audio.abandonAudioFocusRequest(quieter) }
    private val vibrator = if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") (context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)

    private val mark = track(Tone(740.0, .15))
    private val start = track(Tone(990.0, .35))
    private val end = track(Tone(660.0, .3), Tone(880.0, .3, .22), Tone(1175.0, .9, .44))

    private var canSpeak = false
    private var voice: TextToSpeech? = null

    init {
        voice = TextToSpeech(context) { status ->
            val speech = voice
            if (status == TextToSpeech.SUCCESS && speech != null) {
                canSpeak = speech.setLanguage(context.resources.configuration.locales[0]) >= TextToSpeech.LANG_AVAILABLE
                speech.setAudioAttributes(media)
            }
        }
    }

    fun play(cue: Cue, sound: HoldSound) {
        vibrator.vibrate(
            when (cue) {
                is Cue.Mark -> VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE)
                Cue.Start -> VibrationEffect.createOneShot(250, VibrationEffect.DEFAULT_AMPLITUDE)
                Cue.End -> VibrationEffect.createWaveform(longArrayOf(0, 250, 120, 400), -1)
            },
        )
        if (sound == HoldSound.BUZZ) return
        audio.requestAudioFocus(quieter)
        later.removeCallbacks(giveBack)
        later.postDelayed(giveBack, 1_500)
        val words = when (cue) { is Cue.Mark -> cue.seconds.toString(); Cue.Start -> context.getString(R.string.say_hold); Cue.End -> null }
        // Falls back to a beep if the phone has no voice for this language, or it isn't ready.
        if (sound == HoldSound.VOICE && words != null && canSpeak && voice?.speak(words, TextToSpeech.QUEUE_FLUSH, null, words) == TextToSpeech.SUCCESS) return
        val track = when (cue) { is Cue.Mark -> mark; Cue.Start -> start; Cue.End -> end }
        if (track.playState != AudioTrack.PLAYSTATE_STOPPED) track.stop()
        track.reloadStaticData()
        track.play()
    }

    fun close() {
        later.removeCallbacks(giveBack)
        audio.abandonAudioFocusRequest(quieter)
        voice?.shutdown()
        voice = null
        canSpeak = false
        for (track in listOf(mark, start, end)) track.release()
    }

    private fun track(vararg tones: Tone): AudioTrack {
        val samples = ShortArray((tones.maxOf { it.at + it.seconds } * RATE).toInt())
        for (tone in tones) {
            val from = (tone.at * RATE).toInt()
            for (i in 0 until (tone.seconds * RATE).toInt()) {
                val t = i.toDouble() / RATE
                // Fades in for 5 ms and dies away, or it would click.
                val loud = .35 * minOf(1.0, t / .005) * exp(-5 * t / tone.seconds)
                val at = from + i
                if (at < samples.size) samples[at] = (samples[at] + loud * Short.MAX_VALUE * sin(2 * PI * tone.hertz * t)).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return AudioTrack.Builder().setAudioAttributes(media)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build().apply { write(samples, 0, samples.size) }
    }

    private companion object { const val RATE = 44_100 }
}
