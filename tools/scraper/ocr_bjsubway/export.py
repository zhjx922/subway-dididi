"""Export verified OCR lists to timetables/<line>_lists.json.
PFX=api_ : lists from the current bjsubway.com API images (ocr_api_<line>.json), verified against the API first/last
(timetables/api_firstlast.json). Trailing tokens later than the API's latest train of any routing (lastAny) are the
legend box ("5 49 表示5点49分") and are dropped. Accept a list only if strictly increasing, first == API first and
API 全程 last is in the list, except stations in SRC_DIFF (printed image differs by 1 min from the API; kept as printed)."""
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
A = os.path.join(HERE, "..", "..", "..", "app", "src", "main", "assets", "timetable_v1.json")
PFX = os.environ.get("PFX", "")
SRC_DIFF = {"10": {"北土城", "亮马桥"}, "13": {"西直门"}} if not PFX else \
    {"13": {"西直门"}, "10": {("火器营", "backward", "weekday"), ("首经贸", "forward", "weekday"), ("首经贸", "backward", "weekday")}}
line = sys.argv[1]
d = json.load(open(A))
names = {x["name"]: x["id"] for x in d["stations"]}
API = json.load(open(os.path.join(HERE, "..", "timetables", "api_firstlast.json")))[line]
D = json.load(open(os.path.join(HERE, f"ocr_{PFX}{line}.json")))["data"]
out, rej = {"forward": {}, "backward": {}}, []
for st, dirs in sorted(D.items()):
    sid = names.get(st) or names.get(st + "站") or names.get(st.rstrip("站"))
    stn = next((c for c in (st, st.rstrip("站"), st.rstrip("站") + "站") if c in API["forward"] or c in API["backward"]), st)
    for key, days in dirs.items():
        a = API[key].get(stn)
        for day, r in days.items():
            ts = []
            for row in r["rows"]:
                h, *ms = row.split()
                if h == "?":
                    ts = None; break
                ts += [int(h) * 60 + int(m) + (1440 if int(h) < 4 else 0) for m in ms]
            if ts and a:
                while ts and ts[-1] > a["lastAny"] + 1:  # +1: printed images may be 1 min later than the API
                    ts.pop()
            mono = bool(ts) and all(x < y for x, y in zip(ts, ts[1:]))
            ok = bool(a) and mono and ((ts[0] == a["first"] and a["last"] in ts) or st in SRC_DIFF.get(line, ()) or (st, key, day) in SRC_DIFF.get(line, ()))
            if ok:
                out[key].setdefault(day, {})[sid] = ts
            else:
                rej.append(f"{st} {key} {day} {r['file']}")
src = ("OCR (+ by-eye verification/transcription) of the CURRENT official station timetable images from the bjsubway.com "
       "API (getStationDetail trainSchedules), verified vs API first/last") if PFX else \
      "OCR of official bjsubway.com station timetable images (Wayback), verified vs 首末车 table"
json.dump({"source": src, "directions": out, "rejected": rej},
          open(os.path.join(HERE, "exported", f"{line}_lists.json"), "w"), ensure_ascii=False, indent=1)
print(line, {k: {dd: len(v) for dd, v in x.items()} for k, x in out.items()}, "rejected:", rej)
