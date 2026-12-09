"""Cross-check: the API's isHalf lastTime per station/terminal must equal the latest weekday shortTurn departure
to that terminal at that station (timetable_v1.json)."""
import json, os
HERE = os.path.dirname(os.path.abspath(__file__))
A = json.load(open(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "timetable_v1.json")))
API = json.load(open(os.path.join(HERE, "timetables", "api_firstlast.json")))
nm = {x["id"]: x["name"] for x in A["stations"]}; byn = {}
for x in A["stations"]:
    byn[x["name"]] = x["id"]; byn[x["name"].rstrip("站")] = x["id"]
f = lambda m: "%02d:%02d" % divmod(m, 60)
ok, issues = 0, []
for L in A["lines"]:
    for dr in L["directions"]:
        k = "forward" if dr["forward"] else "backward"
        for st, r in API[L["id"]][k].items():
            sid = byn[st]
            for dest, t in r["halfLast"].items():
                d = byn[dest]
                got = [int(m) for m, tt in dr.get("shortTurn", {}).get("weekday", {}).get(sid, {}).items() if tt == d]
                if got and abs(max(got) - t) <= 1:
                    ok += 1
                else:
                    issues.append((L["id"], k, nm[sid], dest, f(t), f(max(got)) if got else None))
print("API isHalf last == (+-1 min, printed-image diffs) latest weekday shortTurn to that terminal:", ok, "agree,", len(issues), "differ")
for i in issues:
    print(" ", i)
