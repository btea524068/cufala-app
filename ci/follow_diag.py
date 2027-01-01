"""Why does the test's road follower stop early? Follow 30 km from many freeway sections and show what is near where it stops."""
import random
from lib import *   # noqa
SH = Shapes([("tdx_real/v2_Road_Traffic_SectionShape_Freeway.json", "F:"), ("tdx_real/v2_Road_Traffic_SectionShape_Highway.json", "H:")])
import json as _j
multi = 0
for f in ("tdx_real/v2_Road_Traffic_SectionShape_Freeway.json",):
    for x in _j.load(open(f, encoding="utf-8")).get("SectionShapes", []):
        if x.get("Geometry", "").upper().startswith("MULTI") and x["Geometry"].count("(") > 2: multi += 1
print("multi-part freeway sections", multi)
print("sections", len(SH.secs), "freeway", sum(1 for k in SH.secs if k.startswith("F:")))
random.seed(1)
keys = [k for k in SH.secs if k.startswith("F:")]
lens = []
for k in random.sample(keys, min(60, len(keys))):
    pts = SH.secs[k]
    used, out = SH.follow(pts[0], bearing(pts[0], pts[1]), 30000)
    L = poly_len(out)
    lens.append(L)
    if L < 25000 and len(out) >= 2:
        e = out[-1]; inb = bearing(out[-2], out[-1])
        cands = []
        for s2, j in SH.near(e):
            q = SH.secs[s2]
            d, _ = seg_dist(e, q[j], q[j + 1])
            if d < 300:
                cands.append((int(d), int(angdiff(bearing(q[j], q[j + 1]), inb)), s2, j, len(q)))
        cands = sorted(set(cands))[:6]
        starts = []
        for s2, q in SH.secs.items():
            dd = dist(e, q[0])
            if dd < 400:
                starts.append((int(dd), int(angdiff(bearing(q[0], q[1]), inb)), s2))
        print(f"{k}: {int(L)} m over {len(used)} sections; stop at {e[0]:.5f},{e[1]:.5f} heading {int(inb)}; near segs {cands}; section starts within 400 m {sorted(starts)[:6]}")
lens.sort()
print("lengths", [int(x) for x in lens])
