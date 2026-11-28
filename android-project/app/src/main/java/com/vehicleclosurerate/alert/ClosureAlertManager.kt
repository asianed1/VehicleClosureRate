package com.vehicleclosurerate.alert

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ToneGenerator
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Coordinates high-priority collision alarms that bypass media/ringer volume controls
 * via USAGE_ALARM + FLAG_AUDIBILITY_ENFORCED, duck background audio, route explicitly
 * to the built-in speaker when Bluetooth is idle, temporarily boost STREAM_ALARM to
 * maximum volume during immediate danger (restoring prior volume afterward), and apply
 * soft-clipped 2.4-3.1 kHz harmonic synthesis + LoudnessEnhancer DSP gain.
 */
class ClosureAlertManager(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val audioExecutor: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
    private val isPlaying = AtomicBoolean(false)
    private val isReleased = AtomicBoolean(false)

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

    private val cautionAlarmPcm: ShortArray = synthesizeCollisionSirenPcm(pulseCount = 3, softClipDrive = 1.35)
    private val immediateDangerPcm: ShortArray = synthesizeCollisionSirenPcm(pulseCount = 5, softClipDrive = 1.95)
    private val brakeBeepPcm: ShortArray = synthesizeDoubleBrakeBeepPcm()

    @Volatile
    var isMuted: Boolean = false

    @Volatile
    var isVibrationEnabled: Boolean = true

    @Volatile
    var isVoiceAlertEnabled: Boolean = false

    init {
        tts = try {
            TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts?.language = Locale.US
                        ttsReady = true
                    } catch (_: Throwable) {
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun triggerFastClosureAlarm(
        isImmediateDanger: Boolean = false,
        voicePhraseOverride: String? = null
    ) {
        if (!isMuted) {
            playAlarmBurst(isImmediateDanger = isImmediateDanger)
            if (isVoiceAlertEnabled && ttsReady) {
                val phrase = voicePhraseOverride
                    ?: if (isImmediateDanger) "Brake now! Collision danger" else "Caution, closing fast"
                tts?.speak(phrase, TextToSpeech.QUEUE_FLUSH, null, "closure_alarm")
            }
        }
        if (isVibrationEnabled) {
            vibrateUrgent(isImmediateDanger)
        }
    }

    /**
     * Plays two fast, crisp 95 ms alert beeps (55 ms gap) when a far/medium lead vehicle
     * activates its brake lights, giving unmistakable early caution without panic.
     */
    fun triggerBrakeLightBeep() {
        if (isMuted || isReleased.get() || audioExecutor.isShutdown) return
        if (!isPlaying.compareAndSet(false, true)) return

        try {
            audioExecutor.execute {
                val focusRequest = requestDuckingFocus()
                var track: AudioTrack? = null
                try {
                    val sampleRate = 44100
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    val format = AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()

                    track = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(brakeBeepPcm.size * 2)
                        .build()

                    routeToBuiltInSpeaker(track)
                    track.write(brakeBeepPcm, 0, brakeBeepPcm.size)
                    track.setVolume(0.92f)
                    track.play()
                    Thread.sleep(275L)
                } catch (_: Throwable) {
                    try {
                        toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
                        Thread.sleep(145L)
                        toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 90)
                    } catch (_: Throwable) {
                    }
                } finally {
                    try {
                        track?.stop()
                        track?.release()
                    } catch (_: Throwable) {
                    }
                    abandonFocus(focusRequest)
                    isPlaying.set(false)
                }
            }
        } catch (_: Throwable) {
            isPlaying.set(false)
        }
    }

    fun triggerTestAlarm() {
        playAlarmBurst(isImmediateDanger = true)
        if (isVibrationEnabled) {
            vibrateUrgent(isImmediateDanger = true)
        }
        if (!isMuted && isVoiceAlertEnabled && ttsReady) {
            tts?.speak("Test collision alarm", TextToSpeech.QUEUE_FLUSH, null, "closure_test")
        }
    }

    private fun vibrateUrgent(isImmediateDanger: Boolean) {
        val v = vibrator ?: return
        if (isImmediateDanger) {
            v.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(0L, 220L, 70L, 280L),
                    intArrayOf(0, 255, 0, 255),
                    -1
                )
            )
        } else {
            v.vibrate(VibrationEffect.createOneShot(180L, 220))
        }
    }

    private fun playAlarmBurst(isImmediateDanger: Boolean) {
        if (isReleased.get() || audioExecutor.isShutdown) return
        if (!isPlaying.compareAndSet(false, true)) {
            return
        }

        try {
            audioExecutor.execute {
                val previousVolume = boostAlarmStreamIfPermitted(isImmediateDanger)
                val focusRequest = requestDuckingFocus()
                var track: AudioTrack? = null
                var enhancer: LoudnessEnhancer? = null

                try {
                    val pcm = if (isImmediateDanger) immediateDangerPcm else cautionAlarmPcm
                    val sampleRate = 44100
                    val bufferBytes = pcm.size * 2

                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .setFlags(AudioAttributes.FLAG_AUDIBILITY_ENFORCED)
                        .build()

                    val format = AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()

                    track = AudioTrack.Builder()
                        .setAudioAttributes(attrs)
                        .setAudioFormat(format)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .setBufferSizeInBytes(bufferBytes)
                        .build()

                    routeToBuiltInSpeaker(track)

                    // Apply hardware DSP LoudnessEnhancer for extra cabin-noise cut-through
                    enhancer = try {
                        LoudnessEnhancer(track.audioSessionId).apply {
                            setTargetGain(if (isImmediateDanger) 850 else 400)
                            enabled = true
                        }
                    } catch (_: Throwable) {
                        null
                    }

                    track.write(pcm, 0, pcm.size)
                    track.setVolume(AudioTrack.getMaxVolume())
                    track.play()

                    val durationMs = ((pcm.size.toDouble() / sampleRate) * 1000.0).toLong() + 80L
                    Thread.sleep(durationMs)
                } catch (_: Throwable) {
                    try {
                        toneGenerator?.startTone(
                            ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK,
                            if (isImmediateDanger) 760 else 420
                        )
                    } catch (_: Throwable) {
                    }
                } finally {
                    try {
                        enhancer?.enabled = false
                        enhancer?.release()
                    } catch (_: Throwable) {
                    }
                    try {
                        track?.stop()
                        track?.release()
                    } catch (_: Throwable) {
                    }
                    abandonFocus(focusRequest)
                    restoreAlarmStreamVolume(previousVolume)
                    isPlaying.set(false)
                }
            }
        } catch (_: Throwable) {
            isPlaying.set(false)
        }
    }

    private fun routeToBuiltInSpeaker(track: AudioTrack) {
        val am = audioManager ?: return
        try {
            val speaker = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
            if (speaker != null) {
                track.setPreferredDevice(speaker)
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Temporarily raises STREAM_ALARM so silent/low media & ringer settings cannot silence
     * a collision warning. Returns the previous alarm volume to restore afterward.
     */
    private fun boostAlarmStreamIfPermitted(isImmediateDanger: Boolean): Int? {
        val am = audioManager ?: return null
        return try {
            val current = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            val targetVol = if (isImmediateDanger) {
                maxVol
            } else {
                (maxVol * 0.85f).toInt().coerceAtLeast(current)
            }
            if (current < targetVol) {
                am.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0)
                current
            } else {
                null
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun restoreAlarmStreamVolume(previousVolume: Int?) {
        val prev = previousVolume ?: return
        val am = audioManager ?: return
        try {
            am.setStreamVolume(AudioManager.STREAM_ALARM, prev, 0)
        } catch (_: Throwable) {
        }
    }

    private fun requestDuckingFocus(): AudioFocusRequest? {
        val am = audioManager ?: return null
        return try {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(attrs)
                .build()
            am.requestAudioFocus(req)
            req
        } catch (_: Throwable) {
            null
        }
    }

    private fun abandonFocus(request: AudioFocusRequest?) {
        val req = request ?: return
        try {
            audioManager?.abandonAudioFocusRequest(req)
        } catch (_: Throwable) {
        }
    }

    /**
     * Generates a soft-clipped 0 dBFS multi-harmonic forward-collision siren in the
     * 2.4-3.1 kHz phone-speaker peak sensitivity band for maximum perceived SPL.
     */
    private fun synthesizeCollisionSirenPcm(pulseCount: Int, softClipDrive: Double): ShortArray {
        val sampleRate = 44100
        val pulseSamples = (sampleRate * 0.115).toInt()
        val gapSamples = (sampleRate * 0.042).toInt()
        val stride = pulseSamples + gapSamples
        val totalSamples = pulseCount * stride
        val out = ShortArray(totalSamples)
        val rampSamples = (sampleRate * 0.005).toInt().coerceAtLeast(1)
        val normClip = tanh(softClipDrive)

        for (p in 0 until pulseCount) {
            val baseIdx = p * stride
            val f1 = if (p % 2 == 0) 2450.0 else 3080.0
            val f2 = f1 * 1.5
            val f3 = f1 * 0.5

            for (i in 0 until pulseSamples) {
                val t = i.toDouble() / sampleRate
                val raw = 0.62 * sin(2.0 * PI * f1 * t) +
                    0.26 * sin(2.0 * PI * f2 * t) +
                    0.22 * sin(2.0 * PI * f3 * t)
                val shaped = (tanh(raw * softClipDrive) / normClip).coerceIn(-1.0, 1.0)

                val env = when {
                    i < rampSamples -> i.toDouble() / rampSamples
                    i > pulseSamples - rampSamples -> (pulseSamples - i).toDouble() / rampSamples
                    else -> 1.0
                }
                out[baseIdx + i] = (shaped * env * Short.MAX_VALUE * 0.99).toInt().toShort()
            }
        }
        return out
    }

    private fun synthesizeDoubleBrakeBeepPcm(): ShortArray {
        val sampleRate = 44100
        val pulseSamples = (sampleRate * 0.095).toInt()
        val gapSamples = (sampleRate * 0.055).toInt()
        val stride = pulseSamples + gapSamples
        val totalSamples = pulseSamples * 2 + gapSamples
        val out = ShortArray(totalSamples)
        val ramp = (sampleRate * 0.006).toInt().coerceAtLeast(1)
        val freq = 1046.5 // Crisp C6 double-chime distinct from 2.4-3.1 kHz siren

        for (p in 0 until 2) {
            val baseIdx = p * stride
            for (i in 0 until pulseSamples) {
                val t = i.toDouble() / sampleRate
                val tone = 0.78 * sin(2.0 * PI * freq * t) + 0.22 * sin(2.0 * PI * freq * 2.0 * t)
                val env = when {
                    i < ramp -> i.toDouble() / ramp
                    i > pulseSamples - ramp -> (pulseSamples - i).toDouble() / ramp
                    else -> 1.0
                }
                out[baseIdx + i] = (tone * env * Short.MAX_VALUE * 0.92).toInt().toShort()
            }
        }
        return out
    }

    fun release() {
        isReleased.set(true)
        audioExecutor.shutdownNow()
        try {
            audioExecutor.awaitTermination(150, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
        }
        toneGenerator?.release()
        toneGenerator = null
        tts?.stop()
        tts?.shutdown()
        tts = null
    }
}
