"""exported/<line>_lists.json (station ids, minutes) -> timetables/<line>.json (station names, "HH:MM") for build_dataset."""
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
A = json.load(open(os.path.join(HERE, "..", "..", "..", "app", "src", "main", "assets", "timetable_v1.json")))
nm = {x["id"]: x["name"] for x in A["stations"]}
f = lambda m: "%02d:%02d" % divmod(m % 1440, 60)
for l in sys.argv[1:]:
    p = os.path.join(HERE, "..", "timetables", f"{l}.json")
    T = json.load(open(p))
    L = json.load(open(os.path.join(HERE, "exported", f"{l}_lists.json")))
    T["directions"] = {k: {day: {nm[sid]: [f(x) for x in v] for sid, v in lists.items()} for day, lists in days.items()}
                       for k, days in L["directions"].items()}
    json.dump(T, open(p, "w"), ensure_ascii=False, indent=1)
    print(l, "written")
