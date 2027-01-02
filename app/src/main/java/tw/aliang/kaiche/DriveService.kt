package tw.aliang.kaiche

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import android.provider.Settings
import android.util.Log
import tw.aliang.kaiche.core.*
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class DriveService : Service(), LocationListener {
    private lateinit var prefs: Prefs
    private lateinit var repo: DataRepo
    private lateinit var speaker: Speaker
    private var overlay: Overlay? = null
    private var exec = Executors.newScheduledThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private var alerter: CameraAlerter? = null
    private lateinit var brain: Brain
    private var last: Location? = null
    private val hist = ArrayDeque<Location>()
    private val recent = ArrayDeque<Double>()   // last 3 speeds, averaged so one jumpy reading doesn't show
    private var headingDeg: Double? = null
    private var lastGeo = 0L
    private var lastCams = 0L
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this); repo = DataRepo.get(this); speaker = Speaker(this)
        brain = Brain(repo, prefs) { t, kind -> speaker.say(t); showAlert(t, kind, 8000) }
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopEverything(); return START_NOT_STICKY }
        if (DriveState.running) { overlay?.refresh(); return START_STICKY }
        if (!startFg()) { stopSelf(); return START_NOT_STICKY }
        if (exec.isShutdown) exec = Executors.newScheduledThreadPool(3)
        DriveState.running = true
        speaker.start()
        if (prefs.floatOn && Settings.canDrawOverlays(this)) { overlay = Overlay(this).also { it.show() } }
        exec.execute {
            try { repo.loadCameras() } catch (e: Exception) { Log.e(DataRepo.TAG, "cameras", e) }
            alerter = newAlerter()
            repo.weeklyCameraUpdate(); alerter = newAlerter()
        }
        // every minute, but the data itself is fetched only when older than the 多久更新一次 setting
        exec.scheduleWithFixedDelay({ if (System.currentTimeMillis() - repo.roadUpdated >= prefs.refreshMin * 60_000L - 5000) repo.refreshRoad(); evaluate() }, 2, 60, TimeUnit.SECONDS)
        exec.scheduleWithFixedDelay({ repo.refreshWeather(); evaluate() }, 4, maxOf(10, prefs.refreshMin).toLong() * 60, TimeUnit.SECONDS)
        exec.scheduleWithFixedDelay({ evaluate() }, 15, 10, TimeUnit.SECONDS)
        main.post(musicTick)
        startGps()
        try {
            wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "kaiche:drive").apply { acquire(12 * 3600_000L) }
        } catch (e: Exception) { }
        DriveState.changed()
        return START_STICKY
    }

    private fun startFg(): Boolean {
        val n = notification("陪駕中", "測速、路況、天氣提醒都開著")
        return try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION) else startForeground(1, n)
            true
        } catch (e: Exception) {
            Log.w(DataRepo.TAG, "cannot start in background: $e")
            postTapToStart(this)
            false
        }
    }

    private fun notification(title: String, text: String): Notification {
        channels(this)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getBroadcast(this, 1, Intent(this, ActionReceiver::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CH_RUN)
            .setSmallIcon(R.drawable.ic_stat_app).setContentTitle(title).setContentText(text)
            .setOngoing(true).setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "結束陪駕", stop).build())
            .build()
    }

    private fun startGps() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            DriveState.place = "沒有位置權限"; return
        }
        val lm = getSystemService(LocationManager::class.java)
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this, Looper.getMainLooper())
        } catch (e: Exception) { Log.e(DataRepo.TAG, "gps", e); DriveState.place = "GPS 沒有開" }
    }

    override fun onLocationChanged(loc: Location) {
        // Without a GPS speed, average over the last few seconds so one jumpy fix doesn't read as speeding.
        hist.addLast(loc); while (hist.size > 5) hist.removeFirst()
        val calc = if (hist.size >= 2) { val a = hist.first(); val dt = (loc.time - a.time) / 1000.0
            if (dt in 1.0..20.0) a.distanceTo(loc) / dt * 3.6 else null } else null
        var raw = if (loc.hasSpeed() && loc.speed > 0.3f) loc.speed * 3.6 else (calc ?: 0.0)
        // A car can't do 250 km/h; a reading like that is a GPS jump, so keep the last good one.
        if (raw > 250) raw = recent.lastOrNull() ?: 0.0
        recent.addLast(raw); while (recent.size > 3) recent.removeFirst()
        val speedKmh = recent.average()
        android.util.Log.d("Kaiche", "SPD " + speedKmh.toInt() + if (loc.hasSpeed()) " gps" else " calc")
        val prev = last
        if (loc.hasBearing() && loc.speed > 1.5f) headingDeg = loc.bearing.toDouble()
        else if (prev != null && prev.distanceTo(loc) > 8) headingDeg = Geo.bearing(prev.latitude, prev.longitude, loc.latitude, loc.longitude)
        if (prev == null || prev.distanceTo(loc) > 3 || loc.hasBearing()) last = loc
        // the first position of a drive: fill in road news and weather now instead of at the next 10-second round
        if (prev == null && !exec.isShutdown) try { exec.execute { evaluate() } } catch (e: Exception) { }
        DriveState.hasFix = true
        DriveState.speed = Math.round(speedKmh).toInt()
        DriveState.heading = headingDeg
        val h = headingDeg
        val al = alerter
        if (h != null && al != null) {
            for (a in al.update(loc.latitude, loc.longitude, h, speedKmh, SystemClock.elapsedRealtime())) {
                val c = when (a) { is Alert.CameraFirst -> a.c; is Alert.CameraSecond -> a.c; else -> al.current }
                if (c != null) Log.i(DataRepo.TAG, "CAMALERT ${a.javaClass.simpleName} cam=${c.cam.lat},${c.cam.lon} limit=${c.cam.limit} dist=${(al.current?.takeIf { it.cam.id == c.cam.id }?.distM ?: c.distM).toInt()} said=${c.distM.toInt()} car=${loc.latitude},${loc.longitude} speed=${speedKmh.toInt()}")
                when (a) {
                    is Alert.CameraFirst, is Alert.CameraSecond -> { speaker.say(a.speech); showAlert(a.speech, "camera", 8000) }
                    is Alert.Overspeed -> { speaker.say(a.speech, urgent = true); showAlert(a.speech, "over", 6000) }
                }
            }
            val cur = al.current
            val f = cur?.let { prefs.first(it.cam.road) } ?: 0
            val nx = al.next
            DriveState.nextCam = if (nx != null) "下一支在 ${fmtKm(nx.distM)} 後" else "前方 5 公里內沒有其他測速"
            // the first alert is said a little before the set distance (the car moves on before the next GPS fix):
            // show the camera on the screen from that moment too, not a second later
            if (cur != null && cur.distM <= f + speedKmh / 3.6 * 3) {
                DriveState.camDist = cur.distM.toInt(); DriveState.limit = cur.cam.limit
                DriveState.camKind = listOfNotNull(
                    if (cur.cam.limit > 0) "限速 ${cur.cam.limit}" else "限速不明",
                    if (cur.cam.heading == null) "雙向" else "同方向",
                    Level.word(cur.cam).takeIf { al.levelAsk && it.isNotEmpty() }).joinToString("・")
                DriveState.overspeed = al.overNow
            } else { DriveState.camDist = null; DriveState.overspeed = false; if (cur == null) DriveState.limit = 0 }
            if (DriveState.levelAsk != al.levelAsk) Log.i(DataRepo.TAG, "level ask=${al.levelAsk}")
            DriveState.levelAsk = al.levelAsk
            if (DriveState.level != al.level) DriveState.level = al.level   // went back to 自動 after leaving the two-level road
        }
        DriveState.lat = loc.latitude; DriveState.lon = loc.longitude
        if (SystemClock.elapsedRealtime() - lastCams > 5000) {
            lastCams = SystemClock.elapsedRealtime()
            DriveState.cams = repo.cameras.near(loc.latitude, loc.longitude, 3000.0)
        }
        if (SystemClock.elapsedRealtime() - lastGeo > 60_000) { lastGeo = SystemClock.elapsedRealtime(); exec.execute { geocode(loc) } }
        // the direction follows every fix; the place name comes about once a minute
        if (placeName.isNotEmpty()) DriveState.place = listOf(dirWord(headingDeg), placeName).filter { it.isNotEmpty() }.joinToString("・")
        DriveState.changed(); overlay?.refresh()
    }

    @Volatile private var placeName = ""
    private fun dirWord(h: Double?): String {
        if (h == null) return ""
        val w = arrayOf("北向", "東北向", "東向", "東南向", "南向", "西南向", "西向", "西北向")
        return w[(((h + 22.5) % 360) / 45).toInt()]
    }

    private fun geocode(loc: Location) {
        val name = try {
            @Suppress("DEPRECATION")
            val a = Geocoder(this, Locale.TAIWAN).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
            // on a 國道 / 省道 / 快速道路 the nearest address is often a lane beside it, which would mislead: county and town only
            val onMain = repo.road.onMainRoad(loc.latitude, loc.longitude, headingDeg)
            if (a == null) "" else listOfNotNull(a.adminArea, a.subAdminArea ?: a.locality, a.thoroughfare.takeIf { !onMain }).distinct().joinToString("")
        } catch (e: Exception) { "" }
        if (name.isNotEmpty()) placeName = name
        DriveState.place = listOf(dirWord(headingDeg), placeName).filter { it.isNotEmpty() }.joinToString("・")
        Log.i(DataRepo.TAG, "place ${DriveState.place} at ${"%.5f".format(loc.latitude)},${"%.5f".format(loc.longitude)}")
        DriveState.changed()
    }

    private fun showAlert(text: String, kind: String, ms: Long) {
        DriveState.alert = text; DriveState.alertKind = kind
        DriveState.alertUntil = SystemClock.elapsedRealtime() + ms
        DriveState.lastSpoken = text
        main.post { overlay?.refresh() }
    }

    private fun fmtKm(m: Double) = if (m >= 1000) String.format(Locale.TAIWAN, "%.1f 公里", m / 1000) else "${(m / 10).toInt() * 10} 公尺"

    /** Road events, congestion and weather for the current position. Runs every 10 s. */
    private fun evaluate() {
        val loc = last
        val note = if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) "沒有位置權限" else "GPS 定位中"
        brain.run(loc?.latitude, loc?.longitude, headingDeg, DriveState.speed, note)
        android.util.Log.i("KaicheUI", "brain fix=${if (loc != null) 1 else 0}")
        main.post { overlay?.refresh() }
    }

    /** The driver's answer to "高架上 or 平面": only cameras on that level are announced. */
    fun setLevel(c: LevelChoice) {
        DriveState.level = c; alerter?.level = c
        DriveState.changed(); overlay?.refresh()
    }

    /** Swiping the app away from the recent apps list = "I'm done": stop and take the floating window away too. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (prefs.swipeStops) stopEverything()
        super.onTaskRemoved(rootIntent)
    }

    private val musicTick = object : Runnable {
        override fun run() {
            DriveState.music = Music.info(this@DriveService)
            DriveState.changed(); overlay?.refresh()
            if (DriveState.running) main.postDelayed(this, 2000)
        }
    }

    /** Called when settings change while driving. */
    private fun newAlerter() = CameraAlerter(repo.cameras, prefs.alertSettings()).also {
        it.level = DriveState.level
        it.road = { la, lo, h, len -> repo.road.pathAhead(la, lo, h, len) }
        // on the test emulator only (a debug switch it sets): write how each nearby camera is judged
        if (TestHooks.prop("camdebug") == "1") it.debug = { line -> Log.d(DataRepo.TAG, "CAMDBG $line") }
    }

    fun reload() {
        alerter = newAlerter()
        if (prefs.floatOn && Settings.canDrawOverlays(this)) { if (overlay == null) overlay = Overlay(this).also { it.show() } else overlay?.rebuild() }
        else { overlay?.hide(); overlay = null }
        exec.execute { evaluate() }
    }

    fun stopEverything() {
        DriveState.running = false
        last = null
        try { getSystemService(LocationManager::class.java).removeUpdates(this) } catch (e: Exception) { }
        exec.shutdownNow()
        main.removeCallbacksAndMessages(null)
        overlay?.hide(); overlay = null
        speaker.stop()
        try { wake?.release() } catch (e: Exception) { }
        DriveState.camDist = null; DriveState.alert = null; DriveState.events = emptyList()
        DriveState.levelAsk = false; DriveState.level = LevelChoice.AUTO; DriveState.speed = 0; DriveState.overspeed = false; DriveState.hasFix = false
        DriveState.changed()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (DriveState.running) stopEverything()
        instance = null
        super.onDestroy()
    }

    @Deprecated("old") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    override fun onProviderEnabled(p: String) {}
    override fun onProviderDisabled(p: String) { DriveState.place = "GPS 被關掉了"; DriveState.changed() }

    companion object {
        const val ACTION_STOP = "tw.aliang.kaiche.STOP"
        const val CH_RUN = "run"; const val CH_TAP = "tap"
        var instance: DriveService? = null

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_RUN, "陪駕中", NotificationManager.IMPORTANCE_LOW))
            nm.createNotificationChannel(NotificationChannel(CH_TAP, "開始陪駕", NotificationManager.IMPORTANCE_HIGH))
        }

        fun start(ctx: Context) {
            val i = Intent(ctx, DriveService::class.java)
            try { ctx.startForegroundService(i) } catch (e: Exception) { Log.w(DataRepo.TAG, "start: $e"); postTapToStart(ctx) }
        }

        fun stop(ctx: Context) { instance?.stopEverything() ?: ctx.stopService(Intent(ctx, DriveService::class.java)) }

        /** Fallback when Android does not let us start by ourselves (e.g. from Bluetooth in the background). */
        fun postTapToStart(ctx: Context) {
            channels(ctx)
            val pi = PendingIntent.getActivity(ctx, 2, Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_START)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, CH_TAP).setSmallIcon(R.drawable.ic_stat_app)
                .setContentTitle("點一下開始陪駕").setContentText("連上車上藍牙了").setAutoCancel(true).setContentIntent(pi).build()
            try { ctx.getSystemService(NotificationManager::class.java).notify(2, n) } catch (e: Exception) { }
        }
    }
}
