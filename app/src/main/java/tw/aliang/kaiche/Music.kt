package tw.aliang.kaiche

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import android.view.KeyEvent

/** Only needed so Android lets us see which app is playing music. Reads no notifications. */
class MusicListener : NotificationListenerService()

data class MusicInfo(val title: String, val artist: String, val app: String, val playing: Boolean)

/**
 * Music buttons. With 通知存取權 we talk to the playing app directly and can show the song.
 * Without it (or when no music app is open) we press the phone's own media keys, which every music app
 * listens to; if still nothing plays, we open the music app chosen in settings and press play there.
 */
object Music {
    /** Music apps we know, in the order offered in settings. */
    val known = listOf(
        "com.google.android.apps.youtube.music" to "YouTube Music",
        "com.spotify.music" to "Spotify",
        "com.skysoft.kkbox.android" to "KKBOX",
        "com.apple.android.music" to "Apple Music",
        "jp.linecorp.linemusic.android" to "LINE MUSIC",
        "com.google.android.youtube" to "YouTube"
    )
    private val main = Handler(Looper.getMainLooper())
    @Volatile var lastNote = ""

    fun allowed(ctx: Context): Boolean {
        val s = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return s.contains(ctx.packageName)
    }

    private fun controller(ctx: Context): MediaController? {
        if (!allowed(ctx)) return null
        return try {
            val m = ctx.getSystemService(MediaSessionManager::class.java)
            val list = m.getActiveSessions(ComponentName(ctx, MusicListener::class.java))
            list.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: list.firstOrNull()
        } catch (e: Exception) { null }
    }

    fun info(ctx: Context): MusicInfo? {
        val c = controller(ctx) ?: return null
        val md = c.metadata
        val app = label(ctx, c.packageName)
        return MusicInfo(md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: "", md?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: "",
            app, c.playbackState?.state == PlaybackState.STATE_PLAYING)
    }

    fun label(ctx: Context, pkg: String): String = try {
        ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { known.firstOrNull { it.first == pkg }?.second ?: pkg }

    /** Installed music apps (package, name): the well-known ones first, then any other app that answers the play button. */
    fun installed(ctx: Context): List<Pair<String, String>> {
        val pm = ctx.packageManager
        val first = known.map { it.first }.filter { pm.getLaunchIntentForPackage(it) != null }
        val others = try {
            pm.queryBroadcastReceivers(Intent(Intent.ACTION_MEDIA_BUTTON), 0).map { it.activityInfo.packageName }
        } catch (e: Exception) { emptyList() }
        return (first + others).distinct()
            .filter { it != ctx.packageName && it != "com.android.bluetooth" && pm.getLaunchIntentForPackage(it) != null }
            .map { it to label(ctx, it) }
    }

    /** Press play straight at one app, even when it is closed. Most music apps then carry on from where they stopped, without opening. */
    private fun keyTo(ctx: Context, pkg: String, code: Int) {
        val t = SystemClock.uptimeMillis()
        for (a in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) try {
            ctx.sendBroadcast(Intent(Intent.ACTION_MEDIA_BUTTON).setPackage(pkg).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES).putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(t, t, a, code, 0)))
        } catch (e: Exception) { Log.w(DataRepo.TAG, "media button to $pkg: $e") }
    }

    /** Is music playing? While the app itself is talking, Android counts our voice as music, so use what was playing before we started. */
    fun isPlaying(ctx: Context): Boolean = if (Speaker.talking()) Speaker.musicBefore else ctx.getSystemService(AudioManager::class.java).isMusicActive

    private fun key(ctx: Context, code: Int) {
        val am = ctx.getSystemService(AudioManager::class.java)
        val t = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        am.dispatchMediaKeyEvent(KeyEvent(t, t, KeyEvent.ACTION_UP, code, 0))
    }

    /** The navigation app to bring back after a music app had to be opened (導航王 by default, found by its name). */
    fun navApp(ctx: Context): String? {
        val pm = ctx.packageManager
        val q = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try { pm.queryIntentActivities(q, 0) } catch (e: Exception) { emptyList() }
        val names = apps.map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        return (names.firstOrNull { it.second.contains("導航王") } ?: names.firstOrNull { it.second.contains("導航") })?.first
    }

    /** [fromFloat]: pressed on the floating window while driving, so go back to the navigation app afterwards. */
    fun toggle(ctx: Context, fromFloat: Boolean = false) {
        val c = controller(ctx)
        if (isPlaying(ctx) || c?.playbackState?.state == PlaybackState.STATE_PLAYING) {
            if (c != null) c.transportControls.pause() else key(ctx, KeyEvent.KEYCODE_MEDIA_PAUSE)
            lastNote = ""; return
        }
        play(ctx, fromFloat)
    }

    /**
     * Start music even when no music app is open:
     * 1. press play (goes to the app that played last);
     * 2. after 1.5 s, if still quiet, press play straight at the chosen music app (works while it is closed for most apps);
     * 3. after 3.5 s, if still quiet, open that app and press play in it, then go back to where you were.
     */
    fun play(ctx: Context, fromFloat: Boolean = false) {
        val c = controller(ctx)
        if (c != null) c.transportControls.play() else key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY)
        lastNote = "正在開始播放…"; DriveState.changed()
        Log.i(DataRepo.TAG, "music: play pressed")
        val pkg = Prefs(ctx).musicApp.let { p -> if (p.isNotEmpty() && ctx.packageManager.getLaunchIntentForPackage(p) != null) p else installed(ctx).firstOrNull()?.first ?: "" }
        main.postDelayed({
            if (isPlaying(ctx)) { lastNote = ""; DriveState.changed(); return@postDelayed }
            if (pkg.isEmpty()) { lastNote = "找不到音樂 App，請在 設定 → 提醒 → 音樂 選一個"; DriveState.changed(); return@postDelayed }
            Log.i(DataRepo.TAG, "music: play sent to $pkg")
            keyTo(ctx, pkg, KeyEvent.KEYCODE_MEDIA_PLAY)
            main.postDelayed({ openAndPlay(ctx, pkg, fromFloat) }, 2000)
        }, 1500)
    }

    private fun openAndPlay(ctx: Context, pkg: String, fromFloat: Boolean) {
        if (isPlaying(ctx)) { lastNote = ""; DriveState.changed(); return }
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
        if (launch == null) { lastNote = "找不到 ${label(ctx, pkg)}"; DriveState.changed(); return }
        Log.i(DataRepo.TAG, "music: opening $pkg")
        try { ctx.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w(DataRepo.TAG, "music open: $e") }
        lastNote = "已打開 ${label(ctx, pkg)}，正在播放…"; DriveState.changed()
        // give the music app a moment to start, then press play (twice, a little apart, for slow phones)
        for (ms in longArrayOf(2500, 5000)) main.postDelayed({
            if (!isPlaying(ctx)) {
                val cc = controller(ctx)
                if (cc != null && cc.packageName == pkg) cc.transportControls.play() else { key(ctx, KeyEvent.KEYCODE_MEDIA_PLAY) }
            }
            if (isPlaying(ctx)) lastNote = ""
            DriveState.changed()
        }, ms)
        main.postDelayed({
            val ok = isPlaying(ctx)
            lastNote = if (ok) "" else "${label(ctx, pkg)} 沒有開始播，請在 App 裡點一首歌"
            DriveState.changed()
            Log.i(DataRepo.TAG, "music: after opening, playing=$ok")
            if (ok) {
                // the music app covered the screen: put back what was there before.
                // Android lets an app come back to the front from behind only with "顯示在其他應用程式上層";
                // without it, say how to come back instead of leaving him wondering.
                if (Settings.canDrawOverlays(ctx)) {
                    val back = if (fromFloat) navApp(ctx)?.let { ctx.packageManager.getLaunchIntentForPackage(it) }
                        else Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    try { back?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } catch (e: Exception) { }
                } else {
                    lastNote = "已在 ${label(ctx, pkg)} 開始播放，按返回鍵回到${ctx.getString(R.string.app_name)}"
                    DriveState.changed()
                    main.postDelayed({ if (lastNote.startsWith("已在 ")) { lastNote = ""; DriveState.changed() } }, 60_000)
                }
            }
        }, 6500)
    }

    fun next(ctx: Context) { controller(ctx)?.transportControls?.skipToNext() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_NEXT) }
    fun prev(ctx: Context) { controller(ctx)?.transportControls?.skipToPrevious() ?: key(ctx, KeyEvent.KEYCODE_MEDIA_PREVIOUS) }
}
