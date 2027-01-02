package tw.aliang.kaiche

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.osmdroid.util.GeoPoint
import tw.aliang.kaiche.core.LevelChoice
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var repo: DataRepo
    private lateinit var preview: Brain
    private val bg = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var onPermPage = false
    private val listener: () -> Unit = { if (!onPermPage) update() }

    // views of the main screen, built once and then only updated
    private var mainRoot: View? = null
    private lateinit var gpsTv: TextView
    private lateinit var permCard: LinearLayout
    private lateinit var speedTv: TextView
    private lateinit var placeTv: TextView
    private lateinit var limitTv: TextView
    private lateinit var levelCard: LinearLayout
    private lateinit var levelUp: TextView
    private lateinit var levelDown: TextView
    private lateinit var camCard: LinearLayout
    private lateinit var camTitle: TextView
    private lateinit var camSub: TextView
    private lateinit var map: GlanceMap
    private lateinit var mapNote: TextView
    private lateinit var roadTitle: TextView
    private lateinit var roadNote: TextView
    private lateinit var roadList: LinearLayout
    private lateinit var wxNote: TextView
    private lateinit var wxGrid: LinearLayout
    private lateinit var destTv: TextView
    private lateinit var musicTitle: TextView
    private lateinit var musicSub: TextView
    private lateinit var musicPlay: TextView
    private lateinit var runBtn: TextView
    private lateinit var spokenTv: TextView
    private var lastEvents: Any? = null
    private var lastCells: Any? = null
    private var follow = true

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ui = Ui(this); prefs = Prefs(this); repo = DataRepo.get(this)
        preview = Brain(repo, prefs, null)
        DriveService.channels(this)
        handle(intent)
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); handle(i) }

    private fun handle(i: Intent?) {
        if (i?.action == ACTION_START) { i.action = null; startDrive() }
    }

    override fun onResume() {
        super.onResume()
        DriveState.appVisible = true; DriveState.changed()
        DriveState.listen(listener)
        // the permission page shows by itself only the very first time; after that it is never in the way
        if (!prefs.bool("permShown", false)) { prefs.put("permShown", true); renderPerms() } else if (onPermPage) renderPerms() else showMain()
        if (::map.isInitialized) map.onResume()
        main.post(previewTick)
    }

    override fun onPause() {
        super.onPause()
        DriveState.appVisible = false; DriveState.changed(); DriveState.unlisten(listener)
        main.removeCallbacks(previewTick)
        if (::map.isInitialized) map.onPause()
    }

    /** Before the drive starts, the screen still shows weather, road and the map around the phone. */
    private var placeAt: Pair<Double, Double>? = null
    private var lastRed = false
    private val previewTick = object : Runnable {
        override fun run() {
            if (!DriveState.running) bg.execute {
                try {
                    if (repo.cameras.cameras.isEmpty()) repo.loadCameras()
                    repo.refreshIfOld()
                    val loc = lastKnown()
                    if (loc != null) {
                        DriveState.lat = loc.latitude; DriveState.lon = loc.longitude
                        DriveState.cams = repo.cameras.near(loc.latitude, loc.longitude, 3000.0)
                        // the place under the speed follows the phone before the drive too (not where the last drive ended)
                        val moved = placeAt?.let { tw.aliang.kaiche.core.Geo.dist(it.first, it.second, loc.latitude, loc.longitude) > 500 } ?: true
                        if (moved) {
                            val name = try {
                                @Suppress("DEPRECATION")
                                val a = android.location.Geocoder(this@MainActivity, java.util.Locale.TAIWAN).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
                                // on a 國道 / 省道 / 快速道路 the nearest address is often a lane beside it: county and town only
                                val onMain = repo.road.onMainRoad(loc.latitude, loc.longitude, null)
                                if (a == null) "" else listOfNotNull(a.adminArea, a.subAdminArea ?: a.locality, a.thoroughfare.takeIf { !onMain }).distinct().joinToString("")
                            } catch (e: Exception) { "" }
                            if (name.isNotEmpty()) { DriveState.place = name; placeAt = loc.latitude to loc.longitude; android.util.Log.i(DataRepo.TAG, "place $name (before the drive)") }
                        }
                    }
                    preview.run(loc?.latitude, loc?.longitude, null, 0, if (!hasLoc()) "沒有位置權限" else "還沒定位")
                } catch (e: Exception) { android.util.Log.w(DataRepo.TAG, "preview: $e") }
            }
            main.postDelayed(this, 30_000)
        }
    }

    private fun hasLoc() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Suppress("MissingPermission")
    private fun lastKnown(): android.location.Location? {
        if (!hasLoc()) return null
        val lm = getSystemService(LocationManager::class.java)
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, "fused")
            .mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }.maxByOrNull { it.time }
    }

    // ---------------- permissions ----------------
    /** [lose] says what does not work while it is off; nothing else stops working. */
    data class Perm(val id: String, val name: String, val why: String, val lose: String, val ok: Boolean, val go: () -> Unit)

    private fun perms(): List<Perm> {
        val loc = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val noti = if (Build.VERSION.SDK_INT >= 33) checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            else getSystemService(NotificationManager::class.java).areNotificationsEnabled()
        val bat = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        return listOf(
            Perm("loc", "位置（精確位置）", "知道你在哪、往哪開。選「僅在使用應用程式時允許」，並打開「使用精確位置」。",
                "沒開位置：不能報測速、前方路況和前方天氣", loc) {
                if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) || !prefs.bool("askedLoc", false)) {
                    prefs.put("askedLoc", true)
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 1)
                } else appInfo()
            },
            Perm("over", "顯示在其他應用程式上層", "讓懸浮小視窗能蓋在導航王上面。" +
                    (if (Build.VERSION.SDK_INT >= 30) "\n按「去開啟」後手機會列出所有 App：點「粗發啦！」，再打開開關。" else ""),
                "沒開懸浮視窗：開導航王時看不到懸浮小視窗，提醒只用聲音", Settings.canDrawOverlays(this)) {
                // Android 11 and later always open the list of all apps here, not this app's own switch
                if (Build.VERSION.SDK_INT >= 30) toast(this, "在清單裡點「粗發啦！」，再打開開關")
                go(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            },
            Perm("noti", "通知", "開車時通知列會顯示「陪駕中」，系統比較不會把它關掉。",
                "沒開通知：通知列看不到「陪駕中」和「結束陪駕」", noti) {
                if (Build.VERSION.SDK_INT >= 33 && !prefs.bool("askedNoti", false)) { prefs.put("askedNoti", true); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2) }
                else go(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            },
            Perm("music", "通知存取權", "用來顯示現在播的歌名。不開也能按播放、上一首、下一首。不會讀你的訊息內容。\n如果開關是灰色按不動：先按下面「應用程式資訊」，右上角「⋮」→「允許受限制的設定」，再回來按「去開啟」。",
                "沒開通知存取權：音樂照樣能播放、切歌，只是看不到歌名", Music.allowed(this)) {
                if (Build.VERSION.SDK_INT >= 30) go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                    .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, MusicListener::class.java).flattenToString()),
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                else go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            },
            Perm("bat", "電池用量：不限制", "避免手機省電時把 App 停掉，測速就不會漏報。",
                "沒開電池不限制：長時間開車時，手機省電可能把 App 停掉", bat) {
                @Suppress("BatteryLife")
                go(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        )
    }

    private fun go(i: Intent, fallback: Intent? = null) {
        try { startActivity(i) } catch (e: Exception) { try { if (fallback != null) startActivity(fallback) else appInfo() } catch (x: Exception) { appInfo() } }
    }

    private fun appInfo() { try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) } catch (e: Exception) { } }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (onPermPage) renderPerms() else update()
        if (rc == 3 && hasFine()) startDrive()
        main.post(previewTick)
    }

    private fun hasFine() = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun renderPerms() {
        onPermPage = true
        val list = perms()
        val left = list.count { !it.ok }
        val root = ui.v(18) {
            addView(ui.h {
                addView(ui.t("權限設定", 24f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.btn(if (left == 0) "完成" else "先跳過，直接用", if (left == 0) C.green else C.card2, if (left == 0) Color.BLACK else C.text) { closePerms() })
            })
            addView(ui.t("都可以不開，App 照樣能用；沒開的那一項功能會關掉，主畫面會寫是哪一項。每一項按「去開啟」會直接跳到手機的那個設定頁，開好回來會打勾。", 15f, C.sub).apply { setPadding(0, ui.dp(6), 0, ui.dp(6)) })
            for (p in list) addView(ui.card {
                addView(ui.h {
                    addView(ui.v {
                        layoutParams = ui.lp(0, -2, 1f)
                        addView(ui.t(p.name, 17f, bold = true))
                        addView(ui.t(p.why, 13f, C.sub))
                    })
                    addView(if (p.ok) ui.t("✓ 已開啟", 15f, C.green, true) else ui.btn("去開啟", C.blue, Color.WHITE) { p.go() })
                })
            })
            addView(ui.btn("應用程式資訊", C.card2) { appInfo() }.apply { layoutParams = ui.lp(top = 12) })
            addView(ui.btn(if (left == 0) "完成，開始用" else "還有 $left 項沒開，先用", if (left == 0) C.green else C.card2, if (left == 0) Color.BLACK else C.text) { closePerms() }
                .apply { layoutParams = ui.lp(top = 12) })
        }
        val sv = ScrollView(this).apply { addView(root); id = ID_PERM }
        mainRoot = null
        setContentView(sv)
        fitBars(this, sv)
    }

    private fun closePerms() { prefs.put("permShown", true); onPermPage = false; showMain() }

    // ---------------- main screen ----------------
    private fun kindColor(k: String) = when (k) { "事故", "封閉" -> C.red; "施工", "障礙物" -> C.orange; "車多" -> C.yellow; else -> C.blue }

    private fun showMain() {
        onPermPage = false
        if (mainRoot == null) buildMain()
        update()
    }

    private fun buildMain() {
        val root = ui.v(14) {
            addView(ui.h {
                addView(ui.t(getString(R.string.app_name), 22f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) })
                gpsTv = ui.t("", 13f, C.sub).apply { setPadding(0, 0, ui.dp(10), 0) }
                addView(gpsTv)
                addView(ui.btn("設定") { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) })
            })
            permCard = ui.card { }.also { addView(it) }

            // speed + limit
            addView(ui.card {
                addView(ui.h {
                    addView(ui.v {
                        layoutParams = ui.lp(0, -2, 1f)
                        addView(ui.h {
                            speedTv = ui.t("0", 56f, C.text, true); addView(speedTv)
                            addView(ui.t(" km/h", 18f, C.sub))
                        })
                        placeTv = ui.t("", 14f, C.sub); addView(placeTv)
                    })
                    limitTv = ui.t("—", 26f, Color.BLACK, true).apply {
                        gravity = Gravity.CENTER; background = ui.round(Color.WHITE, 999f, ui.dp(6), C.red)
                        layoutParams = ui.lp(ui.dp(76), ui.dp(76))
                    }
                    addView(limitTv)
                })
            })
            // 高架 / 平面 switch, only where both levels have cameras
            levelCard = ui.card {
                background = ui.round(C.card, 16f, ui.dp(2), C.blue)
                addView(ui.t("這裡有高架和平面道路，你在哪一層？", 15f, bold = true))
                addView(ui.t("選了就只報那一層的測速；離開這段路 3 分鐘後自動回到「兩層都報」。", 12f, C.sub))
                addView(ui.h {
                    setPadding(0, ui.dp(8), 0, 0)
                    levelUp = ui.btn("高架/國道上") { pickLevel(LevelChoice.UPPER) }.apply { layoutParams = ui.lp(0, -2, 1f, end = 8) }
                    levelDown = ui.btn("平面道路") { pickLevel(LevelChoice.LOWER) }.apply { layoutParams = ui.lp(0, -2, 1f) }
                    addView(levelUp); addView(levelDown)
                })
            }.also { addView(it) }
            // camera
            camCard = ui.card {
                camTitle = ui.t("", 20f, C.text, true); addView(camTitle)
                camSub = ui.t("", 14f, C.sub); addView(camSub)
            }.also { addView(it) }
            // map
            addView(ui.card {
                addView(ui.h {
                    addView(ui.t("地圖", 16f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) })
                    mapNote = ui.t("", 12f, C.sub); addView(mapNote)
                })
                val (box, m) = MapSetup.build(this@MainActivity, ui)
                map = m; addView(box)
                addView(ui.t("紅圈是測速照相（數字是限速），藍色箭頭是你。導航還是用導航王。", 12f, C.sub).apply { setPadding(0, ui.dp(6), 0, 0) })
            })
            // road
            addView(ui.card {
                addView(ui.h {
                    roadTitle = ui.t("", 16f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) }; addView(roadTitle)
                })
                roadNote = ui.t("", 12f, C.sub); addView(roadNote)
                roadList = ui.v(); addView(roadList)
            })
            // weather
            addView(ui.card {
                addView(ui.h {
                    addView(ui.t("天氣", 16f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) })
                    wxNote = ui.t("", 12f, C.sub); addView(wxNote)
                })
                wxGrid = ui.v(); addView(wxGrid)
                addView(ui.h {
                    setPadding(0, ui.dp(10), 0, 0)
                    destTv = ui.t("", 15f).apply { layoutParams = ui.lp(0, -2, 1f) }; addView(destTv)
                    addView(ui.btn("換目的地") { pickDest() })
                })
            })
            // music
            addView(ui.card {
                musicTitle = ui.t("", 16f, bold = true); addView(musicTitle)
                musicSub = ui.t("", 12f, C.sub); addView(musicSub)
                addView(ui.h {
                    setPadding(0, ui.dp(8), 0, 0)
                    addView(ui.btn("上一首") { Music.prev(this@MainActivity); later() }.apply { layoutParams = ui.lp(0, -2, 1f, end = 8) })
                    musicPlay = ui.btn("播放") { Music.toggle(this@MainActivity); later() }.apply { layoutParams = ui.lp(0, -2, 1f, end = 8) }
                    addView(musicPlay)
                    addView(ui.btn("下一首") { Music.next(this@MainActivity); later() }.apply { layoutParams = ui.lp(0, -2, 1f) })
                })
            })
            runBtn = ui.btn("開始陪駕", C.green, Color.parseColor("#0B1A10")) {
                if (DriveState.running) DriveService.stop(this@MainActivity) else startDrive()
                main.postDelayed({ update() }, 600)
            }.apply { textSize = 20f; setPadding(0, ui.dp(18), 0, ui.dp(18)) }
            spokenTv = ui.t("", 12f, C.sub).apply { setPadding(0, ui.dp(8), 0, ui.dp(8)) }
            addView(spokenTv)
        }
        val sv = ScrollView(this).apply { id = ID_SCROLL; addView(root) }
        // 開始陪駕 / 結束陪駕 stays at the bottom of the screen, always in the same place: it never moves while the
        // cards above it fill in, so a tap can't land on another button
        val outer = ui.v {
            setBackgroundColor(C.bg)
            addView(sv, ui.lp(-1, 0, 1f))
            addView(ui.v {
                setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(10))
                addView(runBtn, ui.lp())
            }, ui.lp())
        }
        mainRoot = sv
        lastEvents = null; lastCells = null
        setContentView(outer)
        fitBars(this, outer)
    }

    private fun pickLevel(c: LevelChoice) {
        val now = if (DriveState.level == c) LevelChoice.AUTO else c
        DriveService.instance?.setLevel(now) ?: run { DriveState.level = now }
        update()
    }

    private fun update() {
        if (mainRoot == null || onPermPage) return
        val s = DriveState
        gpsTv.text = when { !s.running -> "沒在陪駕"; s.hasFix -> "GPS 已定位"; else -> "GPS 定位中" }
        gpsTv.setTextColor(if (s.running && s.hasFix) C.green else C.sub)

        // what is off, and what that means; nothing here blocks the app
        val missing = perms().filter { !it.ok }
        permCard.removeAllViews()
        permCard.visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE
        if (missing.isNotEmpty()) {
            permCard.addView(ui.t("有 ${missing.size} 項權限沒開，其他功能照常", 14f, C.yellow, true))
            for (p in missing) permCard.addView(ui.h {
                setPadding(0, ui.dp(6), 0, 0)
                addView(ui.t("・" + p.lose, 13f, C.sub).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.btn("去開啟", C.card2, C.text) { p.go() }.apply { textSize = 13f; setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6)) })
            })
        }

        speedTv.text = "${s.speed}"
        speedTv.setTextColor(if (s.overspeed) C.red else C.text)
        if (s.overspeed != lastRed) { lastRed = s.overspeed; android.util.Log.i("KaicheUI", "speed ${s.speed} red=${s.overspeed}") }
        placeTv.text = s.place.ifEmpty { if (s.running) "找位置中…" else "按下面「開始陪駕」" }
        limitTv.text = if (s.limit > 0) "${s.limit}" else "—"

        val wasAsking = levelCard.visibility == View.VISIBLE
        levelCard.visibility = if (s.levelAsk) View.VISIBLE else View.GONE
        // a new question must be seen without scrolling: bring it into view the moment it appears
        if (s.levelAsk && !wasAsking) {
            // scroll once the card has its size, and again a moment later in case the map above it changed height
            val bring = Runnable {
                val sv = findViewById<View>(ID_SCROLL) as? ScrollView
                if (sv != null && levelCard.isShown) {
                    // measure on screen, so the result is right however far the page is scrolled and whatever padding the bars add
                    val c = IntArray(2); levelCard.getLocationOnScreen(c)
                    val v = IntArray(2); sv.getLocationOnScreen(v)
                    val visibleTop = v[1] + sv.paddingTop + ui.dp(8)
                    sv.smoothScrollTo(0, maxOf(0, sv.scrollY + c[1] - visibleTop))
                }
            }
            levelCard.post(bring); levelCard.postDelayed(bring, 450)
        }
        levelCard.postDelayed({ logLevelCard() }, 400); levelCard.postDelayed({ logLevelCard() }, 1200)
        for ((v, c) in listOf(levelUp to LevelChoice.UPPER, levelDown to LevelChoice.LOWER)) {
            val on = s.level == c
            v.background = ui.round(if (on) C.green else C.card2, 12f); v.setTextColor(if (on) Color.BLACK else C.text)
        }

        camCard.background = ui.round(C.card, 16f, if (s.camDist != null) ui.dp(2) else 0, C.orange)
        when {
            !hasFine() -> { camTitle.text = "測速照相"; camTitle.setTextColor(C.sub); camSub.text = "要開位置權限才能報測速" }
            !s.running -> { camTitle.text = "測速照相"; camTitle.setTextColor(C.sub); camSub.text = "開始陪駕後，快到測速時會報" }
            s.camDist != null -> { camTitle.text = "前方測速 ${s.camDist} 公尺"; camTitle.setTextColor(C.orange); camSub.text = listOf(s.camKind, s.nextCam).filter { it.isNotEmpty() }.joinToString("・") }
            else -> { camTitle.text = "附近沒有測速"; camTitle.setTextColor(C.sub); camSub.text = s.nextCam }
        }

        // map follows the car
        val la = s.lat; val lo = s.lon
        mapNote.text = when { la == null && !hasLoc() -> "沒有位置權限，先顯示大園"; la == null -> "還沒定位"; s.running -> "跟著你移動"; else -> "最後的位置" }
        if (la != null && lo != null && follow) map.controller.setCenter(GeoPoint(la, lo))
        map.invalidate()

        roadTitle.text = "前方路況（${prefs.aheadKm} 公里內）"
        roadNote.text = s.roadNote
        roadNote.visibility = if (s.roadNote.isEmpty()) View.GONE else View.VISIBLE
        if (lastEvents != s.events || roadList.childCount == 0) {
            lastEvents = s.events
            roadList.removeAllViews()
            if (s.events.isEmpty()) roadList.addView(ui.t(s.roadEmpty.ifEmpty { "開始陪駕後顯示" }, 14f, C.sub).apply { setPadding(0, ui.dp(6), 0, 0) })
            for (e in s.events) roadList.addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                gravity = Gravity.TOP
                addView(ui.t(e.kind, 13f, Color.BLACK, true).apply { setPadding(ui.dp(8), ui.dp(3), ui.dp(8), ui.dp(3)); background = ui.round(kindColor(e.kind), 8f) })
                addView(ui.v {
                    setPadding(ui.dp(8), 0, 0, 0)
                    addView(ui.t(e.line, 14f))
                    if (e.detail.isNotEmpty()) addView(ui.t(e.detail, 12f, C.sub))
                })
            })
        } else if (s.events.isEmpty()) (roadList.getChildAt(0) as? TextView)?.text = s.roadEmpty.ifEmpty { "開始陪駕後顯示" }

        wxNote.text = s.weatherNote
        if (lastCells != s.weatherCells || wxGrid.childCount == 0) {
            lastCells = s.weatherCells
            wxGrid.removeAllViews()
            val cells = s.weatherCells.ifEmpty { listOf("天氣" to "讀取中…") }
            for (row in cells.chunked(2)) wxGrid.addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                for ((label, value) in row) addView(ui.v(10) {
                    background = ui.round(C.card2, 12f)
                    // a cell alone on the last row sizes to its own text (filling a row that has no other cell made it 1 px tall)
                    layoutParams = ui.lp(0, if (row.size == 1) -2 else -1, 1f, end = 8)
                    addView(ui.t(label, 12f, C.sub)); addView(ui.t(value, 16f, bold = true))
                })
                if (row.size == 1) addView(ui.v { layoutParams = ui.lp(0, 0, 1f, end = 8) })
            })
        }
        destTv.text = "目的地：" + (prefs.dest()?.substringAfter("|") ?: "沒選（看家和前方）")

        val m = s.music ?: Music.info(this)
        musicTitle.text = when {
            m != null && m.title.isNotEmpty() -> m.title + (if (m.artist.isNotEmpty()) "・${m.artist}" else "")
            Music.isPlaying(this) -> "正在播放"
            else -> "沒有在播音樂"
        }
        val app = prefs.musicApp.let { if (it.isEmpty()) Music.installed(this).firstOrNull()?.second else Music.label(this, it) }
        musicSub.text = listOfNotNull(Music.lastNote.ifEmpty { null },
            m?.app ?: app?.let { "按「播放」會播 $it" },
            if (!Music.allowed(this)) "（開「通知存取權」才看得到歌名）" else null).joinToString("  ")
        musicPlay.text = if (m?.playing == true || Music.isPlaying(this)) "暫停" else "播放"

        runBtn.text = if (s.running) "結束陪駕" else "開始陪駕"
        runBtn.background = ui.round(if (s.running) Color.parseColor("#2A1416") else C.green, 12f)
        runBtn.setTextColor(if (s.running) Color.parseColor("#FF9CA0") else Color.parseColor("#0B1A10"))
        spokenTv.text = if (s.lastSpoken.isNotEmpty()) "剛剛報：${s.lastSpoken}" else ""
    }

    private fun later() { main.postDelayed({ DriveState.music = Music.info(this); update() }, 800) }

    private fun pickDest() {
        val ds = prefs.dests
        val names = (listOf("不選（只看家和前方）") + ds.map { it.substringAfter("|") }).toTypedArray()
        AlertDialog.Builder(this).setTitle("這趟去哪裡").setSingleChoiceItems(names, prefs.destSel + 1) { d, i ->
            prefs.destSel = i - 1; d.dismiss()
            bg.execute { repo.refreshWeather(force = true); DriveService.instance?.reload() ?: main.post(previewTick) }
            update()
        }.setNegativeButton("新增地點") { _, _ -> startActivity(Intent(this, SettingsActivity::class.java).putExtra("tab", 1)) }.show()
    }

    private fun startDrive() {
        if (!hasFine()) {
            AlertDialog.Builder(this).setTitle("要用位置才能陪駕")
                .setMessage("報測速、前方路況和前方天氣都要知道你在哪裡、往哪開。音樂和家、目的地的天氣不用位置也能用。")
                .setPositiveButton("開位置權限") { _, _ ->
                    if (shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) || !prefs.bool("askedLoc", false)) {
                        prefs.put("askedLoc", true)
                        requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION), 3)
                    } else appInfo()
                }.setNegativeButton("先不要", null).show()
            return
        }
        DriveService.start(this)
        main.postDelayed({ update() }, 500)
    }

    private var lastLevelLog = ""
    /** Where the 高架/平面 buttons are on screen, for the hands-on test (the moving map keeps the screen from ever being still). */
    private fun logLevelCard() {
        val t = if (levelCard.isShown && levelUp.width > 0) {
            val a = IntArray(2); val b = IntArray(2); levelUp.getLocationOnScreen(a); levelDown.getLocationOnScreen(b)
            val c = IntArray(2); levelCard.getLocationOnScreen(c)
            val sv = findViewById<View>(ID_SCROLL); val v = IntArray(2); sv?.getLocationOnScreen(v)
            "level up=${a[0] + levelUp.width / 2},${a[1] + levelUp.height / 2} down=${b[0] + levelDown.width / 2},${b[1] + levelDown.height / 2} top=${c[1]} viewTop=${v[1] + (sv?.paddingTop ?: 0)}"
        } else "level none"
        if (t != lastLevelLog) { lastLevelLog = t; android.util.Log.i("KaicheUI", "main $t") }
    }

    override fun onDestroy() { super.onDestroy(); bg.shutdownNow(); if (::map.isInitialized) map.onDetach() }

    companion object {
        const val ACTION_START = "tw.aliang.kaiche.START"
        const val ID_SCROLL = 0x7f0a1234
        const val ID_PERM = 0x7f0a1235
    }
}
