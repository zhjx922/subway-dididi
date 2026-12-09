"""Read the coloured short-turn markers on the current official bjsubway.com station images (10/13/18).
For every published list (timetables/<line>.json) the image tokens are matched row by row to the list; each token's
circle fill colour is classified. Output timetables/markers.json:
{line: {dir: {day: {stationName: {"file":..., "marked": {minute: colour}, "status": "ok"|reason}}}}}"""
import colorsys, json, os, sys
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "ocr_bjsubway"))
import bjocr
IMG = os.path.join(HERE, "raw", "bjsubway_api", "img")


def cname(rgb):
    r, g, b = [x / 255 for x in rgb]
    h, s, v = colorsys.rgb_to_hsv(r, g, b)
    h *= 360
    if s < 0.12: return "grey"
    if h < 18 or h >= 335: return "red"
    if h < 45: return "orange"
    if h < 70: return "yellow" if s > 0.5 else "khaki"
    if h < 160: return "green"
    if h < 205: return "cyan"
    if h < 250: return "blue"
    return "purple"


def H(t):
    h, m = t.split(":"); h = int(h); return h * 60 + int(m) + (1440 if h < 4 else 0)


res = {}
for line in sys.argv[1:]:
    T = json.load(open(os.path.join(HERE, "timetables", f"{line}.json")))["directions"]
    O = json.load(open(os.path.join(HERE, "ocr_bjsubway", f"ocr_api_{line}.json")))["data"]
    for key, days in T.items():
        for day, lists in days.items():
            for st, times in lists.items():
                e = next((O[k][key][day] for k in (st, st.rstrip("站"), st + "站") if k in O and key in O[k] and day in O[k][key]), None)
                rec = {"file": e and e["file"], "marked": {}, "status": "ok"}
                res.setdefault(line, {}).setdefault(key, {}).setdefault(day, {})[st] = rec
                if not e:
                    rec["status"] = "no image entry"; continue
                fn = e["file"].split(":")[0]
                p = os.path.join(IMG, fn)
                sz = bjocr.Image.open(p).size
                if line == "18":
                    fmt = "18n" if sz[0] > 4000 else None; panel = "L" if day == "weekday" else "R"
                else:
                    fmt = "std" if abs(sz[0] / sz[1] - 1.083) < 0.02 else None; panel = "A"
                if fmt is None:
                    rec["status"] = f"layout {sz} not supported by the reader -> by eye"; continue
                rows = bjocr.token_colors(fmt, p, panel)
                groups = {}
                for t in times:
                    groups.setdefault(H(t) // 60, []).append(H(t))
                hours = sorted(groups)
                # the per-image background/stripe colour (e.g. 18号线 blue) is not a marker
                allc = Counter(cname(f) if f else None for _, toks in rows for _, f in toks)
                bg = {c for c, n in allc.items() if c and n > 0.5 * sum(allc.values())}
                bad = []
                for k, hr in enumerate(hours):
                    if k >= len(rows):
                        bad.append(f"row {hr} missing"); continue
                    toks = rows[k][1]
                    if len(toks) != len(groups[hr]):
                        bad.append(f"h{hr % 24}: {len(toks)} tokens vs {len(groups[hr])}"); continue  # that hour: trace only
                    for (bbox, fill), mnt in zip(toks, groups[hr]):
                        c = cname(fill) if fill else None
                        if c and c not in bg:
                            rec["marked"][str(mnt)] = c
                if bad:
                    rec["status"] = "token mismatch: " + "; ".join(bad[:4])
                print(line, key, day, st, len(rec["marked"]), Counter(rec["marked"].values()), rec["status"][:80], flush=True)
prev = json.load(open(os.path.join(HERE, "timetables", "markers.json"))) if os.path.exists(os.path.join(HERE, "timetables", "markers.json")) else {}
prev.update(res)
json.dump(prev, open(os.path.join(HERE, "timetables", "markers.json"), "w"), ensure_ascii=False, indent=0)
