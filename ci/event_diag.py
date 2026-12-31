#!/usr/bin/env python3
"""Why is (or isn't) each real TDX road event usable for a drive test? Prints one line per event."""
import json, re, sys
sys.argv = sys.argv[:1]
from lib import Shapes, dir_parse, poly_len, dist, angdiff, bearing   # noqa
SH = Shapes([("tdx_real/v2_Road_Traffic_SectionShape_Freeway.json", "F:"), ("tdx_real/v2_Road_Traffic_SectionShape_Highway.json", "H:")])
print("sections", len(SH.secs))
for f in ("tdx_real/v1_Traffic_RoadEvent_LiveEvent_Freeway.json", "tdx_real/v1_Traffic_RoadEvent_LiveEvent_Highway.json"):
    d = json.load(open(f, encoding="utf-8"))
    evs = d.get("LiveEvents", [])
    print("==", f, len(evs))
    if evs:
        e0 = evs[0]
        print("keys:", list(e0.keys()))
        print("Location sample:", json.dumps(e0.get("Location"), ensure_ascii=False)[:400])
        print("Positions sample:", str(e0.get("Positions"))[:120])
    for e in evs:
        m = re.search(r"POINT\s*\(\s*([\d.]+)\s+([\d.]+)", e.get("Positions", "") or "")
        loc = e.get("Location") or {}
        dtext = ""
        def walk(o):
            global dtext
            if isinstance(o, dict):
                for k, v in o.items():
                    if k == "Direction" and isinstance(v, str) and v:
                        dtext = v
                    walk(v)
            elif isinstance(o, list):
                for v in o:
                    walk(v)
        walk(loc)
        dp = dir_parse(dtext)
        line = f"{e.get('EventTitle', '')[:12]} | dir='{dtext}'->{dp}"
        if not m:
            print(line, "| no POINT:", str(e.get("Positions"))[:60]); continue
        p = (float(m.group(2)), float(m.group(1)))
        any_m = SH.match(p, None, 200)
        dir_m = SH.match(p, dp, 200, 40) if dp is not None else None
        line += f" | nearest shape {int(any_m[2]) if any_m else '>200'} m (road bearing {int(any_m[3]) if any_m else '-'})"
        if dp is not None:
            line += f" | same-way shape {int(dir_m[2]) if dir_m else '>200'} m"
            if dir_m and dir_m[2] <= 40:
                back = SH.back(p, dp, 4000)
                line += f" | road before it {int(poly_len(back))} m"
        print(line, "|", (e.get("Description") or "")[:40].replace("\n", " "))
