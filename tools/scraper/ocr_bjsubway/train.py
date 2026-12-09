import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bjocr
S = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
IMG = os.path.join(S, "raw", "bjsubway_img")


def lines(times, two_digit_hour=False):
    rows = {}
    for t in times:
        h, m = t.split(":")
        rows.setdefault(h, []).append(m)
    out = []
    for h, ms in rows.items():
        hs = h if two_digit_hour else ("00" if h == "00" else str(int(h)))
        out.append(" ".join([hs] + ms))
    return out


def tt(line):
    return json.load(open(os.path.join(S, "timetables", line + ".json")))["directions"]


if __name__ == "__main__":
    fmt = sys.argv[1]
    if fmt == "18":
        d = tt("18"); p = os.path.join(IMG, "line18")
        bjocr.train("18", [
            (f"{p}/18号线-马连洼站-天通苑东站方向.jpg", "L", lines(d["forward"]["weekday"]["马连洼"])),
            (f"{p}/18号线-马连洼站-天通苑东站方向.jpg", "R", lines(d["forward"]["weekend"]["马连洼"])),
            (f"{p}/18号线-回龙观东大街站-马连洼站方向.jpg", "L", lines(d["backward"]["weekday"]["回龙观东大街"])),
            (f"{p}/18号线-回龙观东大街站-马连洼站方向.jpg", "R", lines(d["backward"]["weekend"]["回龙观东大街"]))]
            + [(f"{p}/{fn}", pn, ls, "18w") for fn, v in json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "truth_extra.json"))).items() for pn, ls in v.items()])
    elif fmt == "std":
        d10, d13 = tt("10"), tt("13"); p10, p13 = os.path.join(IMG, "line10"), os.path.join(IMG, "line13")
        bjocr.train("std", [
            (f"{p10}/10号线-六里桥站-莲花桥站方向-工作日.jpg", "A", lines(d10["forward"]["weekday"]["六里桥"])),
            (f"{p10}/10号线-六里桥站-莲花桥站方向-双休日.jpg", "A", lines(d10["forward"]["weekend"]["六里桥"])),
            (f"{p10}/10号线-六里桥站-西局站方向-工作日.jpg", "A", lines(d10["backward"]["weekday"]["六里桥"])),
            (f"{p10}/10号线-六里桥站-西局站方向-双休日.jpg", "A", lines(d10["backward"]["weekend"]["六里桥"])),
            (f"{p13}/13号线-知春路站-东直门站方向-工作日.jpg", "A", lines(d13["forward"]["weekday"]["知春路"])),
            (f"{p13}/13号线-芍药居站-西直门站方向-工作日.jpg", "A", lines(d13["backward"]["weekday"]["芍药居"]))])
    elif fmt == "18n":  # new (2026) 18号线 images from the bjsubway.com API, truth read by eye
        f = os.path.join(S, "raw", "bjsubway_api", "img", "18号线-霍营东站-马连洼站方向.jpg")
        L = """5 09 17 25 32 40 49 58
6 06 14 22 29 36 43 50 57
7 03 09 14 20 25 30 35 40 45 50 55
8 00 05 10 15 20 25 30 35 40 45 50 55
9 00 05 10 15 20 26 32 39 46 54
10 02 10 20 30 40 50
11 00 10 20 30 40 50
12 00 10 20 30 40 50
13 00 10 20 30 40 50
14 00 10 20 30 40 50
15 00 10 20 30 40 49 57
16 04 11 18 25 32 39 46 53 59
17 04 10 15 20 25 30 35 40 45 50 55
18 00 05 10 15 20 25 30 35 40 45 50 55
19 01 07 13 19 25 31 37 43 49 56
20 03 10 18 26 34 42 51
21 00 10 20 30 40 50
22 00 10 20 30 40 50""".split("\n")
        R = ["5 09 20 30 40 50"] + ["%d 00 10 20 30 40 50" % h for h in range(6, 23)]
        f2 = os.path.join(S, "raw", "bjsubway_api", "img", "18号线-马连洼站-天通苑东站方向.jpg")
        L2 = """5 39 47 55
6 02 11 19 27 35 43 50 57
7 04 11 18 25 32 38 43 49 54 59
8 04 09 14 19 24 29 34 39 44 49 54 59
9 04 09 14 19 24 29 34 39 44 49 55
10 01 08 15 23 31 39 49 59
11 09 19 29 39 49 59
12 09 19 29 39 49 59
13 09 19 29 39 49 59
14 09 19 29 39 49 59
15 09 19 29 39 49 59
16 09 18 26 33 40 47 54
17 01 08 15 22 28 33 39 44 49 54 59
18 04 09 14 19 24 29 34 39 44 49 54 59
19 04 09 14 19 24 30 36 42 48 54
20 00 06 12 18 25 32 39 47 55
21 03 11 20 29 39 49 59
22 09 18 28 39 49 59
23 09 19""".split("\n")
        R2 = ["5 39 49 59"] + ["%d 09 19 29 39 49 59" % h for h in range(6, 22)] + ["22 09 18 28 39 49 59", "23 09 19"]
        bjocr.train("18n", [(f, "L", L), (f, "R", R), (f2, "L", L2), (f2, "R", R2)])
