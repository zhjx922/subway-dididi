"""Compare OCR lists with the official 首末车 first/last already in timetable_v1.json (weekday values)."""
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.join(HERE, "..", "..", "..", "app", "src", "main", "assets", "timetable_v1.json")
line = sys.argv[1]
d = json.load(open(A))
names = {x["name"]: x["id"] for x in d["stations"]}
L = next(l for l in d["lines"] if l["id"] == line)
D = json.load(open(os.path.join(HERE, f"ocr_{os.environ.get('PFX', '')}{line}.json")))["data"]
f = lambda m: "%02d:%02d" % divmod(m, 60)  # noqa
for st, dirs in sorted(D.items()):
    sid = names.get(st) or names.get(st + "站")
    for key, days in dirs.items():
        dr = next(x for x in L["directions"] if x["forward"] == (key == "forward"))
        of, ol = dr["firstDeparture"]["weekday"].get(sid), dr["lastDeparture"]["weekday"].get(sid)
        for day, r in days.items():
            ts = []
            for row in r["rows"]:
                h, *ms = row.split()
                if h == "?":
                    continue
                ts += [int(h) * 60 + int(m) + (1440 if int(h) < 4 else 0) for m in ms]
            ok_first = bool(ts) and ts[0] == of
            ok_last = ol in ts
            mono = all(a < b for a, b in zip(ts, ts[1:]))
            flag = "OK " if ok_first and ok_last and mono else "BAD"
            print(flag, st, key, day, len(ts), f(ts[0]) if ts else None, "official", of and f(of), ol and f(ol), "" if mono else "NONMONO", r["file"])
