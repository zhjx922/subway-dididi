import json
import os; T=os.path.dirname(os.path.abspath(__file__))+'/'
o=json.load(open(T+'tm_out.json')); man=json.load(open(T+'manual.json'))
for f,l in man.items():
    o[f]={'text':l,'times':[int(x.split()[0])*60+int(m) for x in l for m in x.split()[1:]],'warn':[]}
B2W=['北安河','温阳路','稻香湖路','屯佃','永丰','永丰南','西北旺','马连洼','农大南路','西苑','万泉河桥','苏州街','苏州桥','万寿寺','国家图书馆','二里沟','甘家口','玉渊潭东门','木樨地','达官营','红莲南路','丽泽商务区','东管头南','丰台站','丰台南路','富丰桥','看丹','榆树庄','洪泰庄','宛平城']
def fname(st,dr,day):
    if st=='北安河': return None if dr=='B' else f'{st}_{0 if day=="wd" else 1}.jpg'
    if st=='宛平城': return None if dr=='W' else f'{st}_{0 if day=="wd" else 1}.jpg'
    return f'{st}_{(0 if dr=="B" else 1)+(0 if day=="wd" else 2)}.jpg'
data={}
for dr in 'WB':
  for day in ('wd','we'):
    seq=B2W if dr=='W' else B2W[::-1]
    d={st:o[fname(st,dr,day)]['times'] for st in seq if fname(st,dr,day)}
    data[dr+day]=d
    print(dr,day,[len(v) for v in d.values()])
json.dump({'stations':B2W,'data':data},open(T+'all.json','w'),ensure_ascii=False)
