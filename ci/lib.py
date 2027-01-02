#!/usr/bin/env python3
"""
Helpers for the hands-on test of 粗發啦！ (ci/full_test.py) on the emulator: presses the real buttons on every screen,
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
pending_shots = []


def type_chinese(text):
    """Type words the emulator keyboard can't (Chinese): put them on the clipboard through the test player, then paste."""
    import base64
    adb(f"shell am broadcast -n tw.aliang.testplayer/.ButtonReceiver -a tw.aliang.testplayer.CLIP --es text '{text}'")
    time.sleep(0.8)
    adb("shell input keyevent 279")   # KEYCODE_PASTE
    time.sleep(0.8)


def shot(name):
    n_shot[0] += 1
    safe = re.sub(r"[\s/\\;:*?\"<>|'`$&()]+", "_", name).strip("_")   # a file name the shell and Windows both take
    fn = f"shots/{n_shot[0]:03d}_{safe}.png"
    sh(f"adb exec-out screencap -p > '{fn}'")
    pending_shots.append(os.path.basename(fn))
    return fn


def record(no, name, how, ok, detail="", shots=None):
    """One check. Screenshots taken since the previous check are its evidence (plus any named in shots)."""
    ev = list(dict.fromkeys(pending_shots + (shots or [])))
    pending_shots.clear()
    results.append({"no": no, "name": name, "how": how, "ok": bool(ok), "detail": detail, "shots": ev,
                    "time": time.strftime("%H:%M:%S")})
    print(("PASS " if ok else "FAIL ") + f"{no} {name} :: {detail}", flush=True)
    if len(results) % 8 == 0 or time.time() - _last_prog[0] > 300:
        progress()


_last_prog = [time.time()]


def progress():
    """Send the results so far (with their screenshots) to the branch "progress", so problems can be fixed while the run goes on."""
    tok, repo = os.environ.get("PROGRESS_TOKEN"), os.environ.get("GITHUB_REPOSITORY")
    _last_prog[0] = time.time()
    if not tok or not repo:
        return
    with open("shots/results.json", "w", encoding="utf-8") as f:
        json.dump(results, f, ensure_ascii=False, indent=1)
    sh("adb logcat -d -v time -s Kaiche KaicheUI AndroidRuntime TESTPLAYER > shots/logcat_app_tail.txt")
    cmd = ("rm -rf /tmp/prog && mkdir -p /tmp/prog && cp shots/results.json shots/logcat_app_tail.txt shots/*.png /tmp/prog/ 2>/dev/null; cp tdx_requests.log ui-test.txt tdx_real/capture.txt /tmp/prog/ 2>/dev/null; "
           "cd /tmp/prog && git init -q && git checkout -q -b progress && git add -A && git -c user.name=ci -c user.email=ci@example.com commit -qm progress && "
           f"git push -qf https://x-access-token:{tok}@github.com/{repo} progress:progress-{os.environ.get('GITHUB_RUN_ID', 'x')}")
    subprocess.Popen(cmd, shell=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


RAW_ERRORS = []
SIMPLIFIED = "万东丰义乐乡云亚会兰关兴冈农凤凯刘区医华厂厅历县发叶号吴员园国圣场坝垦处复头学宁宝尔岗岛岭广庄开张径时杨树桥欧汉沟泾济涧湾滨爱环纬线经罗胜艺苏荣莲萧许谢贵赖车边辽郑钟铁镇长门间阳陆陈顶顺馆骑黄龙"      # simplified-only characters (the same table as core Zh.kt)
SIMPLIFIED_SEEN = []
SONG_WORDS = ("測試歌手", "戲文說", "夜車", "測試播放器")   # the test songs are shown as they are, like the user's own songs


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
                    if n.get("package", "") == P and re.search(r"[A-Za-z]+(Exception|Error)\b", n.get("text", "")):
                        RAW_ERRORS.append(n.get("text", "")[:120])      # a programmer's error name must never reach the screen
                    _tx = n.get("text", "")
                    if n.get("package", "") == P and any(c in SIMPLIFIED for c in _tx) and not any(w in _tx for w in SONG_WORDS):
                        SIMPLIFIED_SEEN.append(_tx[:120])              # everything the app writes must be traditional Chinese
                    b = re.findall(r"\d+", n.get("bounds", "[0,0][0,0]"))
                    l, t, r, bt = map(int, b)
                    out.append({"text": n.get("text", ""), "desc": n.get("content-desc", ""), "pkg": n.get("package", ""),
                                "click": n.get("clickable") == "true", "cls": n.get("class", ""), "b": (l, t, r, bt),
                                "checked": n.get("checked") == "true", "selected": n.get("selected") == "true",
                                "enabled": n.get("enabled") != "false", "res": n.get("resource-id", "")})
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
    adb("shell cmd statusbar collapse")      # a notification shade left open would take every tap
    if "Not Responding" in focus():
        settle_sysui(90)
    for _ in range(3):
        adb(f"shell am start -n {P}/.MainActivity -f 0x34000000")
        time.sleep(3)
        if P in adb("shell dumpsys activity activities | grep -E 'topResumedActivity'"):
            break
        print("start_main: the app is not in front, trying again:", focus().strip()[:160], flush=True)
        adb("shell input keyevent KEYCODE_BACK"); home()     # e.g. the launcher's app list was left open
    if not START_ON_PERMS[0]:
        nodes = dump()
        if find("^權限設定$", nodes) and find("^(完成|先跳過，直接用)$", nodes):
            n = find("^(完成|先跳過，直接用)$", nodes)
            tap_xy(*center(n)); time.sleep(2)


START_ON_PERMS = [False]   # True while a check wants to look at the permission page itself


def home():
    adb("shell input keyevent KEYCODE_HOME")
    time.sleep(2)


def geo(lon, lat):
    adb(f"emu geo fix {lon:.6f} {lat:.6f}")


def drive(points, every=1.0, on_step=None):
    """One GPS fix a second, like a phone. Long checks must run in the background (Bg) so the car never stalls;
    if a step still runs late, the pace restarts from there instead of rushing fixes out (which would look like a GPS jump)."""
    t0 = time.time()
    k0 = 0
    for i, (lon, lat) in enumerate(points):
        geo(lon, lat)
        if on_step:
            on_step(i)
        due = t0 + (i + 1 - k0) * every
        if time.time() - due > 2 * every:
            t0, k0 = time.time(), i + 1
            continue
        time.sleep(max(0.05, due - time.time()))


import threading as _th


class Bg:
    """Runs a slow screen check in the background while the car keeps driving; one at a time."""

    def __init__(self):
        self.t = None

    def busy(self):
        return self.t is not None and self.t.is_alive()

    def run(self, fn):
        if self.busy():
            return False
        self.t = _th.Thread(target=fn, daemon=True)
        self.t.start()
        return True

    def wait(self, secs=60):
        if self.t:
            self.t.join(secs)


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
    time.sleep(3.5)
    log = adb("logcat -d -s FAKENAV:I")
    out = {}
    for k, a, b2, c, d in re.findall(r"rect (\w+) (\d+),(\d+),(\d+),(\d+)", log):
        out[k] = (int(a), int(b2), int(c), int(d))
    return out


def overlay_box():
    pos = overlay_pos()
    return pos.get("box"), pos.get("wrapped", 0)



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



# ====================================================================== real roads and real data
import json as _json
import urllib.request as _ur

MOCK = "http://127.0.0.1:8765"


def ctl(path, obj=None):
    """Tell the stand-in TDX/CWA server what to do (add test events, slow a section, answer 429 ...)."""
    data = _json.dumps(obj if obj is not None else {}, ensure_ascii=False).encode("utf-8")
    try:
        return _ur.urlopen(_ur.Request(MOCK + path, data=data, method="POST"), timeout=10).read().decode()
    except Exception as e:
        print("ctl", path, e)
        return ""


def mock_log():
    try:
        with open("tdx_requests.log", encoding="utf-8") as f:
            return f.read().splitlines()
    except Exception:
        return []


def setprop(k, v):
    adb(f"shell setprop debug.kaiche.{k} '{v}'")
    got = adb(f"shell getprop debug.kaiche.{k}").strip()
    if got != str(v):
        print(f"setprop {k}: wanted '{v}', got '{got}'", flush=True)


R = 6371000.0


def dist(a, b):
    """a, b = (lat, lon); metres."""
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dp, dl = p2 - p1, math.radians(b[1] - a[1])
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * R * math.asin(min(1, math.sqrt(h)))


def bearing(a, b):
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dl = math.radians(b[1] - a[1])
    y = math.sin(dl) * math.cos(p2)
    x = math.cos(p1) * math.sin(p2) - math.sin(p1) * math.cos(p2) * math.cos(dl)
    return (math.degrees(math.atan2(y, x)) + 360) % 360


def angdiff(a, b):
    d = abs(a - b) % 360
    return 360 - d if d > 180 else d


def move(a, brg, m):
    d = m / R
    b = math.radians(brg)
    p1, l1 = math.radians(a[0]), math.radians(a[1])
    p2 = math.asin(math.sin(p1) * math.cos(d) + math.cos(p1) * math.sin(d) * math.cos(b))
    l2 = l1 + math.atan2(math.sin(b) * math.sin(d) * math.cos(p1), math.cos(d) - math.sin(p1) * math.sin(p2))
    return (math.degrees(p2), math.degrees(l2))


def seg_dist(p, a, b):
    """Distance from p to segment a-b in metres, and t along it."""
    k = math.cos(math.radians(p[0])) * 111320.0
    m = 110540.0
    ax, ay = (a[1] - p[1]) * k, (a[0] - p[0]) * m
    bx, by = (b[1] - p[1]) * k, (b[0] - p[0]) * m
    dx, dy = bx - ax, by - ay
    l2 = dx * dx + dy * dy
    t = 0.0 if l2 < 1e-6 else max(0.0, min(1.0, -(ax * dx + ay * dy) / l2))
    return math.hypot(ax + t * dx, ay + t * dy), t


def along_line(a, b, p):
    """How far p lies along the line from a through b, in metres (not stopped at a or b; negative when behind a)."""
    k = math.cos(math.radians(a[0])) * 111320.0
    m = 110540.0
    dx, dy = (b[1] - a[1]) * k, (b[0] - a[0]) * m
    px, py = (p[1] - a[1]) * k, (p[0] - a[0]) * m
    L = math.hypot(dx, dy)
    return 0.0 if L < 1e-6 else (px * dx + py * dy) / L


def poly_len(pts):
    return sum(dist(pts[i], pts[i + 1]) for i in range(len(pts) - 1))


def poly_at(pts, m):
    """Point m metres along a polyline, and the road's bearing there."""
    for i in range(len(pts) - 1):
        d = dist(pts[i], pts[i + 1])
        if m <= d or i == len(pts) - 2:
            t = 0 if d < 0.01 else min(1, m / d)
            return (pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t, pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t), bearing(pts[i], pts[i + 1])
        m -= d
    return pts[-1], bearing(pts[-2], pts[-1])


def locate(pts, p):
    """Where p lies against the polyline: (metres along, metres off, bearing there)."""
    best = None
    acc = 0.0
    for i in range(len(pts) - 1):
        d, t = seg_dist(p, pts[i], pts[i + 1])
        L = dist(pts[i], pts[i + 1])
        if best is None or d < best[1]:
            best = (acc + t * L, d, bearing(pts[i], pts[i + 1]))
        acc += L
    return best


def sample(pts, kmh, from_m=0.0, to_m=None, stops=None):
    """GPS fixes once a second along the road at kmh; stops = {metres: seconds standing still}."""
    L = poly_len(pts)
    to_m = L if to_m is None else min(to_m, L)
    out = []
    m = from_m
    stops = dict(stops or {})
    step = kmh / 3.6
    while m <= to_m:
        p, _ = poly_at(pts, m)
        out.append((p[1], p[0]))   # (lon, lat) for geo()
        for s in list(stops):
            if s <= m:
                out += [(p[1], p[0])] * stops.pop(s)
        m += step
    return out


class Shapes:
    """TDX section shapes (real), to build drives along real 國道 / 省道 / 快速道路 and find which way they run."""

    def __init__(self, files):
        self.secs = {}
        for f, pre in files:
            try:
                d = _json.load(open(f, encoding="utf-8"))
            except Exception as e:
                print("shapes", f, e)
                continue
            for s in d.get("SectionShapes", []):
                g = s.get("Geometry", "")
                pts = []
                for part in re.findall(r"\(([^()]*)\)", g):
                    for xy in part.split(","):
                        v = xy.split()
                        if len(v) >= 2:
                            pts.append((float(v[1]), float(v[0])))
                if len(pts) >= 2:
                    self.secs[pre + s["SectionID"]] = pts
        self.grid = {}
        for sid, pts in self.secs.items():
            for i in range(len(pts) - 1):
                for c in {self.cell(pts[i]), self.cell(pts[i + 1])}:
                    self.grid.setdefault(c, []).append((sid, i))

    @staticmethod
    def cell(p):
        return (int(math.floor(p[0] / 0.004)), int(math.floor(p[1] / 0.004)))

    def near(self, p):
        c = self.cell(p)
        for dy in (-1, 0, 1):
            for dx in (-1, 0, 1):
                yield from self.grid.get((c[0] + dy, c[1] + dx), [])

    def match(self, p, heading=None, maxd=30.0, maxang=40.0):
        """Nearest piece of road at p (running the way of heading if given): (sid, i, dist, bearing)."""
        best = None
        for sid, i in self.near(p):
            pts = self.secs[sid]
            d, _ = seg_dist(p, pts[i], pts[i + 1])
            if d > maxd:
                continue
            b = bearing(pts[i], pts[i + 1])
            if heading is not None and angdiff(b, heading) > maxang:
                continue
            if best is None or d < best[2]:
                best = (sid, i, d, b)
        return best

    def follow(self, p, heading, length):
        """The road from p onwards the way of heading, carried on through the next sections, like the app does."""
        m = self.match(p, heading)
        if not m:
            return None, []
        sid, i, _, _ = m
        pts = self.secs[sid]
        _, t = seg_dist(p, pts[i], pts[i + 1])
        out = [(pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t, pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t)]
        used = [sid]
        k = i + 1
        visited = {sid}
        while True:
            pts = self.secs[sid]
            while k < len(pts) and poly_len(out) < length:
                if dist(out[-1], pts[k]) > 0.5:
                    out.append(pts[k])
                k += 1
            if poly_len(out) >= length or len(out) < 2:
                break
            e = out[-1]
            inb = bearing(out[-2], out[-1])
            best = None
            for s2, j in self.near(e):
                if s2 in visited:
                    continue
                q = self.secs[s2]
                d, _ = seg_dist(e, q[j], q[j + 1])
                if d > 35:
                    continue
                a = angdiff(bearing(q[j], q[j + 1]), inb)
                if a > 55:
                    continue
                if best is None or a + d * 0.3 < best[0]:
                    best = (a + d * 0.3, s2, j)
            if not best:
                # a small gap between two sections of the same road (up to about 150 m): carry on along a piece
                # that lies ahead, runs the same way and is nearly in line with the road so far
                c0 = self.cell(e)
                for dy in range(-5, 6):
                    for dx in range(-5, 6):
                        for s2, j in self.grid.get((c0[0] + dy, c0[1] + dx), []):
                            if s2 in visited:
                                continue
                            q = self.secs[s2]
                            d, _ = seg_dist(e, q[j], q[j + 1])
                            if d > 150 or along_line(out[-2], e, q[j + 1]) <= dist(out[-2], e) + 1:
                                continue
                            a = angdiff(bearing(q[j], q[j + 1]), inb)
                            if a > 20 or angdiff(bearing(e, q[j + 1]), inb) > 25:
                                continue
                            if best is None or d + a * 2 < best[0]:
                                best = (d + a * 2, s2, j)
            if not best:
                break
            _, sid, j = best
            visited.add(sid)
            used.append(sid)
            k = j + 1
            q = self.secs[sid]
            while k < len(q) and along_line(out[-2], out[-1], q[k]) <= dist(out[-2], out[-1]) + 0.5:
                k += 1
        return used, out

    def back(self, p, heading, length):
        """Road leading up to p (driving the way of heading): walk the shapes backwards from p."""
        m = self.match(p, heading)
        if not m:
            return []
        sid, i, _, _ = m
        pts = self.secs[sid]
        _, t = seg_dist(p, pts[i], pts[i + 1])
        out = [(pts[i][0] + (pts[i + 1][0] - pts[i][0]) * t, pts[i][1] + (pts[i + 1][1] - pts[i][1]) * t)]
        k = i
        visited = {sid}
        while True:
            pts = self.secs[sid]
            while k >= 0 and poly_len(out) < length:
                if dist(out[-1], pts[k]) > 0.5:
                    out.append(pts[k])
                k -= 1
            if poly_len(out) >= length or len(out) < 2:
                break
            e = out[-1]
            inb = bearing(out[-2], out[-1])   # walking backwards
            best = None
            for s2, j in self.near(e):
                if s2 in visited:
                    continue
                q = self.secs[s2]
                d, _ = seg_dist(e, q[j], q[j + 1])
                if d > 35:
                    continue
                a = angdiff(bearing(q[j + 1], q[j]), inb)
                if a > 55:
                    continue
                if best is None or a + d * 0.3 < best[0]:
                    best = (a + d * 0.3, s2, j)
            if not best:
                break
            _, sid, j = best
            visited.add(sid)
            k = j
        return list(reversed(out))


def osrm(a, b, via=None):
    """A real driving route between two points (lat, lon) from the public OSRM router; None when it can't be reached."""
    pts = [a] + (via or []) + [b]
    coords = ";".join(f"{p[1]:.6f},{p[0]:.6f}" for p in pts)
    url = f"https://router.project-osrm.org/route/v1/driving/{coords}?overview=full&geometries=geojson"
    for _ in range(3):
        try:
            d = _json.loads(_ur.urlopen(url, timeout=30).read().decode())
            g = d["routes"][0]["geometry"]["coordinates"]
            return [(c[1], c[0]) for c in g]
        except Exception as e:
            print("osrm", e)
            time.sleep(3)
    return None


DIRW = {"東北": 45.0, "東南": 135.0, "西南": 225.0, "西北": 315.0, "北": 0.0, "東": 90.0, "南": 180.0, "西": 270.0}


def dir_parse(t):
    """Same reading of 拍攝方向 / Direction as the app (Dir.parse)."""
    if not t:
        return None
    t = t.replace(" ", "").replace("　", "")
    if re.search("雙向|相向|多向|雙線", t):
        return None
    W_ = "(東北|東南|西南|西北|東|西|南|北)"
    found = []
    for m in re.finditer(W_ + "(向|往|至|到)" + W_, t):
        found.append(DIRW[m.group(3)])
    if not found:
        if "北上" in t: found.append(0.0)
        if "南下" in t: found.append(180.0)
        for m in re.finditer("往" + W_, t): found.append(DIRW[m.group(1)])
    if not found:
        for m in re.finditer(W_ + "(向|行|側|線)", t): found.append(DIRW[m.group(1)])
    if not found:
        m = re.match("^" + W_ + "$", t)
        if m: found.append(DIRW[m.group(1)])
    found = list(dict.fromkeys(found))
    return found[0] if len(found) == 1 else None


def cameras(path="app/src/main/assets/cameras.csv"):
    """The app's own camera list (警政署 open data shipped in the app, or the newer list the app downloaded)."""
    import csv
    out = []
    with open(path, encoding="utf-8-sig") as f:
        rows = list(csv.reader(f))
    for r in rows[2:]:
        try:
            city, region, addr, dept, br, lon, lat, direct, lim = r[:9]
            out.append({"city": city, "addr": addr, "dept": dept, "lat": float(lat), "lon": float(lon),
                        "dir": dir_parse(direct), "dirtext": direct, "limit": int(re.sub(r"\D", "", lim) or 0)})
        except Exception:
            pass
    return out


def road_type(c):
    a = c["addr"]
    if c["city"].startswith("國道") or "國道公路警察" in c["dept"] or re.search(r"^(國道|國[0-9一二三四五六七八十]+號)|高速公路|中山高|北二高", a):
        return "FREEWAY"
    if re.search(r"高架下|高架道下|橋下|平面|側車道", a):
        return "GENERAL"
    if re.search(r"快速道路|快速公路|台6[1-8]|臺6[1-8]|台7[2-8]|臺7[2-8]|台8[2-8]|臺8[2-8]|高架|環快|快速", a):
        return "EXPRESSWAY"
    return "GENERAL"


# ---------------------------------------------------------------------- settings page helpers
TAB_MARK = {"提醒": "透明度", "路況與天氣": "自動開始", "資料金鑰": "金鑰怎麼申請"}


LAST_TAB = [None]


def open_settings(tab=None):
    """Open 設定 (on the given tab) and check that it really is showing; try again if not."""
    LAST_TAB[0] = tab
    for attempt in range(3):
        start_main()
        to_top()
        tap("^設定$", scroll=False)
        wait_for("資料金鑰", 8)
        if not tab:
            return True
        adb("shell cmd statusbar collapse")
        to_top()
        tap("^" + tab + "$", scroll=False)
        time.sleep(1)
        mark = TAB_MARK.get(tab)
        if not mark or scroll_find(mark):
            to_top()
            return True
        print(f"open_settings: tab {tab} not showing (try {attempt + 1})", flush=True)
    return False


def scroll_into_middle(pattern, n):
    """A row found at the very top or bottom edge of the page (under the status bar or the three buttons) can't be tapped:
    scroll it to the middle of the screen first and look again."""
    for _ in range(3):
        if n is None:
            return None
        cy = (n["b"][1] + n["b"][3]) // 2
        if SB + 200 <= cy <= H - NB - 250:
            return n
        d = cy - H // 2
        if d > 0:
            y0 = int(H * 0.75)
            adb(f"shell input swipe {W // 2} {y0} {W // 2} {max(y0 - d, SB + 50)} 600")
        else:
            y0 = int(H * 0.3)
            adb(f"shell input swipe {W // 2} {y0} {W // 2} {min(y0 - d, H - NB - 50)} 600")
        time.sleep(1.2)
        n = find(pattern, dump())
    return n


def switch_state(label):
    adb("shell cmd statusbar collapse")
    pat = "^" + re.escape(label)
    n = scroll_into_middle(pat, scroll_find(pat))
    return (n["checked"] if n else None), n


def set_switch(label, on):
    """Turn a switch on or off; if that fails, open the settings page again and retry (it is checked afterwards)."""
    if _set_switch(label, on):
        return True
    print(f"set_switch: {label} -> {on} failed, opening 設定 again", flush=True)
    shot(f"開關沒按到_{label[:10]}")
    open_settings(LAST_TAB[0])
    return _set_switch(label, on)


def shade_down():
    """True when the notification shade (or another system panel) has the focus instead of the app."""
    out = adb("shell dumpsys window | grep -E 'mCurrentFocus|mFocusedWindow'")
    return "NotificationShade" in out or "StatusBar" in out


def _set_switch(label, on):
    """Turn a switch on or off. The page may still be moving after a scroll, so look again before each tap and check after it.
    Tap the switch itself at the right end of its row, where a person's thumb goes."""
    for _ in range(3):
        if shade_down():
            print("set_switch: notification shade was down, closing it", flush=True)
            adb("shell cmd statusbar collapse"); time.sleep(1.2)
        st, n = switch_state(label)
        if n is None:
            return False
        if st == on:
            return True
        time.sleep(0.8)
        n2 = find("^" + re.escape(label), dump()) or n
        if n2.get("checked") == on:
            return True
        if shade_down():
            adb("shell cmd statusbar collapse"); time.sleep(1.2)
            continue
        l, t, r, b = n2["b"]
        tap_xy(max(l + 10, r - 70), (t + b) // 2)
        time.sleep(1.0)
    st, _ = switch_state(label)
    return st == on


def num_near(label):
    """The number box on the same row as label."""
    lab = scroll_find(label)
    if not lab:
        return None, None
    nodes = dump()
    lab = find(label, nodes)
    if not lab:
        return None, None
    ly = (lab["b"][1] + lab["b"][3]) // 2
    boxes = [n for n in nodes if "EditText" in n["cls"] and n["b"][1] - 20 <= ly <= n["b"][3] + 20]
    return lab, boxes


def set_num(box, value):
    tap_xy(*center(box))
    time.sleep(0.4)
    adb("shell input keyevent KEYCODE_MOVE_END")
    for _ in range(8):
        adb("shell input keyevent KEYCODE_DEL")
    if value != "":
        adb(f"shell input text '{value}'")
    adb("shell input keyevent KEYCODE_BACK")
    time.sleep(0.6)


def ui_log(pattern):
    return [l for l in adb("logcat -d -s KaicheUI:I").splitlines() if re.search(pattern, l)]


def kaiche_log(pattern):
    return [l for l in adb("logcat -d -s Kaiche:V").splitlines() if re.search(pattern, l)]


def tts():
    """Sentences the speech engine was actually asked to say (with the volume used)."""
    return [m.group(2) for m in re.finditer(r"TTS vol=(\d+): (.*)", adb("logcat -d -s Kaiche:I"))]


def tts_vol():
    return [int(m.group(1)) for m in re.finditer(r"TTS vol=(\d+): ", adb("logcat -d -s Kaiche:I"))]


def top_activity():
    return adb("shell dumpsys activity activities | grep -E 'topResumedActivity'")


def notif_shade_has(pattern):
    adb("shell cmd statusbar expand-notifications")
    time.sleep(2)
    n = find(pattern)
    shot("通知列")
    adb("shell cmd statusbar collapse")
    time.sleep(1)
    return n


def edit_below(label):
    """The text box right under a label (e.g. the Client Id box under 「Client Id」)."""
    nodes = dump()
    lab = find("^" + label + "$", nodes)
    if not lab:
        lab = scroll_find("^" + label + "$")
        nodes = dump()
        lab = find("^" + label + "$", nodes)
    if not lab:
        return None
    boxes = sorted([n for n in nodes if "EditText" in n["cls"] and n["b"][1] >= lab["b"][1]], key=lambda n: n["b"][1])
    return boxes[0] if boxes else None


def type_box(box, text):
    if not box:
        return False
    tap_xy(*center(box))
    time.sleep(0.5)
    adb("shell input keyevent KEYCODE_MOVE_END")
    for _ in range(70):
        adb("shell input keyevent KEYCODE_DEL")
    if text:
        if text.isascii():
            adb(f"shell input text '{text}'")
        else:
            type_chinese(text)
    adb("shell input keyevent KEYCODE_BACK")
    time.sleep(0.5)
    return True
