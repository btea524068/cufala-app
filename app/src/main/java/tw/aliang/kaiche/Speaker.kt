package tw.aliang.kaiche

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale

/** Voice, beep and vibration. Music is ducked while speaking. */
class Speaker(private val ctx: Context) {
    companion object {
        /** Until when our own voice may be coming out of the speaker (elapsedRealtime). */
        @Volatile var busyUntil = 0L
        /** Whether music was playing just before we started talking (our own voice counts as "music" to Android). */
        @Volatile var musicBefore = false
        fun talking() = android.os.SystemClock.elapsedRealtime() < busyUntil
    }
    private val prefs = Prefs(ctx)
    private val am = ctx.getSystemService(AudioManager::class.java)
    private var tts: TextToSpeech? = null
    @Volatile private var ready = false
    private var focus: AudioFocusRequest? = null
    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private var tone: ToneGenerator? = null
    private var n = 0
    var lastSpoken: String = ""; private set

    fun start() {
        tts = TextToSpeech(ctx) { st ->
            if (st == TextToSpeech.SUCCESS) {
                val t = tts ?: return@TextToSpeech
                val r = t.setLanguage(Locale.TAIWAN)
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) t.setLanguage(Locale.CHINESE)
                t.setAudioAttributes(attrs)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) { finished(id) }
                    @Deprecated("old") override fun onError(id: String?) { finished(id) }
                    override fun onError(id: String?, code: Int) { finished(id) }
                    override fun onStop(id: String?, interrupted: Boolean) { finished(id) }
                })
                ready = true
            } else Log.w(DataRepo.TAG, "TTS init failed $st")
        }
        try { tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) } catch (e: Exception) { }
    }

    fun stop() { tts?.shutdown(); tts = null; ready = false; tone?.release(); tone = null; synchronized(pending) { pending.clear() }; release() }

    // Music is turned down while something is being said and ALWAYS turned back up afterwards:
    // every queued sentence is counted, and the count goes down whether it finished, failed or was cut off
    // by a newer urgent one. A watchdog turns the music back up anyway if the speech engine never reports back.
    private val main = Handler(Looper.getMainLooper())
    private val pending = HashSet<String>()
    private var ducking = false
    private val watchdog = Runnable { synchronized(pending) { if (pending.isNotEmpty()) Log.w(DataRepo.TAG, "duck: watchdog, ${pending.size} not reported") ; pending.clear() }; release() }

    private fun grab() {
        if (!prefs.duck) return
        synchronized(this) {
            if (focus == null) {
                val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
                am.requestAudioFocus(f); focus = f
                Log.i(DataRepo.TAG, "duck: music down")
            }
        }
    }

    private fun finished(id: String?) {
        val left = synchronized(pending) { if (id != null) pending.remove(id); pending.size }
        // a short pause so back-to-back sentences don't make the music jump up and down
        if (left == 0) main.postDelayed({ if (synchronized(pending) { pending.isEmpty() } && tts?.isSpeaking != true) release() }, 400)
    }

    private fun release() {
        synchronized(this) {
            focus?.let { am.abandonAudioFocusRequest(it); Log.i(DataRepo.TAG, "duck: music back") }
            focus = null
        }
        main.removeCallbacks(watchdog)
        busyUntil = android.os.SystemClock.elapsedRealtime() + 800     // the last syllable may still be in the speaker
    }

    /** Longest a sentence can take to say, with room to spare. */
    private fun maxMs(text: String) = 4000L + text.length * 450L

    /** urgent = overspeed: cut whatever is being said. */
    fun say(text: String, urgent: Boolean = false, beep: Boolean = true, vibrate: Long = 200) {
        lastSpoken = text
        Log.i(DataRepo.TAG, "SAY: $text")
        if (beep && prefs.beep) Log.i(DataRepo.TAG, "BEEP")
        if (vibrate > 0 && prefs.vibrate) Log.i(DataRepo.TAG, "BUZZ")
        if (beep && prefs.beep) try { tone?.startTone(if (urgent) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 250) } catch (e: Exception) { }
        if (vibrate > 0 && prefs.vibrate) buzz(if (urgent) longArrayOf(0, 120, 80, 120, 80, 120) else longArrayOf(0, vibrate))
        if (!prefs.voice) return
        val t = tts ?: return
        if (!ready) return
        val id = "k${n++}"
        if (!talking()) musicBefore = am.isMusicActive
        busyUntil = android.os.SystemClock.elapsedRealtime() + maxMs(text) * (synchronized(pending) { pending.size } + 1)
        if (urgent) synchronized(pending) { pending.clear() }   // a flush cuts the queue; their onStop may not come
        synchronized(pending) { pending.add(id) }
        grab()
        val b = Bundle(); b.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, prefs.voiceVol / 100f)
        Log.i(DataRepo.TAG, "TTS vol=${prefs.voiceVol}: $text")
        val r = try { t.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, b, id) } catch (e: Exception) { TextToSpeech.ERROR }
        if (r != TextToSpeech.SUCCESS) { Log.w(DataRepo.TAG, "duck: speak failed"); finished(id); return }
        // watchdog: never leave the music down longer than the queue can take
        val total = synchronized(pending) { pending.size } * maxMs(text)
        main.removeCallbacks(watchdog); main.postDelayed(watchdog, total)
    }

    private fun buzz(p: LongArray) {
        try {
            val v: Vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
            v.vibrate(VibrationEffect.createWaveform(p, -1))
        } catch (e: Exception) { }
    }
}
