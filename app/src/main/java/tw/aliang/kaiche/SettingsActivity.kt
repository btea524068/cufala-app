package tw.aliang.kaiche

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.*
import tw.aliang.kaiche.core.EventKind
import tw.aliang.kaiche.core.RoadType
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private var tab = 0
    private val bg = Executors.newSingleThreadExecutor()

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        ui = Ui(this); prefs = Prefs(this)
        tab = intent.getIntExtra("tab", 0)
        render()
    }

    private var placesAtStart = ""
    private fun places() = prefs.home + ";" + prefs.dests.joinToString(",") + ";" + prefs.destSel
    override fun onResume() { super.onResume(); DriveState.screenShown(); placesAtStart = places() }
    override fun onPause() {
        super.onPause(); DriveState.screenHidden(); DriveService.instance?.reload()
        // home or a destination changed: get their forecasts now, not at the next scheduled update
        if (places() != placesAtStart) { placesAtStart = places(); val r = DataRepo.get(this); Thread { r.refreshWeather(force = true) }.start() }
    }

    private fun render() {
        val root = ui.v(16) {
            addView(ui.h {
                addView(ui.t("設定", 24f, bold = true).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.btn("完成") { finish() })
            })
            addView(ui.choice(listOf("提醒", "路況與天氣", "資料金鑰"), tab) { tab = it; render() })
            when (tab) { 0 -> alerts(this); 1 -> roadWeather(this); else -> keys(this) }
        }
        val y = (findViewById<ScrollView?>(0x7f0a2001))?.scrollY ?: 0
        val sv = ScrollView(this).apply { id = 0x7f0a2001; addView(root); post { scrollTo(0, y) } }
        setContentView(sv)
        fitBars(this, sv)
    }

    private fun section(l: LinearLayout, title: String, block: LinearLayout.() -> Unit) {
        l.addView(ui.card { addView(ui.t(title, 17f, bold = true)); block() })
    }

    // ---------- 提醒 ----------
    private fun alerts(l: LinearLayout) {
        section(l, "測速提醒距離") {
            addView(ui.h {
                addView(ui.t("", 14f).apply { layoutParams = ui.lp(0, -2, 1.2f) })
                addView(ui.t("第一次", 14f, C.sub).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.t("第二次", 14f, C.sub).apply { layoutParams = ui.lp(0, -2, 1f) })
            })
            for ((t, name) in listOf(RoadType.FREEWAY to "國道", RoadType.EXPRESSWAY to "快速道路", RoadType.GENERAL to "一般道路")) addView(ui.h {
                setPadding(0, ui.dp(6), 0, 0)
                addView(ui.t(name, 16f).apply { layoutParams = ui.lp(0, -2, 1.2f) })
                addView(ui.num(prefs.first(t)) { prefs.put("first_$t", it.coerceIn(100, 3000)) }.apply { layoutParams = ui.lp(0, -2, 1f, end = 8) })
                addView(ui.num(prefs.second(t)) { prefs.put("second_$t", it.coerceIn(0, 1000)) }.apply { layoutParams = ui.lp(0, -2, 1f) })
            })
            addView(ui.t("單位：公尺。第二次填 0 就不報第二次。", 13f, C.sub).apply { setPadding(0, ui.dp(6), 0, 0) })
            addView(ui.h {
                setPadding(0, ui.dp(10), 0, 0)
                addView(ui.t("超過限速幾 km/h 才報超速", 15f).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.num(prefs.overKmh) { prefs.put("over", it.coerceIn(0, 50)) }.apply { layoutParams = ui.lp(ui.dp(80), -2) })
            })
            addView(ui.sw("只報跟我同方向的測速", prefs.sameDir) { prefs.put("sameDir", it) })
            addView(ui.sw("車速很慢（低於 20 km/h）時不報", prefs.slowMute) { prefs.put("slowMute", it) })
        }
        section(l, "提醒方式") {
            addView(ui.sw("語音", prefs.voice) { prefs.put("voice", it) })
            addView(ui.sw("叮咚聲", prefs.beep) { prefs.put("beep", it) })
            addView(ui.sw("震動", prefs.vibrate) { prefs.put("vibrate", it) })
            addView(ui.sw("懸浮小視窗", prefs.floatOn) { prefs.put("float", it) })
            addView(ui.seek("語音音量", prefs.voiceVol, 100, "%") { prefs.put("voiceVol", it) })
            addView(ui.sw("講話時音樂先調小聲", prefs.duck, "報完會自動調回來。調小多少是手機系統決定的（大約一半以下），App 不能指定百分比。") { prefs.put("duck", it) })
        }
        section(l, "音樂") {
            val apps = Music.installed(this@SettingsActivity)
            val opts = listOf("" to "上次播的那個") + apps
            addView(ui.t("沒有在播歌時按「播放」，要打開哪個 App：", 15f).apply { setPadding(0, ui.dp(8), 0, 0) })
            val cur = maxOf(0, opts.indexOfFirst { it.first == prefs.musicApp })
            val names = opts.map { it.second }
            addView(ui.btn("音樂 App：" + names[cur], C.card2) {
                AlertDialog.Builder(this@SettingsActivity).setTitle("音樂 App").setSingleChoiceItems(names.toTypedArray(), cur) { d, i ->
                    prefs.musicApp = opts[i].first; d.dismiss(); render()
                }.show()
            }.apply { layoutParams = ui.lp(top = 6) })
            if (apps.isEmpty()) addView(ui.t("手機裡沒找到 YouTube Music、Spotify、KKBOX 等音樂 App。", 13f, C.sub))
            addView(ui.t("會先試著繼續播上次的歌；沒反應才打開上面選的 App 自動按播放。從懸浮小視窗按的，播起來後會自動回到導航王。", 13f, C.sub))
            addView(ui.sw("懸浮小視窗顯示音樂按鈕", prefs.bool("floatMusic", true)) { prefs.put("floatMusic", it) })
        }
        section(l, "結束") {
            addView(ui.sw("從「最近使用的應用程式」把 App 滑掉，就結束陪駕", prefs.swipeStops,
                "懸浮小視窗、語音提醒會一起關掉。也可以按小視窗右上角的「✕」或通知列的「結束陪駕」。") { prefs.put("swipeStops", it) })
        }
        section(l, "懸浮小視窗") {
            addView(ui.t("大小", 15f).apply { setPadding(0, ui.dp(8), 0, 0) })
            addView(ui.choice(listOf("小", "中", "大"), prefs.floatSize) { prefs.put("floatSize", it) })
            addView(ui.seek("透明度", prefs.floatAlpha, 70, "%") { prefs.put("floatAlpha", it) })
            addView(ui.t("用手指拖到哪就停在哪。點一下縮成小圓泡泡，長按回到主畫面，右上角「✕」結束陪駕。", 13f, C.sub))
        }
    }

    // ---------- 路況與天氣 ----------
    private val counties = listOf("基隆市", "臺北市", "新北市", "桃園市", "新竹市", "新竹縣", "苗栗縣", "臺中市", "彰化縣", "南投縣", "雲林縣",
        "嘉義市", "嘉義縣", "臺南市", "高雄市", "屏東縣", "宜蘭縣", "花蓮縣", "臺東縣", "澎湖縣", "金門縣", "連江縣")

    private fun roadWeather(l: LinearLayout) {
        section(l, "前方路況") {
            addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                addView(ui.t("看前方幾公里", 15f).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.num(prefs.aheadKm) { prefs.put("aheadKm", it.coerceIn(1, 50)) }.apply { layoutParams = ui.lp(ui.dp(80), -2) })
                addView(ui.t(" 公里", 15f))
            })
            addView(ui.t("道路", 15f, C.sub).apply { setPadding(0, ui.dp(10), 0, 0) })
            addView(ui.sw("國道", prefs.roadFreeway) { prefs.put("road_freeway", it) })
            addView(ui.sw("省道", prefs.roadHighway) { prefs.put("road_highway", it) })
            addView(ui.sw("快速道路", prefs.roadExpress) { prefs.put("road_express", it) })
            addView(ui.sw("縣道・市區道路", false, "縣道和市區道路的資料比較少，這版先不報。") { }.apply { isEnabled = false; getChildAt(0).isEnabled = false })
            addView(ui.t("要報的事", 15f, C.sub).apply { setPadding(0, ui.dp(10), 0, 0) })
            for ((k, n) in listOf(EventKind.ACCIDENT to "事故", EventKind.WORK to "施工", EventKind.CLOSURE to "封閉・改道", EventKind.OBSTACLE to "障礙物・故障車", EventKind.JAM to "塞車"))
                addView(ui.sw(n, prefs.ev(k)) { prefs.put("ev_$k", it) })
            addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                addView(ui.t("車速低於多少算塞車", 15f).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.num(prefs.jamKmh) { prefs.put("jamKmh", it.coerceIn(5, 100)) }.apply { layoutParams = ui.lp(ui.dp(80), -2) })
                addView(ui.t(" km/h", 15f))
            })
        }
        section(l, "天氣") {
            addView(ui.sw("前方下雨", prefs.wRain) { prefs.put("w_rain", it) })
            addView(ui.sw("前方起霧", prefs.wFog) { prefs.put("w_fog", it) })
            addView(ui.sw("大雨・豪雨特報", prefs.wHeavy) { prefs.put("w_heavy", it) })
            addView(ui.sw("強風・低溫特報", prefs.wWindCold) { prefs.put("w_windcold", it) })
        }
        section(l, "家") {
            val home = prefs.home
            addView(placeRow(home.substringBefore("|"), home.substringAfter("|")) { c, n -> prefs.home = "$c|$n" })
        }
        section(l, "目的地") {
            addView(ui.t("導航王不會把目的地告訴別的 App，所以出門前在主畫面「換目的地」選一下；不選就只看家和前方。天氣看的是那個縣市的預報。", 13f, C.sub))
            prefs.dests.forEachIndexed { i, d ->
                addView(ui.h {
                    setPadding(0, ui.dp(8), 0, 0)
                    addView(ui.t((if (i == prefs.destSel) "● " else "") + d.substringAfter("|") + "（" + d.substringBefore("|") + "）", 16f).apply { layoutParams = ui.lp(0, -2, 1f) })
                    addView(ui.btn("刪除") {
                        val l2 = prefs.dests.toMutableList(); l2.removeAt(i); prefs.dests = l2
                        if (prefs.destSel == i) prefs.destSel = -1 else if (prefs.destSel > i) prefs.destSel = prefs.destSel - 1
                        render()
                    })
                })
            }
            addView(ui.btn("＋新增地點") { addPlace() }.apply { layoutParams = ui.lp(top = 10) })
        }
        section(l, "多久更新一次") {
            addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                addView(ui.t("路況和天氣每", 15f))
                addView(ui.num(prefs.refreshMin) { prefs.put("refreshMin", it.coerceIn(2, 60)) }.apply { layoutParams = ui.lp(ui.dp(70), -2) })
                addView(ui.t(" 分鐘更新（天氣最快 10 分鐘）", 15f))
            })
        }
        section(l, "自動開始") {
            addView(ui.sw("連上車上藍牙就開始", prefs.autoBt) { prefs.put("autoBt", it) })
            val names = prefs.str("btNames")
            addView(ui.h {
                setPadding(0, ui.dp(8), 0, 0)
                addView(ui.t("車上藍牙：" + names.ifEmpty { "還沒選" }, 15f).apply { layoutParams = ui.lp(0, -2, 1f) })
                addView(ui.btn("選擇裝置") { pickBt() })
            })
            addView(ui.sw("藍牙斷了就停止", prefs.btStop) { prefs.put("btStop", it) })
            addView(ui.t("如果手機不讓它自己開始，會跳一個通知「點一下開始陪駕」，點一下就好。", 13f, C.sub))
        }
    }

    private fun placeRow(county: String, name: String, save: (String, String) -> Unit) = ui.v {
        val sp = Spinner(this@SettingsActivity).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, counties)
            setSelection(maxOf(0, counties.indexOf(county.replace("台", "臺"))))
            background = ui.round(C.card2, 10f)
        }
        var n = name
        sp.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: android.view.View?, pos: Int, id: Long) { (v as? TextView)?.setTextColor(C.text); save(counties[pos], n) }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }
        addView(sp.apply { layoutParams = ui.lp(top = 8) })
        addView(ui.edit(name, "地名，例如 大園區") { n = it; save(counties[sp.selectedItemPosition], it) })
    }

    private fun addPlace() {
        var c = "彰化縣"; var n = ""
        val box = placeRow(c, n) { cc, nn -> c = cc; n = nn }
        box.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0)
        AlertDialog.Builder(this).setTitle("新增地點").setView(box)
            .setPositiveButton("加入") { _, _ ->
                val name = n.trim().ifEmpty { c }
                prefs.dests = prefs.dests + "$c|$name"; render()
            }.setNegativeButton("取消", null).show()
    }

    private fun pickBt() {
        TestHooks.fakeBonded?.let { fake -> chooseBt(fake.map { it.first }.toTypedArray(), fake.map { it.second }); return }
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 9); return
        }
        val bonded = try { getSystemService(BluetoothManager::class.java).adapter?.bondedDevices?.toList() ?: emptyList() } catch (e: SecurityException) { emptyList() }
        if (bonded.isEmpty()) { toast(this, "找不到配對過的藍牙裝置，先把手機跟車子配對"); return }
        val names = bonded.map { (try { it.name } catch (e: SecurityException) { null }) ?: it.address }.toTypedArray()
        chooseBt(names, bonded.map { it.address })
    }

    private fun chooseBt(names: Array<String>, addrs: List<String>) {
        val chosen = BooleanArray(addrs.size) { addrs[it] in prefs.btDevices }
        AlertDialog.Builder(this).setTitle("哪個是車上的藍牙？").setMultiChoiceItems(names, chosen) { _, i, b -> chosen[i] = b }
            .setPositiveButton("好") { _, _ ->
                prefs.btDevices = addrs.filterIndexed { i, _ -> chosen[i] }.toSet()
                prefs.put("btNames", names.filterIndexed { i, _ -> chosen[i] }.joinToString("、"))
                render()
            }.setNegativeButton("取消", null).show()
    }

    override fun onRequestPermissionsResult(rc: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(rc, p, r)
        if (rc == 9 && r.firstOrNull() == PackageManager.PERMISSION_GRANTED) pickBt()
        else if (rc == 9) toast(this, "要允許「附近的裝置」才能看到車上藍牙")
    }

    // ---------- 資料金鑰 ----------
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** Pasting a key checks it by itself 1.5 seconds after the last change, so there is always a clear ✓ or ✗. */
    private fun autoTest(st: TextView, ready: () -> Boolean, test: () -> KeyTest): Runnable {
        val r = Runnable { if (ready()) runTest(st, test) else { st.text = ""; } }
        return r
    }

    private fun runTest(st: TextView, test: () -> KeyTest) {
        st.text = "檢查中…"; st.setTextColor(C.sub)
        bg.execute { val r = test(); runOnUiThread { st.text = r.msg; st.setTextColor(if (r.ok) C.green else C.red) } }
    }

    private fun keys(l: LinearLayout) {
        val repo = DataRepo.get(this)
        section(l, "測速照相點（不用申請）") {
            addView(ui.t("來源：警政署「測速執法設置點」開放資料。", 13f, C.sub))
            addView(ui.t("資料日期 ${prefs.str("camDate", "內建 2026/12/17")}・全台共 ${prefs.int("camCount", 1908)} 支", 15f).apply { setPadding(0, ui.dp(6), 0, 0) })
            val st = ui.t("", 14f, C.green)
            addView(ui.btn("立即更新") { st.text = "下載中…"; bg.execute { val r = repo.updateCameras(); runOnUiThread { st.text = r; st.setTextColor(if (r.startsWith("更新好了")) C.green else C.red); DriveService.instance?.reload() } } }.apply { layoutParams = ui.lp(top = 8) })
            addView(st)
            addView(ui.sw("每週用 Wi-Fi 自動更新", prefs.bool("weeklyWifi", true)) { prefs.put("weeklyWifi", it) })
        }
        section(l, "路況：交通部 TDX") {
            keyMode(this, "tdxMode", BuildConfig.TDX_ID.isNotEmpty())
            val st = ui.t(if (prefs.tdxPair() == null) "" else "目前：" + (if (repo.roadOk) "正常" else repo.roadStatus), 14f, if (repo.roadOk) C.green else C.sub)
            val ready = { prefs.tdxPair() != null }
            val auto = autoTest(st, ready) { repo.testTdx() }
            addView(ui.t("Client Id", 14f, C.sub).apply { setPadding(0, ui.dp(8), 0, 0) })
            addView(ui.edit(prefs.str("tdxId"), "貼上 Client Id", true) { prefs.put("tdxId", prefs.clean(it)); main.removeCallbacks(auto); st.text = "改了，1.5 秒後自動檢查…"; st.setTextColor(C.sub); main.postDelayed(auto, 1500) })
            addView(ui.t("Client Secret", 14f, C.sub).apply { setPadding(0, ui.dp(8), 0, 0) })
            addView(ui.edit(prefs.str("tdxSecret"), "貼上 Client Secret", true) { prefs.put("tdxSecret", prefs.clean(it)); main.removeCallbacks(auto); st.text = "改了，1.5 秒後自動檢查…"; st.setTextColor(C.sub); main.postDelayed(auto, 1500) })
            addView(ui.t("兩格都貼好會自動檢查。", 12f, C.sub))
            addView(ui.btn("測試連線") { main.removeCallbacks(auto); runTest(st) { repo.testTdx() } }.apply { layoutParams = ui.lp(top = 8) })
            addView(st)
        }
        section(l, "天氣：中央氣象署") {
            keyMode(this, "cwaMode", BuildConfig.CWA_KEY.isNotEmpty())
            val st = ui.t(if (prefs.cwaKey() == null) "" else "目前：" + repo.weatherStatus, 14f, if (repo.weatherStatus == "正常") C.green else C.sub)
            val auto = autoTest(st, { prefs.cwaKey() != null }) { repo.testCwa() }
            addView(ui.t("授權碼", 14f, C.sub).apply { setPadding(0, ui.dp(8), 0, 0) })
            addView(ui.edit(prefs.str("cwaKey"), "貼上 CWA- 開頭的授權碼", true) { prefs.put("cwaKey", prefs.clean(it)); main.removeCallbacks(auto); st.text = "改了，1.5 秒後自動檢查…"; st.setTextColor(C.sub); main.postDelayed(auto, 1500) })
            addView(ui.t("貼好會自動檢查。", 12f, C.sub))
            addView(ui.btn("測試連線") { main.removeCallbacks(auto); runTest(st) { repo.testCwa() } }.apply { layoutParams = ui.lp(top = 8) })
            addView(st)
        }
        l.addView(ui.btn("金鑰怎麼申請？看步驟", C.card2, C.blue) { guide() }.apply { layoutParams = ui.lp(top = 12) })
        l.addView(ui.btn("權限設定", C.card2) { prefs.put("permShown", false); finish() }.apply { layoutParams = ui.lp(top = 12) })
        l.addView(ui.t("金鑰只存在這支手機裡。給別人用時，每個人可以填自己的，互不影響。", 13f, C.sub).apply { setPadding(0, ui.dp(10), 0, 0) })
        l.addView(ui.t("版本 ${BuildConfig.VERSION_NAME}", 12f, C.sub).apply { setPadding(0, ui.dp(10), 0, 0) })
    }

    private fun keyMode(l: LinearLayout, key: String, hasBuiltin: Boolean) {
        val opts = listOf(if (hasBuiltin) "用內建的" else "用內建的（這版沒有）", "用我自己的")
        val cur = if (prefs.str(key, if (hasBuiltin) "builtin" else "own") == "own" || !hasBuiltin) 1 else 0
        l.addView(ui.choice(opts, cur) { i ->
            if (i == 0 && !hasBuiltin) { toast(this, "這版還沒有內建金鑰，請填你自己的"); render() }
            else prefs.put(key, if (i == 0) "builtin" else "own")
        })
    }

    private fun guide() {
        val text = """
天氣：中央氣象署授權碼（約 5 分鐘，免費）
1. 到中央氣象署「氣象資料開放平臺」，按「登入」（沒有帳號先註冊會員，收驗證信）。
2. 登入後到「API授權碼」頁，按「取得授權碼」（有的畫面寫「獲取API授權碼」）。
3. 整串 CWA- 開頭的碼複製，貼到上面「授權碼」，按「測試連線」。

路況：交通部 TDX 金鑰
1. 到「TDX 運輸資料流通服務平臺」註冊會員，等審核通過的信。
2. 登入後點右上角「會員中心」→「資料服務」→「API 金鑰」。
3. 按綠色「編輯」，把 Client Id 和 Client Secret 兩個都複製，貼到上面兩格，按「測試連線」。

沒填 TDX 金鑰時，測速和天氣照常，路況（事故、施工、塞車）等填好就自動有。
        """.trimIndent()
        AlertDialog.Builder(this).setTitle("金鑰申請步驟").setMessage(text).setPositiveButton("知道了", null).show()
    }
}
