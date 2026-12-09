"""Per-station first/last from bjsubway.com API cache (raw/bjsubway_api) -> timetables/api_firstlast.json
{line: {forward|backward: {stationName: {first, last, lastAny, halfLast: {dest: time}}}}} (minutes; <4:00 -> +1440).
linear lines: last = 全程车 (isHalf 0) lastTime; loop line 10: last = latest train of any routing (lastAny)."""
import json, os
S = os.path.dirname(os.path.abspath(__file__))
R = os.path.join(S, "raw", "bjsubway_api")
A = os.path.join(S, "..", "..", "app", "src", "main", "assets", "timetable_v1.json")
D = json.load(open(A))
nm = {x["id"]: x["name"].rstrip("站") for x in D["stations"]}
LS = json.load(open(os.path.join(R, "lineStations.json")))["data"]
def M(t):
    if not t: return None
    h, m = map(int, t.split(":")); return h * 60 + m + (1440 if h < 4 else 0)
out = {}
for L in D["lines"]:
    lid = L["id"]; cn = lid + "号线"
    order = [nm[i] for i in L["stationIds"]]
    fix = lambda s: s if s in order else (s.rstrip("站") if s.rstrip("站") in order else s + "站")
    ent = next(l for l in LS if l["lineCnName"] == cn)
    res = {"forward": {}, "backward": {}}
    for st in ent["stations"]:
        name = fix(st["stationName"])
        assert name in order, (lid, name)
        i = order.index(name)
        xs = [x for x in json.load(open(os.path.join(R, "st", f"{st['accLocation']}.json")))["data"]["lines"]
              if x["lineName"] == cn]
        # classify direction by the full-run (isHalf 0) entry of each API direction number
        dkey = {}
        for x in sorted(xs, key=lambda x: x["isHalf"]):
            if x["direction"] in dkey: continue
            if L["loop"]:
                key = "forward" if fix(x["terminalStationName"]) == order[(i + 1) % len(order)] else "backward"
                assert key == "forward" or fix(x["terminalStationName"]) == order[i - 1], (name, fix(x["terminalStationName"]))
            else:
                key = "forward" if order.index(fix(x["terminalStationName"])) > i else "backward"
            dkey[x["direction"]] = key
        for x in xs:
            key = dkey[x["direction"]]
            r = res[key].setdefault(name, {"first": None, "last": None, "lastAny": None, "halfLast": {}})
            f, l = M(x["firstTime"]), M(x["lastTime"])
            if f is not None: r["first"] = f if r["first"] is None else min(r["first"], f)
            if l is not None:
                r["lastAny"] = max(r["lastAny"] or 0, l)
                if x["isHalf"]: r["halfLast"][x["destStationName"]] = l
                else: r["last"] = l
    for k in res:
        for r in res[k].values():
            if L["loop"] or r["last"] is None: r["last"] = r["lastAny"]
    out[lid] = res
json.dump(out, open(os.path.join(S, "timetables", "api_firstlast.json"), "w"), ensure_ascii=False, indent=1)
# compare with dataset (weekday)
f = lambda m: m and "%02d:%02d" % divmod(m, 60)
ids = {v: k for k, v in nm.items()}
for L in D["lines"]:
    nd = 0
    for dr in L["directions"]:
        key = "forward" if dr["forward"] else "backward"
        for name, r in out[L["id"]][key].items():
            sid = ids[name]
            o1, o2 = dr["firstDeparture"]["weekday"].get(sid), dr["lastDeparture"]["weekday"].get(sid)
            if (o1, o2) != (r["first"], r["last"]) and not (o1 is None and dr["terminalId"] == sid):
                nd += 1; print("DIFF", L["id"], key, name, "dataset", f(o1), f(o2), "api", f(r["first"]), f(r["last"]))
    print(L["id"], "diffs", nd)
