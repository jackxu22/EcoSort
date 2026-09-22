package com.ecosort.app.ui.scan

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.delay

/**
 * The correct-guess payoff for Learn Mode (WBS 2.4.3): a short buzz plus a
 * short tone, fired once per correct reveal.
 *
 * Deliberately has no incorrect-guess counterpart -- the ticket calls for
 * sound/vibration on correct and an educational tip on incorrect, not a
 * matching negative buzz, so a wrong guess stays low-key next to the reward
 * for a right one.
 *
 * A tone and a vibration rather than a bundled sound clip: no audio asset
 * ships with this app, and [ToneGenerator] gets a short, unmistakable *beep*
 * without one.
 */
suspend fun playLearnCorrectFeedback(context: Context) {
    // VIBRATOR_SERVICE via Context is deprecated in favour of
    // VibratorManager (API 31+), but it still returns a fully working
    // Vibrator on every supported minSdk (26+), and Learn Mode's one-shot
    // buzz doesn't need anything VibratorManager adds.
    @Suppress("DEPRECATION")
    val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    vibrator?.vibrate(VibrationEffect.createOneShot(80, VibrationEffect.DEFAULT_AMPLITUDE))

    val toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, TONE_VOLUME)
    try {
        toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, TONE_DURATION_MS)
        delay(TONE_DURATION_MS.toLong())
    } finally {
        toneGenerator.release()
    }
}

private const val TONE_VOLUME = 80
private const val TONE_DURATION_MS = 150
