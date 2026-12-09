"""Patch ocr_api_<line>.json with rows read by eye (manual_api.json: {line: {station: {dir: {day: [rows]}}}})."""
import json, os, sys
HERE = os.path.dirname(os.path.abspath(__file__))
M = json.load(open(os.path.join(HERE, "manual_api.json")))
for line in sys.argv[1:]:
    p = os.path.join(HERE, f"ocr_api_{line}.json")
    D = json.load(open(p))
    for st, dirs in M.get(line, {}).items():
        for k, days in dirs.items():
            for day, rows in days.items():
                e = D["data"].setdefault(st, {}).setdefault(k, {}).setdefault(day, {"file": "?"})
                e["rows"] = rows; e["manual"] = True
    json.dump(D, open(p, "w"), ensure_ascii=False, indent=0)
    print(line, "patched", sum(len(x) for v in M.get(line, {}).values() for x in v.values()))
