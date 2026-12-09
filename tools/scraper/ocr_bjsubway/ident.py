"""OCR stacked (2-panel) images with unknown station names; identify station+direction by matching the
first/last departure to the official 首末车 table, day type by train count. Usage: ident.py <line> <dir> <fmt>"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bjocr
from PIL import Image, ImageFile
ImageFile.LOAD_TRUNCATED_IMAGES = True
HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.join(HERE, "..", "..", "..", "app", "src", "main", "assets", "timetable_v1.json")
line, d, fmt = sys.argv[1:4]
D = json.load(open(A))
names = {x["id"]: x["name"].rstrip("站") for x in D["stations"]}
L = next(l for l in D["lines"] if l["id"] == line)
res = []
for fn in sorted(os.listdir(d)):
    p = os.path.join(d, fn)
    if Image.open(p).size != (2000, 3690):
        continue
    for panel in ("T", "B"):
        try:
            rows, warn = bjocr.read(fmt, p, panel)
        except Exception as e:
            res.append({"file": fn, "panel": panel, "err": repr(e)}); continue
        ts, ok = [], True
        for row in rows:
            h, *ms = row.split()
            if h == "?":
                ok = False; break
            ts += [int(h) * 60 + int(m) + (1440 if int(h) < 4 else 0) for m in ms]
        mono = ok and bool(ts) and all(a < b for a, b in zip(ts, ts[1:]))
        cands = []
        if ts:
            for dr in L["directions"]:
                for sid, f0 in dr["firstDeparture"]["weekday"].items():
                    if f0 == ts[0] and dr["lastDeparture"]["weekday"].get(sid) == ts[-1]:
                        cands.append(("forward" if dr["forward"] else "backward", names[sid]))
        res.append({"file": fn, "panel": panel, "n": len(ts), "mono": mono, "cands": cands, "rows": rows,
                    "first": ts[0] if ts else None, "last": ts[-1] if ts else None})
        print(fn[:8], panel, len(ts), mono, cands, ts[:1], ts[-1:])
json.dump(res, open(os.path.join(HERE, f"ident_{line}_{os.path.basename(d.rstrip('/'))}.json"), "w"), ensure_ascii=False, indent=1)
