#!/usr/bin/env python3
"""
Stand-in TDX and CWA (中央氣象署) server for the emulator test (the app reaches it at http://10.0.2.2:8765/).

It serves the REAL TDX data that ci/capture_tdx.sh recorded from tdx.transportdata.tw minutes earlier,
behaves like TDX's sign-in (token) and data endpoints, and can be told to answer "429 too many requests"
so the app's pause-and-retry can be checked. Every request is written to tdx_requests.log as evidence:
time, path, whether a token was sent, and what was answered.

Extra test events (a crash on the other carriageway, on a road alongside, ...) can be added with
POST /ctl/events (a JSON list in TDX LiveEvent form); they are merged into the real ones.
POST /ctl/live {"SectionID": speed, ...} slows chosen real sections down (a jam); speed -1 = closed.

Weather: the real CWA data recorded with the public test key is served the same way (key CWA-TEST-0000-KEY);
POST /ctl/cwa {"rain": [{"lat","lon","p1h","p10m"}], "obs": [{"lat","lon","weather","vis","temp"}],
"warn": [{"county","phen"}]} adds a rain gauge, a weather station or a warning to the real data.
"""
import json, os, sys, time, threading
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
from urllib.parse import urlparse, parse_qs

DATA = sys.argv[1] if len(sys.argv) > 1 else "tdx_real"
PORT = int(sys.argv[2]) if len(sys.argv) > 2 else 8765
GOOD_ID, GOOD_SECRET = "test-client-id", "test-client-secret"
TOKEN = "test-token-%d" % int(time.time())

state = {"extra_events": [], "fail429": 0, "retry_after": 30, "live": {}, "cwa": {"rain": [], "obs": [], "warn": []}, "cams": []}
GOOD_CWA = "CWA-TEST-0000-KEY"
lock = threading.Lock()
log = open("tdx_requests.log", "a", buffering=1)


def load(name):
    p = os.path.join(DATA, name)
    if os.path.exists(p):
        with open(p, encoding="utf-8") as f:
            return json.load(f)
    return None


class H(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def reply(self, code, obj, headers=None):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)
        log.write("%.3f %s %s auth=%s -> %d\n" % (time.time(), self.command, self.path,
                                                 "yes" if self.headers.get("Authorization") else "no", code))

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(n).decode("utf-8") if n else ""
        u = urlparse(self.path)
        if u.path.startswith("/ctl/"):
            with lock:
                if u.path == "/ctl/events":
                    state["extra_events"] = json.loads(raw or "[]")
                elif u.path == "/ctl/429":
                    q = parse_qs(u.query)
                    state["fail429"] = int(q.get("n", ["1"])[0])
                    state["retry_after"] = int(q.get("after", ["30"])[0])
                elif u.path == "/ctl/live":
                    state["live"] = json.loads(raw or "{}")
                elif u.path == "/ctl/cwa":
                    state["cwa"] = {"rain": [], "obs": [], "warn": [], "nofc": []}
                    state["cwa"].update(json.loads(raw or "{}"))
                elif u.path == "/ctl/cams":
                    state["cams"] = json.loads(raw or "[]")
                elif u.path == "/ctl/reset":
                    state.update({"extra_events": [], "fail429": 0, "live": {}, "cwa": {"rain": [], "obs": [], "warn": [], "nofc": []}})
            return self.reply(200, {"ok": True})
        if u.path.endswith("/openid-connect/token"):
            f = parse_qs(raw)
            if f.get("client_id", [""])[0] == GOOD_ID and f.get("client_secret", [""])[0] == GOOD_SECRET:
                return self.reply(200, {"access_token": TOKEN, "expires_in": 86400, "token_type": "Bearer"})
            return self.reply(401, {"error": "invalid_client", "error_description": "Invalid client or Invalid client credentials"})
        return self.reply(404, {"message": "not found"})

    def do_GET(self):
        u = urlparse(self.path)
        if u.path == "/cameras.csv":
            # the app's own police camera list, plus any test cameras (marked 測試用 in their address)
            txt = open("app/src/main/assets/cameras.csv", encoding="utf-8-sig").read().rstrip("\n")
            for c in state.get("cams", []):
                txt += "\n" + ",".join(str(c[k]) for k in ("city", "region", "addr", "dept", "branch", "lon", "lat", "dir", "limit"))
            body = txt.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/csv; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
            log.write("%.3f GET /cameras.csv extra=%d -> 200\n" % (time.time(), len(state.get("cams", []))))
            return
        if u.path.startswith("/api/v1/rest/datastore/"):
            return self.cwa(u)
        if not u.path.startswith("/api/basic/"):
            return self.reply(404, {"message": "not found"})
        with lock:
            if state["fail429"] > 0:
                state["fail429"] -= 1
                return self.reply(429, {"message": "API rate limit exceeded"}, {"Retry-After": str(state["retry_after"])})
        if self.headers.get("Authorization") != "Bearer " + TOKEN:
            return self.reply(401, {"message": "Unauthorized"})
        path = u.path[len("/api/basic/"):]
        name = path.replace("/", "_") + ".json"
        d = load(name)
        if d is None:
            return self.reply(404, {"message": "no data for " + path})
        if "LiveEvent" in path:
            road = "Freeway" if path.endswith("Freeway") else "Highway"
            extra = [e for e in state["extra_events"] if e.get("_road", "Freeway") == road]
            d = dict(d)
            d["LiveEvents"] = list(d.get("LiveEvents", [])) + [{k: v for k, v in e.items() if k != "_road"} for e in extra]
            q = parse_qs(u.query)
            top = q.get("$top")
            if top:
                d["LiveEvents"] = d["LiveEvents"][: int(top[0])]
        if "/Live/" in path and state["live"]:
            d = dict(d)
            lt = []
            for x in d.get("LiveTraffics", []):
                sid = x.get("SectionID")
                if sid in state["live"]:
                    x = dict(x); sp = state["live"][sid]
                    x["TravelSpeed"] = sp
                    x["CongestionLevel"] = "-1" if sp == -1 else "5"
                lt.append(x)
            d["LiveTraffics"] = lt
        return self.reply(200, d)

    def cwa(self, u):
        q = parse_qs(u.query)
        if q.get("Authorization", [""])[0] != GOOD_CWA:
            return self.reply(401, {"message": "Unauthorized"})
        ds = u.path.rsplit("/", 1)[1]
        d = load("cwa_" + ds + ".json")
        if d is None:
            return self.reply(404, {"success": "false", "message": "no data " + ds})
        d = json.loads(json.dumps(d))
        rec = d.setdefault("records", {})
        def coords(lat, lon):
            return {"Coordinates": [{"CoordinateName": "WGS84", "StationLatitude": str(lat), "StationLongitude": str(lon)}], "CountyName": ""}
        c = state["cwa"]
        if ds == "O-A0002-001":
            for i, r in enumerate(c.get("rain", [])):
                rec.setdefault("Station", []).append({"StationName": "測試雨量站%d" % i, "StationId": "T%d" % i, "GeoInfo": coords(r["lat"], r["lon"]),
                    "RainfallElement": {"Past10Min": {"Precipitation": str(r.get("p10m", 0))}, "Past1hr": {"Precipitation": str(r.get("p1h", 0))}}})
        if ds in ("O-A0001-001", "O-A0003-001"):
            for i, r in enumerate(c.get("obs", [])):
                rec.setdefault("Station", []).append({"StationName": "測試測站%d" % i, "StationId": "TO%d" % i, "GeoInfo": coords(r["lat"], r["lon"]),
                    "WeatherElement": {"Weather": r.get("weather", "晴"), "VisibilityDescription": r.get("vis", ">30"), "AirTemperature": str(r.get("temp", 22))}})
        if ds == "W-C0033-001":
            locs = rec.setdefault("location", [])
            for w in c.get("warn", []):
                hz = {"info": {"language": "zh-TW", "phenomena": w["phen"], "significance": "特報"}}
                for l in locs:
                    if l.get("locationName") == w["county"]:
                        l.setdefault("hazardConditions", {}).setdefault("hazards", []).append(hz); break
                else:
                    locs.append({"locationName": w["county"], "hazardConditions": {"hazards": [hz]}})
        if ds == "F-D0047-089":
            drop = set(c.get("nofc", []))
            for L in rec.get("Locations", []):
                L["Location"] = [x for x in L.get("Location", []) if x.get("LocationName") not in drop]
        if ds == "F-D0047-089" and "LocationName" in q:
            want = set(q["LocationName"][0].split(","))
            for L in rec.get("Locations", []):
                L["Location"] = [x for x in L.get("Location", []) if x.get("LocationName") in want]
        return self.reply(200, d)


if __name__ == "__main__":
    print("mock TDX/CWA on", PORT, "data", DATA, flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
