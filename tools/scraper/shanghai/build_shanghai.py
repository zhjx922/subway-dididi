#!/usr/bin/env python3
"""
上海数据集：金山铁路（12306 逐车次）+ 上海地铁 1、2 号线（申通官网首末班 + 官方间隔）。

只使用官方数据：
  - 12306  search.12306.cn/search/v1/train/search  +  kyfw.12306.cn/otn/czxx/queryByTrainNo
  - 申通    m.shmetro.com/interface/metromap/metromap.aspx  func=fltime / stationInfo / lines
           service.shmetro.com/hcskb/index.htm （分时段列车间隔表）
  - 金山铁路车站坐标：Wikidata（P81 连接线路 = 金山铁路 Q3338133 的车站 P625 坐标，WGS-84；12306 不提供坐标）

用法：
  python3 build_shanghai.py fetch      # 下载原始数据到 raw/（需要联网；国内接口要绕开代理）
  python3 build_shanghai.py            # 由 raw/ 生成 app/src/main/assets/timetable_shanghai.json
"""
import html
import json
import math
import re
import subprocess
import sys
import urllib.parse
from datetime import date
from pathlib import Path

HERE = Path(__file__).resolve().parent
RAW = HERE / "raw"
OUT = HERE.parents[2] / "app/src/main/assets/timetable_shanghai.json"

# 金山铁路运行图取样日期：一个工作日、一个周六（12306 只能查最近十几天）
WEEKDAY_DATE = "2026-12-09"
WEEKEND_DATE = "2026-12-12"

SHMETRO = "https://m.shmetro.com/interface/metromap/metromap.aspx"
METRO_LINES = {"1": "1号线", "2": "2号线"}

# 金山铁路：从上海南站到金山卫的站序（官方站名 -> 本数据集 id）
JINSHAN_STATIONS = [
    ("上海南", "shanghai_south_railway_station"),
    ("莘庄", "xinzhuang"),
    ("春申", "chunshen"),
    ("新桥", "xinqiao"),
    ("车墩", "chedun"),
    ("叶榭", "yexie"),
    ("亭林", "tinglin"),
    ("金山园区", "jinshanyuanqu"),
    ("金山卫", "jinshanwei"),
]
JINSHAN_DISPLAY = {"上海南": "上海南站"}
# 金山铁路颜色：申通线路色接口不含国铁线路，这里用中性灰，仅作界面区分（非官方配色）
JINSHAN_COLOR = "#8A8F98"

# 换乘步行时间：无官方数据，估计值（与北京数据集一致地标注 ESTIMATED）
WALK = {
    ("shanghai_south_railway_station", "jinshan", "1"): 600,
    ("xinzhuang", "jinshan", "1"): 600,
    ("peoples_square", "1", "2"): 300,
}


# ---------------------------------------------------------------- 下载

def curl(url, out: Path, post=False):
    args = ["curl", "--noproxy", "*", "-sS", "-m", "40", "-o", str(out), url]
    if post:
        args[1:1] = ["-X", "POST", "-d", ""]
    subprocess.run(args, check=True)


def fetch():
    RAW.mkdir(exist_ok=True)
    curl(f"{SHMETRO}?func=lines", RAW / "lines.json", post=True)
    curl("https://service.shmetro.com/hcskb/index.htm", RAW / "hcskb.htm")
    for l in METRO_LINES:
        curl(f"{SHMETRO}?func=fltime&line={l}", RAW / f"fltime_{l}.json", post=True)
        for row in json.loads((RAW / f"fltime_{l}.json").read_text()):
            if str(row["line"]) != l:
                continue
            f = RAW / f"station_{row['stat_id']}.json"
            if not f.exists():
                curl(f"{SHMETRO}?func=stationInfo&stat_id={row['stat_id']}", f, post=True)
    for d in (WEEKDAY_DATE, WEEKEND_DATE):
        fetch_jinshan(d)
    fetch_osm()


def fetch_jinshan(day: str):
    """12306：按车次前缀搜索，保留起点或终点在金山铁路上的车次，再取每趟车的全部停站。"""
    ymd = day.replace("-", "")
    names = {n for n, _ in JINSHAN_STATIONS}
    trains = {}
    for k in ["S1%d" % i for i in range(10)]:
        tmp = RAW / "_search.json"
        curl(f"https://search.12306.cn/search/v1/train/search?keyword={k}&date={ymd}", tmp)
        for x in json.loads(tmp.read_text()).get("data") or []:
            if x["from_station"] in names and x["to_station"] in names and "金山卫" in x["from_station"] + x["to_station"]:
                trains[x["station_train_code"]] = x
    out = []
    for code, x in sorted(trains.items()):
        tmp = RAW / "_stops.json"
        curl("https://kyfw.12306.cn/otn/czxx/queryByTrainNo?" + urllib.parse.urlencode({
            "train_no": x["train_no"], "from_station_telecode": "SNH", "to_station_telecode": "SNH", "depart_date": day}), tmp)
        stops = json.loads(tmp.read_text())["data"]["data"]
        out.append({"code": code, "train_no": x["train_no"], "stops": [
            {"name": s["station_name"], "arrive": s["arrive_time"], "depart": s["start_time"]} for s in stops]})
    (RAW / f"jinshan_{day}.json").write_text(json.dumps(out, ensure_ascii=False, indent=1))
    print(day, len(out), "trains")


def fetch_osm():
    q = """[out:json][timeout:60];
(node["railway"="station"](30.70,121.20,31.20,121.50););out;"""
    subprocess.run(["curl", "-sS", "-m", "90", "--data-urlencode", "data=" + q,
                    "https://overpass-api.de/api/interpreter", "-o", str(RAW / "osm_stations.json")], check=True)


# ---------------------------------------------------------------- 坐标

def bd09_to_gcj02(lng, lat):
    x, y = lng - 0.0065, lat - 0.006
    z = math.sqrt(x * x + y * y) - 0.00002 * math.sin(y * math.pi * 3000.0 / 180.0)
    t = math.atan2(y, x) - 0.000003 * math.cos(x * math.pi * 3000.0 / 180.0)
    return z * math.cos(t), z * math.sin(t)


def _gcj_offset(lng, lat):
    a, ee = 6378245.0, 0.00669342162296594323
    x, y = lng - 105.0, lat - 35.0
    dlat = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * math.sqrt(abs(x))
    dlat += (20.0 * math.sin(6.0 * x * math.pi) + 20.0 * math.sin(2.0 * x * math.pi)) * 2.0 / 3.0
    dlat += (20.0 * math.sin(y * math.pi) + 40.0 * math.sin(y / 3.0 * math.pi)) * 2.0 / 3.0
    dlat += (160.0 * math.sin(y / 12.0 * math.pi) + 320 * math.sin(y * math.pi / 30.0)) * 2.0 / 3.0
    dlng = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * math.sqrt(abs(x))
    dlng += (20.0 * math.sin(6.0 * x * math.pi) + 20.0 * math.sin(2.0 * x * math.pi)) * 2.0 / 3.0
    dlng += (20.0 * math.sin(x * math.pi) + 40.0 * math.sin(x / 3.0 * math.pi)) * 2.0 / 3.0
    dlng += (150.0 * math.sin(x / 12.0 * math.pi) + 300.0 * math.sin(x / 30.0 * math.pi)) * 2.0 / 3.0
    radlat = lat / 180.0 * math.pi
    magic = 1 - ee * math.sin(radlat) ** 2
    sq = math.sqrt(magic)
    dlat = (dlat * 180.0) / ((a * (1 - ee)) / (magic * sq) * math.pi)
    dlng = (dlng * 180.0) / (a / sq * math.cos(radlat) * math.pi)
    return dlng, dlat


def gcj02_to_wgs84(lng, lat):
    """迭代反解，误差 < 0.5 m。"""
    wl, wt = lng, lat
    for _ in range(10):
        dl, dt = _gcj_offset(wl, wt)
        wl, wt = lng - dl, lat - dt
    return wl, wt


# ---------------------------------------------------------------- 工具

def hm(s: str):
    """'05:30' -> 330；'00:15' -> 1455（运营日跨零点）；'--'/'----' -> None。"""
    if not s or not re.match(r"^\d{1,2}:\d{2}$", s):
        return None
    h, m = map(int, s.split(":"))
    v = h * 60 + m
    return v + 1440 if h < 3 else v


def slug(en: str) -> str:
    s = en.lower().replace("'", "").replace("·", " ")
    s = re.sub(r"[^a-z0-9]+", "_", s).strip("_")
    return s


# ---------------------------------------------------------------- 地铁 1、2 号线

def station_info(stat_id):
    d = json.loads((RAW / f"station_{stat_id}.json").read_text())
    return d[0] if isinstance(d, list) else d


def build_metro(line_id, colors, stations):
    rows = [r for r in json.loads((RAW / f"fltime_{line_id}.json").read_text()) if str(r["line"]) == line_id]
    order = []
    for r in rows:
        if r["name"] not in order:
            order.append(r["name"])
    name_to_id = {}
    for r in rows:
        if r["name"] in name_to_id:
            continue
        info = station_info(r["stat_id"])
        sid = slug(info["name_en"])
        name_to_id[r["name"]] = sid
        # 官方坐标是 BD-09（longitude/latitude），另附一套 GCJ-02（gao_*）。两者多数一致；
        # 蟠祥路·国家会计学院的 gao_* 是国家会展中心的位置（旧数据，已与 Wikidata 核对），所以统一以 BD-09 为准。
        g = bd09_to_gcj02(float(info["longitude"]), float(info["latitude"]))
        gl, gt = float(info["gao_lng"]), float(info["gao_lat"])
        if abs(g[0] - gl) > 5e-4 or abs(g[1] - gt) > 5e-4:
            print("  坐标不一致，以 BD-09 为准：", r["name"], [round(x, 5) for x in g], gl, gt)
        lng, lat = gcj02_to_wgs84(*g)
        stations.setdefault(sid, {"id": sid, "name": info["name_cn"], "nameEn": info["name_en"],
                                  "lat": round(lat, 6), "lng": round(lng, 6)})
    ids = [name_to_id[n] for n in order]

    directions = []
    for dir_code, forward in ((1, True), (-1, False)):
        drows = [r for r in rows if r["direction"] == dir_code]
        terminal = ids[-1] if forward else ids[0]
        variants = {}
        for r in drows:
            v = variants.setdefault(r["description"], {"first": {}, "last": {}, "lastAdjust": {}})
            sid = name_to_id[r["name"]]
            f, l = hm(r["first_time"]), hm(r["last_time"])
            # 终点站给的是到达时刻（firstarrival_time=1），不作为本方向发车时刻
            if f is not None and not r["firstarrival_time"]:
                v["first"][sid] = f
            if l is not None and not r["lastarrival_time"]:
                v["last"][sid] = l
            if r["last_time_desc"]:
                v["lastAdjust"][sid] = json.loads(r["last_time_desc"])
        var_list = []
        for desc, v in variants.items():
            tname = desc.removeprefix("往")
            tid = name_to_id.get(tname)
            assert tid, (line_id, desc)
            var_list.append({"terminalId": tid, "name": desc, "first": v["first"], "last": v["last"], "lastAdjust": v["lastAdjust"]})
        # 方向整体：首班取各终点里最早的，末班取最晚的
        first, last, adjust = {}, {}, {}
        for v in var_list:
            for s, t in v["first"].items():
                first[s] = min(first.get(s, 9999), t)
            for s, t in v["last"].items():
                if t >= last.get(s, -1):
                    last[s] = t
                    if s in v["lastAdjust"]:
                        adjust[s] = v["lastAdjust"][s]
        directions.append({
            "id": f"{line_id}-{'F' if forward else 'B'}",
            "name": f"往{stations[terminal]['name']}方向",
            "forward": forward, "terminalId": terminal,
            "headways": None,  # 下面由官方间隔表填
            "firstDeparture": {"weekday": first, "weekend": first},
            "lastDeparture": {"weekday": last, "weekend": last},
            "lastAdjust": adjust,
            "variants": var_list,
            "source": "首末班：申通官网 m.shmetro.com func=fltime；末班的周五/周六延时与节前调整按官方 last_time_desc",
        })
    return ids, directions


def run_times(ids, directions):
    """区间运行时间：同一方向末班车（通常跑全程）在相邻站的末班时刻差；正反方向取平均。
    差值为 0（同一分钟）时与下一段平分。均为官方时刻推出的数值。"""
    n = len(ids)
    per_dir = []
    for d in directions:
        last = d["lastDeparture"]["weekday"]
        seq = ids if d["forward"] else list(reversed(ids))
        times = [last.get(s) for s in seq]
        segs = [None] * (n - 1)
        for k in range(n - 1):
            a, b = times[k], times[k + 1]
            if a is not None and b is not None and b >= a:
                segs[k] = (b - a) * 60
        if not d["forward"]:
            segs = list(reversed(segs))
        per_dir.append(segs)
    out = []
    for k in range(n - 1):
        vals = [s[k] for s in per_dir if s[k] is not None]
        out.append(sum(vals) / len(vals) if vals else None)
    # 0 或缺失：用相邻正值平分，保证总时间与官方时刻差一致
    k = 0
    while k < len(out):
        if not out[k]:
            j = k
            while j < len(out) and not out[j]:
                j += 1
            if j < len(out):
                share = out[j] / (j - k + 1)
                for m in range(k, j + 1):
                    out[m] = share
            else:
                for m in range(k, len(out)):
                    out[m] = 120
            k = j + 1
        else:
            k += 1
    return [int(round(x)) for x in out]


# ---------------------------------------------------------------- 官方列车间隔表

def hcskb_tables():
    s = (RAW / "hcskb.htm").read_text(encoding="utf-8")
    out = []
    for t in re.findall(r"<table.*?</table>", s, re.S):
        rows = []
        for tr in re.findall(r"<tr.*?</tr>", t, re.S):
            cells = [re.sub(r"\s+", "", html.unescape(re.sub(r"<[^>]+>", " ", c))) for c in re.findall(r"<t[dh].*?</t[dh]>", tr, re.S)]
            rows.append("|".join(cells))
        out.append("\n".join(rows))
    return out


def mmss(s):
    """'平均2分30秒' -> 2.5；'平均5分' -> 5.0"""
    m = re.search(r"(\d+)分(?:(\d+)秒)?", s)
    return int(m.group(1)) + (int(m.group(2) or 0) / 60.0)


def rng(s):
    m = re.search(r"(\d+)分～(\d+)分", s)
    return float(m.group(1)), float(m.group(2))


def H(frm, to, text, segment=None, days=None):
    """frm/to 为 'HH:MM' 或分钟；text 为官方原文。"""
    f = frm if isinstance(frm, int) else hm(frm)
    t = to if isinstance(to, int) else hm(to)
    h = {"from": f, "to": t, "text": text}
    if "～" in text and "平均" not in text:
        h["min"], h["max"] = rng(text)
    else:
        h["minutes"] = round(mmss(text), 3)
    if segment:
        h["segment"] = segment
    if days:
        h["days"] = days
    return h


START, END = 4 * 60, 27 * 60  # 运营日范围（其余时段）


def rest(text, busy, **kw):
    """'其余时段'：把运营日中未被高峰/平峰覆盖的时间段补上。busy = [(from,to), ...]"""
    out, cur = [], START
    for f, t in sorted(busy):
        if f > cur:
            out.append(H(cur, f, text, **kw))
        cur = max(cur, t)
    if cur < END:
        out.append(H(cur, END, text, **kw))
    return out


def headways_line1(tables):
    t = next(x for x in tables if "莘庄～富锦路" in x and "列车间隔" in x)
    # 官方原文逐条核对：网站改版或数值变化时让构建失败，人工复核
    for s in ["周一～周四", "早高峰|7:00～9:00|平均2分30秒", "平峰|9:00～17:00|平均5分", "晚高峰|17:00～19:00|平均3分",
              "其余时段|4分～9分", "周五", "平峰|9:00～15:00|平均5分", "晚高峰|15:00～19:00|平均3分",
              "周六、周日", "高峰时段|9:00～20:00|平均4分", "其余时段|6分～12分", "延时运营|22:30～运营结束|10分～15分"]:
        assert s in t, ("1号线间隔表与预期不符", s)
    wk = [H("07:00", "09:00", "平均2分30秒"), H("09:00", "17:00", "平均5分"), H("17:00", "19:00", "平均3分")]
    wk += rest("4分～9分", [(420, 540), (540, 1020), (1020, 1140)])
    fri = [H("07:00", "09:00", "平均2分30秒"), H("09:00", "15:00", "平均5分"), H("15:00", "19:00", "平均3分")]
    fri += rest("4分～9分", [(420, 540), (540, 900), (900, 1140)])
    we = [H("09:00", "20:00", "平均4分")] + rest("6分～12分", [(540, 1200)])
    late = H("22:30", END, "10分～15分", days=[5, 6])  # 周五、周六延时运营（ISO：5=周五，6=周六）
    return {"weekday": [late] + wk, "friday": [late] + fri, "weekend": [late] + we}, t


def headways_line2(tables, ids):
    t = next(x for x in tables if "蟠祥路" in x and "列车间隔" in x)
    for s in ["周一～周五", "早高峰|7:30～10:00|平均3分45秒|平均2分30秒|平均3分45秒", "平峰|10:00～17:00|平均5分",
              "晚高峰|17:00～20:30|平均4分30秒|平均3分|平均4分30秒", "其他时段|5分～10分", "周六、周日",
              "高峰时段|8:30～20:30|平均4分", "广兰路～徐泾东", "延时运营|23:00～运营结束|10分～20分"]:
        assert s in t, ("2号线间隔表与预期不符", s)
    a, b, c, d = ids[0], "songhong_road", "guanglan_road", ids[-1]
    for x in (b, c):
        assert x in ids, x
    segs = [[a, b], [b, c], [c, d]]
    wk = []
    for (f, to, vals) in (("07:30", "10:00", ["平均3分45秒", "平均2分30秒", "平均3分45秒"]),
                          ("17:00", "20:30", ["平均4分30秒", "平均3分", "平均4分30秒"])):
        for seg, v in zip(segs, vals):
            wk.append(H(f, to, v, segment=seg))
    wk.append(H("10:00", "17:00", "平均5分"))
    wk += rest("5分～10分", [(450, 600), (600, 1020), (1020, 1230)])
    we = [H("08:30", "20:30", "平均4分")] + rest("5分～10分", [(510, 1230)])
    # 延时运营区段"广兰路～徐泾东"：徐泾东站现名国家会展中心
    late = H("23:00", END, "10分～20分", segment=[ids[1], c], days=[5, 6])
    assert stations_name(ids[1]) == "国家会展中心", stations_name(ids[1])
    return {"weekday": [late] + wk, "weekend": [late] + we}, t


_names = {}


def stations_name(sid):
    return _names[sid]


# ---------------------------------------------------------------- 金山铁路

def build_jinshan(stations):
    names = {n: i for n, i in JINSHAN_STATIONS}
    ids = [i for _, i in JINSHAN_STATIONS]
    wd = {}
    for b in json.loads((RAW / "wikidata_jinshan.json").read_text())["results"]["bindings"]:
        lng, lat = map(float, re.match(r"Point\(([\d.]+) ([\d.]+)\)", b["coord"]["value"]).groups())
        wd[b["name"]["value"]] = (lat, lng)
    for n, sid in JINSHAN_STATIONS:
        if sid in stations:   # 上海南站、莘庄与地铁共用，坐标用申通官方
            continue
        disp = JINSHAN_DISPLAY.get(n, n + "站")
        lat, lng = wd.get(disp) or wd[n + "站"]
        stations[sid] = {"id": sid, "name": disp, "nameEn": "", "lat": round(lat, 6), "lng": round(lng, 6)}

    def load(day):
        trains = json.loads((RAW / f"jinshan_{day}.json").read_text())
        fwd, back = [], []
        for tr in trains:
            stops = {}
            prev = -1
            for s in tr["stops"]:
                sid = names[s["name"]]
                t = hm(s["depart"]) if s["depart"] not in ("----", "") else None
                if t is None or s is tr["stops"][-1]:
                    t = hm(s["arrive"]) if hm(s["arrive"]) is not None else t
                # 列车在一个运营日内时刻单调递增
                if t is not None and t < prev:
                    t += 1440
                stops[sid] = t
                prev = t
            first, lastst = tr["stops"][0]["name"], tr["stops"][-1]["name"]
            forward = ids.index(names[lastst]) > ids.index(names[first])  # 往金山卫为正向
            run = {"code": tr["code"], "times": stops,
                   "kind": "直达" if len(stops) == 2 else ("站站停" if len(stops) >= 8 else "大站停")}
            (fwd if forward else back).append(run)
        for lst in (fwd, back):
            lst.sort(key=lambda r: min(r["times"].values()))
        return fwd, back

    wf, wb = load(WEEKDAY_DATE)
    ef, eb = load(WEEKEND_DATE)

    def deps(trains, last_station):
        out = {}
        for r in trains:
            for sid, t in r["times"].items():
                if sid == last_station_of(r):
                    continue
                out.setdefault(sid, []).append(t)
        return {k: sorted(v) for k, v in out.items()}

    def last_station_of(r):
        return max(r["times"], key=lambda s: r["times"][s])

    def firstlast(d):
        return {k: v[0] for k, v in d.items()}, {k: v[-1] for k, v in d.items()}

    directions = []
    for forward, (wk, we) in ((True, (wf, ef)), (False, (wb, eb))):
        dw, de = deps(wk, None), deps(we, None)
        fw, lw = firstlast(dw)
        fe, le = firstlast(de)
        term = ids[-1] if forward else ids[0]
        directions.append({
            "id": f"jinshan-{'F' if forward else 'B'}",
            "name": f"往{stations[term]['name']}方向", "forward": forward, "terminalId": term,
            "headways": {"weekday": [], "weekend": []},
            "firstDeparture": {"weekday": fw, "weekend": fe},
            "lastDeparture": {"weekday": lw, "weekend": le},
            "departures": {"weekday": dw, "weekend": de},
            "trains": {"weekday": wk, "weekend": we},
            "source": f"12306 逐车次时刻：工作日取 {WEEKDAY_DATE}、周末取 {WEEKEND_DATE} 运行图",
        })

    # 区间运行时间：站站停车次的相邻站时刻差的中位数
    segs = []
    for k in range(len(ids) - 1):
        a, b = ids[k], ids[k + 1]
        vals = []
        for r in wf + ef:
            if a in r["times"] and b in r["times"]:
                vals.append((r["times"][b] - r["times"][a]) * 60)
        for r in wb + eb:
            if a in r["times"] and b in r["times"]:
                vals.append((r["times"][a] - r["times"][b]) * 60)
        vals = sorted(v for v in vals if v > 0)
        segs.append(int(vals[len(vals) // 2]) if vals else 300)
    return ids, segs, directions


# ---------------------------------------------------------------- 组装

def build():
    stations = {}
    colors = {str(x["line_no"]): x["color"] for x in json.loads((RAW / "lines.json").read_text())}
    tables = hcskb_tables()
    lines, notes = [], []

    for lid in METRO_LINES:
        ids, dirs = build_metro(lid, colors, stations)
        lines.append({"id": lid, "name": METRO_LINES[lid], "color": colors[lid].upper(), "mode": "INTERVAL",
                      "stationIds": ids, "segmentSeconds": run_times(ids, dirs), "directions": dirs})
    for s in stations.values():
        _names[s["id"]] = s["name"]

    h1, t1 = headways_line1(tables)
    h2, t2 = headways_line2(tables, lines[1]["stationIds"])
    for line, h, t in ((lines[0], h1, t1), (lines[1], h2, t2)):
        for d in line["directions"]:
            d["headways"] = h
            d["headwaySource"] = "service.shmetro.com/hcskb 官方列车间隔表原文：\n" + t

    jids, jsegs, jdirs = build_jinshan(stations)
    lines.insert(0, {"id": "jinshan", "name": "金山铁路", "color": JINSHAN_COLOR, "mode": "TRAINS",
                     "stationIds": jids, "segmentSeconds": jsegs, "directions": jdirs})

    transfers = [{"stationId": s, "fromLine": a, "toLine": b, "walkSeconds": w, "source": "walkSeconds ESTIMATED"}
                 for (s, a, b), w in WALK.items()]
    transfers += [{"stationId": s, "fromLine": b, "toLine": a, "walkSeconds": w, "source": "walkSeconds ESTIMATED"}
                  for (s, a, b), w in WALK.items()]

    notes += [
        f"金山铁路：12306 逐车次时刻（工作日 {WEEKDAY_DATE}、周末 {WEEKEND_DATE} 运行图），调图后需重新抓取。",
        "1、2 号线：申通官网每站首末班（含周五/周六延时、节前调整）与官方分时段列车间隔；官方未公布逐班时刻，App 不显示推算车次。",
        "1、2 号线区间运行时间由官方末班时刻差得出；换乘步行时间为估计值。",
        "车站坐标：地铁站为申通官网 GCJ-02 坐标反解为 WGS-84；金山铁路其余车站取 Wikidata（WGS-84）。金山铁路线路色为界面区分用的中性灰。",
    ]
    d = {"version": 1, "generatedAt": date.today().isoformat(),
         "city": {"id": "shanghai", "name": "上海", "lat": 31.2304, "lng": 121.4737},
         "notes": notes, "stations": list(stations.values()), "lines": lines, "transfers": transfers}
    validate(d)
    OUT.write_text(json.dumps(d, ensure_ascii=False, separators=(",", ":")))
    print("wrote", OUT, len(d["stations"]), "stations", [(l["id"], len(l["stationIds"])) for l in lines])


def validate(d):
    st = {s["id"] for s in d["stations"]}
    for l in d["lines"]:
        assert all(s in st for s in l["stationIds"]), l["id"]
        assert len(l["segmentSeconds"]) == len(l["stationIds"]) - 1 and all(x > 0 for x in l["segmentSeconds"]), l["id"]
        for dr in l["directions"]:
            for k in ("weekday", "weekend"):
                fd, ld = dr["firstDeparture"][k], dr["lastDeparture"][k]
                for s in l["stationIds"]:
                    if s == dr["terminalId"]:
                        continue
                    assert s in ld, (l["id"], dr["id"], k, "缺末班", s)
            for k, runs in (dr.get("trains") or {}).items():
                for r in runs:
                    ts = list(r["times"].values())
                    assert ts == sorted(ts), (r["code"], r["times"])
    for s in ("shanghai_south_railway_station", "xinzhuang", "peoples_square", "century_park"):
        assert s in st, s


if __name__ == "__main__":
    if len(sys.argv) > 1 and sys.argv[1] == "fetch":
        fetch()
    else:
        build()
