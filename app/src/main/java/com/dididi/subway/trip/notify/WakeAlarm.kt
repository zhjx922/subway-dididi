package com.dididi.subway.trip.notify

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.util.Log
import java.util.Locale

/**
 * 睡眠模式叫醒：循环闹钟铃声（渐强）+ 强振动 + 每 15 秒插一句语音，直到 stop() 或 60 秒。
 * 有耳机只走耳机（USAGE_MEDIA），没耳机用 USAGE_ALARM 外放（静音模式也会响）。
 */
object WakeAlarm {
    private const val TAG = "dididi.wake"
    const val MAX_MS = 60_000L
    private const val SPEAK_EVERY_MS = 15_000L

    /** 渐强：0.3 起，每 3 秒 +0.1，封顶 1.0。 */
    fun volumeAt(elapsedMs: Long): Float = (0.3f + (elapsedMs / 3000) * 0.1f).coerceAtMost(1f)

    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null
    private var tts: TextToSpeech? = null
    private var vibrator: VibratorManager? = null
    private var startedAt = 0L
    private var onStopped: (() -> Unit)? = null
    val running get() = startedAt != 0L
    /** 供界面观察：叫醒中显示"我醒了"大弹窗。 */
    val state = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    fun start(ctx: Context, speech: String, maxMs: Long = MAX_MS, onStop: () -> Unit = {}) {
        if (running) return
        val app = ctx.applicationContext
        startedAt = System.currentTimeMillis()
        onStopped = onStop
        state.value = speech
        val headset = SoundAlerter.headsetConnected(app)
        val attrs = AudioAttributes.Builder()
            .setUsage(if (headset) AudioAttributes.USAGE_MEDIA else AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
        Log.i(TAG, "start headset=$headset")

        val uri = RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE)
        player = uri?.let { u ->
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(attrs); setDataSource(app, u); isLooping = true
                    setVolume(volumeAt(0), volumeAt(0)); prepare(); start()
                }
            }.onFailure { Log.w(TAG, "ringtone failed", it) }.getOrNull()
        }
        if (player == null) beepLoop(headset)

        vibrator = app.getSystemService(VibratorManager::class.java)
        val effect = VibrationEffect.createWaveform(longArrayOf(0, 800, 400, 800, 400), 0)
        if (Build.VERSION.SDK_INT >= 33) vibrator?.defaultVibrator?.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") vibrator?.defaultVibrator?.vibrate(effect)

        tts = TextToSpeech(app) { st ->
            if (st == TextToSpeech.SUCCESS) tts?.apply { language = Locale.CHINA; setAudioAttributes(attrs) }
        }
        tick(speech, maxMs)
    }

    private fun tick(speech: String, maxMs: Long) {
        if (!running) return
        val el = System.currentTimeMillis() - startedAt
        if (el >= maxMs) { Log.i(TAG, "auto stop after ${el}ms"); stop(); return }
        val v = volumeAt(el)
        player?.setVolume(v, v)
        // 每 15 秒（从第 2 秒起）暂停铃声说一句
        if (el % SPEAK_EVERY_MS in 2000 until 3000) {
            player?.pause()
            tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "wake")
            main.postDelayed({ if (running) player?.start() }, 3500)
        }
        Log.d(TAG, "t=${el / 1000}s vol=$v")
        main.postDelayed({ tick(speech, maxMs) }, 1000)
    }

    private fun beepLoop(headset: Boolean) {
        tone = runCatching { ToneGenerator(if (headset) AudioManager.STREAM_MUSIC else AudioManager.STREAM_ALARM, 100) }.getOrNull()
        fun loop() { if (!running) return; tone?.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 600); main.postDelayed({ loop() }, 1000) }
        loop()
    }

    fun stop() {
        if (!running) return
        startedAt = 0L
        state.value = null
        main.removeCallbacksAndMessages(null)
        runCatching { player?.stop(); player?.release() }; player = null
        runCatching { tone?.release() }; tone = null
        runCatching { tts?.stop(); tts?.shutdown() }; tts = null
        vibrator?.cancel(); vibrator = null
        Log.i(TAG, "stopped")
        onStopped?.invoke(); onStopped = null
    }
}
