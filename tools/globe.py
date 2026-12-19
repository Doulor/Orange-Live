"""Build offline globe dots from Natural Earth 50m (public domain) and Unicode CLDR.
Inputs: .reference/countries50.json, territories.json and cldr-license.txt (see README).
"""
import json, math, struct, shutil
from pathlib import Path
from PIL import Image, ImageDraw

src=Path('.reference')
out=Path('app/src/main/assets')
out.mkdir(exist_ok=True,parents=True)
geo=json.loads((src/'countries50.json').read_text(encoding='utf8'))['features']
info=json.loads((src/'territories.json').read_text(encoding='utf8'))['supplemental']['territoryInfo']
lang=['zh','en','ja','ko','es','fr','de','pt','it','ru']
# Rasterise once, then sample equal arc-length latitude rings. Narrow islands get an extra point.
scale=10
raster=Image.new('I',(360*scale,180*scale),0)
draw=ImageDraw.Draw(raster)
meta={}
for i,feature in enumerate(geo,1):
    p=feature['properties']; country=p['ISO_A2_EH']
    values=info.get(country,{}).get('languagePopulation',{})
    primary=other=0
    for key,stat in values.items():
        tag=key.split('_')[0]
        if tag not in lang: continue
        bit=1<<lang.index(tag)
        if '_officialStatus' in stat or float(stat.get('_populationPercent',0))>=20: primary|=bit
        else: other|=bit
    meta[i]=(float(p['LABEL_X']),float(p['LABEL_Y']),primary,other & ~primary,country)
    shape=feature['geometry']; polygons=shape['coordinates']
    if shape['type']=='Polygon': polygons=[polygons]
    for poly in polygons:
        for j,ring in enumerate(poly):
            draw.polygon([((x+180)*scale,(90-y)*scale) for x,y in ring],fill=i if not j else 0)
points=[]; seen=set()
def emit(x,y,i):
    if i==0: return
    seen.add(i)
    points.append(struct.pack('>hhHH',round(x*100),round(y*100),*meta[i][2:4]))
for row in range(126):
    y=90-(row+.5)*180/126
    n=max(1,round(252*math.cos(math.radians(y))))
    for col in range(n):
        x=-180+(col+.5)*360/n
        emit(x,y,raster.getpixel((int((x+180)*scale),int((90-y)*scale))))
for i,(x,y,_,_,_) in meta.items():
    if i not in seen and -180<=x<=180 and -90<=y<=90: emit(x,y,i)
(out/'globe.bin').write_bytes(b''.join(points))
shutil.copyfile(src/'cldr-license.txt',out/'UNICODE-LICENSE.txt')
print('dots',len(points),'areas',len(seen),'primary', {l:sum(bool(m[2] & (1<<i)) for m in meta.values()) for i,l in enumerate(lang)})
