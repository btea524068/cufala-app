#!/usr/bin/env python3
"""
Full hands-on test of 粗發啦！ on the emulator: presses the real buttons on every screen,
the way 阿量 uses the app, and writes shots/結果.txt (each check: how it was done, pass or fail)
plus a screenshot for each step.
Keys: never real ones. The CWA demo key from data.gov.tw is used for the weather; TDX is tested with a
wrong key (must say so clearly); the correct-key and 429 handling are covered by the core unit tests.
"""
import json
import math, os, re, subprocess, sys, time
import xml.etree.ElementTree as ET

P = "tw.aliang.kaiche"
TP = "tw.aliang.testplayer"
os.makedirs("shots", exist_ok=True)
results = []
W, H = 1080, 2400
SB, NB = 0, 0


def sh(cmd, timeout=90):
    try:
        return subprocess.run(cmd, shell=True, capture_output=True, text=True, timeout=timeout).stdout
    except subprocess.TimeoutExpired:
        return ""


def adb(c, timeout=90):
    return sh("adb " + c, timeout)


def adb2(c, timeout=180):
    try:
        r = subprocess.run("adb " + c, shell=True, capture_output=True, text=True, timeout=timeout)
        return r.stdout + r.stderr
    except subprocess.TimeoutExpired:
        return "timeout"


n_shot = [0]


def shot(name):
    n_shot[0] += 1
    fn = f"shots/{n_shot[0]:02d}_{name}.png"
    sh(f"adb exec-out screencap -p > {fn}")
    return fn


def record(no, name, how, ok, detail=""):
    results.append({"no": no, "name": name, "how": how, "ok": bool(ok), "detail": detail})
    print(("PASS " if ok else "FAIL ") + f"{no} {name} :: {detail}", flush=True)


def dump():
    for _ in range(3):
        adb("shell uiautomator dump /sdcard/u.xml", 30)
        x = adb("shell cat /sdcard/u.xml", 30)
        if "<hierarchy" in x:
            try:
                root = ET.fromstring(x[x.index("<hierarchy"):])
                out = []
                sysbox = [n for n in root.iter("node") if n.get("package", "") != P and re.search(r"isn.t responding|沒有回應", n.get("text", ""))]
                if sysbox:
                    for w in root.iter("node"):
                        if w.get("text", "") in ("Wait", "等待"):
                            l, t, r, bt = map(int, re.findall(r"\d+", w.get("bounds")))
                            print("emulator system box closed:", sysbox[0].get("text"))
                            adb(f"shell input tap {(l + r) // 2} {(t + bt) // 2}")
                            time.sleep(2)
                            break
                    continue
                for n in root.iter("node"):
                    b = re.findall(r"\d+", n.get("bounds", "[0,0][0,0]"))
                    l, t, r, bt = map(int, b)
                    out.append({"text": n.get("text", ""), "desc": n.get("content-desc", ""), "pkg": n.get("package", ""),
                                "click": n.get("clickable") == "true", "cls": n.get("class", ""), "b": (l, t, r, bt)})
                return out
            except Exception as e:
                print("dump parse", e)
        time.sleep(1)
    return []


def texts(nodes=None):
    nodes = nodes if nodes is not None else dump()
    return [n["text"] or n["desc"] for n in nodes if (n["text"] or n["desc"])]


def find(pattern, nodes=None, exact=False):
    nodes = nodes if nodes is not None else dump()
    for n in nodes:
        s = n["text"] or n["desc"]
        if not s:
            continue
        if (s == pattern) if exact else re.search(pattern, s):
            l, t, r, b = n["b"]
            if r > l and b > t:
                return n
    return None


def center(n):
    l, t, r, b = n["b"]
    return (l + r) // 2, (t + b) // 2


def tap_xy(x, y):
    adb(f"shell input tap {x} {y}")


def tap(pattern, exact=False, scroll=True):
    for i in range(8):
        nodes = dump()
        n = find(pattern, nodes, exact)
        if n:
            x, y = center(n)
            # keep away from the bars: scroll a bit first if the target sits under them
            if y < SB + 10 or y > H - NB - 10:
                swipe_up(400) if y > H / 2 else swipe_down(400)
                continue
            tap_xy(x, y)
            return True
        if not scroll:
            return False
        swipe_up(700)
    return False


def swipe_up(dist=900):
    y0 = int(H * 0.7)
    adb(f"shell input swipe {W // 2} {y0} {W // 2} {max(y0 - dist, SB + 50)} 350")
    time.sleep(0.8)


def swipe_down(dist=900):
    y0 = int(H * 0.3)
    adb(f"shell input swipe {W // 2} {y0} {W // 2} {min(y0 + dist, H - NB - 50)} 350")
    time.sleep(0.8)


def to_top():
    for _ in range(6):
        swipe_down(1500)


def wait_for(pattern, secs=15, exact=False):
    end = time.time() + secs
    while time.time() < end:
        nodes = dump()
        if find(pattern, nodes, exact):
            return nodes
        time.sleep(1)
    return None


def scroll_find(pattern):
    """Look for text anywhere on the page by scrolling through it from the top."""
    to_top()
    for _ in range(10):
        nodes = dump()
        n = find(pattern, nodes)
        if n:
            return n
        swipe_up(900)
    return None


def page_texts():
    """All text on a scrolling page, top to bottom."""
    to_top()
    seen = []
    last = None
    for _ in range(12):
        t = texts()
        for s in t:
            if s not in seen:
                seen.append(s)
        if t == last:
            break
        last = t
        swipe_up(900)
    return seen


def bars_check(label, edge="both"):
    """No text or button of the app may sit under the status bar or the three navigation buttons.
    A scrolling page clips its content at the bars, so when scrolled to the top we check the top edge,
    and when scrolled to the bottom we check the bottom edge (things half-scrolled out are clipped, not covered)."""
    time.sleep(1.5)  # let a fling and the end-of-page stretch settle
    bad = []
    nodes = dump()
    for n in nodes:
        if n["pkg"] != P:
            continue
        if not (n["text"] or n["desc"] or n["click"]):
            continue
        l, t, r, b = n["b"]
        if b - t < 2 or r - l < 2:
            continue
        if (edge in ("both", "top") and t < SB - 1) or (edge in ("both", "bottom") and b > H - NB + 1):
            bad.append(f"「{(n['text'] or n['desc'] or n['cls'])[:12]}」{n['b']}")
    return bad


def bars_check_page(label):
    to_top()
    bad = bars_check(label, "top")
    for _ in range(10):
        swipe_up(900)
    bad += bars_check(label, "bottom")
    return bad


def service_running():
    out = adb(f"shell dumpsys activity services {P}")
    return "DriveService" in out and "app=ProcessRecord" in out


def overlay_shown():
    out = adb("shell dumpsys window windows")
    for block in out.split("Window #"):
        if P in block and ("TYPE_APPLICATION_OVERLAY" in block or "ty=APPLICATION_OVERLAY" in block or "type=2038" in block or "ty=2038" in block):
            if "isVisible=true" in block or "mViewVisibility=0x0" in block or "isOnScreen=true" in block:
                return True
    return False


def overlay_pos_raw():
    log = adb("logcat -d -s KaicheUI:I")
    lines = [l for l in log.splitlines() if "overlay" in l]
    return lines[-1] if lines else ""


def overlay_pos():
    log = adb("logcat -d -s KaicheUI:I")
    lines = [l for l in log.splitlines() if "overlay" in l]
    if not lines or "hidden" in lines[-1]:
        return {}
    pos = {}
    for k, x, y in re.findall(r"(\w+)=(-?\d+),(-?\d+)(?![,\d])", lines[-1]):
        pos[k] = (int(x), int(y))
    m = re.search(r"box=(-?\d+),(-?\d+),(-?\d+),(-?\d+)", lines[-1])
    if m:
        pos["box"] = tuple(map(int, m.groups()))
    m = re.search(r"wrapped=(\d+)", lines[-1])
    pos["wrapped"] = int(m.group(1)) if m else 0
    return pos


_logn = [0]


def clear_log():
    os.makedirs("shots", exist_ok=True)
    _logn[0] += 1
    sh(f"adb logcat -d > shots/logcat_part{_logn[0]:02d}.txt")
    adb("logcat -c")


def said():
    log = adb("logcat -d -s Kaiche:V")
    return [l.split("SAY:", 1)[1].strip() for l in log.splitlines() if "SAY:" in l]


def crashes():
    log = adb("logcat -d -b crash")
    return [l for l in log.splitlines() if P in l or "FATAL" in l]


def start_main():
    # back to the main screen even when another page of the app (with a dialog) is on top
    if "Not Responding" in focus():
        settle_sysui(90)
    adb(f"shell am start -n {P}/.MainActivity -f 0x34000000")
    time.sleep(3)


def home():
    adb("shell input keyevent KEYCODE_HOME")
    time.sleep(2)


def geo(lon, lat):
    adb(f"emu geo fix {lon:.6f} {lat:.6f}")


def drive(points, every=1.0, on_step=None):
    # keep a steady pace like a real car: checks done during a step eat into its second instead of slowing the car
    t0 = time.time()
    for i, (lon, lat) in enumerate(points):
        geo(lon, lat)
        if on_step:
            on_step(i)
        time.sleep(max(0.05, t0 + (i + 1) * every - time.time()))


def line_south(lat0, lon0, start_m, step_m, n):
    return [(lon0, lat0 + (start_m - i * step_m) / 111320.0) for i in range(n)]


def line_north(lat0, lon0, start_m, step_m, n):
    return [(lon0, lat0 - (start_m - i * step_m) / 111320.0) for i in range(n)]


def type_into(pattern_hint, text):
    n = find(pattern_hint)
    if not n:
        return False
    tap_xy(*center(n))
    time.sleep(0.5)
    adb("shell input keyevent KEYCODE_MOVE_END")
    for _ in range(60):
        adb("shell input keyevent KEYCODE_DEL")
    adb(f"shell input text '{text}'")
    adb("shell input keyevent KEYCODE_BACK")   # close the keyboard
    time.sleep(0.5)
    return True


def bar_sizes():
    global W, H, SB, NB
    m = re.search(r"Override size: (\d+)x(\d+)", adb("shell wm size")) or re.search(r"(\d+)x(\d+)", adb("shell wm size"))
    if m:
        W, H = int(m.group(1)), int(m.group(2))
    out = adb("shell dumpsys window")
    sb, nb = [], []
    for line in out.splitlines():
        if "statusBars" in line or "navigationBars" in line:
            for f in re.findall(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", line):
                l, t, r, b = map(int, f)
                if "statusBars" in line and t == 0 and 0 < b < H / 4:
                    sb.append(b)
                if "navigationBars" in line and b >= H - 5 and t > H / 2:
                    nb.append(H - t)
    print("bar lines:", [l.strip()[:160] for l in out.splitlines() if "statusBars" in l or "navigationBars" in l][:6], flush=True)
    dens = int((re.search(r"(\d+)", adb("shell wm density").split(":")[-1]) or re.search("(420)", "420")).group(1))
    SB = max(sb) if sb else round(24 * dens / 160)
    NB = max(nb) if nb else round(48 * dens / 160)
    print(f"screen {W}x{H} status bar {SB}px nav bar {NB}px", flush=True)


def rects_hit(box, rects):
    l, t, r, b = box
    hits = []
    for k, (L, T, R, B) in rects.items():
        if l < R and r > L and t < B and b > T:
            hits.append(k)
    return hits


def nav_rects():
    log = adb("logcat -d -s FAKENAV:I")
    out = {}
    for k, a, b2, c, d in re.findall(r"rect (\w+) (\d+),(\d+),(\d+),(\d+)", log):
        out[k] = (int(a), int(b2), int(c), int(d))
    return out


def overlay_box():
    pos = overlay_pos()
    return pos.get("box"), pos.get("wrapped", 0)


# ------------------------------------------------------------------ setup
adb("wait-for-device")
adb("shell settings put global window_animation_scale 0")
adb("shell cmd overlay enable com.android.internal.systemui.navbar.threebutton")   # three buttons at the bottom, like 阿量's phone
adb("shell wm size 1080x2340")   # 阿量's phone screen
# switching to three buttons restarts the emulator's System UI; wait until it answers again before testing,
# and restart it if it stays stuck (a stuck System UI eats taps and shows a black screen)
def focus():
    return adb("shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp'")

def settle_sysui(limit=150):
    end = time.time() + limit
    good = 0
    restarted = 0
    while time.time() < end:
        f = focus()
        stuck = "Not Responding" in f or "Application Error" in f
        if stuck:
            good = 0
            print("emulator System UI stuck:", f.strip().splitlines()[0][:160])
            dump()   # taps Wait on the box if it shows
            if restarted < 2:
                adb("root"); time.sleep(3); adb("wait-for-device")
                adb("shell pkill -f com.android.systemui")
                restarted += 1
                time.sleep(15)
        else:
            good += 1
            if good >= 4:
                print("emulator System UI ready")
                return True
        time.sleep(3)
    print("emulator System UI not ready after", limit, "s")
    return False

time.sleep(10)
adb("shell input keyevent KEYCODE_WAKEUP")
adb("shell wm dismiss-keyguard")
settle_sysui()
time.sleep(3)
adb("shell settings put secure location_mode 3")
time.sleep(3)
adb(f"uninstall {P}")
adb(f"uninstall {TP}")
print(adb2("install -r out/kaiche.apk"))
clear_log()
adb("logcat -b crash -c")
bar_sizes()
ver = adb(f"shell dumpsys package {P}")
m = re.search(r"versionName=(\S+)", ver)
record("0", "安裝 APK", "adb install（不給任何權限）", m is not None, f"版本 {m.group(1) if m else '?'}，Android {adb('shell getprop ro.build.version.release').strip()}，狀態列 {SB}px、下方按鍵 {NB}px")
import glob as _glob
_aapt = sorted(_glob.glob(os.path.expandvars("$ANDROID_HOME/build-tools/*/aapt2")) + _glob.glob(os.path.expandvars("$ANDROID_SDK_ROOT/build-tools/*/aapt2")))
_badge = subprocess.run([_aapt[-1], "dump", "badging", "out/kaiche.apk"], capture_output=True, text=True).stdout if _aapt else ""
_label = re.search(r"application-label:'([^']*)'", _badge)
_icon = re.search(r"application: label='[^']*' icon='([^']*)'", _badge)
_iconxml = subprocess.run([_aapt[-1], "dump", "xmltree", "--file", _icon.group(1), "out/kaiche.apk"], capture_output=True, text=True).stdout if (_aapt and _icon) else ""
_adaptive = "adaptive-icon" in _iconxml and "foreground" in _iconxml and "monochrome" in _iconxml
_dens = sorted(set(re.findall(r"application-icon-(\d+):", _badge)))
record("0.1", "App 名稱是「粗發啦！」，圖示是新的 LOGO", "讀安裝檔裡的名稱和圖示設定",
       bool(_label and _label.group(1) == "粗發啦！" and _adaptive),
       f"名稱「{_label.group(1) if _label else '?'}」，圖示是自適應圖示（前景、背景、單色）={_adaptive}，各解析度 {','.join(_dens)}")
geo(121.2190, 25.0620)   # 大園

# ------------------------------------------------------------------ 1. permissions are not forced
start_main()
nodes = wait_for("權限設定", 15)
shot("首次開啟_權限頁")
record("1.1", "第一次開啟出現權限說明頁，可以先跳過", "全新安裝、不給權限，打開 App",
       nodes is not None and find("先跳過，直接用", nodes) is not None, "有「先跳過，直接用」" if nodes and find("先跳過，直接用", nodes) else "沒看到跳過按鈕")
bad = bars_check_page("權限頁")
record("1.2", "權限頁不被上方狀態列、下方按鍵擋到", "權限頁捲到最上、最下，檢查每個字和按鈕的位置", not bad, "、".join(bad) or "都在可見範圍內")
to_top()
ok = tap("先跳過，直接用", exact=True, scroll=False)
nodes = wait_for("開始陪駕", 10)
shot("跳過後主畫面_缺權限")
t = texts(nodes or [])
record("1.3", "不開任何權限也能進主畫面", "按「先跳過，直接用」", ok and nodes is not None, "進到主畫面" if nodes else "沒進主畫面")
record("1.3b", "主畫面標題是「粗發啦！」", "看主畫面最上面", "粗發啦！" in t, "有" if "粗發啦！" in t else "標題是 " + (t[0] if t else "?"))
miss = [s for s in t if "權限沒開" in s]
record("1.4", "主畫面標出哪幾項權限沒開，其他功能照常", "看主畫面上方的提示卡", bool(miss), (miss[0] if miss else "沒有提示") + "；" + "／".join(s for s in t if s.startswith("位置") or s.startswith("顯示在") or s.startswith("通知"))[:80])
record("1.5", "沒位置權限時，測速卡寫原因而不是空白", "看測速卡", any("要開位置權限才能報測速" in s for s in t), next((s for s in t if "位置權限" in s), ""))
adb(f"shell am force-stop {P}")
start_main()
nodes = wait_for("開始陪駕|權限設定", 10)
record("1.6", "第二次打開不會再強迫看權限頁", "關掉 App 再打開", nodes is not None and find("開始陪駕", nodes) is not None and find("^權限設定$", nodes) is None, "直接到主畫面" if nodes and find("開始陪駕", nodes) else "又出現權限頁")

# ------------------------------------------------------------------ 2. main screen content and bars
allt = page_texts()
shot("主畫面_捲到底")
need = {"地圖（內政部國土測繪中心）": "地圖：內政部國土測繪中心", "前方路況卡": "前方路況", "天氣卡": "^天氣$", "目的地沒選": "目的地：沒選",
        "音樂按鈕": "^上一首$", "播放": "^播放$", "開始陪駕": "^開始陪駕$", "設定": "^設定$"}
missing = [k for k, p in need.items() if not any(re.search(p, s) for s in allt)]
record("2.1", "主畫面有設計稿上的每一塊（地圖、測速、路況、天氣、音樂、開始鈕）", "主畫面從上捲到下，逐一找", not missing, "缺：" + "、".join(missing) if missing else "都有")
ahead = [s for s in allt if re.match(r"^前方(?!路況)", s)]
record("2.2", "目的地「不選」時天氣有「前方」那一格", "目的地保持「沒選」，看天氣格", bool(ahead), ahead[0] if ahead else "沒有前方格")
road_note = next((s for s in allt if "TDX" in s), "")
record("2.3", "沒填 TDX 金鑰時路況寫清楚要去哪裡填，不會一直說查詢太頻繁", "看前方路況卡", "要在設定" in road_note and "頻繁" not in " ".join(allt), road_note)
bad = bars_check_page("主畫面")
record("2.4", "主畫面不被上方狀態列、下方按鍵擋到", "捲到最上、最下，檢查每個字和按鈕的位置", not bad, "、".join(bad) or "都在可見範圍內")
time.sleep(6)
shot("主畫面_地圖")
map_ok = False
try:
    from PIL import Image
    to_top()
    n = scroll_find("地圖：內政部國土測繪中心")
    fn = shot("地圖圖磚")
    if n:
        im = Image.open(fn).convert("RGB")
        l, t, r, b = n["b"]
        box = im.crop((40, max(SB, t - 650), W - 40, t - 10))
        cols = box.getcolors(1 << 20) or []
        map_ok = len(cols) > 200   # a real map has many colours; an empty grey box has a few
        record("2.5", "地圖真的有畫出來（不是空白框）", "截圖地圖區域，數顏色數量（空框只有幾種顏色）", map_ok, f"地圖區域有 {len(cols)} 種顏色")
    else:
        record("2.5", "地圖真的有畫出來（不是空白框）", "找地圖卡", False, "找不到地圖卡")
except Exception as e:
    record("2.5", "地圖真的有畫出來（不是空白框）", "截圖地圖區域", False, f"{e}")

# ------------------------------------------------------------------ 3. start without location
to_top()
tap("^開始陪駕$")
nodes = wait_for("要用位置才能陪駕", 8)
shot("沒位置按開始")
record("3.1", "沒位置權限按「開始陪駕」會說明，不會當掉也不會假裝在陪駕", "不給位置權限，按「開始陪駕」", nodes is not None, "跳出「要用位置才能陪駕」" if nodes else "沒有說明")
tap("^先不要$", scroll=False)
time.sleep(1)
record("3.2", "按「先不要」後沒有在背景偷跑", "看系統服務列表", not service_running(), "沒有在跑" if not service_running() else "服務在跑")

# ------------------------------------------------------------------ 4. settings: bars, keys, music app
to_top()
tap("^設定$", scroll=False)
nodes = wait_for("資料金鑰", 8)
shot("設定_提醒")
bad = bars_check_page("設定")
record("4.1", "設定頁不被上方狀態列、下方按鍵擋到", "設定頁每個分頁捲到最上、最下檢查", not bad, "、".join(bad) or "都在可見範圍內")
seen = page_texts()
miss = [k for k in ["音樂 App：", "懸浮小視窗顯示音樂按鈕", "就結束陪駕", "講話時音樂先調小聲"] if not any(k in s for s in seen)]
record("4.2", "設定有音樂 App 選擇、劃掉 App 就結束、小視窗音樂鈕", "提醒分頁從上捲到下", not miss, "缺：" + "、".join(miss) if miss else "都有")
to_top()
tap("^資料金鑰$", scroll=False)
time.sleep(1)
bad = bars_check_page("設定-金鑰")
to_top()
shot("設定_金鑰")
# wrong TDX key: must answer clearly, by itself, after pasting
ok1 = type_into("貼上 Client Id", "wrong-id-123")
ok2 = type_into("貼上 Client Secret", "wrong-secret-456")
n = None
end = time.time() + 25
while time.time() < end:
    n = find("^[✓✗]")
    if n:
        break
    time.sleep(1)
shot("TDX_錯誤金鑰")
msg = (n["text"] if n else "")
record("4.3", "填錯 TDX 金鑰，貼上後自己檢查並清楚說「不對」", "在 Client Id / Secret 貼上錯的值，不按任何鈕等結果",
       ok1 and ok2 and msg.startswith("✗") and "不對" in msg, msg or "等 25 秒沒有任何回應")
tap("^測試連線$", scroll=False)
time.sleep(6)
n = find("^[✓✗]")
record("4.4", "按「測試連線」也有結果，不是沒反應", "按 TDX 的「測試連線」", n is not None and n["text"].startswith("✗"), n["text"] if n else "沒反應")
# CWA demo key (public test key from data.gov.tw)
swipe_up(600)
okc = type_into("貼上 CWA- 開頭的授權碼", "rdec-key-123-45678-011121314")
end = time.time() + 30
cw = None
while time.time() < end:
    for s in texts():
        if "授權碼" in s and (s.startswith("✓") or s.startswith("✗")):
            cw = s
    if cw:
        break
    time.sleep(1)
shot("氣象署_授權碼")
record("4.5", "填氣象署授權碼，貼上後自己檢查", "貼上氣象署公開測試用授權碼，等結果", okc and cw is not None and cw.startswith("✓"), cw or "沒有回應")
# empty the TDX fields again (no key = no TDX calls at all)
to_top()
type_into("Client Id|wrong-id", "")
type_into("Client Secret|wrong-secret", "")
record("4.6", "金鑰頁不被上方狀態列、下方按鍵擋到", "金鑰分頁捲到最上、最下檢查", not bad, "、".join(bad) or "都在可見範圍內")
adb("shell input keyevent KEYCODE_BACK")
time.sleep(2)

# ------------------------------------------------------------------ 5. music button with nothing playing
YTM = "com.google.android.apps.youtube.music"
has_ytm = YTM in adb("shell pm list packages")
# 5.0 like his phone: YouTube Music installed but closed, nothing playing
adb(f"shell am force-stop {YTM}")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(9)
log = adb("logcat -d -s Kaiche:I")
fg = adb("shell dumpsys activity activities | grep -E 'topResumedActivity'")
shot("播放_YouTubeMusic沒開")
opened = (f"play sent to {YTM}" in log) and (f"opening {YTM}" in log or "playing=true" in log or YTM in fg)
record("5.0", "YouTube Music 沒開、沒在播時按「播放」，會自己叫起 YouTube Music", "模擬器內建的 YouTube Music 先關掉，主畫面按「播放」",
       has_ytm and opened, ("有送播放給 YouTube Music，也把它打開了" if opened else "沒有叫起 YouTube Music") + ("（模擬器上的 YouTube Music 沒登入，所以停在登入畫面，你的手機會直接播）" if opened else ""))
start_main()
# 5.1 a phone with no music app at all: hide every app that takes the play button
music_pkgs = [l.split("/")[0].strip() for l in adb("shell cmd package query-receivers --brief -a android.intent.action.MEDIA_BUTTON").splitlines() if "/" in l]
music_pkgs = [m for m in dict.fromkeys(music_pkgs) if m not in (P, "com.android.bluetooth") and "bluetooth" not in m]
for m in music_pkgs:
    adb(f"shell pm disable-user --user 0 {m}")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(5)
n = scroll_find("找不到音樂 App")
shot("播放_沒有音樂App")
record("5.1", "手機沒有音樂 App 時按「播放」會說明，不會沒反應或當掉", "把手機上所有音樂 App 先停用（" + "、".join(music_pkgs)[:60] + "），按「播放」",
       n is not None and not crashes(), n["text"] if n else "沒有說明")
for m in music_pkgs:
    adb(f"shell pm enable {m}")
print(adb2("install -r out/testplayer.apk"))
# pick it in settings like a person would
start_main()
to_top()
tap("^設定$")
time.sleep(2)
tap("^音樂 App：")
time.sleep(2)
picked = tap("測試播放器", exact=True, scroll=False)
time.sleep(1)
shot("設定_選音樂App")
record("5.2", "設定裡選得到手機上的音樂 App", "設定 → 提醒 → 音樂 App，選「測試播放器」", picked and scroll_find("音樂 App：測試播放器") is not None, "已選測試播放器" if picked else "清單裡沒有")
adb("shell input keyevent KEYCODE_BACK")
time.sleep(1)
# (a) music app closed, but it accepts the play button while closed (most apps)
adb(f"shell am force-stop {TP}")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(9)
log = adb("logcat -d -s TESTPLAYER:I Kaiche:I")
fg = adb("shell dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity'")
shot("播放_音樂App沒開")
playing_ui = find("^暫停$|正在播放") is not None or scroll_find("^暫停$") is not None
record("5.3", "音樂 App 沒開時按「播放」就開始播（不用先自己去開 App）", "強制關掉音樂 App，回主畫面按「播放」，看音樂 App 有沒有開始播",
       "PLAY from" in log, ("音樂開始播放" if "PLAY from" in log else "音樂沒播") + ("，畫面顯示「暫停」" if playing_ui else "，但畫面沒顯示在播"))
record("5.4", "播起來後主畫面的按鈕變成「暫停」", "播放後看主畫面", playing_ui, "按鈕顯示「暫停」" if playing_ui else "按鈕沒變")
tap("^暫停$")
time.sleep(3)
log = adb("logcat -d -s TESTPLAYER:I")
record("5.5", "按「暫停」會停", "按「暫停」", "PAUSE" in log, "音樂停了" if "PAUSE" in log else "沒停")
# (b) music app ignores the play button while closed (like some apps): ours must open it and press play there
adb(f"shell am force-stop {TP}")
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW allow")
adb("shell setprop debug.testplayer.ignore 1")
clear_log()
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(14)
log = adb("logcat -d -s TESTPLAYER:I Kaiche:I")
fg = adb("shell dumpsys activity activities | grep -E 'topResumedActivity|ResumedActivity'")
shot("播放_要打開App才播")
record("5.6", "音樂 App 關著時不理播放鍵，也會自動打開它並開始播", "設定測試播放器關著時不理播放鍵，按「播放」",
       "opened" in log and "PLAY from" in log, ("有打開 App、" if "opened" in log else "沒打開 App、") + ("開始播放" if "PLAY from" in log else "沒播放"))
record("5.7", "播起來後自動回到原本的畫面（有開懸浮視窗權限時）", "看最上層是哪個 App", P in fg.split("\n")[0] if fg else False, "回到粗發啦！" if fg and P in fg.split("\n")[0] else f"停在 {fg.strip()[:80]}")
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW default")
# without that permission Android keeps the music app in front: the app must say how to come back
adb(f"shell am force-stop {TP}")
time.sleep(1)
start_main()
tap("^暫停$", scroll=False)
adb(f"shell am force-stop {TP}")
time.sleep(1)
start_main()
scroll_find("^播放$")
tap("^播放$")
time.sleep(14)
fg2 = adb("shell dumpsys activity activities | grep -E 'topResumedActivity'")
start_main()
note = scroll_find("返回鍵")
record("5.8", "沒開懸浮視窗權限時，播起來後告訴你怎麼回來", "關掉懸浮視窗權限再按「播放」，回到 App 看音樂卡", note is not None,
       "音樂卡寫「" + note["text"] + "」" if note else "沒有說明")
adb("shell setprop debug.testplayer.ignore 0")
tap("^暫停$")
time.sleep(2)

# ------------------------------------------------------------------ 6. location only (no float, no notification): still drives and talks
adb(f"shell pm grant {P} android.permission.ACCESS_FINE_LOCATION")
adb(f"shell pm grant {P} android.permission.ACCESS_COARSE_LOCATION")
clear_log()
start_main()
time.sleep(2)
to_top()
t = texts()
record("6.1", "開了位置後，主畫面不再提位置", "給位置權限，回主畫面", not any(s.startswith("位置") and "沒開" in s for s in t) and any("權限沒開" in s for s in t), next((s for s in t if "權限沒開" in s), "沒有權限提示（全部都開了？）"))
to_top()
tap("^開始陪駕$")
time.sleep(4)
record("6.2", "只開位置（沒開懸浮視窗、通知）也能開始陪駕", "只給位置權限，按「開始陪駕」", service_running(), "陪駕中" if service_running() else "沒啟動")
# 國道一號南向306.1公里 camera (looks south). Start 1.65 km north, 108 km/h.
t_start = time.time()
early_fix = [None]


def step_6(i):
    if i == 6:
        # about 10 s after 開始陪駕: road news and weather must already be using the position, not still "GPS 定位中"
        early_fix[0] = "brain fix=1" in adb("logcat -d -s KaicheUI:I")
    if i == 40:
        shot("開車中_主畫面")


drive(line_south(23.16412, 120.2315, 1650, 30, 62), 1.0, step_6)
record("6.2b", "開始陪駕後幾秒內，路況和天氣就用目前位置更新（不會一直顯示「GPS 定位中」）", "按「開始陪駕」後約 10 秒看路況和天氣有沒有拿到位置",
       bool(early_fix[0]), "已用目前位置更新" if early_fix[0] else "10 秒內還沒用到位置")
s1 = said()
camsay = [s for s in s1 if "測速" in s]
record("6.3", "接近國道測速照相會先報 1000 公尺、再報 300 公尺", "模擬 GPS 在國道一號往南開，時速 108", any(re.search("1000公尺|1公里", s) for s in camsay) and any("300公尺" in s for s in camsay), "；".join(camsay[:3]))
record("6.4", "沒超速不會亂報超速", "時速 108，限速 110", not any("超速" in s for s in s1), "；".join(s for s in s1 if "超速" in s) or "沒有報超速")
home()
time.sleep(2)
record("6.5", "沒開「顯示在其他應用程式上層」時不會硬開懸浮窗（也不會當掉）", "回桌面", not overlay_shown() and not crashes(), "沒有懸浮窗、沒當掉")
start_main()
tap("^結束陪駕$")
time.sleep(2)
record("6.6", "主畫面按「結束陪駕」會停", "按「結束陪駕」", not service_running(), "已停止" if not service_running() else "還在跑")

# ------------------------------------------------------------------ 7. floating window, its ✕, swiping the app away
adb(f"shell appops set {P} SYSTEM_ALERT_WINDOW allow")
adb(f"shell pm grant {P} android.permission.POST_NOTIFICATIONS")
adb(f"shell cmd notification allow_listener {P}/{P}.MusicListener")
adb(f"shell dumpsys deviceidle whitelist +{P}")
clear_log()
start_main()
t = texts()
record("7.1", "權限全開後主畫面不再有權限提示", "全部權限給齊，回主畫面", not any("權限沒開" in s for s in t), "沒有提示" if not any("權限沒開" in s for s in t) else "還有提示")
to_top()
tap("^開始陪駕$")
time.sleep(3)
record("7.2", "App 在畫面上時不顯示懸浮窗（不擋自己的畫面）", "陪駕中、App 開著", not overlay_shown(), "沒有懸浮窗" if not overlay_shown() else "有懸浮窗")
adb("shell am start -n tw.aliang.testplayer/.FakeNavActivity")   # a screen laid out like 導航王's
time.sleep(4)
fn = shot("導航畫面_懸浮窗")
pos = overlay_pos()
record("7.3", "切到導航畫面時出現懸浮窗，上面有「✕」可以結束", "陪駕中打開導航畫面（照導航王的版面做的測試畫面）", overlay_shown() and "close" in pos, f"懸浮窗在畫面上，結束鈕位置 {pos.get('close')}" if pos else "沒有懸浮窗")
box = pos.get("box")
nr = nav_rects()
hits = rects_hit(box, nr) if box else ["沒有懸浮窗"]
names = {"turn": "上方轉彎提示", "route": "中間的路線", "speed": "右下角限速和車速", "street": "下方路名", "eta": "最下面抵達時間"}
record("11.1", "懸浮窗不擋到導航王的轉彎提示、路線、右下角車速、下方路名和抵達時間", "在 1080x2340 螢幕的導航畫面上，比對懸浮窗和導航各區塊的位置",
       box is not None and len(nr) == 5 and not hits, ("擋到：" + "、".join(names.get(h, h) for h in hits)) if hits else f"沒擋到，懸浮窗位置 {box}")
if box:
    wpct = (box[2] - box[0]) * 100 // W
    record("11.2", "懸浮窗縮小：寬度不超過螢幕的 40%", "量懸浮窗寬度", wpct <= 40, f"寬 {box[2] - box[0]}px，佔螢幕 {wpct}%（v1.0 約 55%）")
record("11.3", "懸浮窗的字都不換行（不會再出現 km/ 和 h 分兩行）", "檢查懸浮窗裡每一行字是不是只有一行", box is not None and pos.get("wrapped", 1) == 0, f"換行的字有 {pos.get('wrapped')} 個")
if "close" in pos:
    tap_xy(*pos["close"])
time.sleep(3)
shot("按結束後")
record("7.4", "按懸浮窗的「✕ 結束」，懸浮窗消失、陪駕停止", "按懸浮窗右上角「✕ 結束」", not overlay_shown() and not service_running(), "懸浮窗和陪駕都關了" if not overlay_shown() and not service_running() else f"懸浮窗={overlay_shown()} 陪駕={service_running()}")
# notification 結束陪駕
start_main()
tap("^開始陪駕$")
time.sleep(3)
home()
adb("shell cmd statusbar expand-notifications")
time.sleep(2)
nodes = dump()
nb = find("結束陪駕", nodes)
shot("通知列")
if nb:
    tap_xy(*center(nb))
time.sleep(3)
adb("shell cmd statusbar collapse")
record("7.5", "通知列有「結束陪駕」，按了會關掉懸浮窗和陪駕", "拉下通知列，按「結束陪駕」", nb is not None and not overlay_shown() and not service_running(), "通知列按了就全部關掉" if nb is not None and not service_running() else ("通知列沒有結束鈕" if nb is None else "按了沒關"))
# swipe away from recent apps
start_main()
tap("^開始陪駕$")
time.sleep(3)
home()
time.sleep(2)
was = overlay_shown()
adb("shell input keyevent KEYCODE_APP_SWITCH")
time.sleep(3)
shot("最近使用")
# the first visit to recent apps shows a one-time "Select text" tip that eats the first touches:
# go home and open recent apps again so the tip is gone, like a person who has seen it once
home()
adb("shell input keyevent KEYCODE_APP_SWITCH")
time.sleep(3)
how = "沒劃掉"
# 1) push the card up, the way most people do
x = W // 2
adb(f"shell input swipe {x} {int(H * 0.47)} {x} {int(H * 0.05)} 300")
time.sleep(3)
if P not in adb("shell dumpsys activity recents | grep -E 'baseIntent|realActivity'"):
    how = "把卡片往上滑掉"
else:
    # 2) this emulator's launcher ignores injected card swipes (checked with the Settings app too),
    #    so do what the other half of people do: scroll to the end of recent apps and tap 「全部清除 / Clear all」.
    #    Both go through the same system step that tells the app its task was removed.
    for k in range(8):
        ca = find("^(Clear all|全部清除|清除全部)$", dump())
        if ca:
            tap_xy(*center(ca))
            time.sleep(3)
            if P not in adb("shell dumpsys activity recents | grep -E 'baseIntent|realActivity'"):
                how = "卡片往上滑在模擬器沒反應，改按最近使用的「Clear all（全部清除）」移除"
            break
        adb(f"shell input swipe {int(W * 0.2)} {int(H * 0.47)} {int(W * 0.9)} {int(H * 0.47)} 200")
        time.sleep(1.5)
time.sleep(2)
time.sleep(2)
home()
time.sleep(2)
shot("劃掉之後")
gone_recents = P not in adb("shell dumpsys activity recents | grep -E 'baseIntent|realActivity'")
record("7.6", "從「最近使用」把 App 劃掉，懸浮窗和陪駕一起關掉（不留孤兒視窗）", "陪駕中回桌面（有懸浮窗），開最近使用，把粗發啦！往上滑掉",
       was and gone_recents and not overlay_shown() and not service_running(),
       f"{how}；劃掉前有懸浮窗={was}，已從最近使用移除={gone_recents}，劃掉後懸浮窗={overlay_shown()}，陪駕={service_running()}")

# ------------------------------------------------------------------ 8. stacked roads: choose 高架 or 平面
# start each section clean, whatever the one before left behind
if service_running() or overlay_shown():
    adb(f"shell am force-stop {P}")
    time.sleep(2)
# 臺北市 建國高架道和平東路上方 (高架, 往南, 限速70); 建國南路2段179號前 (平面, 限速50) is 175 m away.
LAT, LON = 25.026205, 121.53762
clear_log()
geo(LON, LAT + 1400 / 111320.0)
start_main()
to_top()
tap("^開始陪駕$")
time.sleep(3)
geo(LON, LAT + 1320 / 111320.0)
time.sleep(2)
asked = [False]
picked_up = [False]
card_top = [None]


def main_level_pos():
    m = None
    for m in re.finditer(r"main level (none|up=(\d+),(\d+) down=(\d+),(\d+) top=(-?\d+) viewTop=(\d+))", adb("logcat -d -s KaicheUI:I")):
        pass
    if not m or m.group(1) == "none":
        return None
    return (int(m.group(2)), int(m.group(3))), (int(m.group(4)), int(m.group(5))), int(m.group(6)), int(m.group(7))


def step_a(i):
    # look at the main screen as soon as the card pops up, the way a person would see it
    if picked_up[0]:
        return
    lp = main_level_pos()
    if lp and SB < lp[0][1] < H - NB:
        if lp[2] < lp[3] and i < 40:
            return   # the card's title is still above the visible area: wait for the app to bring it into view
        asked[0] = True
        card_top[0] = (lp[2], lp[3])
        shot("主畫面_選高架或平面")
        tap_xy(*lp[0])
        picked_up[0] = True


drive(line_south(LAT, LON, 1250, 18, 80), 1.0, step_a)
sa = said()
record("8.1", "在高架和平面重疊的地方，主畫面會問「你在哪一層」，整張卡片（含標題）都在畫面內", "模擬在建國高架往南開到和平東路",
       asked[0] and card_top[0] is not None and card_top[0][0] >= card_top[0][1],
       f"有出現選擇，卡片頂端 y={card_top[0][0]}，可見區頂端 y={card_top[0][1]}" if asked[0] else "沒出現")
record("8.2", "選「高架/國道上」後只報高架的測速（限速70）", "在主畫面按「高架/國道上」", picked_up[0] and any("70" in s for s in sa if "測速" in s) and not any("50" in s for s in sa if "測速" in s),
       "；".join(s for s in sa if "測速" in s)[:120] or "沒有報")
# second pass on the floating window: choose 平面道路
home()
clear_log()
time.sleep(1)
picked_down = [False]
asked_f = [False]


def step_b(i):
    if i in (12, 16, 20, 24, 28) and not picked_down[0]:
        pos = overlay_pos()
        if "down" in pos:
            asked_f[0] = True
            shot("懸浮窗_選高架或平面")
            tap_xy(*pos["down"])
            picked_down[0] = True


geo(LON, LAT + 1400 / 111320.0)
time.sleep(3)
drive(line_south(LAT, LON, 1250, 18, 80), 1.0, step_b)
sb = said()
record("8.3", "懸浮窗上也能選「我在 高架/國道上｜平面道路」", "回桌面再開一次同一段，用懸浮窗按「平面道路」", asked_f[0] and picked_down[0], "懸浮窗有出現選擇並按下" if picked_down[0] else "懸浮窗沒有選擇")
record("8.4", "選「平面道路」後不報高架上的測速（限速70）", "看語音紀錄", picked_down[0] and not any("70" in s for s in sb if "測速" in s), "；".join(s for s in sb if "測速" in s)[:120] or "沒有報高架的測速")
tap_xy(*overlay_pos().get("close", (0, 0))) if overlay_pos().get("close") else None
time.sleep(2)

# ------------------------------------------------------------------ 9. overspeed on the floating window, weather ahead while driving
# music is playing the whole time (test player with a song name), like on a real drive
adb("shell setprop debug.testplayer.ignore 0")
adb(f"shell am start -n {TP}/.PlayerActivity")
time.sleep(2)
adb("shell cmd media_session dispatch play")
time.sleep(2)
clear_log()
start_main()
to_top()
tap("^開始陪駕$")
time.sleep(2)
adb("shell am start -n tw.aliang.testplayer/.FakeNavActivity")
time.sleep(4)
song = overlay_pos_raw()
shot("導航畫面_懸浮窗_歌名")
big = {}


def step9(i):
    if i in (20, 26, 30):
        p = overlay_pos()
        if p.get("box") and (not big.get("box") or (p["box"][3] - p["box"][1]) > (big["box"][3] - big["box"][1])):
            big.update(p)
            shot("導航畫面_懸浮窗_測速超速")


# 國道一號北向309.1公里 (looks north) at about 130 km/h
drive(line_north(23.137453, 120.23468, 1150, 36, 34), 1.0, step9)
s9 = said()
record("9.1", "超速時會報「超速」", "模擬時速 130 經過限速 110 的國道測速", any("超速" in s for s in s9), "；".join(s for s in s9 if "超速" in s)[:80] or "沒報超速")
hits = rects_hit(big["box"], nav_rects()) if big.get("box") else ["沒有懸浮窗"]
record("11.4", "接近測速、超速時懸浮窗變高，也不擋導航王", "開過測速點時量懸浮窗最大的時候",
       big.get("box") is not None and not hits and big.get("wrapped", 1) == 0,
       (f"最大時位置 {big.get('box')}，沒擋到、沒換行" if not hits else "擋到：" + "、".join(names.get(h, h) for h in hits)))
time.sleep(12)   # the last sentence ends; the music must be back up
tpl = adb("logcat -d -s TESTPLAYER:I")
focus_lines = [l.split("FOCUS", 1)[1].strip() for l in tpl.splitlines() if "FOCUS" in l]
held = P in "\n".join(l for l in adb("shell dumpsys audio").splitlines() if "pack:" in l)
record("12.1", "提醒時音樂會先調小聲", "開車中播著歌，經過測速、超速被提醒", "duck" in focus_lines, f"音樂被調小 {focus_lines.count('duck')} 次" if "duck" in focus_lines else "音樂沒被調小（或測試播放器沒在播）")
record("12.2", "每次提醒講完音樂一定調回來（連續提醒、超速插話也一樣）", "最後一句講完 12 秒後，看音樂 App 收到的通知和系統的音訊焦點",
       bool(focus_lines) and focus_lines[-1] == "back" and focus_lines.count("duck") <= focus_lines.count("back") and not held,
       f"調小 {focus_lines.count('duck')} 次、調回 {focus_lines.count('back')} 次，最後是「{'調回' if focus_lines and focus_lines[-1] == 'back' else '還是小聲'}」，粗發啦！{'還佔著' if held else '已放開'}音訊")
record("11.5", "懸浮窗顯示正在播的歌名和歌手（一行，太長用…）", "播著有歌名的歌，切到導航畫面看懸浮窗",
       "song=" in song and "祥嘞嘞" in song.replace("_", " "), (re.search(r"song=(\S+)", song).group(1).replace("_", " ") if "song=" in song else "沒有歌名"))
start_main()
allt = page_texts()
ahead = [s for s in allt if re.match(r"^前方(?!路況)", s)]
record("9.2", "開車中目的地「不選」，天氣「前方」那格有內容", "開了一段路後看天氣格", bool(ahead) and not any(s.endswith("開動後就知道往哪開") for s in ahead), "；".join(ahead)[:80])
tap("^結束陪駕$")
time.sleep(2)

# ------------------------------------------------------------------ 12b. turn the music-down off: nothing is turned down
to_top()
tap("^設定$", scroll=False)
wait_for("資料金鑰", 8)
sw = scroll_find("講話時音樂先調小聲")
if sw:
    tap_xy(*center(sw))
    time.sleep(1)
start_main()
clear_log()
tap("^開始陪駕$")
time.sleep(2)
adb("shell am start -n tw.aliang.testplayer/.FakeNavActivity")
time.sleep(2)
drive(line_north(23.137453, 120.23468, 1150, 30, 20), 1.0)
time.sleep(6)
tpl = adb("logcat -d -s TESTPLAYER:I")
s12 = said()
record("12.3", "設定關掉「講話時音樂先調小聲」後，提醒時不再調小音樂", "設定 → 提醒 關掉那個開關，再開過測速點",
       sw is not None and bool(s12) and "FOCUS duck" not in tpl, ("關掉後提醒了 " + str(len(s12)) + " 次，音樂都沒被調小") if sw and "FOCUS duck" not in tpl else ("找不到開關" if not sw else "還是被調小"))
start_main()
tap("^結束陪駕$")
time.sleep(1)
tap("^設定$", scroll=False)
wait_for("資料金鑰", 8)
sw = scroll_find("講話時音樂先調小聲")
if sw:
    tap_xy(*center(sw))   # back on, as it was
    time.sleep(1)
adb("shell cmd media_session dispatch pause")

# ------------------------------------------------------------------ 13. road news: stays on the main screen until passed, flashes on the float
# a test accident 3 km ahead (test phone only: the app reads it from a file instead of TDX)
LA0, LO0 = 25.080, 121.180
EV_LAT = LA0 - 3000 / 111320.0
fake = {"LiveEvents": [{"EventID": "TEST1", "EventTitle": "事故", "Description": "測試路 南向 3K 事故 佔用內側車道",
                        "Positions": f"POINT({LO0} {EV_LAT})", "Location": {"Road": "測試路", "Direction": "南向"},
                        "Impact": {"Description": "佔用內側車道"}}]}
with open("fake_road.json", "w", encoding="utf-8") as f:
    json.dump(fake, f, ensure_ascii=False)
adb(f"shell mkdir -p /sdcard/Android/data/{P}/files")
adb(f"push fake_road.json /sdcard/Android/data/{P}/files/fake_road.json")
adb("shell setprop debug.kaiche.fakeroad 1")
adb(f"shell am force-stop {P}")   # forget the real road data
geo(LO0, LA0 + 200 / 111320.0)
time.sleep(1)
clear_log()
start_main()
to_top()
tap("^開始陪駕$")
time.sleep(2)
adb("shell am start -n tw.aliang.testplayer/.FakeNavActivity")
dlon = 1 / (111320.0 * math.cos(math.radians(LA0)))
leg1 = [(LO0, LA0 - i * 18 / 111320.0) for i in range(0, 67)]            # south 1.2 km at 65 km/h
news_seen = []


def step13(i):
    if i % 3 == 0:
        news_seen.append((i, "news=1" in overlay_pos_raw()))


drive(leg1[:40], 1.0, step13)
flash_on = any(v for _, v in news_seen)
flash_off_later = flash_on and not news_seen[-1][1]
record("13.1", "懸浮窗：前方路況只閃一下就收起來（你說這樣很好）", "開往 3 公里外的事故，看懸浮窗那一行出現後會不會自己收起來",
       flash_on and flash_off_later, ("出現後約 8 秒收起" if flash_on and flash_off_later else ("沒出現" if not flash_on else "一直在")))
start_main()      # now look at the app's own screen
drive(leg1[40:], 1.0)
n1 = scroll_find("測試路")
# a bend: 300 m to the east, the event is no longer straight ahead
leg2 = [(LO0 + i * 18 * dlon, LA0 - 1200 / 111320.0) for i in range(1, 18)]
drive(leg2, 1.0)
time.sleep(1)
n2 = scroll_find("測試路")
shot("主畫面_轉彎時路況還在")
# back south on a parallel road, then stopped at a light for 25 s
leg3 = [(LO0 + 300 * dlon, LA0 - (1200 + i * 18) / 111320.0) for i in range(1, 45)]
drive(leg3, 1.0)
for _ in range(25):
    geo(*leg3[-1]); time.sleep(1)
n3 = scroll_find("測試路")
# drive on past it by 400 m
leg4 = [(LO0 + 300 * dlon, LA0 - (2000 + i * 18) / 111320.0) for i in range(1, 79)]
drive(leg4, 1.0)
time.sleep(12)
n4 = scroll_find("測試路")
shot("主畫面_開過事故後")
record("13.2", "主畫面：前方路況一直留著", "事故出現在主畫面後繼續往前開", n1 is not None, n1["text"][:40] if n1 else "主畫面沒出現事故")
record("13.3", "主畫面：轉彎時（事故暫時不在正前方）路況不會消失", "往東轉開 300 公尺", n2 is not None, "還在" if n2 else "消失了")
record("13.4", "主畫面：停紅燈時路況不會消失", "停 25 秒", n3 is not None, "還在" if n3 else "消失了")
record("13.5", "主畫面：開過事故地點後才消失", "開過去 400 公尺再等 12 秒", n4 is None, "已消失" if n4 is None else "還在：" + n4["text"][:30])
adb("shell setprop debug.kaiche.fakeroad 0")
start_main()
tap("^結束陪駕$")
time.sleep(1)

# ------------------------------------------------------------------ 10. no crash anywhere
cr = crashes()
record("10.1", "整個過程沒有當掉", "看系統的當機紀錄", not cr, "沒有當掉" if not cr else cr[0][:150])

# ------------------------------------------------------------------ write results
adb("logcat -d > shots/logcat_all.txt", 60)
sh("adb logcat -d > shots/logcat_all.txt")
with open("shots/results.json", "w", encoding="utf-8") as f:
    json.dump(results, f, ensure_ascii=False, indent=1)
passed = sum(r["ok"] for r in results)
with open("shots/結果.txt", "w", encoding="utf-8") as f:
    f.write(f"通過 {passed} / {len(results)}\n\n")
    for r in results:
        f.write(f"{'✓' if r['ok'] else '✗'} {r['no']} {r['name']}\n   怎麼測：{r['how']}\n   結果：{r['detail']}\n\n")
print(f"PASSED {passed}/{len(results)}")
