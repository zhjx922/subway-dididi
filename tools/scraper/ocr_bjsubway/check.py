"""Consistency check of OCR'd station lists: adjacent stations, same-train matching."""
import json, os, sys
from collections import Counter
HERE = os.path.dirname(os.path.abspath(__file__))


def mins(ts):
    v = []
    for t in ts:
        h, m = map(int, t.split(":"))
        x = h * 60 + m + (1440 if h < 4 else 0)
        v.append(x)
    return v


def match(a, b, lo=1, hi=9):
    c = Counter(y - x for x in a for y in b if lo <= y - x <= hi)
    if not c:
        return None, [], a, b
    mode = c.most_common(1)[0][0]
    pairs, used = [], set()
    for x in a:
        cands = [y for y in b if abs(y - x - mode) <= 1 and y not in used]
        if cands:
            y = min(cands, key=lambda y: abs(y - x - mode)); used.add(y); pairs.append((x, y))
    ua = [x for x in a if x not in {p[0] for p in pairs}]
    ub = [y for y in b if y not in used]
    return mode, pairs, ua, ub


def check(lists, order):
    f = lambda m: "%02d:%02d" % divmod(m, 60)  # noqa
    for a, b in zip(order, order[1:]):
        if a not in lists or b not in lists:
            print(f"  {a}->{b}: missing"); continue
        mode, pairs, ua, ub = match(mins(lists[a]), mins(lists[b]))
        offs = Counter(y - x for x, y in pairs)
        print(f"  {a}->{b}: {dict(offs)} unmatched A {[f(x) for x in ua][:8]} B {[f(x) for x in ub][:8]}")


if __name__ == "__main__":
    line, order = sys.argv[1], sys.argv[2].split(",")
    D = json.load(open(os.path.join(HERE, f"ocr_{os.environ.get('PFX', '')}{line}.json")))["data"]
    for key in ("forward", "backward"):
        seq = order if key == "forward" else order[::-1]
        for day in ("weekday", "weekend"):
            print(key, day)
            lists = {}
            for st in seq:
                r = D.get(st, {}).get(key, {}).get(day)
                if r and r["rows"]:
                    lists[st] = ["%02d:%s" % (int(x.split()[0]), m) for x in r["rows"] for m in x.split()[1:]]
            check(lists, seq)
