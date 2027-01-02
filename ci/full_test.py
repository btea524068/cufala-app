#!/usr/bin/env python3
"""
粗發啦！ full hands-on test, item by item from docs/功能清單.md.

Every check presses the real buttons on the emulator the way 阿量 uses the app, and drives simulated GPS
along REAL roads (TDX road shapes for 國道/快速道路/省道, the public OSRM router for city streets and lanes),
with REAL data: TDX road events, congestion and road shapes recorded from tdx.transportdata.tw minutes before
the test, and CWA weather recorded with the public test key, served by ci/mock_server.py at 10.0.2.2:8765.
Each check keeps its screenshots and the logs as evidence; shots/results.json lists them.
"""
import sys
sys.path.insert(0, "ci")
from lib import *          # noqa
import lib
import json as _json   # names starting with _ are not brought in by "from lib import *"

PROPS = {"tdxbase": "http://10.0.2.2:8765/", "cwabase": "http://10.0.2.2:8765/", "testbt": "1", "fakebt": "1", "cambase": "off", "camdebug": "1"}
TDX_ID, TDX_SECRET, CWA_KEY = "test-client-id", "test-client-secret", "CWA-TEST-0000-KEY"
mem = []   # app memory over the run
E15A_OK = [False]   # the app downloaded the newest police camera list
E15A_URL = [""]     # ... from this address


def memory():
    out = adb(f"shell dumpsys meminfo {P}")
    m = re.search(r"TOTAL PSS:\s+(\d+)", out) or re.search(r"TOTAL\s+(\d+)", out)
    if m:
        mem.append((time.time(), int(m.group(1)) // 1024))


def stop_drive():
    if service_running():
        start_main()
        tap("^結束陪駕$")
        time.sleep(2)
    if service_running():
        adb(f"shell am force-stop {P}")
        time.sleep(2)


def start_drive():
    """Press 開始陪駕 like a person, and look that it really started (the screen can still be moving as data loads)."""
    for _ in range(3):
        start_main()
        to_top()
        if service_running():
            return True
        time.sleep(1)
        n = scroll_find("^開始陪駕$")
        if n:
            time.sleep(1)
            n = find("^開始陪駕$") or n
            tap_xy(*center(n))
        time.sleep(3)
        if service_running():
            return True
    return service_running()


def main_texts():
    start_main()
    return page_texts()


def road_card():
    """Lines in the 前方路況 card, top to bottom."""
    t = main_texts()
    if "天氣" not in t:
        return []
    try:
        i = next(k for k, s in enumerate(t) if s.startswith("前方路況"))
        j = t.index("天氣")
        return t[i:j]
    except StopIteration:
        return []


# ====================================================================== setup
adb("wait-for-device")
adb("shell settings put global window_animation_scale 0")
adb("shell cmd overlay enable com.android.internal.systemui.navbar.threebutton")
adb("shell wm size 1080x2340")
time.sleep(10)
adb("shell input keyevent KEYCODE_WAKEUP")
adb("shell wm dismiss-keyguard")
settle_sysui()
time.sleep(3)
adb("shell settings put secure location_mode 3")
adb("shell cmd location set-location-enabled true")
for k, v in PROPS.items():
    setprop(k, v)
adb(f"uninstall {P}")
adb(f"uninstall {TP}")
inst = adb2("install -r out/kaiche.apk")
clear_log()
adb("logcat -b crash -c")
adb("shell dumpsys dropbox --print data_app_crash > /dev/null")
T0 = time.strftime("%Y-%m-%d %H:%M:%S")
# the whole run's log, kept as evidence (the checks clear the device log between steps)
_full_log = subprocess.Popen("adb logcat -v time > shots/logcat_full.txt 2>&1", shell=True)
bar_sizes()
W, H, SB, NB = lib.W, lib.H, lib.SB, lib.NB
captured = open("tdx_real/captured_at.txt").read().strip() if os.path.exists("tdx_real/captured_at.txt") else "?"
print("real data captured at", captured, open("tdx_real/capture.txt").read() if os.path.exists("tdx_real/capture.txt") else "", flush=True)

# ====================================================================== A. install, name, first open
ver = adb(f"shell dumpsys package {P}")
m = re.search(r"versionName=(\S+)", ver)
record("A1", "APK 能直接安裝", "adb install 安裝建好的 APK（跟手機點 APK 安裝一樣，不給任何權限）", "Success" in inst and m is not None,
       f"安裝結果：{inst.strip()[-40:]}；版本 {m.group(1) if m else '?'}；Android {adb('shell getprop ro.build.version.release').strip()}；螢幕 {W}x{H}，狀態列 {SB}px、下方按鍵 {NB}px")
import glob as _glob
_aapt = sorted(_glob.glob(os.path.expandvars("$ANDROID_HOME/build-tools/*/aapt2")) + _glob.glob(os.path.expandvars("$ANDROID_SDK_ROOT/build-tools/*/aapt2")))
_badge = subprocess.run([_aapt[-1], "dump", "badging", "out/kaiche.apk"], capture_output=True, text=True).stdout if _aapt else ""
_label = re.search(r"application-label:'([^']*)'", _badge)
_icon = re.search(r"application: label='[^']*' icon='([^']*)'", _badge)
_iconxml = subprocess.run([_aapt[-1], "dump", "xmltree", "--file", _icon.group(1), "out/kaiche.apk"], capture_output=True, text=True).stdout if (_aapt and _icon) else ""
_adaptive = "adaptive-icon" in _iconxml and "foreground" in _iconxml and "monochrome" in _iconxml
_dens = sorted(set(re.findall(r"application-icon-(\d+):", _badge)))
home()
shot("桌面")
record("A2", "桌面名稱「粗發啦！」、圖示是「粗發」LOGO", "讀安裝檔的名稱和圖示設定，並截桌面",
       bool(_label and _label.group(1) == "粗發啦！" and _adaptive),
       f"名稱「{_label.group(1) if _label else '?'}」；自適應圖示（前景、背景、深色主題單色）={_adaptive}；解析度 {','.join(d for d in _dens if d != '65534')} 加向量版")
geo(121.2190, 25.0620)   # 大園
lib.START_ON_PERMS[0] = True
start_main()
nodes = wait_for("權限設定", 15)
shot("首次開啟_權限頁")
record("A3", "第一次打開出現「權限設定」頁，可以「先跳過，直接用」", "全新安裝、不給權限，打開 App",
       nodes is not None and find("先跳過，直接用", nodes) is not None, "有「先跳過，直接用」" if nodes and find("先跳過，直接用", nodes) else "沒看到")
bad = bars_check_page("權限頁")
record("C15a", "權限頁不被狀態列、下方按鍵擋住", "權限頁捲到最上、最下，檢查每個字和按鈕的位置", not bad, "、".join(bad) or "都在可見範圍內")

# ====================================================================== B. each permission, through the real system screens
to_top()
perm_names = {"B1": "位置（精確位置）", "B2": "顯示在其他應用程式上層", "B3": "通知", "B4": "通知存取權", "B5": "電池用量：不限制"}


def go_button_for(title):
    """The 去開啟 button on the card whose title is title."""
    n = scroll_find("^" + re.escape(title) + "$")
    if not n:
        return None
    nodes = dump()
    n = find("^" + re.escape(title) + "$", nodes)
    ty = n["b"][1]
    cands = [x for x in nodes if x["text"] == "去開啟" and abs(x["b"][1] - ty) < 260]
    return min(cands, key=lambda x: abs(x["b"][1] - ty)) if cands else None


def press_system(patterns, secs=8):
    """Press a button on a system screen or dialog (English or Chinese emulator)."""
    end = time.time() + secs
    while time.time() < end:
        nodes = dump()
        for p in patterns:
            n = find(p, nodes)
            if n:
                tap_xy(*center(n))
                return n["text"] or n["desc"]
        time.sleep(1)
    return None


def back_to_app():
    for _ in range(4):
        if P in top_activity():
            return
        adb("shell input keyevent KEYCODE_BACK")
        time.sleep(1.5)
    start_main()


# B1 location
b = go_button_for(perm_names["B1"])
if b:
    tap_xy(*center(b))
time.sleep(2)
shot("位置權限_系統詢問")
sys_dialog = "permissioncontroller" in top_activity() or find("While using the app|使用應用程式時|僅限使用") is not None
pressed = press_system([r"^While using the app$", "使用應用程式時", "僅在使用", "僅限使用"])
time.sleep(2)
back_to_app()
ok_loc = scroll_find(r"^✓ 已開啟$") is not None and adb(f"shell dumpsys package {P} | grep ACCESS_FINE_LOCATION").find("granted=true") >= 0
shot("位置權限_打勾")
record("B1", "位置：按「去開啟」跳出系統詢問，允許後打勾", "權限頁按位置的「去開啟」，在系統視窗按「使用應用程式時允許」",
       b is not None and sys_dialog and pressed is not None and ok_loc, f"系統視窗={sys_dialog}，按了「{pressed}」，回來打勾={ok_loc}")

# B2 overlay
b = go_button_for(perm_names["B2"])
if b:
    tap_xy(*center(b))
time.sleep(3)
shot("懸浮視窗權限_系統設定頁")
in_settings = "com.android.settings" in top_activity()
hint = ui_log("toast 在清單裡點「粗發啦！」")
# Android 11 and later open the list of all apps: find 粗發啦！ in it, like a person would
if not any("Switch" in n["cls"] for n in dump()):
    item = scroll_find("^粗發啦！$")
    if item:
        tap_xy(*center(item)); time.sleep(2)
        shot("懸浮視窗權限_粗發啦的開關")
sw = None
for _ in range(3):
    nodes = dump()
    sw = next((n for n in nodes if "Switch" in n["cls"]), None) or find("Allow display over other apps|允許顯示在其他應用程式上層|顯示在其他應用程式上層", nodes)
    if sw:
        break
    time.sleep(1)
if sw:
    tap_xy(*center(sw))
    time.sleep(1.5)
back_to_app()
time.sleep(1)
allowed = "allow" in adb(f"shell appops get {P} SYSTEM_ALERT_WINDOW").lower()
record("B2", "顯示在其他應用程式上層：按「去開啟」跳到系統設定頁，開好回來打勾", "按「去開啟」，在系統設定頁打開開關，按返回",
       b is not None and in_settings and allowed, f"跳到系統設定={in_settings}，提示「在清單裡點粗發啦！」={bool(hint)}，開好={allowed}")

# B3 notifications
b = go_button_for(perm_names["B3"])
if b:
    tap_xy(*center(b))
time.sleep(2)
shot("通知權限_系統詢問")
pressed = press_system([r"^Allow$", "^允許$"])
time.sleep(2)
back_to_app()
granted = "granted=true" in adb(f"shell dumpsys package {P} | grep POST_NOTIFICATIONS")
record("B3", "通知：按「去開啟」跳出詢問，允許後打勾", "按通知的「去開啟」，按「允許」", b is not None and granted, f"系統視窗按了「{pressed}」，通知權限={granted}")

# B4 notification access
b = go_button_for(perm_names["B4"])
if b:
    tap_xy(*center(b))
time.sleep(3)
shot("通知存取權_系統設定頁")
opened = "com.android.settings" in top_activity()
for _ in range(3):
    nodes = dump()
    sw = next((n for n in nodes if "Switch" in n["cls"]), None) or find("Allow notification access|允許存取通知", nodes)
    if sw:
        tap_xy(*center(sw))
        break
    time.sleep(1)
time.sleep(2)
press_system([r"^Allow$", "^允許$"], 5)
time.sleep(1)
back_to_app()
listener = P in adb("shell settings get secure enabled_notification_listeners")
record("B4", "通知存取權：按「去開啟」跳到通知存取設定", "按「去開啟」，打開粗發啦！的開關，按「允許」", b is not None and opened and listener, f"跳到設定={opened}，開好={listener}")

# B5 battery
b = go_button_for(perm_names["B5"])
if b:
    tap_xy(*center(b))
time.sleep(2)
shot("電池_系統詢問")
pressed = press_system([r"^Allow$", "^允許$"])
time.sleep(2)
back_to_app()
white = P in adb("shell dumpsys deviceidle whitelist")
record("B5", "電池用量不限制：按「去開啟」跳出系統詢問", "按「去開啟」，按「允許」", b is not None and white, f"按了「{pressed}」，不限制={white}")

# B6 app info
to_top()
n = scroll_find("^應用程式資訊$")
if n:
    tap_xy(*center(n))
time.sleep(3)
shot("應用程式資訊")
ai = top_activity()
record("B6", "「應用程式資訊」跳到這個 App 的系統資訊頁", "按「應用程式資訊」", n is not None and "com.android.settings" in ai, ai.strip()[:100])
back_to_app()
t = texts()
pt = page_texts()
record("B12a", "全部開好後，權限頁每一項打勾、按鈕變「完成」", "權限都開了回到權限頁，從上捲到下", "去開啟" not in pt and "完成" in pt and "✓ 已開啟" in pt,
       "每一項都是「✓ 已開啟」，最下面是「完成」" if "去開啟" not in pt else "還有「去開啟」：" + "、".join(pt[k - 2] for k, x in enumerate(pt) if x == "去開啟"))
to_top()
tap("^完成$", scroll=False)
lib.START_ON_PERMS[0] = False
time.sleep(2)
t = main_texts()
shot("全開_主畫面")
record("B12", "全部開好後，主畫面的權限提示消失", "回主畫面從上看到下", not any("權限沒開" in s for s in t) and "開始陪駕" in t, "沒有權限提示" if not any("權限沒開" in s for s in t) else "還有提示")
adb(f"shell am force-stop {P}")
start_main()
nodes = wait_for("開始陪駕|權限設定", 10)
record("A4", "第二次打開不再自動跳權限頁", "關掉 App 再打開", nodes is not None and find("^權限設定$", nodes) is None and find("開始陪駕", nodes) is not None, "直接到主畫面")
print("PART B7-B11", flush=True)


# ====================================================================== B7-B11: each permission off, the rest keeps working
def grant_all():
    adb(f"shell pm grant {P} android.permission.ACCESS_FINE_LOCATION")
    adb(f"shell pm grant {P} android.permission.ACCESS_COARSE_LOCATION")
    adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW allow")
    adb(f"shell pm grant {P} android.permission.POST_NOTIFICATIONS")
    adb(f"shell cmd notification allow_listener {P}/{P}.MusicListener")
    adb(f"shell dumpsys deviceidle whitelist +{P}")


def revoke(what):
    if what == "loc":
        adb(f"shell pm revoke {P} android.permission.ACCESS_FINE_LOCATION")
        adb(f"shell pm revoke {P} android.permission.ACCESS_COARSE_LOCATION")
    if what == "over":
        adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW deny")
    if what == "noti":
        adb(f"shell pm revoke {P} android.permission.POST_NOTIFICATIONS")
    if what == "music":
        adb(f"shell cmd notification disallow_listener {P}/{P}.MusicListener")
    if what == "bat":
        adb(f"shell dumpsys deviceidle whitelist -{P}")


for w in ("loc", "over", "noti", "music", "bat"):
    revoke(w)
time.sleep(1)
start_main()
to_top()
nodes = dump()
shot("缺權限_主畫面提示")
lines = [s for s in texts(nodes) if s.startswith("・")]
gos = [n for n in nodes if n["text"] == "去開啟"]
head = next((s for s in texts(nodes) if "權限沒開" in s), "")
record("B7", "主畫面上方列出沒開的權限和影響，每項旁邊「去開啟」可以按", "五項權限都關掉，回主畫面看最上面", "5 項權限沒開" in head and len(lines) == 5 and len(gos) == 5 and all(re.match(r"^・沒開[^：]{2,}：", x) for x in lines),
       head + "；" + "／".join(lines)[:160])
# one of them really goes to the phone's setting
if gos:
    over_go = next((g for g in gos if abs(g["b"][1] - (find("懸浮小視窗", nodes) or g)["b"][1]) < 80), gos[1] if len(gos) > 1 else gos[0])
    tap_xy(*center(over_go))
    time.sleep(3)
    shot("主畫面去開啟_跳到設定")
    tb = top_activity()
    record("B7b", "主畫面的「去開啟」真的跳到手機的那個設定頁", "按「沒開懸浮視窗：開導航王時看不到懸浮小視窗」那行的「去開啟」", "com.android.settings" in tb, tb.strip()[:100])
    back_to_app()

# B8 no location: cameras / road / weather ahead say why, music and home weather still work
t = main_texts()
cam = next((s for s in t if "位置權限" in s), "")
home_wx = [s for s in t if s.startswith("家・")]
record("B8", "缺位置：不能報測速、前方路況、前方天氣，其他照常", "關掉位置權限看主畫面", "要開位置權限才能報測速" in " ".join(t) and bool(home_wx) and "上一首" in t,
       f"測速卡：{cam}；家的天氣格：{home_wx[0] if home_wx else '沒有'}；音樂鍵在")
to_top()
tap("^開始陪駕$")
nodes = wait_for("要用位置才能陪駕", 8)
shot("沒位置按開始")
record("D6", "沒位置權限按「開始陪駕」會說明原因", "不給位置權限，按「開始陪駕」", nodes is not None, "跳出「要用位置才能陪駕」" if nodes else "沒有說明")
tap("^先不要$", scroll=False)
time.sleep(1)
record("D6b", "按「先不要」不會偷跑", "看系統的服務列表", not service_running(), "沒有在跑" if not service_running() else "在跑")
# location back, the rest still off: a drive works without overlay / notification / song names
adb(f"shell pm grant {P} android.permission.ACCESS_FINE_LOCATION")
adb(f"shell pm grant {P} android.permission.ACCESS_COARSE_LOCATION")
clear_log()
ok = start_drive()
home()
geo(120.5418, 24.0809)
time.sleep(2)
for k in range(8):
    geo(120.5418, 24.0809 - k * 0.0002)
    time.sleep(1)
over = overlay_shown()
shot("缺懸浮權限_開車")
adb("shell cmd statusbar expand-notifications")
time.sleep(2)
notif = find("^陪駕中$") is not None
shot("缺通知權限_通知列")
adb("shell cmd statusbar collapse")
record("B9", "缺懸浮視窗權限：不顯示懸浮小視窗，陪駕照常", "只開位置，開始陪駕後回桌面開一段", ok and service_running() and not over, f"陪駕={service_running()}，懸浮窗={over}")
record("B10", "缺通知權限：通知列沒有「陪駕中」，陪駕照常", "同上，看通知列", service_running() and not notif, f"陪駕={service_running()}，通知列有陪駕中={notif}")
stop_drive()
grant_all()
time.sleep(1)
print("PART C/L/keys", flush=True)
# ====================================================================== C before driving
geo(121.2190, 25.0620)
start_main()
time.sleep(4)
to_top()
t = texts()
shot("主畫面_上半")
record("C1", "標題「粗發啦！」、GPS 狀態、「設定」按鈕", "看主畫面最上面", "粗發啦！" in t and "沒在陪駕" in t and "設定" in t, "／".join(t[:4]))
allt = page_texts()
shot("主畫面_捲到底")
need = {"車速": "^km/h$|^ km/h$", "測速卡": "^測速照相$", "地圖": "^地圖$", "地圖來源": "地圖：內政部國土測繪中心", "前方路況": "^前方路況（", "天氣": "^天氣$",
        "現在這裡": "^現在這裡$", "前方格": r"^前方 \d+ 公里$", "家": "^家・", "目的地": "^目的地：", "換目的地": "^換目的地$",
        "音樂": "^上一首$", "播放": "^播放$|^暫停$", "下一首": "^下一首$", "開始陪駕": "^開始陪駕$"}
miss = [k for k, p in need.items() if not any(re.search(p, s) for s in allt)]
record("C14", "還沒開始陪駕時就先顯示地圖、天氣、路況，每一塊都在", "主畫面從上捲到下，逐一找", not miss, "缺：" + "、".join(miss) if miss else "地圖、測速、路況、天氣（現在這裡、前方、家）、目的地、音樂、開始鈕都有")
bad = bars_check_page("主畫面")
record("C15", "主畫面不被狀態列和下方按鍵擋住，能捲到底", "捲到最上、最下，檢查每個字和按鈕", not bad, "、".join(bad) or "都在可見範圍內")
# map really drawn, zoom buttons work
to_top()
n = scroll_find("地圖：內政部國土測繪中心")
fn = shot("地圖")
colors = 0
try:
    from PIL import Image
    im = Image.open(fn).convert("RGB")
    l, tt, r, b = n["b"]
    colors = len(Image.open(fn).convert("RGB").crop((40, max(SB, tt - 650), W - 40, tt - 10)).getcolors(1 << 20) or [])
except Exception as e:
    print("map colors", e)
z0 = ui_log(r"map cams=")
zin = scroll_find("^放大地圖$|^＋$")
if zin:
    tap_xy(*center(zin))
time.sleep(2)
z1 = ui_log(r"map cams=")
zout = find("^縮小地圖$|^－$")
if zout:
    tap_xy(*center(zout)); time.sleep(1); tap_xy(*center(zout))
time.sleep(2)
z2 = ui_log(r"map cams=")
zoom = lambda L: int(re.search(r"zoom=(\d+)", L[-1]).group(1)) if L else -1
note = next((s for s in texts() if s in ("最後的位置", "還沒定位", "跟著你移動") or s.startswith("沒有位置權限")), "")
record("C6", "地圖：國土測繪中心底圖、測速點、自己的位置、＋／－縮放", "看地圖區（數顏色確認有底圖），按＋再按兩次－",
       colors > 200 and zoom(z1) == zoom(z0) + 1 and zoom(z2) == zoom(z1) - 2,
       f"地圖 {colors} 種顏色；縮放 {zoom(z0)}→{zoom(z1)}→{zoom(z2)}；地圖上測速點 {re.search(r'cams=(\d+)', z2[-1]).group(1) if z2 else '?'} 個；右上「{note}」")

# ====================================================================== L settings pages, A5/A6, keys (F12-F16, G8-G9)
open_settings()
shot("設定_提醒")
tabs = [s for s in texts() if s in ("提醒", "路況與天氣", "資料金鑰")]
bad = []
for tab in ("提醒", "路況與天氣", "資料金鑰"):
    to_top()
    tap("^" + tab + "$", scroll=False)
    time.sleep(1)
    bad += [f"{tab}:{x}" for x in bars_check_page("設定-" + tab)]
    shot("設定_" + tab)
record("L1", "設定有三個分頁：提醒、路況與天氣、資料金鑰，都不被狀態列和按鍵擋住", "三個分頁都點開，捲到最上、最下", len(tabs) == 3 and not bad, "、".join(bad) or "三頁都正常")
allk = page_texts()
v = next((s for s in allk if s.startswith("版本 ")), "")
record("A6", "設定頁最下面顯示版本號", "資料金鑰分頁捲到最下", v.startswith("版本 1.2"), v)
cam_info = next((s for s in allk if s.startswith("資料日期")), "")
# F16 built-in keys: none in this version
to_top()
n = find("^用內建的（這版沒有）$")
clear_log()
if n:
    tap_xy(*center(n))
time.sleep(1.5)
toast_l = ui_log("toast ")
record("F16", "「用內建的」：這版沒有內建金鑰時提示要填自己的", "按「用內建的（這版沒有）」", n is not None and any("沒有內建金鑰" in l for l in toast_l), toast_l[-1].split("toast ")[-1] if toast_l else "沒有提示")
# F15 no key: no TDX call at all, the road card says where to fill it in
calls_before = len([l for l in mock_log() if "/api/basic/" in l or "openid" in l])
start_main()
time.sleep(35)
calls_after = len([l for l in mock_log() if "/api/basic/" in l or "openid" in l])
rc = road_card()
record("F15", "沒填 TDX 金鑰時完全不連 TDX，寫清楚去哪裡填", "沒填金鑰，主畫面開著等 35 秒，看測試伺服器收到幾次呼叫",
       calls_after == calls_before and any("資料金鑰填 TDX" in s for s in rc), f"這段時間 TDX 呼叫 {calls_after - calls_before} 次；路況卡：{'／'.join(rc[1:3])}")
# F12 keys: one box only, wrong, pasted with spaces, right
open_settings("資料金鑰")
type_box(edit_below("Client Id"), "only-id-filled")
tap("^測試連線$", scroll=False)
time.sleep(3)
st = next((s for s in texts() if s.startswith("Client Id 和") or s.startswith("✗") or s.startswith("✓")), "")
record("F12a", "TDX 金鑰只填一格：說兩格都要填", "只貼 Client Id，按「測試連線」", "兩格都要填" in st, st)
type_box(edit_below("Client Secret"), "wrong-secret-456")
end = time.time() + 20
st = ""
while time.time() < end:
    st = next((s for s in texts() if s.startswith("✗") or s.startswith("✓")), "")
    if st:
        break
    time.sleep(1)
shot("TDX_錯誤金鑰")
record("F12b", "TDX 金鑰填錯：貼上 1.5 秒後自己檢查，說「✗ Client Id 或 Client Secret 不對」", "貼上錯的 Client Id / Secret，不按任何鈕等結果",
       st.startswith("✗") and "不對" in st, st or "20 秒沒反應")
to_top()
# pasted with spaces around it, as copying from a web page often does ("%s" types a space)
type_box(edit_below("Client Id"), "%s" + TDX_ID + "%s")
type_box(edit_below("Client Secret"), "%s%s" + TDX_SECRET + "%s")
end = time.time() + 25
st = ""
while time.time() < end:
    st = next((s for s in texts() if s.startswith("✓") or s.startswith("✗")), "")
    if st.startswith("✓"):
        break
    time.sleep(1)
shot("TDX_正確金鑰")
record("F12c", "TDX 金鑰正確：顯示「✓ 連得上」並馬上抓路況", "貼上正確的 Client Id / Secret（測試伺服器認得的那組），等結果", st.startswith("✓"), st or "沒反應")
time.sleep(8)
lg = mock_log()
tok = len([l for l in lg if "openid-connect/token" in l and "-> 200" in l])
data = [l for l in lg if "/api/basic/" in l and "-> 200" in l]
record("F12d", "金鑰對了以後路況真的抓下來（事件、路段形狀、即時車速）", "看測試伺服器收到的呼叫", tok >= 1 and any("LiveEvent" in l for l in data) and any("SectionShape" in l for l in data),
       f"登入 {tok} 次，抓資料 {len(data)} 次：" + "、".join(sorted(set(re.sub(r'.*/api/basic/(\S+?)\?.*', r'\1', l) for l in data)))[:160])
# F14 TDX's rules: one call at a time, at least 1.5 s apart, the sign-in kept
lg = [l for l in mock_log() if "/api/basic/" in l or "openid" in l]
ts = [float(l.split()[0]) for l in lg]
gaps = [round(b - a, 2) for a, b in zip(ts, ts[1:])]
toks = [l for l in lg if "openid" in l and "-> 200" in l]
record("F14", "一次只查一個、間隔 1.5 秒以上、登入憑證重用", "看測試伺服器的每一筆呼叫時間", gaps and min(gaps) >= 1.45 and len(toks) == 1,
       f"共 {len(lg)} 次呼叫，最短間隔 {min(gaps) if gaps else '?'} 秒，登入 {len(toks)} 次")
# F13 too many requests: pause as TDX says, say until when, no calls meanwhile
ctl("/ctl/429?n=1&after=120")
to_top()
tap("^測試連線$", scroll=False)
time.sleep(5)
st = next((s for s in texts() if s.startswith("✗") or s.startswith("✓")), "")
n429 = len(mock_log())
shot("TDX_查詢太頻繁")
time.sleep(4)
tap("^測試連線$", scroll=False)
time.sleep(4)
st2 = next((s for s in texts() if s.startswith("✗") or s.startswith("✓")), "")
sent_during = len(mock_log()) - n429
record("F13", "TDX 說查詢太頻繁時，照它說的時間暫停，寫幾點再試，不會一直重試", "測試伺服器回 429（要等 120 秒），按「測試連線」兩次",
       "太頻繁" in st and re.search(r"\d\d:\d\d", st) is not None and sent_during == 0, f"畫面：{st}；暫停期間又送出 {sent_during} 次呼叫；第二次按：{st2}")
# G8/G9 weather key
swipe_up(700)
type_box(edit_below("授權碼"), "CWA-WRONG-KEY")
end = time.time() + 20
cw = ""
while time.time() < end:
    cw = next((s for s in texts() if (s.startswith("✓") or s.startswith("✗")) and "授權碼" in s or "金鑰不對" in s), "")
    if cw:
        break
    time.sleep(1)
shot("氣象署_錯誤授權碼")
record("G8a", "氣象署授權碼填錯：自己檢查並說不對", "貼上錯的授權碼，等結果", cw.startswith("✗"), cw or "沒反應")
type_box(edit_below("授權碼"), CWA_KEY)
end = time.time() + 25
cw = ""
while time.time() < end:
    cw = next((s for s in texts() if s.startswith("✓") and "授權碼" in s), "")
    if cw:
        break
    time.sleep(1)
shot("氣象署_正確授權碼")
record("G8b", "氣象署授權碼正確：「✓ 連得上」", "貼上正確的授權碼（測試伺服器提供的真實氣象資料），等結果", cw.startswith("✓"), cw or "沒反應")
# the same with the real CWA server and the public test key from data.gov.tw (real network, real answer)
setprop("cwabase", "off")   # anything but the stand-in address means the real server (an empty value is not stored)
adb(f"shell am force-stop {P}")
open_settings("資料金鑰")
swipe_up(700)
clear_log()
type_box(edit_below("授權碼"), "rdec-key-123-45678-011121314")
end = time.time() + 45
cw = ""
while time.time() < end:
    got = kaiche_log("cwatest ")
    if got:
        time.sleep(1.5)
        cw = next((s for s in texts() if (s.startswith("✓") or s.startswith("✗")) and ("授權碼" in s or "金鑰" in s or "回應" in s or "網路" in s)), got[-1].split("cwatest ", 1)[1])
        break
    time.sleep(1)
shot("氣象署_真的伺服器")
real_ok = bool(kaiche_log("cwatest true"))
real_req = [l for l in mock_log() if "O-A" in l or "W-C" in l]
record("G8c", "直接連中央氣象署真的伺服器也成功", "改連真的 opendata.cwa.gov.tw，貼上資料開放平臺公開的測試授權碼", real_ok and cw.startswith("✓"), (cw or "沒反應") + ("" if real_ok else "；" + "；".join(kaiche_log("cwatest "))))
setprop("cwabase", PROPS["cwabase"])
type_box(edit_below("授權碼"), "")
adb(f"shell am force-stop {P}")
start_main()
time.sleep(5)
t = main_texts()
wx_no = [s for s in t if "氣象署授權碼" in s]
record("G9", "沒填授權碼時寫清楚去哪裡填", "授權碼清空，看天氣卡", bool(wx_no), wx_no[0] if wx_no else "沒有說明：" + "／".join(s for s in t if "天氣" in s)[:80])
open_settings("資料金鑰")
swipe_up(700)
type_box(edit_below("授權碼"), CWA_KEY)
time.sleep(6)
ctl("/ctl/reset")
# A5 permissions page again from settings
n = scroll_find("^權限設定$")
if n:
    tap_xy(*center(n))
nodes = wait_for("先跳過，直接用|^完成$", 8)
shot("設定_權限設定")
record("A5", "設定 → 資料金鑰 →「權限設定」可以再打開權限頁", "按「權限設定」", nodes is not None and find("^權限設定$", nodes) is not None, "回到權限頁" if nodes else "沒打開")
to_top()
tap("^完成$|^先跳過，直接用$", scroll=False)
time.sleep(1)
# L3 guide
open_settings("資料金鑰")
n = scroll_find("金鑰怎麼申請")
if n:
    tap_xy(*center(n))
nodes = wait_for("金鑰申請步驟", 6)
gt = " ".join(texts(nodes or []))
shot("金鑰申請步驟")
record("L3", "「金鑰怎麼申請？看步驟」說明視窗", "按「金鑰怎麼申請？看步驟」", nodes is not None and "會員中心" in gt and "取得授權碼" in gt, gt[:120])
press_system(["^知道了$"], 4)
# E15 cameras: data date and count; 立即更新 downloads the real 警政署 list; no network keeps the old one
to_top()
n = scroll_find("^立即更新$")
before = next((s for s in texts() if s.startswith("資料日期")), "")
clear_log()
if n:
    tap_xy(*center(n))
end = time.time() + 120
res = ""
while time.time() < end:
    res = next((s for s in texts() if s.startswith("更新好了") or s.startswith("更新失敗") or s.startswith("下載到的資料不完整")), "")
    if res:
        break
    time.sleep(2)
shot("測速資料_立即更新")
E15A_OK[0] = res.startswith("更新好了")
_m = re.search(r"cameras downloaded from (\S+): \d+", adb("logcat -d -s Kaiche:I"))
E15A_URL[0] = _m.group(1) if _m else ""
record("E15a", "測速資料「立即更新」從警政署開放資料下載", "資料金鑰分頁按「立即更新」（連真的警政署網站）", res.startswith("更新好了"), f"更新前：{before}；結果：{res or '兩分鐘沒結果'}")
adb("shell cmd connectivity airplane-mode enable")
time.sleep(4)
n = find("^立即更新$")
if n:
    tap_xy(*center(n))
end = time.time() + 60
res2 = ""
while time.time() < end:
    res2 = next((s for s in texts() if s.startswith("更新失敗") or s.startswith("下載到的資料不完整")), "")
    if res2:
        break
    time.sleep(2)
shot("測速資料_沒網路")
adb("shell cmd connectivity airplane-mode disable")
time.sleep(5)
open_settings("資料金鑰")
after = next((s for s in page_texts() if s.startswith("資料日期")), "")
record("E15b", "沒網路時更新失敗會說明，保留舊的測速資料", "開飛航模式再按「立即更新」", res2.startswith("更新失敗") and "支" in after, f"結果：{res2}；資料還在：{after}")
st, _ = switch_state("每週用 Wi-Fi 自動更新")
record("E15c", "每週用 Wi-Fi 自動更新（預設開，可關）", "看開關", st is True, f"開關={st}")
print("PART L/K", flush=True)
# ====================================================================== L2/L4/L5: number limits, settings kept, the grey switch
open_settings("提醒")
lab, boxes = num_near("^國道$")
if boxes:
    set_num(boxes[0], "99999")
lab2, boxes2 = num_near("超過限速幾 km/h 才報超速")
if boxes2:
    set_num(boxes2[0], "0")
adb(f"shell am force-stop {P}")
open_settings("提醒")
lab, boxes = num_near("^國道$")
v1 = boxes[0]["text"] if boxes else "?"
lab2, boxes2 = num_near("超過限速幾 km/h 才報超速")
v2 = boxes2[0]["text"] if boxes2 else "?"
shot("設定_數字範圍")
record("L2", "數字欄位超出範圍會自動拉回合理值", "國道第一次距離打 99999、超速容許打 0，關掉 App 再打開看", v1 == "3000" and v2 == "0", f"國道第一次距離存成 {v1}（上限 3000），超速容許 {v2}")
if boxes:
    set_num(boxes[0], "1000")
if boxes2:
    set_num(boxes2[0], "5")
open_settings("資料金鑰")
ok_off = set_switch("每週用 Wi-Fi 自動更新", False)
adb(f"shell am force-stop {P}")
open_settings("資料金鑰")
st, _ = switch_state("每週用 Wi-Fi 自動更新")
set_switch("每週用 Wi-Fi 自動更新", True)
record("L4", "改的設定都保留（關掉 App 再開也在）", "關掉「每週用 Wi-Fi 自動更新」，強制關掉 App 再打開設定看", ok_off and st is False, f"重開後開關={st}")
open_settings("路況與天氣")
n = scroll_find("^縣道・市區道路")
record("L5", "縣道・市區道路那格是灰的，寫明這版先不報", "路況與天氣分頁找那一格", n is not None and not n["enabled"] and scroll_find("這版先不報") is not None, f"可按={n['enabled'] if n else '?'}")
to_top()
tap("^完成$", scroll=False)
time.sleep(1)
record("L4b", "「完成」回到主畫面", "按右上「完成」", find("^開始陪駕$|^結束陪駕$") is not None or scroll_find("^開始陪駕$") is not None, P in top_activity() and "MainActivity" in top_activity())

# ====================================================================== K bluetooth (the emulator has no car: the test sends the same event the phone gets)
open_settings("路況與天氣")
n = scroll_find("^選擇裝置$")
if n:
    tap_xy(*center(n))
nodes = wait_for("哪個是車上的藍牙", 6)
shot("藍牙_選擇裝置")
car = find("車上藍牙 CAR-TEST", nodes or [])
ear = find("藍牙耳機 EAR-TEST", nodes or [])
if car:
    tap_xy(*center(car))
press_system(["^好$"], 4)
time.sleep(1)
chosen = scroll_find("車上藍牙：車上藍牙 CAR-TEST")
record("K1", "設定「選擇裝置」：列出配對過的藍牙，可以選", "按「選擇裝置」，勾「車上藍牙 CAR-TEST」，按「好」", nodes is not None and ear is not None and chosen is not None,
       chosen["text"] if chosen else "沒選到")
CAR, EAR = "00:11:22:33:44:55", "66:77:88:99:AA:BB"


def bt(addr, connected):
    adb(f"shell am broadcast -n {P}/.BtReceiver -a tw.aliang.kaiche.TEST_BT --es addr {addr} --ez connected {'true' if connected else 'false'} -f 0x20")


stop_drive()
home()
bt(EAR, True)
time.sleep(6)
record("K5", "不是選的藍牙（例如耳機）不會開始", "連上藍牙耳機", not service_running(), "沒開始" if not service_running() else "開始了")
bt(CAR, True)
time.sleep(6)
shot("藍牙_連上車")
k2 = service_running()
record("K2", "連上選好的車上藍牙就自動開始陪駕", "App 在背景，連上車上藍牙", k2, "陪駕開始了" if k2 else "沒開始：" + "；".join(l.split(": ", 1)[-1] for l in kaiche_log("CAR|11:22:33|background|start|window"))[:400])
bt(CAR, False)
time.sleep(5)
record("K3", "藍牙斷了自動停止", "車上藍牙斷線", k2 and not service_running(), "停了" if not service_running() else "還在跑")
open_settings("路況與天氣")
set_switch("藍牙斷了就停止", False)
home()
bt(CAR, True); time.sleep(6)
bt(CAR, False); time.sleep(5)
k3b = service_running()
record("K3b", "關掉「藍牙斷了就停止」時，斷線也繼續陪駕", "關掉開關，連上再斷線", k3b, "繼續陪駕" if k3b else "停了")
stop_drive()
open_settings("路況與天氣")
set_switch("藍牙斷了就停止", True)
clear_log()
k4_sw = set_switch("連上車上藍牙就開始", False)
k4_state = switch_state("連上車上藍牙就開始")[0]
shot("藍牙_關掉自動開始")
home()
stop_drive()
k4_before = service_running()
bt(CAR, True); time.sleep(6)
k4 = service_running()
record("K4", "「連上車上藍牙就開始」關掉時不會自動開始", "關掉開關，連上車上藍牙", not k4 and not k4_before and k4_state is False,
       ("沒開始" if not k4 else "開始了") + f"（開關={'開' if k4_state else ('關' if k4_state is False else '沒找到')}，按開關={'成功' if k4_sw else '失敗'}，連上前陪駕中={k4_before}）" +
       ("" if not k4 else "：" + "；".join(l.split(": ", 1)[-1] for l in kaiche_log("(?i)car|11:22:33|background|start|window|autoBt|setting"))[:400]))
bt(CAR, False)
open_settings("路況與天氣")
set_switch("連上車上藍牙就開始", True)
# K6: Android doesn't let an app start by itself from the background without the overlay permission: tap-to-start notification
stop_drive()
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW deny")
adb(f"shell am force-stop {P}")
home()
time.sleep(2)
clear_log()
bt(CAR, True)
time.sleep(6)
started = service_running()
nt = (notif_shade_has("點一下開始陪駕") or ("點一下開始陪駕" in adb("shell dumpsys notification --noredact") and {"text": "點一下開始陪駕"})) if not started else None
if nt:
    adb("shell cmd statusbar expand-notifications"); time.sleep(2)
    n = None
    for _ in range(4):
        n = find("點一下開始陪駕")
        if n:
            break
        swipe_down(600); time.sleep(1.5)
    shot("藍牙_點一下開始陪駕的通知")
    if n:
        tap_xy(*center(n))
    time.sleep(6)
record("K6", "手機不讓背景自己開始時，跳通知「點一下開始陪駕」，點了就開始", "關掉懸浮視窗權限、App 在背景，連上車上藍牙；點通知",
       started or (nt is not None and service_running()), "背景直接開始了" if started else ("有通知，點了就開始" if nt and service_running() else
       f"通知={nt is not None}，點了後陪駕={service_running()}；通知權限={'granted=true' in adb(f'shell dumpsys package {P} | grep POST_NOTIFICATIONS')}；紀錄：" +
       "；".join(l.split(": ", 1)[-1] for l in kaiche_log("CAR|11:22:33|background|start|window|cannot"))[:400]))
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW allow")
bt(CAR, False)
time.sleep(3)
stop_drive()
print("PART J music", flush=True)
# ====================================================================== J music
YTM = "com.google.android.apps.youtube.music"
has_ytm = YTM in adb("shell pm list packages")
music_pkgs = [l.split("/")[0].strip() for l in adb("shell cmd package query-receivers --brief -a android.intent.action.MEDIA_BUTTON").splitlines() if "/" in l]
music_pkgs = [m for m in dict.fromkeys(music_pkgs) if m not in (P, "com.android.bluetooth") and "bluetooth" not in m]
# J5b: no music app at all
for m_ in music_pkgs:
    adb(f"shell pm disable-user --user 0 {m_}")
open_settings("提醒")
n = scroll_find("^音樂 App：")
nomusic = scroll_find("手機裡沒找到")
start_main()
clear_log()
scroll_find("^播放$")
tap("^播放$")
time.sleep(5)
n2 = scroll_find("找不到音樂 App")
shot("播放_沒有音樂App")
record("J5b", "手機沒有音樂 App 時按「播放」會說明；設定頁也寫沒找到", "把所有音樂 App 停用（" + "、".join(music_pkgs)[:50] + "），設定頁看、主畫面按「播放」",
       n2 is not None and nomusic is not None and not crashes(), (n2["text"] if n2 else "主畫面沒有說明") + "；" + (nomusic["text"][:30] if nomusic else "設定頁沒寫"))
for m_ in music_pkgs:
    adb(f"shell pm enable {m_}")
# J1a: like his phone: YouTube Music installed but closed, nothing playing
adb(f"shell am force-stop {YTM}")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(9)
log = adb("logcat -d -s Kaiche:I")
shot("播放_YouTubeMusic沒開")
opened = (f"play sent to {YTM}" in log) and (f"opening {YTM}" in log or "playing=true" in log or YTM in top_activity())
record("J1a", "YouTube Music 沒開、沒在播時按「播放」，會自己叫起 YouTube Music", "模擬器的 YouTube Music 先關掉，主畫面按「播放」",
       has_ytm and opened, ("有送播放給 YouTube Music，也把它打開了（模擬器的 YouTube Music 沒登入，停在登入畫面）" if opened else "沒有叫起 YouTube Music"))
print(adb2("install -r out/testplayer.apk"))
open_settings("提醒")
tap("^音樂 App：")
time.sleep(2)
dlg = texts()
picked = tap("測試播放器", exact=True, scroll=False)
time.sleep(1)
shot("設定_選音樂App")
record("J5", "設定選音樂 App（列出手機上的音樂 App）", "設定 → 提醒 → 音樂 App，看清單，選「測試播放器」",
       picked and scroll_find("音樂 App：測試播放器") is not None and "上次播的那個" in dlg, "清單：" + "、".join(s for s in dlg if s not in ("音樂 App",))[:80])
# J1b: music app closed but takes the play button while closed
adb(f"shell am force-stop {TP}")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(9)
log = adb("logcat -d -s TESTPLAYER:I Kaiche:I")
shot("播放_音樂App沒開")
playing_ui = scroll_find("^暫停$") is not None
record("J1b", "音樂 App 沒開時按「播放」就開始播（不用先自己去開 App）", "強制關掉音樂 App，主畫面按「播放」", "PLAY from" in log and playing_ui,
       ("音樂開始播放" if "PLAY from" in log else "音樂沒播") + ("，按鈕變「暫停」" if playing_ui else "，按鈕沒變"))
# J4 song and singer on the main screen; J3 next / previous / pause
t = main_texts()
song = next((s for s in t if "・祥嘞嘞" in s or "戲文說" in s), "")
record("J4", "主畫面顯示歌名・歌手", "播放中看音樂卡", bool(song), song or "沒有歌名")
clear_log()
tap("^下一首$")
time.sleep(2)
t = main_texts()
s2 = next((s for s in t if "第二首" in s), "")
tap("^上一首$")
time.sleep(2)
t = main_texts()
s1 = next((s for s in t if "戲文說" in s), "")
tp = adb("logcat -d -s TESTPLAYER:I")
shot("音樂_切歌")
record("J3", "上一首、下一首、暫停", "按「下一首」再按「上一首」，看歌名和音樂 App 收到的指令", "NEXT" in tp and "PREV" in tp and bool(s2) and bool(s1),
       f"下一首後：{s2 or '沒變'}；上一首後：{s1 or '沒變'}")
tap("^暫停$")
time.sleep(3)
record("J3b", "按「暫停」會停", "按「暫停」", "PAUSE" in adb("logcat -d -s TESTPLAYER:I"), "音樂停了")
# J1c + J2: music app ignores the play button while closed: open it, press play there, come back
adb(f"shell am force-stop {TP}")
adb("shell setprop debug.testplayer.ignore 1")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(14)
log = adb("logcat -d -s TESTPLAYER:I Kaiche:I")
fg = top_activity()
shot("播放_要打開App才播")
record("J1c", "音樂 App 關著時不理播放鍵，也會自動打開它並開始播", "測試播放器設成關著時不理播放鍵，按「播放」", "opened" in log and "PLAY from" in log,
       ("打開了 App、" if "opened" in log else "沒打開 App、") + ("開始播放" if "PLAY from" in log else "沒播放"))
record("J2", "播起來後回到原本畫面", "看最上層是哪個 App", P in fg, "回到粗發啦！" if P in fg else fg.strip()[:80])
# J2b without the overlay permission Android keeps the music app in front: say how to come back
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW deny")
start_main(); tap("^暫停$", scroll=False)
adb(f"shell am force-stop {TP}")
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(14)
start_main()
note = scroll_find("返回鍵")
record("J2b", "沒有懸浮視窗權限時，播起來後告訴你按返回鍵回來", "關掉懸浮視窗權限再按「播放」，回 App 看音樂卡", note is not None, note["text"] if note else "沒有說明")
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW allow")
# J6 the app never starts playing: say why
adb("shell setprop debug.testplayer.ignore 2")   # 2 = never plays at all
adb(f"shell am force-stop {TP}")
start_main(); tap("^暫停$", scroll=False)
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(14)
start_main()
note = scroll_find("沒有開始播")
record("J6", "播放失敗時寫原因", "測試播放器設成怎樣都不播，按「播放」", note is not None, note["text"] if note else "沒有說明")
adb("shell setprop debug.testplayer.ignore 0")
# B11 without notification access: play and skip still work, no song name
adb(f"shell cmd notification disallow_listener {P}/{P}.MusicListener")
adb(f"shell am force-stop {TP}")
time.sleep(1)
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(9)
tap("^下一首$")
time.sleep(2)
t = main_texts()
tp = adb("logcat -d -s TESTPLAYER:I")
shot("沒通知存取權_音樂")
record("B11", "缺通知存取權：音樂能播放、切歌，只是沒有歌名", "關掉通知存取權，按「播放」「下一首」", "PLAY from" in tp and "NEXT" in tp and not any("第二首" in s or "戲文說" in s for s in t) and any("通知存取權" in s for s in t),
       "能播、能切歌，" + ("沒有歌名，有寫要開通知存取權" if any("通知存取權" in s for s in t) else "但沒有說明"))
adb(f"shell cmd notification allow_listener {P}/{P}.MusicListener")
tap("^暫停$")
time.sleep(2)
print("PART drives: building real routes", flush=True)
# ====================================================================== real roads for the drives
SH = Shapes([("tdx_real/v2_Road_Traffic_SectionShape_Freeway.json", "F:"), ("tdx_real/v2_Road_Traffic_SectionShape_Highway.json", "H:")])
# the same camera list the app uses now: 「立即更新」 above downloaded the newest 警政署 list, so read it from the app
def police_cameras():
    """Download the newest 警政署 list from the very address the app's 「立即更新」 downloaded it from (the app logs it)."""
    import urllib.request
    url = E15A_URL[0] or "https://opdadm.moi.gov.tw/api/v1/no-auth/resource/api/dataset/EA5E6FCD-B82D-43B7-A5CF-E9893253187E/resource/833E7733-CBC9-4D08-8ACD-140349CA96E0/download"
    print("cameras for the test from", url, flush=True)
    try:
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (Linux; Android 16) test"})
        return urllib.request.urlopen(req, timeout=60).read().decode("utf-8-sig")
    except Exception as e:
        print("camera download:", e, flush=True)
        return ""


_app_cams = police_cameras() if E15A_OK[0] else ""
if _app_cams.count("\n") > 1000:
    open("shots/app_cameras.csv", "w", encoding="utf-8").write(_app_cams)
    CAMS = cameras("shots/app_cameras.csv")
    print("cameras from the app's downloaded list:", len(CAMS), flush=True)
else:
    CAMS = cameras()
    print("cameras from the list shipped in the app:", len(CAMS), flush=True)
for c in CAMS:
    c["type"] = road_type(c)
print("shapes", len(SH.secs), "cameras", len(CAMS), flush=True)


def turn_of(path, upto_m):
    """How much the road bends between its start and upto_m."""
    a = bearing(path[0], path[1])
    p, b = poly_at(path, upto_m)
    return angdiff(a, b)


def camera_route(kind, before_m, after_m=400, bend=None, prefer=None, exclude=()):
    """A real road leading to a camera of this kind (FREEWAY / EXPRESSWAY), from the TDX road shapes."""
    best = None
    for c in CAMS:
        if c["type"] != kind or c["dir"] is None or c["limit"] <= 0 or (c["lat"], c["lon"]) in exclude:
            continue
        p = (c["lat"], c["lon"])
        if not SH.match(p, c["dir"], 25, 30):
            continue
        back = SH.back(p, c["dir"], before_m)
        if poly_len(back) < before_m - 50:
            continue
        _, fwd = SH.follow(p, c["dir"], after_m)
        path = back + fwd[1:]
        # no other camera the same way within the stretch (so each alert is about this one)
        others = [o for o in CAMS if o is not c and o["dir"] is not None and dist(p, (o["lat"], o["lon"])) < before_m + after_m
                  and (lambda h: h[1] < 40 and angdiff(h[2], o["dir"]) < 60)(locate(path, (o["lat"], o["lon"])))]
        if others:
            continue
        t = turn_of(path, before_m - 1000) if before_m > 1100 else 0
        tb = angdiff(poly_at(path, max(0, before_m - 1000))[1], c["dir"])
        if bend == "straight" and (tb > 8 or locate(path, p)[1] > 25):
            continue
        if bend == "bend":
            # the camera is out of a straight look 1 km before it: the road turns at least 15° in that last km
            q, h = poly_at(path, before_m - 1000)
            from_q = dist(q, p) * math.sin(math.radians(angdiff(bearing(q, p), h)))
            if from_q < 60:
                continue
        score = (0 if prefer and re.search(prefer, c["addr"] + c["city"]) else 1, tb)
        if best is None or score < best[0]:
            best = (score, c, path)
    if not best:
        return None, None
    return best[1], best[2]


def general_route(before_m=1200, after_m=300, area=None, exclude=()):
    """A city-street camera with a real driving route through it (OSRM)."""
    cands = [c for c in CAMS if c["type"] == "GENERAL" and c["dir"] is not None and c["limit"] > 0 and (c["lat"], c["lon"]) not in exclude]
    if area:
        cands.sort(key=lambda c: 0 if re.search(area, c["city"] + c["addr"]) else 1)
    for c in cands[:40]:
        p = (c["lat"], c["lon"])
        a = move(p, (c["dir"] + 180) % 360, before_m)
        b = move(p, c["dir"], after_m)
        r = osrm(a, b)
        if not r:
            continue
        h = locate(r, p)
        # the street runs straight for the last 700 m before the camera (a camera just round a corner is a different case)
        straight = h and h[0] > 800 and all(angdiff(poly_at(r, h[0] - k)[1], c["dir"]) < 20 for k in range(50, 700, 50))
        if h and h[1] < 25 and angdiff(h[2], c["dir"]) < 30 and h[0] > before_m * 0.7 and straight:
            if not any(SH.match(q, None, 15) for q in r[:: max(1, len(r) // 30)]):
                return c, r
    return None, None


class Watch:
    """While driving: which sentences were said where (metres along the route) and which cameras were alerted."""

    def __init__(self, route, pts, kmh):
        self.route, self.pts, self.kmh = route, pts, kmh
        self.events = []
        self.seen = 0

    def step(self, i):
        if i % 2:
            return
        lines = adb("logcat -d -s Kaiche:I").splitlines()
        for l in lines[self.seen:]:
            m = re.search(r"TTS vol=\d+: (.*)", l)
            c = re.search(r"CAMALERT (\w+) cam=([\d.]+),([\d.]+) limit=(\d+) dist=(\d+)", l)
            if m:
                self.events.append(("say", i, m.group(1)))
            if c:
                self.events.append(("cam", i, (float(c.group(2)), float(c.group(3))), c.group(1), int(c.group(5))))
        self.seen = len(lines)

    def said(self):
        return [e[2] for e in self.events if e[0] == "say"]

    def cams(self):
        return [e for e in self.events if e[0] == "cam"]

    def m_at(self, i):
        return i * self.kmh / 3.6

    def wrong_alerts(self):
        """Alerts about a camera that is not on the road driven, or watches the other direction."""
        bad = []
        for e in self.cams():
            h = locate(self.route, e[2])
            cam = min(CAMS, key=lambda c: dist((c["lat"], c["lon"]), e[2]))
            cam = cam if dist((cam["lat"], cam["lon"]), e[2]) < 60 else None
            if h[1] > 45 or (cam and cam["dir"] is not None and angdiff(cam["dir"], h[2]) > 60):
                bad.append(f"{cam['addr'] if cam else e[2]}（離路 {int(h[1])} 公尺）")
        return bad


BEGUN = [False]   # begin() cleared the log just before 陪駕 started: keep what was said from then on


def drive_route(route, kmh, start_m=0.0, end_m=None, stops=None, on_step=None, clear=True):
    if clear and not BEGUN[0]:
        clear_log()
    BEGUN[0] = False
    pts = sample(route, kmh, start_m, end_m, stops)
    w = Watch(route, pts, kmh)

    def st(i):
        w.step(i)
        if on_step:
            on_step(i, w)
    drive(pts, 1.0, st)
    time.sleep(3)
    w.step(0)
    return w


def at_dist(route, m):
    p, _ = poly_at(route, m)
    return p


def fresh_app():
    """A new start of the app (as after a phone restart): reloads the road data from the stand-in server."""
    stop_drive()
    adb(f"shell am force-stop {P}")
    time.sleep(1)


def begin(route, start_m=0.0, back=True):
    """Stand at the start of the route, start 陪駕, go to the navigation-like screen (as with 導航王 in front)."""
    p = at_dist(route, start_m)
    geo(p[1], p[0])
    clear_log(); BEGUN[0] = True      # what is said as soon as 陪駕 starts counts too (the drive that follows keeps it)
    ok = start_drive()
    time.sleep(2)
    if back:
        adb(f"shell am start -n {TP}/.FakeNavActivity")
        time.sleep(2)
    return ok


cam_fw, r_fw = camera_route("FREEWAY", 2600, bend="straight", prefer="國道3號|國道1號")
cam_bend, r_bend = camera_route("FREEWAY", 2600, bend="bend", exclude=[(cam_fw["lat"], cam_fw["lon"])] if cam_fw else [])
cam_ex, r_ex = camera_route("EXPRESSWAY", 2000)
cam_gen, r_gen = general_route(area="彰化")
for nm, c, r in (("國道", cam_fw, r_fw), ("國道彎道", cam_bend, r_bend), ("快速道路", cam_ex, r_ex), ("一般道路", cam_gen, r_gen)):
    print("route", nm, c and c["addr"], c and c["limit"], r and int(poly_len(r)), flush=True)
print("PART E cameras", flush=True)


def first_second(w, cam, before_m):
    """Where (metres before the camera) the first and second alerts came."""
    f = [e for e in w.cams() if e[3] == "CameraFirst" and dist(e[2], (cam["lat"], cam["lon"])) < 60]
    s_ = [e for e in w.cams() if e[3] == "CameraSecond" and dist(e[2], (cam["lat"], cam["lon"])) < 60]
    fm = before_m - w.m_at(f[0][1]) if f else None
    sm = before_m - w.m_at(s_[0][1]) if s_ else None
    return fm, sm, (f[0][4] if f else None), (s_[0][4] if s_ else None)


PLAY_SEEN = []     # (test, play key on the floating window 1=⏸ 0=▶, music app's own state) at the moment each camera alert is said


def player_state():
    """1 = the test music app says it is playing, 0 = paused or stopped, None = unknown."""
    out = adb("shell dumpsys media_session")
    i = out.find("tw.aliang.testplayer")
    if i < 0:
        return None
    m = re.search(r"state=PlaybackState \{state=(\w+)", out[i:i + 4000])
    if not m:
        return None
    st = m.group(1)
    return 1 if st in ("3", "PLAYING") else 0


def cam_check(code, name, cam, route, before_m, kmh, first, second, how):
    fresh_app()
    begin(route)
    taken = set()
    ov_first = []      # the floating window right when the first alert is said: it should show the camera already

    def snap(i, w):
        # a picture of the navigation screen with the floating window the moment each alert is said
        for e in w.cams():
            if e[3] not in taken and dist(e[2], (cam["lat"], cam["lon"])) < 60:
                taken.add(e[3]); shot(f"{name}_{'第一次' if e[3] == 'CameraFirst' else '第二次'}提醒")
                raw_ = overlay_pos_raw()
                m_ = re.search(r"playing=(\d)", raw_)
                if m_:
                    PLAY_SEEN.append((code, int(m_.group(1)), player_state()))
                if e[3] == "CameraFirst":
                    ov_first.append(raw_)
    w = drive_route(route, kmh, on_step=snap)
    ov_cam = next((m.group(1) for m in [re.search(r"cam=(\S+)", x) for x in ov_first] if m), None)
    fm, sm, fd, sd = first_second(w, cam, before_m)
    said_ = [s for s in w.said() if "測速" in s]
    wrong = w.wrong_alerts()
    def spoken(m):
        return f"{m / 1000:g}公里" if m >= 1000 else f"{m}公尺"
    heard = any(spoken(first) in x for x in said_) and (second == 0 or any(spoken(second) in x for x in said_))
    ok = fm is not None and abs(fd - first) <= 60 and (second == 0 and sm is None or second > 0 and sm is not None and abs(sd - second) <= 60) and not wrong and heard and (not ov_first or ov_cam is not None)
    if not ok:
        dbg = [l.split("CAMDBG ", 1)[1] for l in adb("logcat -d -s Kaiche:D").splitlines() if "CAMDBG" in l]
        open(f"shots/{code}_測速判斷紀錄.txt", "w", encoding="utf-8").write("\n".join(dbg))
        with open(f"shots/{code}_路線.json", "w") as f:
            _json.dump({"route": route, "cam": [cam["lat"], cam["lon"]]}, f)
    record(code, name, how + f"；語音要說「{spoken(first)}」" + (f"和「{spoken(second)}」" if second else ""), ok, f"{cam['addr']}（限速 {cam['limit']}）：第一次在 {fd} 公尺報、第二次 {sd} 公尺；語音：{'／'.join(said_)[:120]}" + (f"；第一次報時懸浮窗顯示「{ov_cam.replace('_', ' ')}」" if ov_cam else ("；第一次報時懸浮窗沒有測速那一行" if ov_first else "")) + (f"；報錯的測速：{'、'.join(wrong)}" if wrong else ""))
    return w


if cam_fw:
    w_fw = cam_check("E1", "國道：前方 1000 公尺第一次、300 公尺第二次", cam_fw, r_fw, 2600, 100, 1000, 300, "照國道真實路形，時速 100 開向測速照相")
    record("E10a", "國道上不報旁邊別條路、對向的測速", "同一趟，檢查每一次報的測速都在開的這條路、同方向", not w_fw.wrong_alerts(), "；".join(w_fw.wrong_alerts()) or f"報了 {len(w_fw.cams())} 次，都在這條路上")
else:
    record("E1", "國道：前方 1000 公尺第一次、300 公尺第二次", "找國道測速", False, "找不到可用的國道路段")
if cam_ex:
    cam_check("E2", "快速道路：800／300 公尺", cam_ex, r_ex, 2000, 80, 800, 300, "照快速道路真實路形，時速 80")
else:
    record("E2", "快速道路：800／300 公尺", "找快速道路測速", False, "找不到可用的快速道路路段")
if cam_gen:
    w_gen = cam_check("E3", "一般道路：500／150 公尺", cam_gen, r_gen, locate(r_gen, (cam_gen["lat"], cam_gen["lon"]))[0], 45, 500, 150, "照市區真實道路（路線規劃算出來的街道），時速 45")
    record("E10b", "市區不報旁邊別條路、交叉路口另一條路的測速", "同一趟，檢查每一次報的測速都在開的這條路、同方向", not w_gen.wrong_alerts(), "；".join(w_gen.wrong_alerts()) or f"報了 {len(w_gen.cams())} 次，都在這條路上")
else:
    record("E3", "一般道路：500／150 公尺", "找市區測速和路線", False, "找不到可用的市區路線")
known = [(c, p, st) for c, p, st in PLAY_SEEN if st is not None]
bad = [(c, p, st) for c, p, st in known if p != st]
record("J7", "提醒念出來的時候，懸浮窗的播放鍵照音樂真正的狀態（沒在播就是 ▶，在播就是 ⏸）", "國道、快速道路、一般道路測速提醒念出來的那一刻，比對懸浮窗的播放鍵和音樂 App 自己的狀態",
       bool(known) and not bad,
       (f"比了 {len(known)} 次，都對（音樂 App {'在播' if known and known[0][2] else '暫停中'}，播放鍵 {'⏸' if known and known[0][1] else '▶'}）" if known and not bad
        else ("沒比到" if not known else "不一致：" + "、".join(f"{c} 播放鍵={'⏸' if p else '▶'} 音樂={'在播' if st else '暫停'}" for c, p, st in bad[:4]))))
if cam_bend:
    fresh_app()
    begin(r_bend)
    w = drive_route(r_bend, 100)
    fm, sm, fd, sd = first_second(w, cam_bend, 2600)
    q, h = poly_at(r_bend, 1600)
    off = dist(q, (cam_bend["lat"], cam_bend["lon"])) * math.sin(math.radians(angdiff(bearing(q, (cam_bend["lat"], cam_bend["lon"])), h)))
    shot("彎道後的測速")
    record("E9", "彎道後面的測速照相：照道路距離提早報（不是等轉過彎才報）", "照國道真實彎道開向測速（1 公里前時，測速在直線方向外 %d 公尺）" % off,
           fd is not None and abs(fd - 1000) <= 80, f"{cam_bend['addr']}：第一次在路上距離 {fd} 公尺報、第二次 {sd} 公尺")
else:
    record("E9", "彎道後面的測速照相", "找國道彎道", False, "找不到彎道後的國道測速")

if cam_fw:
    # E4 own distances: 國道 1500 and no second
    open_settings("提醒")
    lab, boxes = num_near("^國道$")
    set_num(boxes[0], "1500"); set_num(boxes[1], "0")
    w = cam_check("E4", "自己改距離後照新距離報；第二次填 0 就不報", cam_fw, r_fw, 2600, 100, 1500, 0, "設定把國道改成第一次 1500、第二次 0，再開同一段")
    open_settings("提醒")
    lab, boxes = num_near("^國道$")
    set_num(boxes[0], "1000"); set_num(boxes[1], "300")
    # E5 the other carriageway: a camera watching the other way is not announced; with 只報同方向 off it is
    opp = SH.back((cam_fw["lat"], cam_fw["lon"]), (cam_fw["dir"] + 180) % 360, 2000)
    if poly_len(opp) > 1500:
        _, fw2 = SH.follow((cam_fw["lat"], cam_fw["lon"]), (cam_fw["dir"] + 180) % 360, 400)
        r_opp = opp + fw2[1:]
        fresh_app(); begin(r_opp)
        w = drive_route(r_opp, 100)
        hit = [e for e in w.cams() if dist(e[2], (cam_fw["lat"], cam_fw["lon"])) < 60]
        record("E5", "只報同方向的測速（對向的不報）", "開對向車道經過同一支測速", not hit, "沒報" if not hit else "報了")
        open_settings("提醒")
        set_switch("只報跟我同方向的測速", False)
        fresh_app(); begin(r_opp)
        w = drive_route(r_opp, 100)
        hit = [e for e in w.cams() if dist(e[2], (cam_fw["lat"], cam_fw["lon"])) < 60]
        record("E5b", "關掉「只報同方向」時兩個方向都報", "關掉開關，再開對向車道", bool(hit), "有報" if hit else "沒報")
        open_settings("提醒")
        set_switch("只報跟我同方向的測速", True)
    else:
        record("E5", "只報同方向的測速（對向的不報）", "找對向車道", False, "找不到對向車道的路形")
    # E7 speeding: 20 over the limit, for longer than 3 s; repeated about every 8 s; the speed turns red
    over_kmh = cam_fw["limit"] + 20
    fresh_app(); begin(r_fw, back=False)
    red = {}

    def look(i, w):
        if i == int((2600 - 600) / (over_kmh / 3.6)) and not red:
            fn = shot("超速_主畫面車速紅字")
            n = find(r"^\d{2,3}$")
            if n:
                try:
                    from PIL import Image
                    im = Image.open(fn).convert("RGB").crop(n["b"])
                    px = list(im.getdata())
                    red["n"] = sum(1 for (r_, g, b) in px if r_ > 180 and g < 120 and b < 120)
                    red["txt"] = n["text"]
                except Exception as e:
                    red["err"] = str(e)
    w = drive_route(r_fw, over_kmh, on_step=look)
    ov = [e for e in w.events if e[0] == "say" and e[2].startswith("超速")]
    gaps = [b[1] - a[1] for a, b in zip(ov, ov[1:])]   # seconds (one GPS fix a second; looked at every 2 s)
    fm, _, _, _ = first_second(w, cam_fw, 2600)
    red_log = ui_log(r"speed \d+ red=true")
    record("E7", "超速：超過限速＋5 持續 3 秒才報「超速，限速 N」，之後約每 8 秒提醒，車速字變紅", f"時速 {over_kmh} 開過限速 {cam_fw['limit']} 的國道測速，主畫面開著",
           bool(ov) and all(g >= 6 for g in gaps) and (red.get("n", 0) > 30 or bool(red_log)),
           f"報了 {len(ov)} 次「{ov[0][2] if ov else ''}」，間隔 {gaps} 秒；車速字變紅：{red_log[0].split('KaicheUI', 1)[-1].strip(' :') if red_log else '沒有'}" + (f"（截圖上紅色點 {red['n']} 個）" if red.get("n") else ""))
    # E8 own tolerance 30: 20 over is not speeding
    open_settings("提醒")
    lab2, boxes2 = num_near("超過限速幾 km/h 才報超速")
    set_num(boxes2[0], "30")
    fresh_app(); begin(r_fw)
    w = drive_route(r_fw, over_kmh)
    ov = [s for s in w.said() if s.startswith("超速")]
    record("E8", "改「超過限速幾 km/h 才報超速」後照新值判斷", f"改成 30，再用時速 {over_kmh}（超過 20）開同一段", not ov and bool(w.cams()), "沒報超速，測速照常報" if not ov else "還是報超速")
    open_settings("提醒")
    lab2, boxes2 = num_near("超過限速幾 km/h 才報超速")
    set_num(boxes2[0], "5")
if cam_gen:
    # E6 crawling under 20 km/h: no camera alerts; switch off: alerts again
    before_g = locate(r_gen, (cam_gen["lat"], cam_gen["lon"]))[0]
    fresh_app(); begin(r_gen, start_m=max(0, before_g - 700))
    w = drive_route(r_gen, 15, start_m=max(0, before_g - 700), end_m=before_g + 50)
    record("E6", "車速低於 20 km/h 不報（塞車、巷子慢慢開）", "時速 15 慢慢開過市區測速", not w.cams(), "沒報" if not w.cams() else "報了")
    open_settings("提醒")
    set_switch("車速很慢（低於 20 km/h）時不報", False)
    fresh_app(); begin(r_gen, start_m=max(0, before_g - 700))
    w = drive_route(r_gen, 15, start_m=max(0, before_g - 700), end_m=before_g + 50)
    record("E6b", "關掉「車速很慢時不報」後照報", "關掉開關，同樣時速 15 開過", bool(w.cams()), "有報" if w.cams() else "沒報")
    open_settings("提醒")
    set_switch("車速很慢（低於 20 km/h）時不報", True)
print("PART F road", flush=True)
# ====================================================================== F road events and congestion, real TDX data
KIND_RE = [("事故", "事故|車禍|追撞|翻覆|擦撞|火燒車|起火"), ("障礙物", "障礙|故障|散落|掉落|落石|拋錨|異物|動物|坍方|土石"),
           ("封閉", "封閉|封路|改道|中斷|阻斷|禁止通行"), ("施工", "施工|工程|維護|養護|刨鋪|作業")]


def kind_of(t):
    for w, rx in KIND_RE:
        if re.search(rx, t):
            return w
    return None


def real_events():
    out = []
    for f, road in (("tdx_real/v1_Traffic_RoadEvent_LiveEvent_Freeway.json", "F"), ("tdx_real/v1_Traffic_RoadEvent_LiveEvent_Highway.json", "H")):
        try:
            d = _json.load(open(f, encoding="utf-8"))
        except Exception:
            continue
        for e in d.get("LiveEvents", []):
            m = re.search(r"POINT\s*\(\s*([\d.]+)\s+([\d.]+)", e.get("Positions", ""))
            if not m:
                continue
            loc = e.get("Location") or {}
            dtext = ""
            for v in (loc.values() if isinstance(loc, dict) else []):
                if isinstance(v, dict) and v.get("Direction"):
                    dtext = v["Direction"]
            if isinstance(loc, dict) and loc.get("Direction"):
                dtext = loc["Direction"]
            k = kind_of(e.get("EventTitle", "")) or kind_of(e.get("Description", ""))
            if not k:
                continue
            out.append({"id": e["EventID"], "lat": float(m.group(2)), "lon": float(m.group(1)), "dir": dir_parse(dtext), "kind": k,
                        "desc": e.get("Description", ""), "title": e.get("EventTitle", ""), "road": road})
    return out


EVS = real_events()
print("real events", len(EVS), flush=True)


def event_route(before_m=4000, after_m=500, exclude=()):
    for e in sorted(EVS, key=lambda e: (e["kind"] != "事故", e["road"] != "F")):
        if e["id"] in exclude or e["dir"] is None:
            continue
        p = (e["lat"], e["lon"])
        if not SH.match(p, e["dir"], 40, 40):
            continue
        back = SH.back(p, e["dir"], before_m)
        if poly_len(back) < before_m - 100:
            continue
        _, fwd = SH.follow(p, e["dir"], after_m)
        return e, back + fwd[1:]
    return None, None


def fake_event(eid, title, desc, p, dir_word, road="Freeway"):
    return {"EventID": eid, "EventTitle": title, "Description": desc, "Positions": f"POINT({p[1]:.6f} {p[0]:.6f})",
            "Location": {"FreeExpressHighway": {"Road": "測試", "Direction": dir_word}}, "Impact": {"Description": desc}, "_road": road}


DW = {0: "北向", 90: "東向", 180: "南向", 270: "西向"}


def dir_word(b):
    return DW[min(DW, key=lambda k: angdiff(k, b))]


ev1, r_ev = event_route()
real_ev = ev1 is not None
if not real_ev:
    # no usable event in TDX right now: put one on a real stretch of 國道 (marked as a test event)
    if r_fw:
        q, h = poly_at(r_fw, 2600)
        ev1 = {"id": "TEST-ON-ROAD", "lat": q[0], "lon": q[1], "dir": h, "kind": "事故", "desc": "測試事件 國道 事故 佔用內側車道", "title": "事故"}
        r_ev = r_fw[:]
        ctl("/ctl/events", [fake_event("TEST-ON-ROAD", "事故", ev1["desc"], q, dir_word(h))])
print("event route:", ev1 and (ev1["id"], ev1["kind"], ev1["desc"][:40], real_ev), flush=True)
EV_AT = locate(r_ev, (ev1["lat"], ev1["lon"]))[0] if ev1 else 0
# test events where a straight look would have found them, but they are not on the road driven
extra = []
if ev1:
    s0 = at_dist(r_ev, 0); h0 = bearing(r_ev[0], r_ev[1])
    side = move(at_dist(r_ev, 2000), (poly_at(r_ev, 2000)[1] + 90) % 360, 350)          # road alongside, 350 m to the right
    behind = move(s0, (h0 + 180) % 360, 600)                                            # already passed
    straight = move(s0, h0, 3000)                                                       # straight ahead along the first heading
    straight_ok = locate(r_ev, straight)[1] > 250                                        # only if the road has turned away from it
    extra = [fake_event("TEST-SIDE", "事故", "測試 旁邊平行道路 事故", side, dir_word(h0)),
             fake_event("TEST-BEHIND", "事故", "測試 已經開過的地方 事故", behind, dir_word(h0))]
    if straight_ok:
        extra.append(fake_event("TEST-STRAIGHT", "事故", "測試 直線前方另一條路 事故", straight, dir_word(h0)))
    opp_dir = dir_word((ev1["dir"] + 180) % 360) if ev1["dir"] is not None else "北向"
    extra.append(fake_event("TEST-OPPOSITE", "事故", "測試 對向車道 事故", move((ev1["lat"], ev1["lon"]), (poly_at(r_ev, EV_AT)[1] - 90) % 360, 30), opp_dir))
    ctl("/ctl/events", extra + ([fake_event("TEST-ON-ROAD", "事故", ev1["desc"], (ev1["lat"], ev1["lon"]), dir_word(ev1["dir"]))] if not real_ev else []))


def card_has(pattern, rc=None):
    rc = road_card() if rc is None else rc
    return next((s for s in rc if re.search(pattern, s)), None)


if ev1:
    key = re.escape(re.sub(r"\s+", " ", ev1["desc"])[:12])
    fresh_app()
    begin(r_ev, back=False)
    seen = {}
    bgc = Bg()
    stop_m = EV_AT - 1500

    def chk_first(m):
        rc = road_card()
        if card_has(key, rc) and "first" not in seen:
            seen["first"] = (EV_AT - m, card_has(key, rc))
            shot("前方路況_真實事件")
            seen["card"] = rc
            seen["fake"] = [x for x in rc if "測試 " in x]

    def chk_stop():
        seen["stopped"] = card_has(key)
        shot("前方路況_停車時")

    def look_ev(i, w):
        m = min(w.m_at(i), stop_m) if i * 90 / 3.6 < stop_m else w.m_at(i - 25)
        if "first" not in seen and i % 4 == 0:
            bgc.run(lambda m=m: chk_first(m))
        if "stopq" not in seen and stop_m <= i * 90 / 3.6 and i * 90 / 3.6 - stop_m < 30:
            seen["stopq"] = True
            bgc.wait(40)
            bgc.run(chk_stop)
    w = drive_route(r_ev, 90, stops={stop_m: 25}, on_step=look_ev)
    bgc.wait(60)
    time.sleep(12)
    gone = card_has(key) is None
    shot("前方路況_開過以後")
    spoken = [s for s in w.said() if ev1["kind"] in s and "前方" in s]
    record("F1", "前方路況只看正在走的那條路、同方向、還沒開到的路段", ("真實 TDX 事件" if real_ev else "國道真實路形上的測試事件") + f"「{ev1['desc'][:30]}」，照真實路形從 4 公里前開過去",
           "first" in seen, f"在路上距離約 {int(seen['first'][0]) if 'first' in seen else '?'} 公尺時出現：{seen['first'][1] if 'first' in seen else '沒出現'}")
    record("F3", "旁邊平行道路、交叉道路、已經開過的事故不報", "同一趟加了 " + "、".join(e["Description"][3:] for e in extra if e["EventID"] != "TEST-OPPOSITE") + "（直線看都在前方附近）",
           "first" in seen and not seen.get("fake"), "路況卡只有這條路上的那一則" if not seen.get("fake") else "多報了：" + "；".join(seen["fake"]))
    record("F2", "對向車道的事故不報", "同一趟在事故旁 30 公尺的對向車道加一則事故", "first" in seen and not any("對向" in x for x in seen.get("card", [])), "沒報對向的")
    record("F5", "第一次在前方看到某則事故時語音報一次", "看這一趟的語音", len(spoken) == 1, "；".join(spoken) or "沒報")
    record("F9", "主畫面的路況一直留著，停紅燈不消失，開過才消失", "停 25 秒時看、開過 500 公尺再等 12 秒看", seen.get("stopped") is not None and gone,
           f"停車時={'還在' if seen.get('stopped') else '不見了'}；開過以後={'已消失' if gone else '還在'}")
    # F2 on the other carriageway itself
    opp = SH.back((ev1["lat"], ev1["lon"]), (ev1["dir"] + 180) % 360, 3000)
    if poly_len(opp) > 2000:
        _, f2 = SH.follow((ev1["lat"], ev1["lon"]), (ev1["dir"] + 180) % 360, 400)
        r_o = opp + f2[1:]
        # only the event itself (the test event on the other carriageway would be on this side's road)
        ctl("/ctl/events", [] if real_ev else [fake_event("TEST-ON-ROAD", "事故", ev1["desc"], (ev1["lat"], ev1["lon"]), dir_word(ev1["dir"]))])
        fresh_app(); begin(r_o, back=False)
        found = {}
        bgo = Bg()

        def chk_o():
            rc = road_card()
            if card_has(key, rc):
                found["x"] = card_has(key, rc)

        def look_o(i, w):
            if i % 6 == 4:
                bgo.run(chk_o)
        w = drive_route(r_o, 90, on_step=look_o)
        bgo.wait(60)
        shot("對向車道開過")
        said_ev = [s for s in w.said() if ev1["kind"] in s]
        record("F2b", "開在對向車道經過同一則事故，不報", "照真實路形在對向車道開過那則事故", "x" not in found and not said_ev,
               ("沒報" if "x" not in found else "路況卡有：" + found["x"]) + ("；語音：" + "；".join(said_ev) if said_ev else ""))
        ctl("/ctl/events", extra + ([fake_event("TEST-ON-ROAD", "事故", ev1["desc"], (ev1["lat"], ev1["lon"]), dir_word(ev1["dir"]))] if not real_ev else []))
    # F9b changing road: leave the 國道 before the event (off the road to the side): it goes away within a few hundred metres
    fresh_app(); begin(r_ev, back=False)
    w = drive_route(r_ev, 90, end_m=EV_AT - 2500)
    had = card_has(key) is not None
    p0, h0 = poly_at(r_ev, EV_AT - 2500)
    off_road = [move(p0, (h0 + 70) % 360, 30 * k) for k in range(1, 40)]
    drive([(q[1], q[0]) for q in off_road], 1.0)
    time.sleep(12)
    left = card_has(key) is None
    shot("換別條路以後")
    record("F9b", "轉進別條路以後，原本那條路的事故會消失", "看到事故後，在它前面 2.5 公里離開那條路開 1 公里", had and left, f"離開前={'有' if had else '沒有'}；離開後={'已消失' if left else '還在'}")
else:
    for c_ in ("F1", "F2", "F3", "F5", "F9"):
        record(c_, "前方路況", "找事件", False, "沒有可用的路況資料")
# ---- F4: small lanes and city streets: nothing from the 國道 is "ahead"
LANE_WHY = []


def lane_route():
    """Real lanes and small streets (OSRM driving routes): mostly off every 國道/省道/快速道路 shape (crossing one is fine)."""
    tries = (((24.0790, 120.5420), (24.0748, 120.5368)), ((24.0812, 120.5395), (24.0770, 120.5452)), ((24.0725, 120.5440), (24.0768, 120.5395)),
             ((24.0858, 120.5385), (24.0832, 120.5440)), ((24.0548, 120.4352), (24.0518, 120.4318)), ((25.0555, 121.2105), (25.0605, 121.2155)))
    for a, b in tries:
        r = osrm(a, b)
        if not r:
            LANE_WHY.append(f"{a}->{b}: 路線規劃沒回應"); continue
        L = poly_len(r)
        on = [q for q in sample_pts(r, 20) if SH.match(q, None, 15)]
        LANE_WHY.append(f"{a}->{b}: {int(L)} m，{len(on)} 個點在省道上")
        if L > 600 and len(on) <= 3:
            return r
    return None


def sample_pts(r, step):
    out = []
    m = 0.0
    while m <= poly_len(r):
        out.append(poly_at(r, m)[0]); m += step
    return out


r_lane = lane_route()
if r_lane:
    s0 = r_lane[0]; h0 = bearing(r_lane[0], r_lane[min(3, len(r_lane) - 1)])
    ctl("/ctl/events", extra + [fake_event("TEST-LANE", "事故", "測試 巷子直線前方的大路 事故", move(s0, h0, 800), dir_word(h0), "Highway")])
    fresh_app(); begin(r_lane, back=False)
    got = {}
    bgl = Bg()

    def chk_l():
        rc = road_card()
        got["rc"] = rc
        got["place"] = next((x for x in page_texts() if re.search(r"^(北|南|東|西|東北|東南|西南|西北)向・", x)), "")

    def look_l(i, w):
        if i == 40:
            bgl.run(chk_l)
    w = drive_route(r_lane, 18, stops={300: 10}, on_step=look_l)
    bgl.wait(60)
    shot("小巷_路況卡")
    rc = got.get("rc") or road_card()
    record("F4", "在一般道路、小巷時不亂報，並寫明這種路沒有即時路況", "照彰化市區真實巷弄開（時速 18、中間停 10 秒），巷子直線前方 800 公尺加一則大路事故",
           not any("測試 " in x for x in rc) and any("一般道路" in x for x in rc) and not any("事故" in s for s in w.said()), "／".join(rc[1:4])[:140])
    pl = got.get("place", "")
    record("C3b", "在一般道路、巷子裡，位置文字寫出路名或巷名", "同一趟巷弄，看主畫面車速下面那行", re.search(r"(路|街|巷|弄|大道)", pl.split("・", 1)[-1]) is not None, pl or "沒有位置文字")
    record("E10c", "巷子裡不報附近大路上的測速", "同一趟，檢查有沒有報不在這條巷子上的測速", not w.wrong_alerts(), "；".join(w.wrong_alerts()) or f"報了 {len(w.cams())} 次，都在這條路上")
else:
    record("F4", "在一般道路、小巷時不亂報", "找巷弄路線", False, "沒有合適的巷弄路線：" + "；".join(LANE_WHY))

# ---- F6 congestion, F7 closure (on the same real road), F8 settings
if ev1:
    used, path_ahead = SH.follow(at_dist(r_ev, 0), bearing(r_ev[0], r_ev[1]), 8000)
    acc = 0.0
    slow_sec = None
    for sid in used:
        L = poly_len(SH.secs[sid])
        if acc > 1500 and sid.startswith(("F:", "H:")):
            slow_sec = sid
            break
        acc += L
    if slow_sec:
        ctl("/ctl/live", {slow_sec.split(":", 1)[1]: 20})
        ctl("/ctl/events", extra + [fake_event("TEST-CLOSE", "道路封閉", "測試 前方道路封閉 改道", at_dist(r_ev, min(EV_AT - 800, 3000)), dir_word(bearing(r_ev[0], r_ev[1])))])
        fresh_app(); begin(r_ev, back=False)
        got = {}
        bgj = Bg()

        def chk_j():
            rc = road_card()
            if any(x == "車多" for x in rc):
                got["jam"] = rc
                shot("前方路況_塞車")
            if any(x == "封閉" for x in rc):
                got["close"] = rc

        def look_j(i, w):
            if i % 5 == 2 and not (got.get("jam") and got.get("close")):
                bgj.run(chk_j)
        w = drive_route(r_ev, 90, end_m=1500, on_step=look_j)
        bgj.wait(60)
        jam_say = [s for s in w.said() if "塞車" in s]
        cl_say = [s for s in w.said() if "封閉" in s or "改道" in s]
        jl = got.get("jam", [])
        jline = next((jl[k + 1] + "／" + (jl[k + 2] if k + 2 < len(jl) else "") for k, x in enumerate(jl) if x == "車多"), "")
        record("F6", "塞車：前方路段平均車速低於設定值，報距離和車速，寫大約慢幾分鐘", "把這條路前方一個真實路段的車速改成 20（測試伺服器），照路開過去",
               bool(jam_say) and "20 km/h" in jline and ("慢約" in jline or "車速變慢" in jline), f"語音：{'；'.join(jam_say)}；路況卡：{jline}")
        record("F7", "道路封閉", "前方加一則「道路封閉」", bool(got.get("close")) and bool(cl_say), "語音：" + "；".join(cl_say))
        # F8 settings: jam speed 10 => a 20 km/h section is not a jam
        open_settings("路況與天氣")
        lab, bx = num_near("車速低於多少算塞車")
        set_num(bx[0], "10")
        fresh_app(); begin(r_ev, back=False)
        w = drive_route(r_ev, 90, end_m=1500)
        record("F8a", "設定「車速低於多少算塞車」", "改成 10 km/h，再開同一段（那段是 20 km/h）", not [s for s in w.said() if "塞車" in s], "沒報塞車")
        open_settings("路況與天氣")
        lab, bx = num_near("車速低於多少算塞車")
        set_num(bx[0], "40")
        ctl("/ctl/live", {})
    else:
        record("F6", "塞車", "找前方路段", False, "這條路前方找不到可以改車速的路段")
    # F8b what to report: the event's kind switched off; F8c which roads: 國道/省道 off; F8d how far ahead
    kind_label = {"事故": "事故", "施工": "施工", "封閉": "封閉・改道", "障礙物": "障礙物・故障車"}[ev1["kind"]]
    road_label = "國道" if ev1.get("road", "F") == "F" else ("快速道路" if re.search("台6[1-8]|快速", ev1["desc"]) else "省道")
    ctl("/ctl/events", extra if real_ev else extra + [fake_event("TEST-ON-ROAD", "事故", ev1["desc"], (ev1["lat"], ev1["lon"]), dir_word(ev1["dir"]))])
    for code, label, how in (("F8b", kind_label, f"關掉「要報的事」裡的「{kind_label}」"), ("F8c", road_label, f"關掉「道路」裡的「{road_label}」")):
        open_settings("路況與天氣")
        set_switch(label, False)
        fresh_app(); begin(r_ev, back=False)
        w = drive_route(r_ev, 90, end_m=EV_AT - 300)
        rc = road_card()
        record(code, "設定要報的" + ("事" if code == "F8b" else "道路"), how + "，再開同一段", card_has(key, rc) is None and not any(ev1["kind"] in s for s in w.said()), "沒報" if card_has(key, rc) is None else "還是報了")
        open_settings("路況與天氣")
        set_switch(label, True)
    open_settings("路況與天氣")
    lab, bx = num_near("看前方幾公里")
    set_num(bx[0], "2")
    fresh_app(); begin(r_ev, back=False)
    seen2 = {}
    bg2 = Bg()

    def chk2(m):
        line = card_has(key)
        if line and "m" not in seen2:
            seen2["m"] = EV_AT - m
            km = re.search(r"前方 ([\d.]+) km", line)
            seen2["shown"] = float(km.group(1)) if km else None
            seen2["line"] = line

    def look2(i, w):
        if i % 4 == 0:
            bg2.run(lambda m=w.m_at(i): chk2(m))
    w = drive_route(r_ev, 90, end_m=EV_AT, on_step=look2)
    bg2.wait(60)
    # a 施工 or 事故 can cover a stretch of road: the card counts to where it starts, so judge by the distance it shows
    record("F8d", "設定「看前方幾公里」", "改成 2 公里，從 4 公里前開過去，看事件第一次出現時寫的距離", seen2.get("shown") is not None and seen2["shown"] <= 2.05,
           f"第一次出現：「{seen2.get('line', '')}」（離事件中心點約 {int(seen2.get('m', -1))} 公尺）" if "m" in seen2 else "沒出現")
    open_settings("路況與天氣")
    lab, bx = num_near("看前方幾公里")
    set_num(bx[0], "10")
# ---- F10 the floating window shows road news only briefly; F11 refresh interval; F17 no network
if ev1:
    fresh_app(); begin(r_ev, back=True)
    flashes = []

    def look_f(i, w):
        if i % 2 == 0:
            flashes.append((i, "news=1" in overlay_pos_raw()))
    w = drive_route(r_ev, 90, end_m=EV_AT - 600, on_step=look_f)
    on = [i for i, v in flashes if v]
    # each road or weather news stays on the window about 8 seconds while it is said; two in a row (a 特報 at the start,
    # then the event) make one longer stretch, so judge the total against how many were said
    news_said = [x for x in w.said() if "測速" not in x and "超速" not in x]
    record("F10", "懸浮小視窗的路況只在報的時候閃一下", "在導航畫面開向事件，每 2 秒看懸浮窗那一行，對照念了幾則",
           bool(on) and len(on) * 2 <= 10 * max(1, len(news_said)) + 2 and not flashes[-1][1],
           (f"出現 {len(on)} 次觀察（第 {on[0]} 到第 {on[-1]} 秒），這段念了 {len(news_said)} 則：{'／'.join(news_said)[:80]}，之後收起") if on else "沒出現")
    stop_drive()
# F11: every 2 minutes vs the default 5 minutes (counted at the stand-in server)
open_settings("路況與天氣")
lab, bx = num_near("路況和天氣每")
set_num(bx[0], "2")
fresh_app()
p = at_dist(r_ev or r_fw, 0)
geo(p[1], p[0])
n0 = len([l for l in mock_log() if "LiveEvent/Freeway" in l])
w0 = len([l for l in mock_log() if "O-A0002-001" in l])
start_drive()
for k in range(int(5.5 * 60 / 5)):
    geo(p[1], p[0]); time.sleep(5)
n1 = len([l for l in mock_log() if "LiveEvent/Freeway" in l])
w1 = len([l for l in mock_log() if "O-A0002-001" in l])
record("G10", "天氣最快 10 分鐘更新一次", "同一段 5.5 分鐘（路況設每 2 分鐘），數天氣查詢", w1 - w0 <= 1, f"天氣查了 {w1 - w0} 次")
record("F11", "多久更新一次（2–60 分鐘）", "改成每 2 分鐘，陪駕 5.5 分鐘，數測試伺服器收到幾次路況查詢", 3 <= n1 - n0 <= 4, f"5.5 分鐘內查了 {n1 - n0} 次（每 2 分鐘一次應該是 3 次）")
# F17 no network: says why and keeps showing the earlier data with its time
adb("shell cmd connectivity airplane-mode enable")
for k in range(int(2.5 * 60 / 5)):
    geo(p[1], p[0]); time.sleep(5)
rc = road_card()
# choosing the destination again asks for new weather at once (it fails without network)
start_main()
n = scroll_find("^換目的地$")
if n:
    tap_xy(*center(n)); time.sleep(1.5)
    press_system(["^不選（只看家和前方）$"], 4)
time.sleep(4)
t = main_texts()
shot("沒網路_路況和天氣")
note = next((s for s in rc if "連線逾時" in s or "沒有網路" in s), "")
record("F17", "連不上網路時寫原因，先顯示上次的資料", "陪駕中開飛航模式，等下一次更新", "先顯示" in note, note or "／".join(rc[:3]))
wn = next((s for s in t if s.startswith("連不上")), "")
record("G11a", "天氣連不上時也寫原因和上次資料的時間", "同上看天氣卡", "先顯示" in wn, wn or "沒寫")
adb("shell cmd connectivity airplane-mode disable")
stop_drive()
open_settings("路況與天氣")
lab, bx = num_near("路況和天氣每")
set_num(bx[0], "5")
print("PART G weather", flush=True)
# ====================================================================== G weather (real CWA data recorded with the public test key, plus test stations)
r_w = r_fw or r_ev
if r_w:
    # here: real nearest station; ahead: a rain gauge 6 km on along the road with heavy rain, a light one at 3 km, fog at 9 km
    ahead6 = at_dist(r_w, 2600 + 6000) if poly_len(r_w) > 8600 else move(at_dist(r_w, 0), bearing(r_w[0], r_w[1]), 6000)
    used, longer = SH.follow(at_dist(r_w, 0), bearing(r_w[0], r_w[1]), 12000)
    # the test's own road follower can stop at a section end the app carries on through: then use the driven route itself,
    # so the rain and fog stations really stand beside the road the car takes
    wx_route_note = f"照路往前 {int(poly_len(longer))} 公尺"
    if poly_len(longer) < 10000 and poly_len(r_w) >= 10000:
        longer = r_w
        wx_route_note = f"照開的路線（{int(poly_len(r_w))} 公尺）"
    print("weather route:", wx_route_note, flush=True)
    rain_p = at_dist(longer, 6000) if poly_len(longer) > 6500 else ahead6
    light_p = at_dist(longer, 3000)
    fog_p = at_dist(longer, 9000) if poly_len(longer) > 9500 else at_dist(longer, poly_len(longer) - 200)
    county = None
    ctl("/ctl/cwa", {"rain": [{"lat": light_p[0], "lon": light_p[1], "p1h": 1.0, "p10m": 0.5}, {"lat": rain_p[0], "lon": rain_p[1], "p1h": 22, "p10m": 6}],
                     "obs": [{"lat": fog_p[0], "lon": fog_p[1], "weather": "有霧", "vis": "0.2", "temp": 18}]})
    fresh_app(); begin(longer, back=False)
    time.sleep(3)
    w = drive_route(longer, 90, end_m=1500)
    t = main_texts()
    shot("天氣_前方下雨")
    here = next((t[k + 1] for k, s in enumerate(t) if s == "現在這裡" and k + 1 < len(t)), "")
    ahead = next((t[k + 1] for k, s in enumerate(t) if re.match(r"^前方 \d+ 公里$", s) and k + 1 < len(t)), "")
    alabel = next((s for s in t if re.match(r"^前方 \d+ 公里$", s)), "")
    record("G1", "現在這裡：最近測站的天氣、溫度", "國道上看天氣卡（氣象署真實測站資料）", re.search(r"\d+°", here) is not None, here)
    record("G2", "前方：前方會不會下雨、起霧", "在前方 6 公里的路邊放一個每小時 22 毫米的雨量站（3 公里處放小雨），照路開", "大雨" in ahead or "雨" in ahead, f"{alabel}：{ahead}")
    rs = [s for s in w.said() if "下雨" in s or "下大雨" in s]
    record("G3", "前方下雨語音提醒（小雨不報）", "同一趟聽語音", bool(rs) and not any("小雨" in s for s in w.said()), "；".join(rs) or "沒報")
    w2 = drive_route(longer, 90, start_m=1500, end_m=2500, clear=False)
    rs2 = [s for s in w2.said() if "下雨" in s or "下大雨" in s]
    record("G3b", "同一場雨 20 分鐘內不重複報", "繼續開 1 公里", len(rs2) == len(rs), f"總共報了 {len(rs2)} 次")
    fs = [s for s in w2.said() if "起霧" in s]
    wx_log = [l.split("weather ahead ", 1)[1] for l in adb("logcat -d -s Kaiche:I").splitlines() if "weather ahead " in l]
    fog_at = locate(longer, fog_p)
    record("G3c", "前方起霧提醒", "在路邊（路線上第 9 公里）放一個「有霧、能見度 0.2 公里」的測站，照路開", bool(fs),
           ("；".join(fs) + f"（測站在路線上第 {int(fog_at[0])} 公尺，離路 {int(fog_at[1])} 公尺）") if fs else ("沒報；App 看到的前方：" + " / ".join(wx_log[-3:]) + f"；測站在路線上第 {int(fog_at[0])} 公尺，{wx_route_note}"))
    stop_drive()
    # G4 warnings: a 大雨特報 for the county the car is in
    cty = None
    best_c = None
    for fn in ("tdx_real/cwa_O-A0001-001.json", "tdx_real/cwa_O-A0002-001.json"):
        try:
            d = _json.load(open(fn, encoding="utf-8"))
        except Exception as e:
            print("county", fn, e); continue
        for st in (d.get("records") or {}).get("Station", []):
            g = st.get("GeoInfo") or {}
            for c_ in g.get("Coordinates") or []:
                try:
                    dd = dist((float(c_["StationLatitude"]), float(c_["StationLongitude"])), at_dist(longer, 0))
                except Exception:
                    continue
                if g.get("CountyName") and (best_c is None or dd < best_c[0]):
                    best_c = (dd, g["CountyName"])
    cty = best_c[1] if best_c else None
    print("county for warnings:", best_c, flush=True)
    if not cty:
        record("G4", "大雨豪雨、強風低溫特報語音提醒", "找車子所在的縣市", False, "從氣象署測站資料找不到縣市")
    if cty:
        ctl("/ctl/cwa", {"warn": [{"county": cty, "phen": "豪雨"}, {"county": cty, "phen": "陸上強風"}]})
        fresh_app(); begin(longer, back=False)     # a warning is said as soon as 陪駕 starts: begin() keeps that part of the log
        w = drive_route(longer, 90, end_m=1200)
        t = main_texts()
        warn_cell = next((t[k + 1] for k, s in enumerate(t) if s == "特報" and k + 1 < len(t)), "")
        ws = [s for s in w.said() if "特報" in s]
        record("G4", "大雨豪雨、強風低溫特報語音提醒", f"給 {cty} 加豪雨特報和陸上強風特報，開一段", any("豪雨" in s for s in ws) and any("強風" in s for s in ws), "；".join(ws))
        record("G6", "特報格列出所在縣市的特報", "看天氣卡的特報格", "豪雨" in warn_cell, warn_cell)
        open_settings("路況與天氣")
        ok1 = set_switch("大雨・豪雨特報", False) or set_switch("大雨・豪雨特報", False)
        ok2 = set_switch("強風・低溫特報", False) or set_switch("強風・低溫特報", False)
        shot("特報開關_關掉")
        fresh_app()
        open_settings("路況與天氣")
        st1, _ = switch_state("大雨・豪雨特報"); st2, _ = switch_state("強風・低溫特報")
        fresh_app(); begin(longer, back=False)
        w = drive_route(longer, 90, end_m=1200)
        ws = [s for s in w.said() if "特報" in s]
        sw_note = f"App 重開後兩個開關={'關' if st1 is False else st1}、{'關' if st2 is False else st2}"
        record("G4b", "特報提醒可以分別關掉", "關掉「大雨・豪雨特報」「強風・低溫特報」，App 重開後再開同一段", not ws and st1 is False and st2 is False,
               (("沒報" if not ws else "還是報了：" + "；".join(ws)) + "；" + sw_note + ("" if ok1 and ok2 else "；開關沒按到")))
        open_settings("路況與天氣")
        set_switch("大雨・豪雨特報", True)
        set_switch("強風・低溫特報", True)
        set_switch("前方下雨", False)
        ctl("/ctl/cwa", {"rain": [{"lat": rain_p[0], "lon": rain_p[1], "p1h": 22, "p10m": 6}]})
        fresh_app(); begin(longer, back=False)
        w = drive_route(longer, 90, end_m=1500)
        rs = [s for s in w.said() if "下雨" in s or "下大雨" in s]
        record("G4c", "「前方下雨」關掉後不報下雨", "關掉「前方下雨」，再開同一段", not rs, "沒報" if not rs else "還是報了")
        open_settings("路況與天氣")
        set_switch("前方下雨", True)
    ctl("/ctl/cwa", {})
    stop_drive()

# G5/G7 home and destinations
open_settings("路況與天氣")
dests = [s for s in page_texts() if re.match(r"^[^（）]+（[^（）]+[縣市]）$", s)]
record("G7a", "目的地預設有彰化市、土庫鎮、斗六工業區、臺南市；家預設桃園市大園區", "打開路況與天氣分頁看「家」和「目的地」",
       all(any(x in s for s in dests) for x in ("彰化市", "土庫鎮", "斗六工業區", "臺南市")) and scroll_find("大園區") is not None, "目的地：" + "、".join(dests))
n = scroll_find("^＋新增地點$")
if n:
    tap_xy(*center(n)); time.sleep(2)
dlg_open = find("^新增地點$") is not None
box = next((x for x in dump() if "EditText" in x["cls"]), None)
if box:
    tap_xy(*center(box)); time.sleep(0.5)
    type_chinese("鹿港鎮")
shot("新增地點_填好")
adb("shell input keyevent KEYCODE_BACK") if find("^加入$") is None else None   # close the keyboard only if it hides the button
time.sleep(0.8)
press_system(["^加入$"], 4)
time.sleep(1.5)
added = scroll_find("鹿港鎮（彰化縣）")
shot("新增地點")
record("G7b", "新增目的地", "按「＋新增地點」，縣市用預設的彰化縣、地名打「鹿港鎮」，按「加入」", added is not None, added["text"] if added else f"沒加進去（對話框有打開={dlg_open}，輸入框={box is not None}）")
if added:
    nodes = dump()
    dl = [x for x in nodes if x["text"] == "刪除" and abs(x["b"][1] - added["b"][1]) < 80]
    if dl:
        tap_xy(*center(dl[0])); time.sleep(1)
record("G7c", "刪除目的地", "按那一列的「刪除」", added is not None and scroll_find("鹿港鎮（彰化縣）") is None, "刪掉了" if added else "沒有可刪的")
start_main()
n = scroll_find("^換目的地$")
if n:
    tap_xy(*center(n)); time.sleep(1.5)
dlg = texts()
press_system(["^彰化市$"], 4)
time.sleep(8)
t = main_texts()
shot("目的地_彰化市")
dest_cell = next((t[k + 1] for k, s in enumerate(t) if s.startswith("目的地・彰化市") and k + 1 < len(t)), "")
home_cell = next((t[k + 1] for k, s in enumerate(t) if s.startswith("家・") and k + 1 < len(t)), "")
record("C10", "「換目的地」：選地點、不選、新增地點", "主畫面按「換目的地」看選項，選彰化市", "不選（只看家和前方）" in dlg and "新增地點" in dlg and "目的地：彰化市" in t,
       "選項：" + "、".join(x for x in dlg if x not in ("這趟去哪裡",))[:80])
record("G5", "家和目的地的預報（溫度、天氣、降雨機率）", "目的地選彰化市後看天氣卡（氣象署真實預報）", re.search(r"\d+°", dest_cell) is not None and re.search(r"\d+°", home_cell) is not None,
       f"家：{home_cell}；目的地：{dest_cell}")
# G11b messages when data is missing
ctl("/ctl/cwa", {"nofc": ["彰化縣"]})
fresh_app()
start_main()
n = scroll_find("^換目的地$")
if n:
    tap_xy(*center(n)); time.sleep(1.5); press_system(["^彰化市$"], 4)
time.sleep(8)
t = main_texts()
nofc = next((t[k + 1] for k, s in enumerate(t) if s.startswith("目的地・") and k + 1 < len(t)), "")
geo(119.30, 23.00)   # out in the Taiwan Strait, far from any station
time.sleep(3)
start_drive()
time.sleep(25)
t2 = main_texts()
here2 = next((t2[k + 1] for k, s in enumerate(t2) if s == "現在這裡" and k + 1 < len(t2)), "")
ahead2 = next((t2[k + 1] for k, s in enumerate(t2) if re.match(r"^前方 \d+ 公里$", s) and k + 1 < len(t2)), "")
shot("天氣_資料不足")
record("G11b", "資料不足時的說明：還沒有預報、附近沒有測站資料、開動後就知道往哪開", "目的地的預報拿掉；車停在海上（附近沒有測站）、還沒開動",
       "還沒有預報" in nofc and "附近沒有測站資料" in here2 and "開動後就知道往哪開" in ahead2, f"目的地：{nofc}；現在這裡：{here2}；前方：{ahead2}")
stop_drive()
ctl("/ctl/cwa", {})
start_main()
n = scroll_find("^換目的地$")
if n:
    tap_xy(*center(n)); time.sleep(1.5); press_system(["^不選（只看家和前方）$"], 4)
open_settings("路況與天氣")
sps = [x for x in dump() if "Spinner" in x["cls"]]
if not sps:
    scroll_find("^家$"); sps = [x for x in dump() if "Spinner" in x["cls"]]
if sps:
    tap_xy(*center(sps[0])); time.sleep(1.5); tap("^彰化縣$"); time.sleep(1)
    hb = next((x for x in dump() if "EditText" in x["cls"] and x["b"][1] > sps[0]["b"][1]), None)
    type_box(hb, "鹿港鎮")
start_main()
time.sleep(6)
t = main_texts()
hc = next((s + " " + t[k + 1] for k, s in enumerate(t) if s.startswith("家・") and k + 1 < len(t)), "")
record("G7d", "改「家」的縣市和地名，回主畫面馬上有新縣市的預報", "家改成彰化縣、地名打「鹿港鎮」，回主畫面看", "家・鹿港鎮" in hc and "°" in hc, hc)

print("PART H/I/D", flush=True)
# ====================================================================== H how alerts are given (on the 國道 camera)
if cam_fw:
    def one_pass():
        fresh_app(); begin(r_fw)
        return drive_route(r_fw, 100, start_m=1200, end_m=2700)
    open_settings("提醒")
    set_switch("語音", False); set_switch("叮咚聲", False); set_switch("震動", False)
    one_pass()
    lg = adb("logcat -d -s Kaiche:I")
    say_n, tts_n, beep_n, buzz_n = lg.count("SAY:"), lg.count("TTS vol="), lg.count(" BEEP"), lg.count(" BUZZ")
    record("H1", "語音開關", "關掉「語音」，開過測速", say_n > 0 and tts_n == 0, f"要提醒 {say_n} 次，念出來 {tts_n} 次")
    record("H2", "叮咚聲開關", "關掉「叮咚聲」", beep_n == 0, f"叮咚 {beep_n} 次")
    record("H3", "震動開關", "關掉「震動」", buzz_n == 0, f"震動 {buzz_n} 次")
    open_settings("提醒")
    set_switch("語音", True); set_switch("叮咚聲", True); set_switch("震動", True)
    sk = scroll_find("^語音音量")
    if sk:
        nodes = dump()
        bar = next((x for x in nodes if "SeekBar" in x["cls"] and x["b"][1] > sk["b"][1]), None)
        if bar:
            l, t_, r_, b_ = bar["b"]
            tap_xy(l + (r_ - l) // 2, (t_ + b_) // 2)   # the middle = 50 %
            time.sleep(1)
    vol_label = (scroll_find("^語音音量") or {}).get("text", "")
    one_pass()
    lg = adb("logcat -d -s Kaiche:I")
    vols = [int(x) for x in re.findall(r"TTS vol=(\d+)", lg)]
    record("H1b", "語音、叮咚聲、震動都開著時三種都有", "開回三個開關，開過測速", lg.count("TTS vol=") > 0 and lg.count(" BEEP") > 0 and lg.count(" BUZZ") > 0,
           f"念 {lg.count('TTS vol=')} 次、叮咚 {lg.count(' BEEP')} 次、震動 {lg.count(' BUZZ')} 次")
    record("H4", "語音音量", "把「語音音量」拉到中間，開過測速", bool(vols) and all(45 <= v <= 55 for v in vols), f"畫面「{vol_label}」，念的時候用的音量 {sorted(set(vols))}")
    open_settings("提醒")
    sk = scroll_find("^語音音量")
    nodes = dump()
    bar = next((x for x in nodes if "SeekBar" in x["cls"] and sk and x["b"][1] > sk["b"][1]), None)
    if bar:
        l, t_, r_, b_ = bar["b"]; tap_xy(l + int((r_ - l) * 0.8), (t_ + b_) // 2)

# ====================================================================== H5 music turned down while talking, always back up (with music playing)
def tp_play():
    """A song playing in the test player (like tapping a song in a music app)."""
    adb(f"shell am force-stop {YTM}")
    adb(f"shell am broadcast -n {TP}/.ButtonReceiver -a tw.aliang.testplayer.PLAY -f 0x20")
    time.sleep(2)


if cam_fw:
    fresh_app()
    tp_play()
    begin(r_fw)
    clear_log()
    w = drive_route(r_fw, cam_fw["limit"] + 20, clear=False)
    time.sleep(12)
    tpl = adb("logcat -d -s TESTPLAYER:I")
    fl = [l.split("FOCUS", 1)[1].strip() for l in tpl.splitlines() if "FOCUS" in l]
    held = P in "\n".join(l for l in adb("shell dumpsys audio").splitlines() if "pack:" in l)
    record("H5", "講話時音樂先調小聲，每次講完一定調回來（連續提醒、超速插話也一樣）", "播著歌、超速開過測速（測速提醒和超速插話連著來），講完 12 秒後看音樂 App 收到的通知",
           "duck" in fl and fl[-1] == "back" and not held, f"調小 {fl.count('duck')} 次、調回 {fl.count('back')} 次，最後={'調回' if fl and fl[-1] == 'back' else '還是小聲'}，粗發啦！{'還佔著' if held else '已放開'}音訊")
    open_settings("提醒")
    set_switch("講話時音樂先調小聲", False)
    fresh_app()
    tp_play()
    begin(r_fw)
    w = drive_route(r_fw, 100, start_m=1200, end_m=2700)
    time.sleep(6)
    tpl = adb("logcat -d -s TESTPLAYER:I")
    record("H5b", "「講話時音樂先調小聲」關掉後不調小", "關掉開關，再開過測速", bool(w.said()) and "FOCUS duck" not in tpl, f"提醒 {len(w.said())} 次，音樂{'沒被' if 'FOCUS duck' not in tpl else '被'}調小")
    open_settings("提醒")
    set_switch("講話時音樂先調小聲", True)

# ====================================================================== I floating window (music playing, navigation-like screen in front)
fresh_app()
tp_play()
base = r_fw or r_ev
begin(base)
time.sleep(3)
pos = overlay_pos()
shot("懸浮窗_導航畫面")
raw = overlay_pos_raw()
nr = nav_rects()
names = {"turn": "上方轉彎提示", "route": "中間的路線", "speed": "右下角限速和車速", "street": "下方路名", "eta": "最下面抵達時間"}
box = pos.get("box")
record("I1", "在導航王上面才出現", "陪駕中切到導航畫面", overlay_shown() and box is not None, f"懸浮窗位置 {box}")
record("I2", "現在車速放第一個、大字、字不換行", "看懸浮窗內容", pos.get("wrapped", 1) == 0, f"換行的字 {pos.get('wrapped')} 個")
song = re.search(r"song=(\S+)", raw)
record("I13", "音樂鍵和歌名・歌手一行（太長用…）", "播著有歌名的歌", "play" in pos and song is not None, (song.group(1).replace("_", " ") if song else "沒有歌名"))
hits = rects_hit(box, nr) if box else ["沒有懸浮窗"]
record("I14", "不擋導航王的轉彎提示、路線、右下車速、下方路名和抵達時間", "在 1080x2340 的導航畫面上比對位置", box is not None and len(nr) == 5 and not hits,
       ("擋到：" + "、".join(names.get(h, h) for h in hits)) if hits else f"沒擋到，寬度佔螢幕 {(box[2] - box[0]) * 100 // W}%")
# I13b the overlay's ⏭ works
clear_log()
if "play" in pos:
    px, py = pos["play"]
    tap_xy(px + (pos["box"][2] - pos["box"][0]) // 3, py)
time.sleep(2)
record("I13b", "懸浮窗的音樂鍵能按（⏭ 下一首）", "按懸浮窗的 ⏭", "NEXT" in adb("logcat -d -s TESTPLAYER:I"), "切到下一首" if "NEXT" in adb("logcat -d -s TESTPLAYER:I") else "沒反應")
# I4 tap = bubble and back
cx = pos["box"][0] + 30 if box else 0
cy = pos["box"][1] + 30 if box else 0
tap_xy(cx, cy)
time.sleep(1.5)
b1 = overlay_pos(); r1 = overlay_pos_raw()
shot("懸浮窗_小圓泡泡")
if b1.get("box"):
    tap_xy(b1["box"][0] + 30, b1["box"][1] + 30)
time.sleep(1.5)
b2 = overlay_pos(); r2 = overlay_pos_raw()
record("I4", "點一下縮成小圓泡泡（顯示車速），再點一下展開", "點懸浮窗左上角的車速，再點泡泡", "bubble=1" in r1 and "bubble=0" in r2,
       f"點一下：{'泡泡' if 'bubble=1' in r1 else '沒變'} {b1.get('box')}；再點：{'展開' if 'bubble=0' in r2 else '沒變'} {b2.get('box')}")
# I6 drag and remembered
if b2.get("box"):
    x0, y0 = b2["box"][0] + 40, b2["box"][1] + 40
    adb(f"shell input swipe {x0} {y0} {x0 + 300} {y0 - 400} 900")
    time.sleep(1.5)
    b3 = overlay_pos()
    stop_drive()
    begin(base)
    time.sleep(3)
    b4 = overlay_pos()
    shot("懸浮窗_拖過去")
    moved = b3.get("box") and abs(b3["box"][0] - b2["box"][0] - 300) < 40
    kept = b4.get("box") and b3.get("box") and abs(b4["box"][0] - b3["box"][0]) < 10 and abs(b4["box"][1] - b3["box"][1]) < 10
    record("I6", "用手指拖到哪就停在哪，下次開也在那裡", "把懸浮窗往右上拖，結束陪駕再開始", bool(moved and kept), f"拖之前 {b2['box'][:2]}，拖之後 {b3.get('box', [0, 0])[:2]}，重開後 {b4.get('box', [0, 0])[:2]}")
    adb(f"shell input swipe {b4['box'][0] + 40} {b4['box'][1] + 40} {x0} {y0} 900") if b4.get("box") else None
    time.sleep(1)
# I5 long press opens the app
pos = overlay_pos()
if pos.get("box"):
    adb(f"shell input swipe {pos['box'][0] + 30} {pos['box'][1] + 30} {pos['box'][0] + 30} {pos['box'][1] + 30} 1200")
    time.sleep(2)
ta = top_activity()
record("I5", "長按回到粗發啦！主畫面", "長按懸浮窗", P in ta and "MainActivity" in ta, ta.strip()[:90])
on_main = overlay_shown()
open_settings("路況與天氣")
time.sleep(1.5)
on_set = overlay_shown()
shot("設定頁_陪駕中_懸浮窗要收起")
adb("shell input keyevent KEYCODE_BACK"); time.sleep(1.5)
on_back = overlay_shown()
record("I1b", "打開粗發啦！自己的畫面（主畫面、設定）時懸浮窗收起來", "長按回到主畫面後看，再開設定頁看，再回主畫面看",
       not on_main and not on_set and not on_back,
       f"主畫面：{'還在' if on_main else '收起來了'}；設定頁：{'還在' if on_set else '收起來了'}；回主畫面：{'還在' if on_back else '收起來了'}")
# I7 size, I8 transparency, I13c music keys off, H6 / D9 floating window off while driving (applied at once)
open_settings("提醒")
tap("^大$", scroll=True)
alpha_label = ""
for _try in range(3):      # the page may still be settling after a scroll: look again and tap again until the bar shows about 40%
    sk = scroll_find("^透明度")
    time.sleep(0.8)
    nodes = dump()
    sk = find("^透明度", nodes) or sk
    bars = [x for x in nodes if "SeekBar" in x["cls"] and sk and x["b"][1] >= sk["b"][1] - 10]
    bar = min(bars, key=lambda x: x["b"][1] - sk["b"][1]) if bars else None
    if bar:
        l, t_, r_, b_ = bar["b"]; tap_xy(l + (r_ - l) * 4 // 7, (t_ + b_) // 2)
    time.sleep(0.8)
    alpha_label = next((x["text"] for x in dump() if x["text"].startswith("透明度")), "")
    mv = re.search(r"(\d+)%", alpha_label)
    if mv and 30 <= int(mv.group(1)) <= 50:
        break
set_switch("懸浮小視窗顯示音樂按鈕", False)
adb(f"shell am start -n {TP}/.FakeNavActivity")
time.sleep(3)
big = overlay_pos()
shot("懸浮窗_大、半透明、沒有音樂鍵")
record("I7", "大小（小、中、大）", "設定選「大」，陪駕中直接套用", big.get("box") and box and (big["box"][2] - big["box"][0]) > (box[2] - box[0]) * 1.15, f"原本寬 {box[2] - box[0] if box else '?'}，大的寬 {big['box'][2] - big['box'][0] if big.get('box') else '?'}")
al = re.search(r"alpha=(\d+)", overlay_pos_raw())
mv = re.search(r"(\d+)%", alpha_label)
record("I8", "透明度", "透明度拉到 40% 左右，看懸浮窗有沒有跟著變透明", al is not None and mv is not None and 30 <= int(mv.group(1)) <= 50 and abs(int(al.group(1)) - (100 - int(mv.group(1)))) <= 2,
       f"設定頁「{alpha_label}」，懸浮窗的不透明度 {al.group(1) if al else '?'}%")
record("I13c", "設定可關掉懸浮窗的音樂鍵", "關掉「懸浮小視窗顯示音樂按鈕」", "music=0" in overlay_pos_raw(), "音樂鍵收起來了" if "music=0" in overlay_pos_raw() else "還在")
open_settings("提醒")
tap("^中$", scroll=True)
set_switch("懸浮小視窗顯示音樂按鈕", True)
set_switch("懸浮小視窗", False)
adb(f"shell am start -n {TP}/.FakeNavActivity")
time.sleep(3)
record("H6", "懸浮小視窗開關（陪駕中改了馬上套用）", "陪駕中關掉「懸浮小視窗」，回到導航畫面", service_running() and not overlay_shown(), "陪駕照常、懸浮窗不出現" if not overlay_shown() else "懸浮窗還在")
open_settings("提醒")
set_switch("懸浮小視窗", True)
adb(f"shell am start -n {TP}/.FakeNavActivity")
time.sleep(3)
record("D9", "陪駕中改設定，馬上套用", "陪駕中把懸浮小視窗關掉、再打開，大小改大、改回", overlay_shown(), "重新打開後懸浮窗馬上出現" if overlay_shown() else "沒出現")
stop_drive()
adb("shell cmd media_session dispatch pause")
print("PART C/D/E11-14/long drive", flush=True)
# ====================================================================== C main screen while driving, D the drive itself
if cam_fw:
    fresh_app()
    p0 = at_dist(r_fw, 0)
    geo(p0[1], p0[0])
    start_main(); to_top()
    tap("^開始陪駕$"); time.sleep(4)
    t0 = texts()
    started_txt = "結束陪駕" in " ".join(page_texts())
    rc0 = road_card()
    record("C12", "「開始陪駕」／「結束陪駕」按鈕切換", "按「開始陪駕」", started_txt and service_running(), "按鈕變成「結束陪駕」" if started_txt else "沒變")
    stand = next((s for s in rc0 if "開動後" in s or "前方沒有狀況" in s or s in ("事故", "施工", "封閉", "障礙物", "車多")), "")
    nt = notif_shade_has("^陪駕中$")
    adb("shell cmd statusbar expand-notifications"); time.sleep(2)
    stop_btn = find("^結束陪駕$")
    body = find("^陪駕中$")
    if body:
        tap_xy(*center(body))
    time.sleep(3)
    ta = top_activity()
    record("D1", "開始陪駕：通知列出現「陪駕中」，上面有「結束陪駕」", "拉下通知列看", nt is not None and stop_btn is not None, "有「陪駕中」和「結束陪駕」" if nt and stop_btn else f"陪駕中={nt is not None} 結束鈕={stop_btn is not None}")
    record("D2", "點通知回到 App", "點通知", P in ta, ta.strip()[:90])
    adb("shell cmd statusbar collapse")
    looks = {}
    bgm = Bg()

    def chk_main(tag):
        start_main(); to_top()
        looks[tag] = texts()
        shot("開車中主畫面_" + tag)

    jump_at = int(1000 / (100 / 3.6))

    def look_m(i, w):
        if i == 12:
            bgm.run(lambda: chk_main("開動"))
        if i == int((2600 - 700) / (100 / 3.6)):
            bgm.run(lambda: chk_main("快到測速"))
    pts = sample(r_fw, 100)
    # one GPS jump of 3 km in the middle (tunnels, tall buildings)
    jp = move(at_dist(r_fw, 1000), 90, 3000)
    pts = pts[:jump_at] + [(jp[1], jp[0])] + pts[jump_at:]
    clear_log()
    w = Watch(r_fw, pts, 100)
    drive(pts, 1.0, lambda i: (w.step(i), look_m(i, w)))
    bgm.wait(60)
    time.sleep(3)
    w.step(0)
    a = looks.get("開動", [])
    b = looks.get("快到測速", [])
    spd = [int(x) for x in re.findall(r"SPD (\d+)", adb("logcat -d -s Kaiche:D"))]
    sp_main = next((s for s in a if re.fullmatch(r"\d{2,3}", s)), "")
    place = next((s for s in a if re.search(r"^(北|南|東|西|東北|東南|西南|西北)向・", s)), "")
    record("C2", "車速大字＋km/h", "時速 100 開國道時看主畫面", sp_main.isdigit() and 85 <= int(sp_main) <= 115, f"顯示 {sp_main} km/h")
    # on a 國道 the nearest address is a lane or street beside it: the text must not name one (county and town only)
    side_street = bool(re.search(r"(巷|弄|街|路|大道)(\d|$)|巷|弄", place.split("・", 1)[-1]))
    record("C3", "位置文字：方向＋縣市區路名（在國道上不寫成旁邊的巷弄或街名）", "同上，開國道時看主畫面車速下面那行",
           bool(place) and re.search(r"[縣市].+[鄉鎮市區]", place) is not None and not side_street, place or "／".join(a[:6]))
    record("D3", "GPS 跳一下（超過 250 km/h）不採用", "開到一半送一個跳到 3 公里外的位置", spd and max(spd) <= 250 and not [s for s in w.said() if s.startswith("超速")],
           f"車速紀錄最高 {max(spd) if spd else '?'} km/h，沒有誤報超速" if spd else "沒有車速紀錄")
    cam_txt = next((s for s in b if s.startswith("前方測速")), "")
    cam_sub = next((s for s in b if s.startswith("限速")), "")
    lim = next((s for s in b if s == str(cam_fw["limit"])), "")
    record("C4", "限速圈（有測速時顯示限速）", "快到測速時看右邊的圈", lim == str(cam_fw["limit"]), f"圈裡 {lim or '沒有'}（這支限速 {cam_fw['limit']}）")
    record("C5", "測速卡：前方測速 N 公尺、限速、同方向或雙向", "快到測速時看測速卡", bool(cam_txt) and "限速" in cam_sub, f"{cam_txt}／{cam_sub}")
    record("C13", "最下面「剛剛報：…」顯示最後一句語音", "看主畫面最下面", any(s.startswith("剛剛報：") for s in page_texts()), next((s for s in page_texts() if s.startswith("剛剛報：")), "沒有"))
    record("C8", "前方路況卡的說明：剛開始時寫開動後顯示、沒有狀況時寫前方沒有狀況（其餘說明見 F4、F15、F17）", "剛開始陪駕還沒開時看路況卡", bool(stand), stand)
    # D5 GPS switched off
    adb("shell settings put secure location_mode 0")
    time.sleep(5)
    t = main_texts()
    shot("GPS關掉")
    record("D5", "GPS 被關掉時寫「GPS 被關掉了」", "陪駕中把手機定位關掉", "GPS 被關掉了" in t, next((s for s in t if "被關掉" in s), "／".join(s for s in t if "GPS" in s)))
    adb("shell settings put secure location_mode 3")
    time.sleep(3)
    stop_drive()
    time.sleep(2)
    t = page_texts()
    nt = notif_shade_has("^陪駕中$")
    record("D7", "結束陪駕：通知、懸浮窗、語音全部關掉", "按「結束陪駕」", not service_running() and nt is None and not overlay_shown() and "開始陪駕" in t, "都關了" if not service_running() and nt is None else "還有東西在跑")

# ====================================================================== I3 ✕, D8 swipe away (and the setting off)
start_drive()
adb(f"shell am start -n {TP}/.FakeNavActivity")
time.sleep(3)
pos = overlay_pos()
if "close" in pos:
    tap_xy(*pos["close"])
time.sleep(3)
record("I3", "右上「✕」結束陪駕並關掉小視窗", "按懸浮窗右上角「✕」", "close" in pos and not overlay_shown() and not service_running(), f"懸浮窗={overlay_shown()} 陪駕={service_running()}")


def in_recents():
    return P in adb("shell dumpsys activity recents | grep -E 'baseIntent|realActivity'")


def swipe_away(tag=""):
    """Open 最近使用 and push 粗發啦！'s card up with a finger, the way people close an app."""
    home(); time.sleep(1)
    adb("shell input keyevent KEYCODE_APP_SWITCH"); time.sleep(3)
    tip = find("^Select text and images", dump())      # the launcher's one-time tip takes the first touches: close it first
    if tip:
        tap_xy(*center(tip)); time.sleep(1.5)
    shot("最近使用_滑掉前" + tag)
    how = "沒劃掉"
    for k in range(4):
        nodes = dump()
        lab = next((n for n in nodes if n["pkg"] != P and ("粗發啦" in n["text"] or "粗發啦" in n["desc"])), None)
        cards = [n for n in nodes if n["pkg"] != P and re.search(r"TaskView|snapshot|thumbnail", n["cls"] + n["res"], re.I) and n["b"][3] - n["b"][1] > H * 0.25]
        if lab and cards:
            card = min(cards, key=lambda n: abs((n["b"][0] + n["b"][2]) // 2 - (lab["b"][0] + lab["b"][2]) // 2))
        elif cards:
            card = min(cards, key=lambda n: abs((n["b"][0] + n["b"][2]) // 2 - W // 2))
        else:
            card = None
        cx, cy = center(card) if card else (W // 2, int(H * 0.47))
        if card:
            cy = card["b"][1] + (card["b"][3] - card["b"][1]) // 4      # the upper part of the card, away from the floating window
            ob = overlay_pos().get("box")
            if ob and ob[0] - 20 <= cx <= ob[2] + 20:
                cx = min(card["b"][2] - 40, ob[2] + 80)                    # never start the finger on the floating window
        print(f"swipe_away try {k + 1}: card={card['b'] if card else None} label={'yes' if lab else 'no'} from=({cx},{cy})", flush=True)
        if k < 2:
            adb(f"shell input touchscreen swipe {cx} {cy} {cx} {int(H * 0.02)} {180 if k == 0 else 350}")
        else:
            # a slower drag, finger down, several moves, up
            adb(f"shell input motionevent DOWN {cx} {cy}")
            for f in range(1, 9):
                adb(f"shell input motionevent MOVE {cx} {int(cy - (cy - H * 0.02) * f / 8)}")
            adb(f"shell input motionevent UP {cx} {int(H * 0.02)}")
        time.sleep(3)
        if k == 0 and in_recents():
            shot("最近使用_滑一次後" + tag)
        if not in_recents():
            how = "在最近使用用手指把粗發啦！的卡片往上滑掉" + ("" if k == 0 else f"（第 {k + 1} 次滑才滑掉）")
            break
        home(); time.sleep(1)
        adb("shell input keyevent KEYCODE_APP_SWITCH"); time.sleep(3)      # open 最近使用 again for the next try
    if in_recents():
        for k in range(8):
            ca = find("^(Clear all|全部清除|清除全部)$", dump())
            if ca:
                tap_xy(*center(ca)); time.sleep(3)
                if not in_recents():
                    how = "手指往上滑 4 次都沒滑掉，改按最近使用的「全部清除」"
                break
            adb(f"shell input swipe {int(W * 0.2)} {int(H * 0.47)} {int(W * 0.9)} {int(H * 0.47)} 200")
            time.sleep(1.5)
    home(); time.sleep(3)
    return how


start_drive()
home(); time.sleep(2)
was = overlay_shown()
how = swipe_away()
shot("劃掉之後")
record("D8", "從「最近使用」滑掉 App 就結束，懸浮窗一起關掉", "陪駕中回桌面（有懸浮窗），開最近使用把粗發啦！滑掉", was and not overlay_shown() and not service_running(),
       f"{how}；滑掉前懸浮窗={was}，滑掉後懸浮窗={overlay_shown()}，陪駕={service_running()}")
open_settings("提醒")
set_switch("從「最近使用的應用程式」把 App 滑掉，就結束陪駕", False)
start_drive()
how = swipe_away("_設定關掉")
record("D8b", "設定關掉時，滑掉也繼續陪駕", "關掉那個開關，陪駕中滑掉 App", service_running(), f"{how}；陪駕={service_running()}，懸浮窗={overlay_shown()}")
open_settings("提醒")
set_switch("從「最近使用的應用程式」把 App 滑掉，就結束陪駕", True)
stop_drive()

print("PART C7/C9/C11/I9-I12", flush=True)
# ====================================================================== main-screen cards in detail, floating window states
if ev1:
    ctl("/ctl/events", extra if real_ev else extra + [fake_event("TEST-ON-ROAD", "事故", ev1["desc"], (ev1["lat"], ev1["lon"]), dir_word(ev1["dir"]))])
    tp_play()
    fresh_app(); begin(r_ev, back=False)
    w = drive_route(r_ev, 90, end_m=1200)
    t = main_texts()
    shot("主畫面_路況天氣音樂卡")
    rc = road_card()
    title = next((s for s in t if s.startswith("前方路況（")), "")
    upd = next((s for s in rc if re.search(r"(剛剛|\d+ 分鐘前)更新", s)), "")
    chip_ok = False
    for k, s_ in enumerate(rc):
        if s_ in ("事故", "施工", "封閉", "障礙物", "車多") and k + 1 < len(rc):
            chip_ok = True; line = rc[k + 1]; break
    else:
        line = ""
    record("C7", "前方路況卡：標題、更新時間、種類色塊、地點和車道", "照路開 1.2 公里後看路況卡", title == "前方路況（10 公里內）" and bool(upd) and chip_ok, f"{title}／{upd}／{line[:50]}")
    cells = {}
    try:
        i = t.index("天氣")
        for k in range(i + 1, min(len(t) - 1, i + 30)):
            if re.match(r"^(現在這裡|前方 \d+ 公里|家・|目的地・|特報)", t[k]):
                cells[t[k]] = t[k + 1]
    except ValueError:
        pass
    wnote = next((s for s in t if re.search(r"(剛剛|\d+ 分鐘前)更新$", s) and s != upd), "")
    record("C9", "天氣卡：現在這裡、前方、家、（目的地）、特報，各格內容和更新時間", "同上看天氣卡",
           any(k == "現在這裡" for k in cells) and any(k.startswith("前方") for k in cells) and any(k.startswith("家・") for k in cells),
           "；".join(f"{k}={v}" for k, v in cells.items())[:150] + (f"（{wnote}）" if wnote else ""))
    try:
        j = t.index("上一首")
        mus = t[j - 2:j + 3]
    except ValueError:
        mus = []
    record("C11", "音樂卡：歌名・歌手、用哪個 App 播、上一首／暫停／下一首", "播著測試歌時看音樂卡",
           any("・" in s for s in mus) and "暫停" in mus and "上一首" in mus and "下一首" in mus, "／".join(mus))
    stop_drive()

if cam_fw:
    fresh_app(); begin(r_fw)
    seen_b = {}

    def look_o(i, w):
        raw = overlay_pos_raw()
        m_ = re.search(r"border=(\w+)", raw)
        b = m_.group(1) if m_ else "?"
        wr = re.search(r"wrapped=(\d+)", raw)
        if wr and ("cam=" in raw or "over=1" in raw):
            seen_b["wrapped"] = max(seen_b.get("wrapped", 0), int(wr.group(1)))
        if "cam=" in raw and "orange" == b and "near" not in seen_b:
            seen_b["near"] = raw; shot("懸浮窗_快到測速")
        if "over=1" in raw:
            seen_b.setdefault("over", []).append(b)
            if len(seen_b["over"]) == 3:
                shot("懸浮窗_超速")
    # first within the limit (getting near: orange), then the same stretch over the limit (red)
    w = drive_route(r_fw, cam_fw["limit"] - 10, start_m=1200, on_step=look_o)
    fresh_app(); begin(r_fw)
    w = drive_route(r_fw, cam_fw["limit"] + 25, start_m=1200, on_step=look_o)
    near = seen_b.get("near", "")
    cm = re.search(r"cam=(\S+) limit=(\d+)", near)
    record("I9", "快到測速：限速圈＋距離，邊框變橘，字不被切掉", f"用時速 {cam_fw['limit'] - 10} 開向國道測速，每秒看懸浮窗（有沒有字換行或被「…」切掉）",
           bool(cm) and cm.group(2) == str(cam_fw["limit"]) and seen_b.get("wrapped", 0) == 0,
           (f"顯示「{cm.group(1).replace('_', ' ')}」限速 {cm.group(2)}，邊框橘色" if cm else "沒出現") + f"；換行或被切掉的字 {seen_b.get('wrapped', 0)} 個")
    ov = seen_b.get("over", [])
    record("I10", "超速：顯示「超速」，邊框紅色閃", f"用時速 {cam_fw['limit'] + 25} 開（限速 {cam_fw['limit']}）", len(ov) >= 3 and "red" in ov and "darkred" in ov,
           f"超速時連續 {len(ov)} 秒的邊框：{'、'.join(ov[:6])}")
    stop_drive()
# I11 the weather line flashes too (the road line is F10)
if r_w:
    ctl("/ctl/cwa", {"rain": [{"lat": rain_p[0], "lon": rain_p[1], "p1h": 22, "p10m": 6}]})
    fresh_app(); begin(longer, back=True)
    fl = []

    def look_w(i, w):
        if i % 2 == 0:
            fl.append("news=1" in overlay_pos_raw())
    w = drive_route(longer, 90, end_m=1800, on_step=look_w)
    on = [k for k, v in enumerate(fl) if v]
    record("I11", "天氣提醒在懸浮窗那一行也只閃一下", "前方下大雨時在導航畫面看懸浮窗", bool(on) and (on[-1] - on[0]) * 2 <= 14 and not fl[-1],
           f"那一行出現約 {(on[-1] - on[0]) * 2 + 2 if on else 0} 秒後收起" if on else "沒出現")
    ctl("/ctl/cwa", {})
    stop_drive()

print("PART E11-E14 stacked roads, repeats, next camera", flush=True)
# ====================================================================== E11/E12/I12 stacked roads
# 臺北市 建國南路 northbound: the real camera 建國南路2段179號前 (平面, 南向北, 限速 50) is under 建國高架. The police list
# has no camera on the elevated road going the same way, so a test camera is added on the 高架 right above it
# (限速 70, marked 測試用 in its address) through the camera update, the same way the app gets the real list.
LOW = next((c for c in cameras() if c["addr"].startswith("建國南路2段179號前")), None)   # the list the stand-in server serves
UP = {"city": "臺北市", "region": "大安區", "addr": "測試用 建國高架道北上和平東路上方", "dept": "測試", "branch": "測試",
      "lon": LOW["lon"] if LOW else 121.53792, "lat": (LOW["lat"] - 60 / 111320.0) if LOW else 25.0272, "dir": "南向北", "limit": 70}


def cam_update(base):
    setprop("cambase", base)
    open_settings("資料金鑰")
    n = scroll_find("^立即更新$")
    if n:
        tap_xy(*center(n))
    end = time.time() + 90
    r = ""
    while time.time() < end:
        r = next((s for s in texts() if s.startswith("更新好了") or s.startswith("更新失敗") or s.startswith("下載到的資料不完整")), "")
        if r:
            break
        time.sleep(2)
    return r


ctl("/ctl/cams", [UP])
upd = cam_update("http://10.0.2.2:8765/")
print("camera update with the test camera:", upd, flush=True)
LAT, LON = (LOW["lat"], LOW["lon"]) if LOW else (25.027754, 121.53792)
lims = [50, 70]


def stacked_pass(on_step=None, back=False):
    fresh_app()
    geo(LON, LAT - 1400 / 111320.0)
    start_drive()
    if back:
        adb(f"shell am start -n {TP}/.FakeNavActivity")
    time.sleep(2)
    clear_log()
    drive(line_north(LAT, LON, 1300, 18, 85), 1.0, on_step)
    time.sleep(2)
    return [s for s in said() if "測速" in s]


s0 = stacked_pass()
record("E12", "沒選哪一層時，兩層的限速一起報", "建國南路北上、上面是建國高架（高架上的測速是測試用加的），不選哪一層，照路開",
       all(str(x) in " ".join(s0) for x in lims) and "高架" in " ".join(s0) and "平面" in " ".join(s0), "；".join(s0)[:150] or "沒報")
picked = {}


def step_up(i):
    if "up" in picked:
        return
    m = None
    for m in re.finditer(r"main level up=(\d+),(\d+) down=(\d+),(\d+) top=(-?\d+) viewTop=(\d+)", adb("logcat -d -s KaicheUI:I")):
        pass
    if i > 3 and not m:
        start_main()
    if m and int(m.group(5)) >= int(m.group(6)) and SB < int(m.group(2)) < H - NB:
        shot("主畫面_你在哪一層")
        picked["card"] = (int(m.group(5)), int(m.group(6)))
        tap_xy(int(m.group(1)), int(m.group(2)))
        picked["up"] = i


s1 = stacked_pass(step_up)
record("E11a", "在主畫面問「你在哪一層」，卡片整張在畫面內，選「高架/國道上」只報高架的", "同一段，在主畫面按「高架/國道上」",
       "up" in picked and any("70" in s for s in s1) and not any("50" in s for s in s1), "；".join(s1)[:150] or "沒報")


def step_down(i):
    if "down" in picked:
        return
    pos = overlay_pos()
    if "down" in pos:
        shot("懸浮窗_你在哪一層")
        tap_xy(*pos["down"])
        picked["down"] = i


s2 = stacked_pass(step_down, back=True)
record("I12", "懸浮窗上有高架或平面的選擇按鈕", "回到導航畫面開同一段", "down" in picked, "懸浮窗出現選擇並按「平面道路」" if "down" in picked else "懸浮窗沒出現選擇")
record("E11b", "選「平面道路」只報平面的", "看語音", "down" in picked and any("50" in s for s in s2) and not any("70" in s for s in s2), "；".join(s2)[:150] or "沒報")
# 3 minutes away from the stacked spot, then back: both levels again (asks again)
far = move((LAT, LON), 0, 3000)
for k in range(200 // 2):
    geo(far[1] - k * 0.00005, far[0]); time.sleep(2)
clear_log()
asked_again = {}


def step_again(i):
    if "level ask=true" in adb("logcat -d -s Kaiche:I"):
        asked_again["yes"] = i


geo(LON, LAT - 1400 / 111320.0); time.sleep(3)
drive(line_north(LAT, LON, 1300, 18, 85), 1.0, step_again)
s3 = [s for s in said() if "測速" in s]
record("E11c", "離開 3 分鐘以上後回到兩層都報", "選完平面後離開 3 分多鐘，再開回同一段", bool(asked_again) and all(str(x) in " ".join(s3) for x in lims), "；".join(s3)[:150] or "沒報")
stop_drive()
ctl("/ctl/cams", [])
print("camera update back to the real list:", cam_update("off"), flush=True)

# ====================================================================== E13 repeats, E14 next camera (city street camera watching both ways, real route)
two_way = None
for c in CAMS:
    if c["type"] == "GENERAL" and c["dir"] is None and "雙向" in c["dirtext"] and c["limit"] > 0 and re.search("彰化", c["city"]):
        p = (c["lat"], c["lon"])
        a = move(p, 0, 900); b = move(p, 180, 900)
        r = osrm(a, b)
        if r and locate(r, p)[1] < 25:
            others = [o for o in CAMS if o is not c and dist(p, (o["lat"], o["lon"])) < 1100]
            if not others:
                two_way = (c, r); break
if two_way:
    c2, r2 = two_way
    back_r = list(reversed(r2))
    fresh_app(); begin(r2, back=False)
    w1 = drive_route(r2, 45, stops={400: 20})
    n1 = len([e for e in w1.cams() if dist(e[2], (c2["lat"], c2["lon"])) < 60])
    w2 = drive_route(back_r, 45)
    n2 = len([e for e in w2.cams() if dist(e[2], (c2["lat"], c2["lon"])) < 60])
    w3 = drive_route(r2, 45)
    n3 = len([e for e in w3.cams() if dist(e[2], (c2["lat"], c2["lon"])) < 60])
    record("E13", "同方向 10 分鐘內不重複報；回頭從另一邊經過雙向測速會再報", f"彰化真實路線經過雙向測速「{c2['addr']}」：去、回頭、再去一次（都在 10 分鐘內）",
           n1 >= 1 and n2 >= 1 and n3 == 0, f"去 {n1} 次、回頭 {n2} 次、再去 {n3} 次")
    stop_drive()
else:
    record("E13", "同方向不重複報、回頭會再報", "找彰化的雙向測速", False, "找不到可以開的雙向測速")
# E14 next camera: two cameras the same way within 5 km on a 國道
pair = None
for c in CAMS:
    if c["type"] != "FREEWAY" or c["dir"] is None or c["limit"] <= 0:
        continue
    p = (c["lat"], c["lon"])
    if not SH.match(p, c["dir"], 25, 30):
        continue
    _, fwd = SH.follow(p, c["dir"], 5000)
    if "匝道" in c["addr"]:
        continue
    # the next camera on the main road itself (a camera on an on- or off-ramp is on another road)
    nxt = [o for o in CAMS if o is not c and o["dir"] is not None and o["type"] == "FREEWAY" and "匝道" not in o["addr"]
           and (lambda h: h[1] < 30 and 300 < h[0] < 4800 and angdiff(h[2], o["dir"]) < 45)(locate(fwd, (o["lat"], o["lon"])))]
    if nxt:
        back = SH.back(p, c["dir"], 1500)
        pair = (c, min(nxt, key=lambda o: locate(fwd, (o["lat"], o["lon"]))[0]), back + fwd[1:])
        break
if pair:
    ca, cb, rp = pair
    fresh_app(); begin(rp, back=False)
    got = {}

    bgn = Bg()

    def read_next():
        t = main_texts(); got["t"] = t; shot("主畫面_下一支測速")

    def look_n(i, w):
        # read the screen beside the drive (the GPS keeps coming while the page is read, as in a real car)
        if i == int(1000 / (90 / 3.6)):
            bgn.run(read_next)
    drive_route(rp, 90, end_m=1700, on_step=look_n)
    bgn.wait(60)
    nx = next((s for s in got.get("t", []) if "下一支在" in s), "")
    gap = locate(rp, (cb["lat"], cb["lon"]))[0] - locate(rp, (ca["lat"], ca["lon"]))[0]
    card = next((x for x in got.get("t", []) if "前方 5 公里內沒有其他測速" in x or "下一支在" in x or x.startswith("前方測速")), "")
    record("E14", "「下一支在 N 公里後」", f"國道上「{ca['addr']}」和「{cb['addr']}」兩支同方向測速相隔約 {gap / 1000:.1f} 公里，快到第一支時看測速卡", bool(nx),
           nx or f"沒顯示（測速卡：{card or '沒讀到'}）")
    stop_drive()
else:
    record("E14", "下一支測速", "找相隔 5 公里內的兩支國道測速", False, "找不到")

print("PART M long drive", flush=True)
# ====================================================================== M2 a long drive: 35 minutes on real roads, music on, back and forth to the app
def long_drive_route(min_m=45000):
    """A long real 國道 drive: out along the road as far as it goes (up to 30 km), then back the other way, like a round trip."""
    best = None
    starts = [at_dist(r_fw, 0)] if r_fw else []
    starts += [(c["lat"], c["lon"]) for c in CAMS if c["type"] == "FREEWAY" and c["dir"] is not None][:40]
    for p0 in starts:
        m0 = SH.match(p0, None, 30)
        if not m0:
            continue
        h0 = m0[3]
        _, out_ = SH.follow(p0, h0, 30000)
        if poly_len(out_) < 12000:
            continue
        end = out_[-1]
        _, back_ = SH.follow(end, (bearing(out_[-2], out_[-1]) + 180) % 360, 30000)
        if poly_len(back_) < 8000:
            continue
        r = out_ + back_
        if best is None or poly_len(r) > poly_len(best):
            best = r
        if poly_len(best) >= min_m:
            break
    if best is None and r_fw:
        # the road data ends sooner here: drive the 國道 stretch there and back, the real road both ways
        m0 = SH.match(r_fw[-1], None, 30)
        _, back_ = SH.follow(r_fw[-1], (bearing(r_fw[-2], r_fw[-1]) + 180) % 360, poly_len(r_fw)) if m0 else (None, [])
        best = r_fw + (back_ if back_ and poly_len(back_) > poly_len(r_fw) * 0.6 else list(reversed(r_fw)))
        print("long drive: out and back on", int(poly_len(r_fw)), "m of 國道", flush=True)
    if best is not None:
        loop = list(best)
        while poly_len(best) < min_m:            # keep going there and back until the drive is long enough
            loop = list(reversed(loop))
            best = best + loop[1:]
    return best


long_r = long_drive_route()
print("long drive", int(poly_len(long_r)) if long_r else None, flush=True)
mem.clear()
if long_r:
    tp_play()
    fresh_app(); begin(long_r, back=True)
    t_start = time.time()
    alive = []

    place_log = {}

    def read_places():
        for ln in adb("logcat -d -v epoch -s Kaiche:I").splitlines():
            m = re.match(r"\s*(\d+\.\d+).*?place (.+?) at [\d.]+,[\d.]+", ln)
            if m:
                place_log[float(m.group(1))] = m.group(2)

    def look_long(i, w):
        if i % 60 == 0:
            memory(); alive.append(service_running()); read_places()
        if i % 300 == 150:
            start_main(); time.sleep(2)
            adb(f"shell am start -n {TP}/.FakeNavActivity")
    kmh = max(60, min(100, int(poly_len(long_r) / 1000 / 0.55)))   # about 33 minutes whatever the length
    w = drive_route(long_r, kmh, stops={8000: 60, 20000: 45}, on_step=look_long)
    mins = (time.time() - t_start) / 60
    memory()
    m0 = mem[1][1] if len(mem) > 2 else (mem[0][1] if mem else 0)
    mx = max(x[1] for x in mem) if mem else 0
    last = mem[-1][1] if mem else 0
    _med = lambda xs: sorted(xs)[len(xs) // 2] if xs else 0
    rest_first = _med([v for t_, v in mem if t_ - t_start <= 5 * 60])
    rest_last = _med([v for t_, v in mem if t_ - t_start >= mins * 60 - 10 * 60])
    with open("shots/記憶體.csv", "w", encoding="utf-8") as f:
        f.write("分鐘,記憶體MB\n")
        for t_, v in mem:
            f.write(f"{(t_ - t_start) / 60:.1f},{v}\n")
    read_places()
    pts = sorted(place_log.items())
    gaps = [b[0] - a[0] for a, b in zip(pts, pts[1:])]
    names = list(dict.fromkeys(v for _, v in pts))
    towns = list(dict.fromkeys(re.sub(r"^[東西南北]+向・", "", v) for _, v in pts))   # the place itself, without the direction
    with open("shots/所在地名紀錄.txt", "w", encoding="utf-8") as f:
        for t_, v in pts:
            f.write(time.strftime("%H:%M:%S", time.localtime(t_)) + "  " + v + "\n")
    record("D4", "約每分鐘更新一次所在地名", "同一趟長途，記下每一次更新的時間和地名（完整紀錄在 所在地名紀錄.txt）",
           len(pts) >= 25 and gaps and max(gaps) <= 95 and len(towns) >= 3 and not [t_ for t_ in towns if any(c in SIMPLIFIED for c in t_)],
           (f"開了 {int(poly_len(long_r) / 1000)} 公里，地名更新 {len(pts)} 次，間隔 {min(gaps):.0f}～{max(gaps):.0f} 秒，經過 {len(towns)} 個鄉鎮市區：{'、'.join(towns[:12])}"
            + ("；有簡體字：" + "、".join(t_ for t_ in towns if any(c in SIMPLIFIED for c in t_)) if [t_ for t_ in towns if any(c in SIMPLIFIED for c in t_)] else "；都是繁體")) if gaps else "沒有更新紀錄")
    wrong = w.wrong_alerts()
    record("M2", "連續開 30 分鐘以上不會停掉、記憶體不會一直漲", f"國道上照路來回連續開 {int(poly_len(long_r) / 1000)} 公里、時速 {kmh}（中間停 2 次），一直播歌、每 5 分鐘切回 App 再回導航，每分鐘記錄記憶體",
           mins >= 30 and all(alive) and service_running() and rest_last <= rest_first * 1.5 + 20 and mx <= 250,
           f"開了 {mins:.0f} 分鐘，陪駕一直在跑={all(alive)}；平常的記憶體：前 5 分鐘 {rest_first} MB、最後 10 分鐘 {rest_last} MB；最高 {mx} MB、最後一筆 {last} MB（每分鐘的數字在 記憶體.csv）")
    record("E10d", "長途開下來每一則測速都在這條路上、同方向", "同一趟長途，檢查每一則測速提醒的位置", not wrong, "；".join(wrong) or f"報了 {len(w.cams())} 次，都在這條路上")
    stop_drive()
else:
    record("M2", "連續開 30 分鐘以上", "找 30 公里以上的國道路線", False, "找不到夠長的路")

# ====================================================================== E16 from the core tests (the real address list in the app)
core = ""
for fx in _glob.glob("core-results/TEST-*LevelTest.xml"):
    core += open(fx, encoding="utf-8").read()
cnt = re.search(r"cameras with a level in the address: up=(\d+) down=(\d+)", core)
fails = len(re.findall(r"<failure", core))
record("E16", "測速點的高架上／平面從地址判斷", "核心測試讀 App 裡 4,000 多支測速的真實地址，檢查「高架」「平面」「高架道下」「天橋下」這些字的判斷",
       bool(core) and fails == 0 and cnt is not None, f"判斷為高架上 {cnt.group(1)} 支、平面 {cnt.group(2)} 支，測試失敗 {fails} 項" if cnt else "沒有核心測試結果")
tests = 0; tfail = 0
for fx in _glob.glob("core-results/TEST-*.xml"):
    x = open(fx, encoding="utf-8").read()
    m_ = re.search(r'tests="(\d+)".*?failures="(\d+)"', x)
    if m_:
        tests += int(m_.group(1)); tfail += int(m_.group(2))
record("M0", "核心邏輯自動測試全部通過", "照路判斷、測速距離、重複、上下層、塞車、天氣、金鑰、頻率限制等核心測試", tests > 0 and tfail == 0, f"{tests} 項，失敗 {tfail} 項")

# ====================================================================== M1 no crash, no ANR anywhere in the run
_full_log.terminate()
time.sleep(1)
full = open("shots/logcat_full.txt", encoding="utf-8", errors="replace").read() if os.path.exists("shots/logcat_full.txt") else ""
fatal = [l for l in full.splitlines() if ("FATAL EXCEPTION" in l or "ANR in " + P in l or "ANR in" in l and P in l)]
own = [l for l in full.splitlines() if "AndroidRuntime" in l and P in l]
drop = adb("shell dumpsys dropbox --print data_app_crash") + adb("shell dumpsys dropbox --print data_app_anr")
dropped = [l for l in drop.splitlines() if l.startswith("Process: " + P) or l.startswith("Package: " + P)]
record("M1", "整個測試過程沒有當掉、沒有「應用程式沒有回應」", "看整段測試的完整紀錄和系統的當機、沒回應紀錄", not own and not dropped and not [l for l in fatal if P in l],
       "沒有當掉也沒有沒回應" if not own and not dropped else ("；".join((own + dropped)[:3]))[:200])
raw = list(dict.fromkeys(RAW_ERRORS))
record("M3", "畫面上不會出現英文的程式錯誤名稱（例如 InterruptedException）", "整段測試每一次讀畫面都檢查粗發啦！顯示的字",
       not raw, "沒有出現" if not raw else "出現了：" + "／".join(raw[:4]))
simp = list(dict.fromkeys(SIMPLIFIED_SEEN))
record("M4", "畫面上的地名和文字都是繁體字（不會出現「南投县草屯镇」這種簡體）", "整段測試每一次讀畫面都檢查粗發啦！顯示的字（歌名照原樣，不算）",
       not simp, "都是繁體" if not simp else "出現簡體：" + "／".join(simp[:4]))

# ====================================================================== write results
with open("shots/results.json", "w", encoding="utf-8") as f:
    json.dump(results, f, ensure_ascii=False, indent=1)
passed = sum(r["ok"] for r in results)
with open("shots/結果.txt", "w", encoding="utf-8") as f:
    f.write(f"開始 {T0}，結束 {time.strftime('%Y-%m-%d %H:%M:%S')}；真實資料錄於 {captured}\n通過 {passed} / {len(results)}\n\n")
    for r in results:
        f.write(f"{'✓' if r['ok'] else '✗'} {r['no']} {r['name']}（{r['time']}）\n   怎麼測：{r['how']}\n   結果：{r['detail']}\n   證據：{'、'.join(r['shots']) or '紀錄檔'}\n\n")
print(f"PASSED {passed}/{len(results)}")
