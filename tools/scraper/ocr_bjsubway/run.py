"""Read every bjsubway station image of a line -> ocr_<line>.json {station: {dir: {day: [HH:MM]}}} + warnings."""
import json, os, re, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bjocr
S = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IMG = os.path.join(S, "raw", "bjsubway_img")
CFG = {  # line: (fmt, forward-direction terminal names in file name)
    "18": ("18", ("天通苑东",)),
    "13": ("std", ("东直门",)),
    "10": ("std", None),
}


def order10():
    d = json.load(open(os.path.join(S, "..", "..", "app", "src", "main", "assets", "timetable_v1.json")))
    names = {x["id"]: x["name"] for x in d["stations"]}
    return [names[i] for i in next(l for l in d["lines"] if l["id"] == "10")["stationIds"]]


def to_times(rows):
    out = []
    for r in rows:
        h, *ms = r.split()
        if h == "?":
            return None
        out += ["%02d:%s" % (int(h), m) for m in ms]
    return out


def main(line, only=None):
    fmt, fwd = CFG[line][0], CFG[line][1]
    api = os.environ.get("SRC") == "api"
    d = os.path.join(S, "raw", "bjsubway_api", "img") if api else os.path.join(IMG, "line" + line)
    res, warns = {}, {}
    for fn in sorted(os.listdir(d)):
        if api and not fn.startswith(line + "号线-"):
            continue
        if only and only not in fn:
            continue
        m = re.match(r".*?-(.+?)站-(.+?)站方向(?:-(工作日|双休日))?\.(jpg|png)$", fn)
        if not m:
            continue
        st, to, day = m.group(1), m.group(2).replace("丰合", "丰台"), m.group(3)  # typo in an official file name
        if line == "10" and st not in order10():
            st = st + "站" if st + "站" in order10() else st
        if fwd is None:  # loop: direction from the next station printed in the file name
            o = order10(); i = o.index(st if st in o else st + "站")
            nx, pv = o[(i + 1) % len(o)], o[i - 1]
            key = "forward" if to in (nx, nx.rstrip("站")) else "backward"
            assert key == "forward" or to in (pv, pv.rstrip("站")), fn
        else:
            key = "forward" if to in fwd else "backward"
        f2 = "18w" if fmt == "18" and bjocr.Image.open(os.path.join(d, fn)).size[0] > 3000 else fmt
        if api and fmt == "18":
            f2 = "18n" if bjocr.Image.open(os.path.join(d, fn)).size[0] > 4000 else "18wn"
        panels = [("L", "weekday"), ("R", "weekend")] if fmt == "18" else [("A", "weekday" if day == "工作日" else "weekend")]
        if fmt == "std":
            sz = bjocr.Image.open(os.path.join(d, fn)).size
            if sz[1] > 1.5 * sz[0]:  # two directions stacked: top = direction in the file name, bottom = the other
                f2 = "std2"
                other = "backward" if key == "forward" else "forward"
                for panel, kk in (("T", key), ("B", other)):
                    rows, w = bjocr.read(f2, os.path.join(d, fn), panel)
                    res.setdefault(st, {}).setdefault(kk, {})["weekday" if day == "工作日" else "weekend"] = {"file": fn + ":" + panel, "rows": rows}
                    warns[f"{fn}:{panel}"] = w
                continue
        for panel, dk in panels:
            try:
                rows, w = bjocr.read(f2, os.path.join(d, fn), panel)
            except Exception as e:  # noqa
                rows, w = [], [repr(e)]
            res.setdefault(st, {}).setdefault(key, {})[dk] = {"file": fn, "rows": rows}
            warns[f"{fn}:{panel}"] = w
    json.dump({"data": res, "warn": warns}, open(os.path.join(os.path.dirname(os.path.abspath(__file__)), f"ocr_{'api_' if api else ''}{line}.json"), "w"), ensure_ascii=False, indent=0)
    for k, w in warns.items():
        if w:
            print(k, w[:6])


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else None)
