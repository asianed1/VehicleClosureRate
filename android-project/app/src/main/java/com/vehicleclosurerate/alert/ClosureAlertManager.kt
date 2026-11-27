package com.vehicleclosurerate.alert

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Coordinates immediate audible warning tones via ToneGenerator, haptic pulse via Vibrator,
 * and optional short voice alert via TextToSpeech.
 */
class ClosureAlertManager(context: Context) {

    private var toneGenerator: ToneGenerator? = try {
        ToneGenerator(AudioManager.STREAM_ALARM, 100)
    } catch (_: Throwable) {
        null
    }

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile
    var isMuted: Boolean = false

    @Volatile
    var isVibrationEnabled: Boolean = true

    @Volatile
    var isVoiceAlertEnabled: Boolean = false

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts?.language = Locale.US
                ttsReady = true
            }
        }
    }

    fun triggerFastClosureAlarm() {
        if (!isMuted) {
            toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 420)
            if (isVoiceAlertEnabled && ttsReady) {
                tts?.speak("Rapid closure", TextToSpeech.QUEUE_FLUSH, null, "closure_alarm")
            }
        }
        if (isVibrationEnabled) {
            vibrator?.vibrate(
                VibrationEffect.createOneShot(240L, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        }
    }

    fun triggerTestAlarm() {
        toneGenerator?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 350)
        if (isVibrationEnabled) {
            vibrator?.vibrate(
                VibrationEffect.createOneShot(180L, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        }
        if (!isMuted && isVoiceAlertEnabled && ttsReady) {
            tts?.speak("Test closure alarm", TextToSpeech.QUEUE_FLUSH, null, "closure_test")
        }
    }

    fun release() {
        toneGenerator?.release()
        toneGenerator = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
