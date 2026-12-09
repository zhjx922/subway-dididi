"""Template-matching digit reader for bjsubway.com station timetable images.
usage: python3 -I bjocr.py train <fmt>      (uses truth in timetables/<line>.json reference lists)
       python3 -I bjocr.py read <fmt> <img> [panel]  -> prints rows"""
import json, os, sys
import numpy as np
from PIL import Image, ImageFile
ImageFile.LOAD_TRUNCATED_IMAGES = True
HERE = os.path.dirname(os.path.abspath(__file__))

# panel boxes are fractions of (W,H): (x0,y0,x1,y1); hour_x = fraction of panel width below which tokens are hours
FMT = {
    "18": dict(width=2121, panels={"L": (440/2121, 25/763, 1245/2121, 700/763), "R": (1302/2121, 25/763, 2110/2121, 700/763)},
               mask="white", hour_x=40/805),
    "18n": dict(width=2121, panels={"L": (440/2121, 25/763, 1245/2121, 700/763), "R": (1302/2121, 25/763, 2110/2121, 700/763)},
                mask="light", hour_x=40/805),
    "18w": dict(width=1600, panels={"L": (482/1600, 30/905, 1068/1600, 845/905), "R": (1128/1600, 30/905, 1565/1600, 845/905)},
                mask="white", hour_x=42/586),
    "std2": dict(width=2000, panels={"T": (200/2000, 425/3690, 1920/2000, 1455/3690), "B": (200/2000, 2280/3690, 1920/2000, 3315/3690)},
                 mask="navy", hour_x=55/1720),
    "std": dict(width=2559, panels={"A": (150/1500, 325/1384, 1440/1500, 1185/1384)}, mask="navy", hour_x=42/1290),
}


def load(fn, fmt):
    im = Image.open(fn).convert("RGB")
    w = FMT[fmt]["width"]
    if im.size[0] != w:
        im = im.resize((w, round(im.size[1] * w / im.size[0])), Image.LANCZOS)
    return np.asarray(im).astype(int)


def mask(a, kind):
    r, g, b = a[..., 0], a[..., 1], a[..., 2]
    if kind == "light":
        return (r > 135) & (g > 135) & (b > 150)
    if kind == "white":
        return np.minimum(np.minimum(r, g), b) > 170
    luma = 0.299 * r + 0.587 * g + 0.114 * b
    return (luma < 115) & (b > 60) & (b > r - 10) & (g < 110)  # navy/blue text, also inside coloured circles (red fill has low b)


def runs(v, mingap=1):
    out, st, gap = [], None, 0
    for i, x in enumerate(list(v) + [False] * (mingap + 1)):
        if x:
            if st is None:
                st = i
            gap = 0
            end = i + 1
        elif st is not None:
            gap += 1
            if gap >= mingap:
                out.append((st, end)); st = None
    return out


def glyph_rows(a, fmt, panel):
    f = FMT[fmt]
    H, W = a.shape[:2]
    x0, y0, x1, y1 = [int(round(v * s)) for v, s in zip(f["panels"][panel], (W, H, W, H))]
    m = mask(a[y0:y1, x0:x1], f["mask"])
    hx = f["hour_x"] * (x1 - x0)
    rows = []
    for ra, rb in runs(m.sum(1) > 0, 3):
        if rb - ra < 8:
            continue
        band = m[ra:rb]
        gl = []
        for ca, cb in runs(band.sum(0) > 0, 1):
            ys = np.where(band[:, ca:cb].any(1))[0]
            hgt = ys[-1] + 1 - ys[0]
            parts = [(ca, cb)]
            if cb - ca > 0.9 * hgt:  # two touching digits -> split at the thinnest column near the middle
                cs = band[:, ca:cb].sum(0)
                lo, hi = int((cb - ca) * 0.3), int((cb - ca) * 0.7) + 1
                k = ca + lo + int(np.argmin(cs[lo:hi]))
                parts = [(ca, k), (k + 1, cb)]
            for pa, pb in parts:
                ys = np.where(band[:, pa:pb].any(1))[0]
                if pb <= pa or not len(ys):
                    continue
                gl.append((pa, pb, ra + ys[0], ra + ys[-1] + 1))
        merged = []
        for g in gl:  # re-join a digit broken into two column runs (thin strokes)
            if merged:
                p_ = merged[-1]
                hh = max(p_[3], g[3]) - min(p_[2], g[2])
                if g[0] - p_[1] <= 2 and g[1] - p_[0] <= 0.75 * hh:
                    merged[-1] = (p_[0], g[1], min(p_[2], g[2]), max(p_[3], g[3]))
                    continue
            merged.append(g)
        gl = merged
        if gl:
            hmax = max(g[3] - g[2] for g in gl)
            gl = [g for g in gl if g[3] - g[2] >= 0.5 * hmax]  # drop specks
        # hour glyphs = left of hour_x; minute glyphs are paired two by two (every minute has 2 digits)
        hour = [[g for g in gl if g[0] < hx]] if any(g[0] < hx for g in gl) else []
        mg = [g for g in gl if g[0] >= hx]
        mins, i = [], 0
        while i < len(mg):
            a_, b_ = mg[i], mg[i + 1] if i + 1 < len(mg) else None
            hh = max(a_[3] - a_[2], 1)
            if b_ is not None and (b_[0] + b_[1]) / 2 - (a_[0] + a_[1]) / 2 < 1.05 * hh:
                mins.append([a_, b_]); i += 2
            else:
                mins.append([a_]); i += 1
        rows.append((hour, mins))
    return m, rows


def feat(m, g):
    ca, cb, ra, rb = g
    sub = Image.fromarray((m[ra:rb, ca:cb] * 255).astype(np.uint8)).resize((10, 16), Image.BILINEAR)
    return np.concatenate([np.asarray(sub).ravel() / 255.0, [2 * (cb - ca) / (rb - ra)]])


def tplfile(fmt):
    fmt = {"18w": "18", "std2": "std"}.get(fmt, fmt)
    return os.path.join(HERE, f"tpl_{fmt}.json")


def train(fmt, samples):
    """samples: [(img, panel, [ 'H MM MM ...', ...], fmt override or None)]"""
    T = {}
    for fn, panel, lines, *f2 in samples:
        ff = f2[0] if f2 else fmt
        a = load(fn, ff)
        m, rows = glyph_rows(a, ff, panel)
        rows = [r for r in rows if r[1]]
        assert len(rows) == len(lines), (fn, panel, len(rows), len(lines))
        for (hour, mins), line in zip(rows, lines):
            h, *ms = line.split()
            hg = [g for t in hour for g in t]
            for g, ch in (zip(hg, h) if len(hg) == len(h) else []):
                T.setdefault("h" + ch, []).append(feat(m, g).tolist())
            if [len(t) for t in mins] != [2] * len(ms):
                print("skip row (glyph split mismatch)", os.path.basename(fn), line[:3]); continue
            for t, mm in zip(mins, ms):
                for g, ch in zip(t, mm):
                    T.setdefault("m" + ch, []).append(feat(m, g).tolist())
    json.dump(T, open(tplfile(fmt), "w"))
    print(fmt, {k: len(v) for k, v in sorted(T.items())})


def read(fmt, fn, panel):
    T = {k: np.array(v) for k, v in json.load(open(tplfile(fmt))).items()}
    a = load(fn, fmt)
    m, rows = glyph_rows(a, fmt, panel)
    out, warn, nglyph = [], [], []

    def cls(g, kind):
        f = feat(m, g)
        best = sorted((float(((v - f) ** 2).sum(1).min()), k[1]) for k, v in T.items() if k[0] == kind)
        if best[0][0] > 12 or best[1][0] - best[0][0] < 2:
            warn.append(f"unsure {best[0][1]} {best[0][0]:.1f}/{best[1][0]:.1f}")
        return best[0][1]
    for hour, mins in rows:
        if not mins and not hour:
            continue
        h = "".join(cls(g, "h") for t in hour for g in t)
        ms = []
        for t in mins:
            if len(t) != 2:
                warn.append(f"tok{len(t)}@{h}")
                continue
            ms.append(cls(t[0], "m") + cls(t[1], "m"))
        out.append(" ".join([str(int(h)) if h else "?"] + ms))
        nglyph.append(sum(len(t) for t in hour))
    # rows are consecutive hours: repair misread hour labels from the sequence
    fixed, prev = [], None
    for r, ng in zip(out, nglyph):
        h, *ms = r.split()
        if prev is not None and prev >= 23 and fmt in ("std", "std2") and ng < 2:
            break  # after-midnight rows are printed "00"; a 1-glyph label here is the legend box
        if prev is not None and prev >= 24:
            break  # nothing printed after the 00 row except the legend
        exp = None if prev is None else (prev + 1)
        hv = int(h) if h.isdigit() else None
        if prev is not None and prev >= 23 and hv in (4, 5, 6):  # legend box ("5 21 表示5点21分") below the table
            break
        if exp is None and hv is None:
            hv = 5
            warn.append("first hour unreadable, assumed 5")
        if exp is not None and hv != exp and not (exp == 24 and hv == 0):
            warn.append(f"hour {h}->{exp}")
            hv = exp
        if exp == 24 and hv in (0, 24):
            hv = 24
        prev = hv
        fixed.append(" ".join([str(hv % 24)] + ms))
    return fixed, warn


if __name__ == "__main__":
    if sys.argv[1] == "read":
        o, w = read(sys.argv[2], sys.argv[3], sys.argv[4] if len(sys.argv) > 4 else "A")
        print("\n".join(o)); print("WARN", w)


def token_colors(fmt, fn, panel):
    """[(hour_label_glyph_count, [(token_bbox, fill_rgb or None), ...]), ...] per printed row (same row order as read()).
    fill = median colour of the pixels around the token that differ from that row's own background (sampled at the
    far right of the row) and are not text: a coloured circle/marker; None if plain."""
    a = load(fn, fmt)
    f = FMT[fmt]
    H, W = a.shape[:2]
    x0, y0, x1, y1 = [int(round(v * s)) for v, s in zip(f["panels"][panel], (W, H, W, H))]
    m, rows = glyph_rows(a, fmt, panel)
    sub = a[y0:y1, x0:x1]
    out = []
    for hour, mins in rows:
        if not mins and not hour:
            continue
        toks = []
        if mins:
            ra0 = min(g[2] for t in mins for g in t); rb0 = max(g[3] for t in mins for g in t)
            bgreg = sub[ra0:rb0, -max(8, (x1 - x0) // 40):].reshape(-1, 3)
            bg = np.median(bgreg, 0)
        for t in mins:
            ca = min(g[0] for g in t); cb = max(g[1] for g in t); ra = min(g[2] for g in t); rb = max(g[3] for g in t)
            h = rb - ra; pad = int(h * 0.45)
            reg = sub[max(0, ra - pad):rb + pad, max(0, ca - pad):cb + pad].reshape(-1, 3)
            dist = np.abs(reg - bg).sum(1)
            luma = 0.299 * reg[:, 0] + 0.587 * reg[:, 1] + 0.114 * reg[:, 2]
            sel = (dist > 60) & ~((luma < 110) & (reg[:, 2] > reg[:, 0]))  # not navy text
            if f["mask"] in ("white", "light"):
                sel &= ~(reg.min(1) > 150)  # not white text
            col = reg[sel]
            fill = tuple(int(v) for v in np.median(col, 0)) if len(col) > 0.25 * len(reg) else None
            toks.append(((ca, cb, ra, rb), fill))
        out.append((sum(len(x) for x in hour), toks))
    return out
