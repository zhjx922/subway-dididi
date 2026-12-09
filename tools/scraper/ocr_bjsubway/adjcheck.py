"""Adjacent-station consistency of timetables/<line>_lists.json: for each train at station x, the next departure at
the following station y within 1..15 min; report deltas off the mode by >1 (likely misread digits)."""
import json, os, sys
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))
A = json.load(open(os.path.join(HERE, "..", "..", "..", "app", "src", "main", "assets", "timetable_v1.json")))
line = sys.argv[1]
L = next(l for l in A["lines"] if l["id"] == line)
nm = {x["id"]: x["name"] for x in A["stations"]}
D = json.load(open(os.path.join(HERE, "exported", f"{line}_lists.json")))["directions"]
ids = L["stationIds"]; n = len(ids)
f = lambda m: "%02d:%02d" % divmod(m, 60)
for key, days in D.items():
    seq = ids if key == "forward" else ids[::-1]
    pairs = list(zip(seq, seq[1:])) + ([(seq[-1], seq[0])] if L["loop"] else [])
    for day, lists in days.items():
        for x, y in pairs:
            if x in lists and y in lists:
                ys = lists[y]
                c = Counter(q - p for p in lists[x] for q in ys if 0 < q - p <= 15)
                mode = max(c, key=lambda k: c[k] + 0.5 * (c[k - 1] + c[k + 1]))
                bad = [f(p) for p in lists[x] if not any(abs(q - p - mode) <= 1 for q in ys)]
                # also: trains at y not reached from x
                xs = lists[x]; miss = [f(q) for q in ys if not any(0 < q - p <= mode + 1 and q - p >= mode - 1 for p in xs)]
                if len(bad) > 0 or len(miss) > 0:
                    print(key, day, nm[x], "->", nm[y], "mode", mode, "off:", bad[:8], "unreached:", miss[:8])
