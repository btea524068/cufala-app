package tw.aliang.testplayer

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.widget.TextView

object Player {
    private var session: MediaSession? = null
    private var track: AudioTrack? = null
    @Volatile private var playing = false
    private var am: AudioManager? = null
    private var focus: AudioFocusRequest? = null
    /** Like a real music app: it hears when another app asks it to be quieter, and when it may be loud again. */
    @Volatile var ducked = false; private set

    fun init(ctx: Context) {
        if (session != null) return
        session = MediaSession(ctx.applicationContext, "testplayer").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { start("session") }
                override fun onPause() { stop() }
                override fun onStop() { stop() }
            })
            setPlaybackState(state(PlaybackState.STATE_PAUSED))
            setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, "戲文說 測試用很長很長的歌名")
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "祥嘞嘞 和 叫寶寶").build())
            isActive = true
        }
        am = ctx.applicationContext.getSystemService(AudioManager::class.java)
        Log.i("TESTPLAYER", "session ready")
    }

    private fun state(s: Int) = PlaybackState.Builder()
        .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
        .setState(s, 0, 1f).build()

    fun start(from: String) {
        if (playing) return
        playing = true
        Log.i("TESTPLAYER", "PLAY from $from")
        session?.setPlaybackState(state(PlaybackState.STATE_PLAYING))
        val f = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setWillPauseWhenDucked(true)   // so it is told about the duck (it only logs it)
            .setOnAudioFocusChangeListener { c ->
                when (c) {
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> { ducked = true; Log.i("TESTPLAYER", "FOCUS duck") }
                    AudioManager.AUDIOFOCUS_GAIN -> { ducked = false; Log.i("TESTPLAYER", "FOCUS back") }
                    else -> Log.i("TESTPLAYER", "FOCUS $c")
                }
            }.build()
        focus = f
        am?.requestAudioFocus(f)
        Thread {
            try {
                val rate = 22050
                val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val t = AudioTrack.Builder()
                    .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setBufferSizeInBytes(min * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
                track = t; t.play()
                val buf = ShortArray(min)
                for (i in buf.indices) buf[i] = ((i % 50) * 20 - 500).toShort()   // a quiet buzz, not silence
                while (playing) t.write(buf, 0, buf.size)
                t.stop(); t.release()
            } catch (e: Exception) { Log.w("TESTPLAYER", "audio: $e") }
        }.start()
    }

    fun stop() {
        if (!playing) return
        playing = false
        Log.i("TESTPLAYER", "PAUSE")
        session?.setPlaybackState(state(PlaybackState.STATE_PAUSED))
        focus?.let { am?.abandonAudioFocusRequest(it) }; focus = null; ducked = false
    }

    /** Like some real apps: ignore a play button pressed while the app is closed (set on the test phone with setprop). */
    fun ignoresClosedPlay(): Boolean = try {
        Runtime.getRuntime().exec(arrayOf("getprop", "debug.testplayer.ignore")).inputStream.bufferedReader().readText().trim() == "1"
    } catch (e: Exception) { false }
}

class PlayerActivity : Activity() {
    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Player.init(this)
        Log.i("TESTPLAYER", "opened")
        setContentView(TextView(this).apply { text = "測試播放器"; textSize = 30f })
    }
}

class ButtonReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        @Suppress("DEPRECATION") val k = i.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT) ?: return
        if (k.action != KeyEvent.ACTION_DOWN) return
        Log.i("TESTPLAYER", "button ${k.keyCode}")
        if (Player.ignoresClosedPlay()) { Log.i("TESTPLAYER", "ignored (closed)"); return }
        Player.init(ctx)
        when (k.keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> Player.start("button")
            KeyEvent.KEYCODE_MEDIA_PAUSE -> Player.stop()
        }
    }
}
