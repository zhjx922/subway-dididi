"""Derive short-turn trains from the complete official per-station departure lists.
Trains never overtake, so between consecutive stations A->B the departures are aligned monotonically (DP) with
per-train delta within +-1 min of the pair's typical run time. A train at A that has no partner at B terminates
at B. Following a train station by station gives its terminal; if that is not the direction's normal terminal
(linear) / not a full loop (line 10), the departure is a short-turn: {stationId: {minute: terminalId}}.
Writes timetables/short_turns.json; build_dataset.py turns it into each direction's "shortTurn"."""
import json, os
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))
A = json.load(open(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "timetable_v1.json")))


def mode_of(xs, ys):
    c = Counter(q - p for p in xs for q in ys if 0 < q - p <= 15)
    return max(c, key=lambda k: c[k] + 0.5 * (c.get(k - 1, 0) + c.get(k + 1, 0)))


def align(xs, ys, m0, tol=2, local=False):
    """monotone max matching; run time may change by period, so the expected delta is the local mode
    (trains within +-60 min); returns dict index_x -> index_y"""
    loc = []
    for p in xs:
        c = Counter(q - p2 for p2 in xs if abs(p2 - p) <= 60 for q in ys if 0 < q - p2 <= 15)
        loc.append(max(c, key=lambda k: c[k] + 0.5 * (c.get(k - 1, 0) + c.get(k + 1, 0))) if (c and local) else m0)
    n, k = len(xs), len(ys)
    best = [[0] * (k + 1) for _ in range(n + 1)]
    for i in range(n - 1, -1, -1):
        for j in range(k - 1, -1, -1):
            b = max(best[i + 1][j], best[i][j + 1])
            d = ys[j] - xs[i] - loc[i]
            if abs(d) <= tol:
                b = max(b, best[i + 1][j + 1] + 10 - abs(d))
            best[i][j] = b
    res, i, j = {}, 0, 0
    while i < n and j < k:
        d = ys[j] - xs[i] - loc[i]
        if abs(d) <= tol and best[i][j] == best[i + 1][j + 1] + 10 - abs(d):
            res[i] = j; i += 1; j += 1
        elif best[i][j] == best[i + 1][j]:
            i += 1
        else:
            j += 1
    return res


KNOWN = {"10": {"bagou", "chengshousi", "chedaogou", "songjiazhuang"}, "13": {"huoying", "huilongguan", "lishuiqiao"},
         "18": {"huoyingdong"}}
API_FL = json.load(open(os.path.join(HERE, "timetables", "api_firstlast.json")))
EYE = json.load(open(os.path.join(HERE, "ocr_bjsubway", "manual_api.json"))).get("_markers", {})
MK = json.load(open(os.path.join(HERE, "timetables", "markers.json")))
nm = {x["id"]: x["name"] for x in A["stations"]}
byname = {}
for x in A["stations"]:
    byname[x["name"]] = x["id"]; byname[x["name"].rstrip("站")] = x["id"]
out, report = {}, []
for L in A["lines"]:
    ids, loop = L["stationIds"], L["loop"]
    n = len(ids)
    for dr in L["directions"]:
        seq = ids if dr["forward"] else ids[::-1]
        key = "forward" if dr["forward"] else "backward"
        for day, lists in dr.get("departures", {}).items():
            pairs = [(seq[i], seq[(i + 1) % n]) for i in range(n if loop else n - 1)]
            nxt = dict(pairs)
            maps = {a: align(lists[a], lists[b], mode_of(lists[a], lists[b])) for a, b in pairs if a in lists and b in lists}

            def trace(a, i):
                cur, idx, hops = a, i, 0
                while True:
                    b = nxt.get(cur)
                    if b is None:
                        return None
                    if cur not in maps:
                        return None if b == dr["terminalId"] else b
                    if idx not in maps[cur]:
                        return b
                    idx, cur, hops = maps[cur][idx], b, hops + 1
                    if loop and hops >= n:
                        return None
            mk = MK.get(L["id"], {}).get(key, {}).get(day, {})
            st_out = {}
            for a, times in lists.items():
                rec = mk.get(nm[a]) or mk.get(nm[a].rstrip("站")) or mk.get(nm[a] + "站")
                eye = EYE.get(L["id"], {}).get(nm[a].rstrip("站"), {}).get(key, {}).get(day)
                if eye is not None:  # markers read by eye from the image legend: authoritative
                    for term, tl in eye.items():
                        for hm in tl:
                            h_, m_ = map(int, hm.split(":")); mnt = h_ * 60 + m_ + (1440 if h_ < 4 else 0)
                            assert mnt in times, (L["id"], nm[a], key, day, hm)
                            st_out.setdefault(a, {})[str(mnt)] = byname[term]
                    continue
                stops = {i: trace(a, i) for i in range(len(times))}
                normal = lambda t: t is None or t == a or (not loop and t == dr["terminalId"])
                if rec is None or not rec["status"].startswith(("ok", "token mismatch")) or rec["status"].count(" tokens vs ") > 2:
                    # no machine-read markers (by-eye lists): rely on the trace alone, only to known short-turn terminals
                    for i, t in stops.items():
                        if not normal(t) and t in KNOWN.get(L["id"], set()):
                            st_out.setdefault(a, {})[str(times[i])] = t
                    report.append((L["id"], key, day, nm[a], "trace only (" + (rec["status"] if rec else "no image entry") + ")"))
                    continue
                # colour -> terminal by majority of the traced stops of that colour (the image legend)
                bycol = {}
                for mnt, c in rec["marked"].items():
                    i = times.index(int(mnt))
                    bycol.setdefault(c, []).append(stops[i])
                legend = {}
                for c, ts in bycol.items():
                    cc = Counter("normal" if normal(t) else t for t in ts)
                    top, k = cc.most_common(1)[0]
                    kn = [(v, t) for t, v in cc.items() if t in KNOWN.get(L["id"], set())]
                    if kn and max(kn)[0] >= (0.3 if loop else 0.6) * len(ts):
                        # a legend colour names one terminal; traces of single trains can run on past it by matching
                        # a neighbouring train (+-2 min), so a known short-turn terminal reached by >=30% wins
                        legend[c] = max(kn)[1]
                        if max(kn)[0] < 0.6 * len(ts):
                            report.append((L["id"], key, day, nm[a], f"colour {c} -> {nm[legend[c]]} (trace votes {dict(cc)})"))
                    else:
                        legend[c] = top if k >= 0.6 * len(ts) and top == "normal" else "ambiguous"
                    if legend[c] == "ambiguous":
                        report.append((L["id"], key, day, nm[a], f"ambiguous colour {c}: {dict(cc)}"))
                if rec["status"] != "ok":
                    report.append((L["id"], key, day, nm[a], "partial markers (" + rec["status"][:60] + "); unmatched hours by trace"))
                    bad_h = {int(x.split(":")[0][1:]) for x in rec["status"][16:].split("; ") if x.startswith("h")}
                    for i, t in stops.items():
                        if (times[i] // 60) % 24 in bad_h and not normal(t) and t in KNOWN.get(L["id"], set()):
                            st_out.setdefault(a, {})[str(times[i])] = t
                for mnt, c in rec["marked"].items():
                    t = legend[c]
                    if t not in ("normal", "ambiguous"):
                        st_out.setdefault(a, {})[mnt] = t
                # unmarked trains that the trace says stop early (should not happen): report only
                um = [times[i] for i, t in stops.items() if not normal(t) and str(times[i]) not in rec["marked"]]
                if um:
                    report.append((L["id"], key, day, nm[a], f"{len(um)} unmarked trains trace-stop early (ignored)"))
            # the API's isHalf last train (per station, per short-turn terminal) is authoritative: add it if printed
            for stn, r in API_FL[L["id"]][key].items():
                sid = byname[stn]
                for dest, t in r["halfLast"].items():
                    if sid in lists and t not in lists[sid]:  # printed image 1 min off the API (see notes)
                        t = next((x for x in (t + 1, t - 1) if x in lists[sid]), t)
                    if sid in lists and t in lists[sid] and st_out.get(sid, {}).get(str(t)) != byname[dest]:
                        report.append((L["id"], key, day, nm[sid], f"API isHalf last {t // 60:02d}:{t % 60:02d} -> {dest} added/overrode"
                                       f" (was {st_out.get(sid, {}).get(str(t))})"))
                        st_out.setdefault(sid, {})[str(t)] = byname[dest]
            out.setdefault(L["id"], {}).setdefault(dr["id"], {})[day] = st_out
json.dump({"shortTurn": out, "report": report}, open(os.path.join(HERE, "timetables", "short_turns.json"), "w"),
          ensure_ascii=False, indent=0)
for lid, ds in out.items():
    for did, days in ds.items():
        for day, st in days.items():
            c = Counter(v for x in st.values() for v in x.values())
            print(lid, did, day, sum(len(x) for x in st.values()), {nm[k]: v for k, v in c.most_common(8)})
