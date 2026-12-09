import sys,json,re,os
from PIL import Image
D='/Users/zhaojingxian/dev/myself/subway/tools/scraper/raw/mtr16_img'
T=os.path.dirname(os.path.abspath(__file__))
TH=150
def bands(im):
    px=im.convert('RGB').load();res=[];st=None
    for y in range(295,2000):
        c=px[1000,y];g=230<=c[0]<=245 and c[1]>=238 and abs(c[1]-c[0])<=8 and c[2]>=228
        if g and st is None: st=y
        if not g and st is not None:
            if y-st>30: res.append((st,y))
            st=None
    return res
def glyphs(g,x0,x1,a,b):
    px=g.load()
    cols=[any(px[x,y]<TH for y in range(a,b)) for x in range(x0,x1)]
    segs=[];st=None
    for i,c in enumerate(cols+[False]):
        if c and st is None: st=i
        if not c and st is not None: segs.append((x0+st,x0+i)); st=None
    out=[]
    for s,e in segs:
        ys=[y for y in range(a,b) if any(px[x,y]<TH for x in range(s,e))]
        out.append((s,e,ys[0],ys[-1]+1))
    return out
def feat(g,box):
    s,e,t,b=box
    im=g.crop((s,t,e,b)).resize((12,18))
    return [v/255 for v in im.getdata()],(e-s)/(b-t)
def dist(f1,f2): return sum((a-b)**2 for a,b in zip(f1[0],f2[0]))+10*(f1[1]-f2[1])**2
def rows(fn):
    g=Image.open(os.path.join(D,fn)).convert('RGB')
    if g.size!=(1181,2362): g=g.resize((1181,2362),Image.LANCZOS)
    bb=bands(g); g=g.convert('L')
    res=[]
    for a,b in bb:
        hr=glyphs(g,37,97,a-4,b+4); mn=glyphs(g,97,1135,a,b)
        res.append((g,hr,mn))
    return res
def group(mn):
    toks=[];cur=[]
    for box in mn:
        if cur and box[0]-cur[-1][1]>10: toks.append(cur);cur=[]
        cur.append(box)
    if cur: toks.append(cur)
    return toks
if sys.argv[1]=='train':
    truth=json.load(open(os.path.join(T,'truth.json')))
    tpl={'h':{},'m':{}}
    for fn,lines in truth.items():
        rr=rows(fn); assert len(rr)==len(lines),(len(rr),len(lines))
        for (g,hr,mn),line in zip(rr,lines):
            h,*ms=line.split()
            assert len(hr)==len(h),(fn,line,len(hr))
            for box,ch in zip(hr,h): tpl['h'].setdefault(ch,[]).append(feat(g,box))
            toks=group(mn); assert [len(t) for t in toks]==[2]*len(ms),(fn,line,[len(t) for t in toks])
            for t,m in zip(toks,ms):
                for box,ch in zip(t,m): tpl['m'].setdefault(ch,[]).append(feat(g,box))
    json.dump(tpl,open(os.path.join(T,'tpl.json'),'w'));print({k:sorted(v) for k,v in tpl.items()})
else:
    tpl=json.load(open(os.path.join(T,'tpl.json')))
    def cls(g,box,kind):
        f=feat(g,box); best=sorted((min(dist(f,t) for t in ts),ch) for ch,ts in tpl[kind].items())
        return best[0][1],best[0][0],best[1][0]
    out={}
    files=sys.argv[2:] or sorted(f for f in os.listdir(D) if f.endswith('.jpg'))
    for fn in files:
        warn=[];times=[];hour=None;text=[]
        for g,hr,mn in rows(fn):
            hs=''.join(cls(g,b,'h')[0] for b in hr)
            h=int(hs)
            if hour is not None and h!=hour+1: warn.append(f'hour {hs} after {hour}')
            hour=h;prev=-1;line=[hs]
            for t in group(mn):
                if len(t)!=2: warn.append(f'tok{len(t)}@{h}');continue
                r=[cls(g,b,'m') for b in t]
                for c,d1,d2 in r:
                    if d1>8 or d2-d1<3: warn.append(f'unsure {h}:{c} {d1:.1f}/{d2:.1f}')
                m=int(r[0][0]+r[1][0]); line.append(r[0][0]+r[1][0])
                if m>59 or m<=prev: warn.append(f'order {h}:{m}')
                prev=m; times.append(h*60+m)
            text.append(' '.join(line))
        out[fn]=dict(times=times,text=text,warn=warn)
        print(fn,len(times),text[0],'|',text[-1],warn,flush=True)
    json.dump(out,open(os.path.join(T,'tm_out.json'),'w'),ensure_ascii=False)
