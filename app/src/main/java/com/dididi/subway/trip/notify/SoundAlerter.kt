package com.dididi.subway.trip.notify

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.dididi.subway.data.AppSettings
import com.dididi.subway.data.SoundStyle
import java.util.Locale

/** 声音提醒：滴滴滴（ToneGenerator，离线）+ 语音播报（系统 TTS），播放时压低音乐。 */
object SoundAlerter {
    private const val TAG = "dididi.sound"

    enum class Outcome { PLAYED, DISABLED, NO_HEADSET, VOICE_UNAVAILABLE }

    fun headsetConnected(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java)
        val types = buildSet {
            addAll(listOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO))
            if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        return am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in types }
    }

    /**
     * 按设置播放。force=true 用于"试听"：忽略总开关，但仍遵守仅耳机。
     * onDone 在播放结束（或无需播放）时回调，带上结果。
     */
    fun play(ctx: Context, speech: String, s: AppSettings, force: Boolean = false, onDone: (Outcome) -> Unit = {}) {
        if (!force && !s.soundAlert) return onDone(Outcome.DISABLED)
        if (s.soundHeadsetOnly && !headsetConnected(ctx)) { Log.i(TAG, "skip: no headset"); return onDone(Outcome.NO_HEADSET) }
        val app = ctx.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
        val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
        am.requestAudioFocus(focus)
        val main = Handler(Looper.getMainLooper())
        var finished = false
        fun finish(o: Outcome) {
            if (finished) return; finished = true
            am.abandonAudioFocusRequest(focus); Log.i(TAG, "done: $o"); onDone(o)
        }

        val beep = s.soundStyle != SoundStyle.VOICE
        val voice = s.soundStyle != SoundStyle.BEEP
        val beepMs = if (beep) beep(main) else 0L
        if (!voice) { main.postDelayed({ finish(Outcome.PLAYED) }, beepMs + 100); return }

        var tts: TextToSpeech? = null
        var spoke = false
        var startAt = 0L
        // 小爱等引擎在自己的进程里放音，onDone 往往早于实际播完：按字数估算时长，至少撑到那时再释放焦点
        val estimateMs = speech.length * 230L + 400
        // 兜底超时：语音没开口就算不可用
        main.postDelayed({ runCatching { tts?.shutdown() }; finish(if (spoke) Outcome.PLAYED else Outcome.VOICE_UNAVAILABLE) }, 12_000)
        tts = TextToSpeech(app) { status ->
            val t = tts ?: return@TextToSpeech
            val ok = status == TextToSpeech.SUCCESS && t.isLanguageAvailable(Locale.CHINA) >= TextToSpeech.LANG_AVAILABLE
            if (!ok) {
                Log.w(TAG, "TTS 中文不可用 status=$status")
                t.shutdown()
                // 语音不可用：只要求语音时补响滴滴滴
                val extra = if (!beep) beep(main) else 0L
                main.postDelayed({ finish(Outcome.VOICE_UNAVAILABLE) }, extra + 100)
                return@TextToSpeech
            }
            t.language = Locale.CHINA
            t.setAudioAttributes(attrs)
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) { spoke = true; startAt = System.currentTimeMillis() }
                override fun onDone(id: String?) {
                    val wait = (startAt + estimateMs - System.currentTimeMillis()).coerceAtLeast(0)
                    main.postDelayed({ t.shutdown(); finish(Outcome.PLAYED) }, wait)
                }
                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) { main.post { t.shutdown(); finish(Outcome.VOICE_UNAVAILABLE) } }
            })
            main.postDelayed({ t.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "alert") }, beepMs)
        }
    }

    /** 三声短促的"滴"，返回总时长。 */
    private fun beep(main: Handler): Long {
        val tg = runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 90) }.getOrNull() ?: return 0
        repeat(3) { i -> main.postDelayed({ tg.startTone(ToneGenerator.TONE_PROP_BEEP, 120) }, i * 240L) }
        main.postDelayed({ tg.release() }, 900)
        return 800
    }
}
