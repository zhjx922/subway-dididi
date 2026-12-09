#!/usr/bin/env python3
"""Build offline timetable dataset (timetable_v1.json) for Beijing Subway
lines 10, 13, 16, 18 and Changping Line.

Usage:
  python3 -I build_dataset.py            # build from cached raw/ files
  python3 -I build_dataset.py --fetch    # refresh raw/ files first (network)

Stdlib only. Raw sources are cached under raw/ (see RAW_SOURCES).
"""
import datetime
import json
import math
import os
import re
import sys
import time
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
RAW = os.path.join(HERE, "raw")
OUT = os.path.normpath(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "timetable_v1.json"))
UA = "subway-dataset-builder/1.0"
OVERPASS = "https://maps.mail.ru/osm/tools/overpass/api/interpreter"

ROUTE_REL_IDS = "1721075,1721076,1667375,1667376,7800400,8324249,2111424,2111425,20010805,20010820"
WIKI = "https://zh.wikipedia.org/w/index.php?action=raw&title="
SMCSJ_URL = "https://web.archive.org/web/20251230032726/https://www.bjsubway.com/station/smcsj/"
DIST_URL = "https://www.mtr.bj.cn/service/line/distable/{}.html"
RAW_SOURCES = {
    "osm_routes.json": ("overpass", f'[out:json][timeout:100];rel(id:{ROUTE_REL_IDS});out body;node(r);out;'),
    "osm_stations.json": ("overpass", '[out:json][timeout:100];(node["railway"="station"](39.4,115.4,41.1,117.6);'
                          'node["public_transport"="station"]["subway"="yes"](39.4,115.4,41.1,117.6););out;'),
    "wiki_line18.wikitext": ("get", WIKI + urllib.parse.quote("北京地铁18号线")),
    "wiki_line10.wikitext": ("get", WIKI + urllib.parse.quote("北京地铁10号线")),
    "wiki_line13.wikitext": ("get", WIKI + urllib.parse.quote("北京地铁13号线")),
    "mtr_line16.html": ("get", "https://www.mtr.bj.cn/service/line/line-16.html"),
    "mtr_distable16.html": ("get", "https://www.mtr.bj.cn/service/line/distable/line-16.html"),
    "mtr_distable_line-10.html": ("get", "https://www.mtr.bj.cn/service/line/distable/line-10.html"),
    "mtr_distable_line-13.html": ("get", "https://www.mtr.bj.cn/service/line/distable/line-13.html"),
    "mtr_distable_line-18.html": ("get", "https://www.mtr.bj.cn/service/line/distable/line-18.html"),
    # bjsubway.com itself is unreachable; Wayback snapshot 2025-12-30 of the official 首末车时刻表 page (gb2312)
    "wa_smcsj.html": ("get", SMCSJ_URL),
}


def fetch_all():
    os.makedirs(RAW, exist_ok=True)
    for fn, (kind, arg) in RAW_SOURCES.items():
        for attempt in range(5):
            try:
                if kind == "overpass":
                    req = urllib.request.Request(OVERPASS, data=urllib.parse.urlencode({"data": arg}).encode(),
                                                 headers={"User-Agent": UA})
                else:
                    req = urllib.request.Request(arg, headers={"User-Agent": "Mozilla/5.0"})
                body = urllib.request.urlopen(req, timeout=120).read()
                if kind == "overpass" and not body.lstrip().startswith(b"{"):
                    raise ValueError("overpass busy")
                open(os.path.join(RAW, fn), "wb").write(body)
                print("fetched", fn)
                break
            except Exception as e:  # noqa
                print("retry", fn, e)
                time.sleep(10 * (attempt + 1))


def raw(fn):
    return open(os.path.join(RAW, fn), encoding="utf-8").read()


# ---------------------------------------------------------------- stations
PINYIN_OVERRIDE = {
    "玉渊潭东门": "yuyuantandongmen", "首经贸": "shoujingmao", "农业展览馆": "nongyezhanlanguan",
    "国家图书馆": "guojiatushuguan", "十三陵景区": "shisanlingjingqu", "生命科学园": "shengmingkexueyuan",
    "沙河高教园": "shahegaojiaoyuan", "丽泽商务区": "lizeshangwuqu", "上地软件园": "shangdiruanjianyuan",
    "丰台站": "fengtaizhan", "清河站": "qinghezhan", "甘家口": "ganjiakou",
}
DIR_WORDS = {"east": "dong", "west": "xi", "south": "nan", "north": "bei"}


def norm_name(n):
    return re.sub(r"[（(].*?[)）]", "", n).strip()


def make_id(name, en):
    if name in PINYIN_OVERRIDE:
        return PINYIN_OVERRIDE[name]
    words = [DIR_WORDS.get(w.lower(), w.lower()) for w in en.split()]
    return re.sub(r"[^a-z]", "", "".join(words))


def haversine(a, b):
    r = 6371000.0
    p1, p2 = math.radians(a[0]), math.radians(b[0])
    dp, dl = p2 - p1, math.radians(b[1] - a[1])
    h = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(math.sqrt(h))


def load_osm():
    d = json.loads(raw("osm_routes.json"))
    nodes = {e["id"]: e for e in d["elements"] if e["type"] == "node"}
    rels = {e["id"]: e for e in d["elements"] if e["type"] == "relation"}
    st = json.loads(raw("osm_stations.json"))["elements"]
    return nodes, rels, st


def rel_stops(rel, nodes):
    out = []
    for m in rel["members"]:
        if m["type"] == "node" and m["role"].startswith("stop") and m["ref"] in nodes:
            n = nodes[m["ref"]]
            out.append((norm_name(n["tags"]["name"]), n))
    return out


# ---------------------------------------------------------------- official/semi-official facts
# Terminal first/last times. Each entry: (origin station name, first "HH:MM", last "HH:MM", source)
TERMINAL_TIMES = {  # only used for lines without an official per-station table (16)
    "16": {
        True: ("北安河", "05:00", "22:39", "ESTIMATED: mirrored from official 宛平城 terminal times (mtr.bj.cn only publishes 宛平城-origin times as text)"),
        False: ("宛平城", "05:00", "22:39", "mtr.bj.cn line-16 page trainTimes (宛平城 5:00/22:39, official)"),
    },
}
# Line 10 loop: nominal terminal per direction (used as terminalId only)
LOOP10_LAST = {True: ("巴沟",), False: ("车道沟",)}

LINE_META = {
    "10": dict(name="10号线", rels=(1721076, 1721075), loop=True, speed=40),
    "13": dict(name="13号线", rels=(1667376, 1667375), loop=False, speed=40),
    "16": dict(name="16号线", rels=(7800400, 8324249), loop=False, speed=40),
    "18": dict(name="18号线", rels=(20010805, 20010820), loop=False, speed=55, color="#5654A2"),
    # 昌平线 intentionally excluded (out of scope per user).
}
LINE18_STATIONS = ["马连洼", "上地软件园", "东北旺", "龙泽西", "回龙观西大街", "文华路", "回龙观东大街",
                   "霍营东", "天通苑", "太平庄", "天通苑东"]

H = lambda s: int(s.split(":")[0]) * 60 + int(s.split(":")[1])  # noqa: E731


def hw(spec):
    return [{"from": H(a), "to": H(b) + (1440 if H(b) < 240 else 0), "minutes": m} for a, b, m in spec]


# Headways (minutes). Peak minima from public reports where available, everything else ESTIMATED.
# Periods: 早高峰 07:00-09:00, 晚高峰 17:00-19:00, 平峰, 夜间 (after ~21:00/22:00).
HEADWAYS = {
    # zh.wikipedia 10号线: weekday AM peak min 1m45s (超常超强运行图 2020-04-22), PM peak 2 min, typical ~2m15s
    "10": {"weekday": [("05:00", "07:00", 4), ("07:00", "09:00", 2), ("09:00", "17:00", 4), ("17:00", "19:00", 2),
                       ("19:00", "21:00", 4), ("21:00", "22:30", 6), ("22:30", "00:30", 8)],
           "weekend": [("05:00", "09:00", 5), ("09:00", "21:00", 4), ("21:00", "22:30", 6), ("22:30", "00:30", 8)]},
    "13": {"weekday": [("05:00", "07:00", 6), ("07:00", "09:00", 3), ("09:00", "17:00", 6), ("17:00", "19:00", 3),
                       ("19:00", "21:00", 5), ("21:00", "00:30", 8)],
           "weekend": [("05:00", "09:00", 7), ("09:00", "21:00", 6), ("21:00", "00:30", 8)]},
    "16": {"weekday": [("05:00", "07:00", 7), ("07:00", "09:00", 4), ("09:00", "17:00", 7), ("17:00", "19:00", 4),
                       ("19:00", "21:00", 6), ("21:00", "00:30", 9)],
           "weekend": [("05:00", "21:00", 7), ("21:00", "00:30", 9)]},
    # 新京报 2025-12-27: 18号线 工作日最小发车间隔 4分45秒
    "18": {"weekday": [("05:00", "07:00", 8), ("07:00", "09:00", 5), ("09:00", "17:00", 8), ("17:00", "19:00", 5),
                       ("19:00", "21:00", 7), ("21:00", "00:30", 10)],
           "weekend": [("05:00", "21:00", 8), ("21:00", "00:30", 10)]},
}
HEADWAY_SRC = {
    "10": "peak 2 min per zh.wikipedia 北京地铁10号线 (min 1m45s AM / 2m PM, ~2m15s typical); off-peak/night/weekend ESTIMATED",
    "13": "ALL ESTIMATED (no published figures found)",
    "16": "ALL ESTIMATED (overridden by timetables/16.json)",
    "18": "peak 5 min per 新京报 2025-12-27 (工作日最小发车间隔4分45秒, https://m.bjnews.com.cn/detail/1766814077129423.html); "
          "off-peak/night/weekend ESTIMATED",
}
WALK_OVERRIDE = {"xierqi": 300, "zhichunlu": 240, "shaoyaoju": 180, "suzhoujie": 300, "fengtaizhan": 300,
                 "qinghezhan": 180, "xitucheng": 180, "malianwa": 180}


# ---------------------------------------------------------------- full per-station timetables (official images, transcribed)
API_DIFFS = []
TT_DIR = os.path.join(HERE, "timetables")
_stf = os.path.join(TT_DIR, "short_turns.json")
SHORT_TURN = json.load(open(_stf, encoding="utf-8"))["shortTurn"] if os.path.exists(_stf) else {}
API_FL = json.load(open(os.path.join(TT_DIR, "api_firstlast.json"), encoding="utf-8"))


def load_full_tt(lid):
    """timetables/<lid>.json: {"directions": {"forward"|"backward": {"weekday"|"weekend": {station: ["HH:MM", ...]}}}}."""
    fn = os.path.join(TT_DIR, lid + ".json")
    if not os.path.exists(fn):
        return None
    d = json.load(open(fn, encoding="utf-8"))
    for k in ("forward", "backward"):
        for day, sts in d["directions"].get(k, {}).items():
            for st, ts in sts.items():
                v = [H(x) + (1440 if H(x) < 240 else 0) for x in ts]
                assert all(a < b for a, b in zip(v, v[1:])), (lid, k, day, st)
                sts[st] = v
    return d


def derive_headways(times, tol=0.75, win=4):
    """Full departure list at one station -> [{from,to,minutes}]. Greedy segmentation: a new period starts when the
    mean of the next `win` gaps differs from the current period's mean gap by more than `tol` minutes."""
    g = [b - a for a, b in zip(times, times[1:])]
    periods = []  # [start index, end index (exclusive) over gaps]
    i = 0
    while i < len(g):
        j = i + 1
        while j < len(g):
            cur = sum(g[i:j]) / (j - i)
            nxt = g[j:j + win]
            if abs(sum(nxt) / len(nxt) - cur) > tol:
                break
            j += 1
        periods.append([i, j])
        i = j
    # absorb short transition periods (<=2 gaps) and join neighbours whose mean gap differs by <=0.3 min
    mean = lambda p: sum(g[p[0]:p[1]]) / (p[1] - p[0])  # noqa: E731
    changed = True
    while changed and len(periods) > 1:
        changed = False
        for k, p in enumerate(periods):
            nb = [x for x in (k - 1, k + 1) if 0 <= x < len(periods)]
            close = [x for x in nb if abs(mean(periods[x]) - mean(p)) <= 0.3]
            if p[1] - p[0] <= 2 or close:
                x = min(close or nb, key=lambda x: abs(mean(periods[x]) - mean(p)))
                a, b = sorted((k, x))
                periods[a:b + 1] = [[periods[a][0], periods[b][1]]]
                changed = True
                break
    out = []
    for k, (i, j) in enumerate(periods):
        frm = 240 if k == 0 else times[i]
        to = times[periods[k + 1][0]] if k + 1 < len(periods) else max(times[-1] + 1, 1500)
        out.append({"from": frm, "to": to, "minutes": round(sum(g[i:j]) / (j - i), 1)})
    return out


def parse_mtr16_times():
    """Resolve the minified Nuxt payload on mtr.bj.cn line-16 page; returns [(station, first, last)]."""
    s = raw("mtr_line16.html")
    i = s.find("window.__NUXT__=(function(")
    j = s.find(")", i)
    params = s[i + len("window.__NUXT__=(function("):j].split(",")
    body = s[i:s.find("</script>", i)]
    argstr = body[body.rfind("}(") + 2:].rstrip().rstrip(";")[:-2]
    argstr = re.sub(r"(?<=[,(\[])\.(\d)", r"0.\1", "," + argstr)[1:].replace("void 0", "null")
    env = dict(zip(params, json.loads("[" + argstr + "]")))
    m = re.search(r"brief:R,trainTimes:\[(.*?)\]", s)
    out = []
    for t in re.finditer(r"stationName:([^,]+),startTime:([^,]+),endTime:([^}]+)", m.group(1)):
        out.append(tuple(str(env.get(x, x.strip('"'))) for x in t.groups()))
    return out


def parse_mtr_dist(fn="mtr_distable16.html"):
    """mtr.bj.cn 站间距 table: {(from, to): metres} (both directions listed)."""
    s = raw(fn)
    rows = re.findall(r"<tr[^>]*>\s*<td[^>]*>\s*([^<]+?)\s*</td>\s*<td[^>]*>\s*([^<]+?)\s*</td>\s*<td[^>]*>\s*(\d+)\s*</td>", s)
    return {(a.strip(), b.strip()): int(c) for a, b, c in rows}


DIST_FILES = {"10": "mtr_distable_line-10.html", "13": "mtr_distable_line-13.html", "16": "mtr_distable16.html",
              "18": "mtr_distable_line-18.html"}
# Gaps in the mtr.bj.cn tables, filled from zh.wikipedia 车站列表 (站间距 column)
DIST_EXTRA = {}


def parse_smcsj():
    """Official 首末车时刻表 (bjsubway.com via Wayback). Returns {table title: [[station, cell...], ...]}."""
    import html as _html
    s = open(os.path.join(RAW, "wa_smcsj.html"), "rb").read().decode("gb18030", errors="ignore")
    out = {}
    for t in re.findall(r"<table.*?</table>", s, flags=re.S):
        rows = [[_html.unescape(re.sub(r"<[^>]+>", "", c)).strip()
                 for c in re.findall(r"<t[dh][^>]*>(.*?)</t[dh]>", r, flags=re.S)]
                for r in re.findall(r"<tr.*?</tr>", t, flags=re.S)]
        if rows and rows[0] and rows[0][0].endswith("首末车时刻表"):
            out[rows[0][0][:-len("首末车时刻表")]] = [r for r in rows[1:] if len(r) >= 5 and re.match(r"\d+:\d\d|——", r[1])]
    return out


def T(x):
    """'H:MM' -> minutes after midnight, early-morning (<04:00) times pushed past 24:00; '——' -> None."""
    if not re.match(r"\d+:\d\d$", x):
        return None
    v = H(x)
    return v + 1440 if v < 240 else v


# Column layout of the official tables: line -> {forward?: (first col, [last cols])}.
# forward = stationIds order in this dataset (10: 下行/内环; 13: 往东直门; 18: 往天通苑东).
# For linear lines only the 全程 (full-run) last train is used; 10号线 uses the latest train of any column
# (all 10号线 late trains still run most of the loop, to 巴沟/成寿寺/车道沟).
SMCSJ_COLS = {
    "10": ("10号线", {True: (1, [2, 3, 4]), False: (5, [6, 7])}),
    "13": ("13号线", {True: (2, [4]), False: (1, [3])}),
    "18": ("18号线", {True: (3, [4]), False: (1, [2])}),
}


def build():
    nodes, rels, stnodes = load_osm()
    en_by_name, coord_by_name = {}, {}
    for e in stnodes:
        n = norm_name(e["tags"].get("name", ""))
        if e["tags"].get("name:en"):
            en_by_name.setdefault(n, e["tags"]["name:en"])
    stations = {}
    notes = []

    def station(name, node=None):
        if name not in coord_by_name:
            cand = [e for e in stnodes if norm_name(e["tags"].get("name", "")) == name]
            ref = (node["lat"], node["lon"]) if node else None
            if cand:
                best = min(cand, key=lambda e: haversine(ref, (e["lat"], e["lon"])) if ref else 0)
                coord_by_name[name] = (best["lat"], best["lon"])
            elif ref:
                coord_by_name[name] = ref
            else:
                raise SystemExit("no coordinate for " + name)
        en = en_by_name.get(name) or (node["tags"].get("name:en") if node else None) or name
        sid = make_id(name, en)
        lat, lng = coord_by_name[name]
        stations.setdefault(sid, {"id": sid, "name": name, "nameEn": en, "lat": round(lat, 6), "lng": round(lng, 6)})
        return sid

    smcsj = parse_smcsj()
    lines_out = []
    coverage = {}
    line_stations = {}
    fits = {}
    for lid, meta in LINE_META.items():
        fwd_rel = rels[meta["rels"][0]]
        osm_color = fwd_rel["tags"].get("colour", "#888888")
        stops = rel_stops(fwd_rel, nodes)
        if lid == "18":
            byname = dict(stops)
            names = LINE18_STATIONS
            ids = [station(n, byname.get(n)) for n in names]
        else:
            if meta["loop"] and stops[0][0] == stops[-1][0]:
                stops = stops[:-1]
            names = [n for n, _ in stops]
            ids = [station(n, nd) for n, nd in stops]
        line_stations[lid] = ids
        n = len(ids)
        pairs = list(zip(names, names[1:])) + ([(names[-1], names[0])] if meta["loop"] else [])
        dmap = parse_mtr_dist(DIST_FILES[lid])
        dmap.update(DIST_EXTRA.get(lid, {}))
        dists, seg_src = [], set()
        for a, b in pairs:
            if (a, b) in dmap or (b, a) in dmap:
                dists.append(dmap.get((a, b)) or dmap[(b, a)])
                seg_src.add(f"distance official ({DIST_URL.format(DIST_FILES[lid][:-5].replace('mtr_distable_', '').replace('mtr_distable16', 'line-16'))} 站间距"
                            + (", 西土城-蓟门桥 808 m from zh.wikipedia" if lid in DIST_EXTRA else "") + ")")
            else:
                dists.append(haversine(coord_by_name[a], coord_by_name[b]) * 1.12)
                seg_src.add("distance ESTIMATED from OSM coordinates x1.12 track factor")

        # official per-station first/last times (bjsubway.com 首末车时刻表)
        rows, cols = None, None
        if lid in SMCSJ_COLS:
            title, cols = SMCSJ_COLS[lid]
            rows = {r[0]: r for r in smcsj[title]}
            missing = [x for x in names if x not in rows]
            assert not missing, (lid, missing)

        def travel(forward):
            """[(from idx, to idx, segment idx)] in travel order."""
            if forward:
                return [(i, (i + 1) % n, i) for i in range(len(pairs))]
            return [((i + 1) % n, i, i) for i in reversed(range(len(pairs)))]

        # segment run times observed in the official timetable (minute deltas along one train's run)
        obs = [[] for _ in pairs]
        if rows:
            for forward, (fc, lcs) in cols.items():
                for c in [fc] + lcs:
                    for i, j, k in travel(forward):
                        ti, tj = T(rows[names[i]][c]), T(rows[names[j]][c])
                        if ti is not None and tj is not None and 0 < tj - ti <= 12:
                            obs[k].append((tj - ti) * 60)
        pts = [(dists[k], v) for k in range(len(pairs)) for v in obs[k]]
        if len(pts) >= 10:
            mx = sum(x for x, _ in pts) / len(pts); my = sum(y for _, y in pts) / len(pts)
            slope = sum((x - mx) * (y - my) for x, y in pts) / sum((x - mx) ** 2 for x, _ in pts)
            fits[lid] = (slope, my - slope * mx)
            model = fits[lid]
            model_note = f"fitted to official timetable"
        else:  # no official table: pooled fit of the other conventional lines (10/13)
            model = tuple(sum(fits[x][i] for x in ("10", "13")) / 2 for i in (0, 1))
            model_note = "ESTIMATED: pooled 10/13 fit"
        segs, n_obs = [], 0
        for k in range(len(pairs)):
            if len(obs[k]) >= 3:
                segs.append(sum(obs[k]) / len(obs[k])); n_obs += 1
            else:
                segs.append(model[0] * dists[k] + model[1])
        full = load_full_tt(lid)
        tt_seg_note = ""
        if full and full.get("segmentsFromTimetable"):
            # same train's departure minute at consecutive stations (all trains, both directions, both day types)
            for k, (a, b) in enumerate(pairs):
                ds = []
                for key, (x, y) in (("forward", (a, b)), ("backward", (b, a))):
                    for lists in full["directions"].get(key, {}).values():
                        if x in lists and y in lists and len(lists[x]) == len(lists[y]):
                            ds += [(q - p_) * 60 for p_, q in zip(lists[x], lists[y])]
                if ds:
                    segs[k] = sum(ds) / len(ds)
            tt_seg_note = (" OVERRIDDEN: every segment = mean over all trains of departure-minute deltas between "
                           "consecutive stations in the official per-station full timetables (" + full["source"] + ")")
        # full official per-station departure lists: {forward/backward: {day: {stationId: [min]}}}
        deps = {"forward": {}, "backward": {}}
        if full:
            for key, days in full["directions"].items():
                for day, lists in days.items():
                    deps[key][day] = {ids[names.index(st)]: v for st, v in lists.items() if st in names}
        lf = os.path.join(TT_DIR, lid + "_lists.json")
        if os.path.exists(lf):
            for key, days in json.load(open(lf, encoding="utf-8"))["directions"].items():
                for day, lists in days.items():
                    for sid, v in lists.items():
                        assert sid in ids and all(a < b for a, b in zip(v, v[1:])), (lid, sid)
                        deps[key].setdefault(day, {}).setdefault(sid, v)
        if not (full and full.get("segmentsFromTimetable")):
            # same-train matching between adjacent stations that both have official full lists
            n_adj = 0
            for k, (a, b) in enumerate(pairs):
                ds = []
                a, b = ids[names.index(a)], ids[names.index(b)]
                for key, (x, y) in (("forward", (a, b)), ("backward", (b, a))):
                    for lists in deps[key].values():
                        if x in lists and y in lists:
                            ys = lists[y]
                            raw_d = [min((q - p_ for q in ys if 0 < q - p_ <= 15), default=None) for p_ in lists[x]]
                            raw_d = [v for v in raw_d if v is not None]
                            if raw_d:
                                mode = max(set(raw_d), key=raw_d.count)
                                ds += [v * 60 for v in raw_d if abs(v - mode) <= 1]
                if len(ds) >= 20:
                    segs[k] = sum(ds) / len(ds); n_adj += 1
            if n_adj:
                tt_seg_note = (f" OVERRIDDEN for {n_adj} segment(s) whose two stations both have official full "
                               "departure lists: mean same-train departure-minute delta (station timetable images)")
        segs = [int(round(x)) for x in segs]
        cruise = 3.6 / model[0]
        seg_note = (f"segmentSeconds: {', '.join(sorted(seg_src))}; "
                    + (f"{n_obs}/{len(pairs)} segments = mean of official 首末车时刻表 minute deltas ({SMCSJ_URL}), rest = "
                       if rows else "ESTIMATED run time = ")
                    + f"distance/{cruise:.0f} km/h + {model[1]:.0f} s (accel/brake + dwell; {model_note})" + tt_seg_note)

        def cum(forward, start_idx):
            """seconds from station start_idx to every station in the travel direction."""
            res, t = {}, 0
            order = list(range(n))
            if meta["loop"]:
                seq = [(start_idx + (k if forward else -k)) % n for k in range(n)]
            else:
                seq = order[start_idx:] if forward else order[start_idx::-1]
            for k, idx in enumerate(seq):
                if k > 0:
                    prev = seq[k - 1]
                    t += segs[prev] if forward else segs[idx if not meta["loop"] else idx]
                res[idx] = t
            return res, seq

        directions = []
        for forward in (True, False):
            if meta["loop"]:
                dname = "内环" if forward else "外环"
                term_name = LOOP10_LAST[forward][0]
                did, dn = f"10-{'inner' if forward else 'outer'}", dname
            else:
                term_name = names[-1] if forward else names[0]
                did, dn = f"{lid}-{'down' if forward else 'up'}", f"往{term_name}方向"
            terminal = ids[names.index(term_name)]
            if rows:
                fc, lcs = cols[forward]
                first, lastd = {}, {}
                for i, nm in enumerate(names):
                    f0 = T(rows[nm][fc])
                    ls = [T(rows[nm][c]) for c in lcs if T(rows[nm][c]) is not None]
                    if f0 is not None and ls:
                        first[ids[i]] = f0
                        lastd[ids[i]] = max(ls)
                src = (f"firstDeparture/lastDeparture OFFICIAL per station: bjsubway.com 首末车时刻表 "
                       f"(Wayback snapshot 2025-12-30, {SMCSJ_URL}); "
                       + ("lastDeparture = latest train of any column (全程/终点站巴沟/成寿寺/车道沟), "
                          "so late trains may short-turn before completing the loop"
                          if meta["loop"] else "lastDeparture = 全程 (full-run) last train; later short-turn trains ignored"))
            else:
                origin, f0, l0, s0 = TERMINAL_TIMES[lid][forward]
                oi = names.index(origin)
                c, seq = cum(forward, oi)
                seq = seq[:-1]  # no departures from the terminal itself
                first = {ids[i]: H(f0) + round(c[i] / 60) for i in seq}
                lastd = {ids[i]: H(l0) + round(c[i] / 60) for i in seq}
                src = f"terminal times: {s0}; per-station times derived = terminal + cumulative ESTIMATED run time"
                if lid == "16" and not forward:
                    off = parse_mtr16_times()
                    for nm, ft, lt in off:
                        if nm in names and ids[names.index(nm)] in first:
                            first[ids[names.index(nm)]] = H(ft)
                            lastd[ids[names.index(nm)]] = H(lt)
                    src += "; official per-station times from mtr.bj.cn for " + "/".join(o[0] for o in off)
            api = API_FL.get(lid, {}).get("forward" if forward else "backward")
            if api:
                api = {(n2 if n2 in names else n2 + "站"): r for n2, r in api.items()}
                # PRIMARY per-station first/last: bjsubway.com API (getStationDetail lines[]); linear lines use the
                # 全程 (isHalf 0) lastTime, loop line 10 the latest train of any routing
                a_first = {ids[names.index(nm_)]: r["first"] for nm_, r in api.items()
                           if nm_ in names and r["first"] is not None and (meta["loop"] or ids[names.index(nm_)] != terminal)}
                a_last = {ids[names.index(nm_)]: r["last"] for nm_, r in api.items()
                          if nm_ in names and r["last"] is not None and (meta["loop"] or ids[names.index(nm_)] != terminal)}
                for sid_ in a_first:
                    if rows and (first.get(sid_) != a_first[sid_] or lastd.get(sid_) != a_last.get(sid_)):
                        API_DIFFS.append((lid, "forward" if forward else "backward", sid_, first.get(sid_), lastd.get(sid_),
                                          a_first[sid_], a_last.get(sid_)))
                first, lastd = a_first, a_last
                src = ("firstDeparture/lastDeparture OFFICIAL per station: bjsubway.com API "
                       "(https://www.bjsubway.com/api/guanwang/v2/getStationDetail, cached in raw/bjsubway_api/st/; "
                       "tools/scraper/api_firstlast.py); "
                       + ("lastDeparture = latest train of any routing (全程/成寿寺/巴沟/车道沟), so late trains may short-turn"
                          if meta["loop"] else "lastDeparture = 全程 (isHalf 0) last train; later short-turn trains are in departures"))
            heads = {k: hw(v) for k, v in HEADWAYS[lid].items()}
            fd = {"weekday": first, "weekend": dict(first)}
            ld = {"weekday": lastd, "weekend": dict(lastd)}
            hsrc = "headways: " + HEADWAY_SRC[lid] + "; weekend first/last assumed equal to weekday (official table does not distinguish)"
            ftt = (full or {}).get("directions", {}).get("forward" if forward else "backward")
            got = []
            if ftt:
                ref = full["headwayRef"]
                if isinstance(ref, dict):
                    ref = ref["forward" if forward else "backward"]
                for day, lists in ftt.items():
                    if full.get("firstLastFromTimetable", True):
                        fd[day] = {ids[names.index(st)]: v[0] for st, v in lists.items()
                                   if st in names and ids[names.index(st)] != terminal}
                        ld[day] = {ids[names.index(st)]: v[-1] for st, v in lists.items()
                                   if st in names and ids[names.index(st)] != terminal}
                    if ref in lists:
                        heads[day] = derive_headways(lists[ref])
                        got.append(day)
                if full.get("firstLastFromTimetable", True):
                    src = ("firstDeparture/lastDeparture OFFICIAL per station and day type from full station timetables ("
                           + full["source"] + ")")
                    wk = ""
                else:
                    wk = "; " + full.get("weekendNote", "weekend first/last assumed equal to weekday")
                hsrc = ("headways " + "/".join(got) + " OFFICIAL"
                        + ("" if len(got) == 2 else " (other day type: " + HEADWAY_SRC[lid] + ")")
                        + ": derived from the full departure list at " + ref
                        + " (" + full["source"] + "; periods = where the gap changes, in that station's local time; "
                        "short transitions absorbed)" + wk)
            directions.append({
                "id": did, "name": dn, "forward": forward, "terminalId": terminal,
                "headways": heads, "firstDeparture": fd, "lastDeparture": ld,
                "source": src + "; " + hsrc,
            })
            dk = "forward" if forward else "backward"
            dd = {day: {sid: v for sid, v in deps[dk].get(day, {}).items() if meta["loop"] or sid != terminal}
                  for day in ("weekday", "weekend")}
            if any(dd.values()):
                directions[-1]["departures"] = dd
            stj = SHORT_TURN.get(lid, {}).get(did, {})
            if any(stj.values()):
                directions[-1]["shortTurn"] = {day: {sid: {m: t for m, t in sorted(v.items(), key=lambda kv: int(kv[0]))}
                                                     for sid, v in sorted(stj.get(day, {}).items()) if v}
                                               for day in ("weekday", "weekend")}
                directions[-1]["source"] += ("; shortTurn = departures that end before the direction's normal terminal "
                                             "(line 10: before completing the loop), from the coloured markers + legend "
                                             "on the official images, terminal confirmed by following the same train "
                                             "through the adjacent stations' lists")
                directions[-1]["source"] += ("; departures = complete official per-station lists read from station "
                                             "timetable images, only for the stations listed")
                coverage.setdefault(lid, [0, 0, 0])
                coverage[lid][0] += sum(len(v) for v in dd.values())
            coverage.setdefault(lid, [0, 0, 0])
            coverage[lid][1] += 2 * (n if meta["loop"] else n - 1)
        lines_out.append({
            "id": lid, "name": meta["name"], "color": meta.get("color", osm_color).upper(), "loop": meta["loop"],
            "stationIds": ids, "segmentSeconds": segs, "directions": directions,
            "source": f"station order: OpenStreetMap route relation {meta['rels']}"
                      + (" + zh.wikipedia 车站列表 (OSM stop list incomplete)" if lid == "18" else "")
                      + "; " + seg_note,
        })

    transfers = []
    stc = "; ".join(f"{l['id']}: " + ", ".join(f"{d['id']} {sum(len(v) for v in d.get('shortTurn', {}).get(day, {}).values())} {day}"
                                               for d in l["directions"] for day in ("weekday", "weekend")) for l in lines_out)
    notes.append("shortTurn (optional per direction): {day: {stationId: {minute: terminalStationId}}} = departures in "
                 "'departures' that do NOT run to the direction's normal terminal (line 10 loop: trains that end before "
                 "completing the loop). Read from the coloured markers + legend of the official images (colour detection, "
                 "by eye for layouts the reader cannot parse); each colour's terminal confirmed by following the same "
                 "train through adjacent stations' lists; the API's isHalf last train per station and terminal agrees "
                 "(within the 1-min printed differences) at all 156 station/terminal pairs. Trains marked only as "
                 "starting mid-line (e.g. 18号线 霍营东/天通苑 始发, 13号线 霍营 始发) run to the normal terminal and are not "
                 "listed. 16号线 images carry no markers and no train ends early. Counts: " + stc)
    cov = "; ".join(f"{k}: {c[0]}/{c[1]}" for k, c in coverage.items())
    notes.append("departures (optional per direction): complete official departure lists per station and day type, "
                 "read from official station timetable images only (never synthesized). Coverage = official "
                 "station-direction-daytype lists / all departing station-direction-daytype combinations: " + cov
                 + ". Stations without a list fall back to headways + first/last.")
    lids = list(line_stations)
    for a in lids:
        for b in lids:
            if a == b:
                continue
            for sid in line_stations[a]:
                if sid in line_stations[b]:
                    transfers.append({"stationId": sid, "fromLine": a, "toLine": b,
                                      "walkSeconds": WALK_OVERRIDE.get(sid, 240), "source": "walkSeconds ESTIMATED"})

    notes += [
        "Line 18 (18号线) is the NEW line 马连洼–天通苑东 (former '13号线扩能提升工程 13A/一字线'), opened 2025-12-27. "
        "It is NOT a renamed Changping Line (昌平线 is a separate line, deliberately not included in this dataset).",
        "18号线 龙泽西 has no transfer to existing Line 13 yet (rebuilt 龙泽 station unfinished, ~2027).",
        "PRIMARY SOURCE (user instruction: 以 https://www.bjsubway.com/station/index.html?type=sk 为准): bjsubway.com API "
        "(api/guanwang/v2/lineStations + getStationDetail; cached in tools/scraper/raw/bjsubway_api/). "
        "firstDeparture/lastDeparture per station = API firstTime/lastTime (one value per direction; the same value is "
        "used for weekday and weekend, and every weekend station list was verified to start with that first train and "
        "contain that last train). Linear lines (13/16/18): lastDeparture = 全程 train (isHalf 0); later short-turn "
        "trains (e.g. 13号线 →霍营/回龙观, 18号线 →霍营东) are included in departures. Loop line 10: lastDeparture = latest "
        "train of any routing (全程/成寿寺/巴沟/车道沟), so late trains may short-turn.",
        "departures for 10/13/18 = the CURRENT official 列车时刻表 images listed by the API (station.trainSchedules), "
        "read by template OCR plus by-eye verification/transcription, each checked vs the API first/last and adjacent-station "
        "offsets (tools/scraper/timetables/<line>.json, OCR tooling and by-eye rows in tools/scraper/ocr_bjsubway/). "
        "Source quirks kept as printed: 13号线 西直门 往东直门 first 5:35 (API 5:34); 10号线 火器营 外环 weekday last 0:23 "
        "(API 0:22), 首经贸 weekday last 23:45/23:05 (API 23:44/23:04). Minimal fixes of obvious print errors: 10号线 "
        "丰台站/团结湖 外环 weekday (6:00 / 6:01 6:05 printed at the end of the 5 row, moved to hour 6), 长春桥 外环 "
        "weekday (\"…37 42 40 48\": 20:40 dropped). 宋家庄 往石榴庄: union of the main table and the extra small table "
        "(holds the API first train 5:07).",
        "16号线 (MTR-operated): the bjsubway.com API has no 16号线 timetable images, so departures come from the mtr.bj.cn "
        "station images (tools/scraper/timetables/16.json); API first/last match them exactly.",
        "Line 10 inner/outer direction follows OSM relations 1721076 (内环=下行) / 1721075 (外环=上行).",
        "OFFICIAL also: inter-station distances (mtr.bj.cn 站间距 tables, used only where no adjacent full lists exist). "
        "headways = derived from the full departure list of one reference station per direction (periods where the gap "
        "changes; short transitions absorbed; boundaries in that station's local time). ESTIMATED: walkSeconds.",
        "Times are minutes after midnight (may exceed 1440); durations in seconds.",
    ]
    return {"version": 1, "generatedAt": datetime.date.today().isoformat(), "notes": notes,
            "stations": sorted(stations.values(), key=lambda s: s["id"]), "lines": lines_out, "transfers": transfers}


def validate(d):
    ids = {s["id"] for s in d["stations"]}
    assert len(ids) == len(d["stations"]), "duplicate station ids"
    for s in d["stations"]:
        assert 39.4 < s["lat"] < 41.1 and 115.4 < s["lng"] < 117.6, s
    for l in d["lines"]:
        assert all(x in ids for x in l["stationIds"]), l["id"]
        assert len(set(l["stationIds"])) == len(l["stationIds"]), l["id"]
        exp = len(l["stationIds"]) if l["loop"] else len(l["stationIds"]) - 1
        assert len(l["segmentSeconds"]) == exp, l["id"]
        assert all(30 < x < 900 for x in l["segmentSeconds"]), (l["id"], l["segmentSeconds"])
        for dr in l["directions"]:
            assert dr["terminalId"] in ids
            for k in ("firstDeparture", "lastDeparture"):
                for day in ("weekday", "weekend"):
                    assert all(x in l["stationIds"] for x in dr[k][day])
        for dr in l["directions"]:
            for day, sts in dr.get("shortTurn", {}).items():
                for sid, mm in sts.items():
                    for mnt, term in mm.items():
                        assert int(mnt) in dr["departures"][day][sid], (l["id"], dr["id"], day, sid, mnt)
                        assert term in l["stationIds"] and term != sid and (l["loop"] or term != dr["terminalId"])
    for t in d["transfers"]:
        assert t["stationId"] in ids
    shared = {t["stationId"] for t in d["transfers"]}
    for must in ("zhichunlu", "shaoyaoju", "suzhoujie", "malianwa"):
        assert must in shared, must
    print("validation OK:", len(ids), "stations,", len(d["lines"]), "lines,", len(d["transfers"]), "transfers")


if __name__ == "__main__":
    if "--fetch" in sys.argv:
        fetch_all()
    data = build()
    validate(data)
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=1)
    print("wrote", OUT)
    print("first/last differences previous source vs bjsubway.com API:", API_DIFFS or "none")
